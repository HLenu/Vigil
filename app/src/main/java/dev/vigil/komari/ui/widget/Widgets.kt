package dev.vigil.komari.ui.widget

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.work.*
import dev.vigil.komari.MainActivity
import dev.vigil.komari.R
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.repository.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

class StatusWidget : VigilWidget()
class AttentionWidget : VigilWidget()

private fun Context.widgetIds(wide: Boolean): IntArray {
    val provider = if (wide) AttentionWidget::class.java else StatusWidget::class.java
    return AppWidgetManager.getInstance(this).getAppWidgetIds(ComponentName(this, provider))
}

private fun Context.installed() = widgetIds(false).isNotEmpty() || widgetIds(true).isNotEmpty()

abstract class VigilWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val work = WorkManager.getInstance(context)
        work.enqueueUniqueWork("widget-initial", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<WidgetWorker>().build())
        work.enqueueUniquePeriodicWork("widget-refresh", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WidgetWorker>(15, TimeUnit.MINUTES)
                .setInitialDelay(15, TimeUnit.MINUTES).build())
    }

    override fun onDisabled(context: Context) {
        if (!context.installed()) {
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork("widget-refresh")
            work.cancelUniqueWork("widget-initial")
        }
    }
}

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val publisher: WidgetPublisher by inject()
    override suspend fun doWork(): Result {
        if (!applicationContext.installed()) return Result.success()
        return try {
            publisher.refresh()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }
}

class WidgetPublisher(
    private val app: Application,
    private val panels: PanelRepository,
    private val nodes: NodeRepository,
    private val duty: LocalDutyRepository,
    private val prefs: UserPreferencesRepository,
) {
    private val lock = Mutex()
    private var nextCheck = 0L
    private var panelId = -1L
    private var live: NodeSnapshotResult? = null

    /** Repaint after panel changes, successful HTTP refresh, preference edits and maintenance actions. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(scope: CoroutineScope) = scope.launch {
        panels.observePanels().map { list -> list.firstOrNull { it.isActive } }.distinctUntilChanged()
            .flatMapLatest { active ->
                val silences = active?.let { duty.observeSilences(it.id) } ?: flowOf(emptyMap())
                combine(silences, prefs.preferencesFlow) { _, _ -> active }
            }
            .onEach { if (app.installed()) render() }
            .retryWhen { _, _ -> delay(30_000L); true }
            .collect()
    }

    suspend fun refresh() {
        render()
        val active = panels.getActivePanel() ?: return
        if (active.isDemo) return
        val cached = nodes.loadCachedNodes(active.id)
        if (System.currentTimeMillis() - cached.updatedAtMs in 0 until 15 * 60_000L) return
        // When alerts are active, their periodic worker already refreshes the same snapshot.
        if (prefs.preferencesFlow.first().notificationsEnabled &&
            dev.vigil.komari.data.work.AlertWorker.canPost(app)) return
        if (!nodes.refreshNodes(active).fromCache) render()
    }

    suspend fun updateLive(id: Long, snapshot: NodeSnapshotResult) = withContext(Dispatchers.IO) {
        if (snapshot.fromCache) return@withContext
        render(id, snapshot)
    }

    private suspend fun render(id: Long? = null, fresh: NodeSnapshotResult? = null) = lock.withLock {
        if (fresh != null) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now < nextCheck) return@withLock
            nextCheck = now + 30_000L
            if (!app.installed()) return@withLock
        }
        val active = panels.getActivePanel()
        if (id != null && id != active?.id) return@withLock
        if (active?.id != panelId) {
            panelId = active?.id ?: -1L
            live = null
            nextCheck = 0L
        }
        if (fresh != null) {
            live = fresh
        }
        val cached = active?.let { nodes.loadCachedNodes(it.id) }
        val best = listOfNotNull(cached, live).maxByOrNull { it.updatedAtMs }
        val settings = prefs.preferencesFlow.first()
        val muted = active?.let { duty.observeSilences(it.id).first() }.orEmpty()
        val content = if (settings.appLock) {
            val label = if (settings.languageTag.startsWith("en")) "Locked" else "已锁定"
            WidgetContent("—", label, "Vigil", "Vigil · $label", "", emptyList(), WidgetTone.MUTED)
        } else widgetContent(active?.id, best?.nodes.orEmpty(), muted,
            System.currentTimeMillis(), best?.updatedAtMs ?: 0L, settings.languageTag.startsWith("en"),
            showNames = settings.widgetNames)
        val manager = AppWidgetManager.getInstance(app)
        for (wide in listOf(false, true)) {
            val ids = app.widgetIds(wide)
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, widgetViews(app, content, wide))
        }
    }
}

internal const val WIDGET_OPEN = "dev.vigil.komari.WIDGET_OPEN"

internal fun widgetViews(context: Context, model: WidgetContent, wide: Boolean): RemoteViews {
    val views = RemoteViews(context.packageName, if (wide) R.layout.widget_attention else R.layout.widget_status)
    val intent = Intent(context, MainActivity::class.java).setAction(WIDGET_OPEN)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val open = PendingIntent.getActivity(context, 0, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    views.setOnClickPendingIntent(R.id.widget_open, open)
    val accentRes = when (model.tone) {
        WidgetTone.MUTED -> R.color.widget_accent_muted
        WidgetTone.OK -> R.color.widget_accent_ok
        WidgetTone.WARNING -> R.color.widget_accent_warn
        WidgetTone.CRITICAL -> R.color.widget_accent_crit
    }
    views.setTextColor(R.id.widget_value, androidx.core.content.ContextCompat.getColor(context, accentRes))
    views.setTextViewText(R.id.widget_value, if (wide) model.title else model.count)
    views.setTextViewText(R.id.widget_time, if (wide) model.detail else model.time)
    if (wide) {
        views.setTextViewText(R.id.widget_rows, model.rows.joinToString("\n"))
    } else views.setTextViewText(R.id.widget_label, model.status)
    return views
}
