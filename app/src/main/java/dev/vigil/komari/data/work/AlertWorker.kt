package dev.vigil.komari.data.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import dev.vigil.komari.MainActivity
import dev.vigil.komari.R
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.data.repository.AlertProcessor
import dev.vigil.komari.domain.model.DerivedEvent
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.PanelRepository
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

class AlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val panels: PanelRepository by inject()
    private val nodes: NodeRepository by inject()
    private val prefs: UserPreferencesRepository by inject()
    private val processor: AlertProcessor by inject()

    override suspend fun doWork(): Result {
        val panel = scheduledPanel(inputData.getLong(PANEL, -1), panels, prefs, true) ?: return Result.success()
        if (!canPost(applicationContext)) return Result.success()
        return try {
            val snapshot = nodes.refreshNodes(panel)
            if (snapshot.fromCache && runAttemptCount < 2) Result.retry()
            else {
                processor.check(panel.id, snapshot)
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }

    companion object {
        const val EVENT = "dev.vigil.komari.EVENT"
        private const val PANEL = "panel"
        private const val CHANNEL = "vigil_duty"
        private fun name(id: Long) = "alerts-$id"

        fun schedule(context: Context, id: Long, enabled: Boolean) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(name(id))
                val notifications = context.getSystemService(NotificationManager::class.java)
                notifications.activeNotifications.filter { it.tag?.startsWith("$id:") == true }
                    .forEach { notifications.cancel(it.tag, it.id) }
                return
            }
            val request = PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setInputData(workDataOf(PANEL to id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            manager.enqueueUniquePeriodicWork(name(id), ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun canPost(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun notify(context: Context, event: DerivedEvent, english: Boolean, hide: Boolean) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val manager = context.getSystemService(NotificationManager::class.java)
            val label = if (english) "Duty alerts" else "值班提醒"
            manager.createNotificationChannel(NotificationChannel(CHANNEL, label, NotificationManager.IMPORTANCE_DEFAULT))
            if (!canPost(context)) return
            val intent = Intent(context, MainActivity::class.java)
                .setAction(EVENT + "." + event.id)
                .putExtra(EVENT, event.id)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending = PendingIntent.getActivity(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_alert)
                .setContentTitle(if (hide) "Vigil · $label" else event.nodeName)
                .setContentText(event.title)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setContentIntent(pending)
                .setGroup(CHANNEL)
                .setAutoCancel(true)
                .build()
            manager.notify(event.id.substringBeforeLast(':'), 1, notification)
        }
    }
}
