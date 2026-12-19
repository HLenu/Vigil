package dev.vigil.komari.data.work

import android.app.Application
import dev.vigil.komari.data.local.preferences.UserPreferences
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.domain.repository.PanelRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

internal data class Schedule(val archive: Set<Long>, val alerts: Set<Long>)

internal fun scheduleFor(panels: List<PanelInstance>, prefs: UserPreferences): Schedule {
    val ids = panels.filter { !it.isDemo && (it.isActive || prefs.monitorAllPanels) }.map { it.id }.toSet()
    return Schedule(ids, if (prefs.notificationsEnabled) ids else emptySet())
}

/** One process-wide observer covers first connection, re-login, switching and removal. */
internal fun CoroutineScope.observeSchedule(
    context: Application, panels: PanelRepository, prefs: UserPreferencesRepository,
) = launch {
    var known = emptySet<Long>()
    combine(panels.observePanels(), prefs.preferencesFlow) { list, settings ->
        list.map { it.id }.toSet() to scheduleFor(list, settings)
    }.distinctUntilChanged().onEach { (current, schedule) ->
        for (id in known + current) {
            if (id in schedule.archive) ArchiveWorker.schedule(context, id)
            else ArchiveWorker.cancel(context, id)
            AlertWorker.schedule(context, id, id in schedule.alerts)
        }
        known = current
    }.retryWhen { _, attempt ->
        delay(5_000L * (attempt + 1).coerceAtMost(12))
        true
    }.collect()
}

internal suspend fun scheduledPanel(
    id: Long, panels: PanelRepository, prefs: UserPreferencesRepository, requireAlerts: Boolean,
): PanelInstance? {
    val settings = prefs.preferencesFlow.first()
    if (requireAlerts && !settings.notificationsEnabled) return null
    return panels.observePanels().first().firstOrNull {
        it.id == id && !it.isDemo && (it.isActive || settings.monitorAllPanels)
    }
}
