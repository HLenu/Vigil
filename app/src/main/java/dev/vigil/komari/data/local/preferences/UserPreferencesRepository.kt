package dev.vigil.komari.data.local.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.vigil.komari.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.vigilDataStore: DataStore<Preferences> by preferencesDataStore(name = "vigil_prefs")

data class UserPreferences(
    val themeMode: String = ThemeMode.SYSTEM.key,
    val archiveBannerDismissed: Boolean = false,
    val notificationsEnabled: Boolean = false,
    val monitorAllPanels: Boolean = false,
    val alertOfflineEnabled: Boolean = true,
    val alertOfflineMinutes: Int = 3,
    val alertTrafficEnabled: Boolean = true,
    val alertHighLoadEnabled: Boolean = false,
    val appLock: Boolean = false,
    val widgetNames: Boolean = false,
    val hideSensitive: Boolean = true,
    val languageTag: String = "zh",
    val cpuThresholdPercent: Int = 90,
    val memThresholdPercent: Int = 92,
    val dndEnabled: Boolean = true,
    val dndStartHour: Int = 23,
    val dndEndHour: Int = 7,
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ARCHIVE_BANNER_DISMISSED = booleanPreferencesKey("archive_banner_dismissed")
        val ALL_PANELS = booleanPreferencesKey("monitor_all_panels")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val ALERT_OFFLINE_ENABLED = booleanPreferencesKey("alert_offline_enabled")
        val ALERT_OFFLINE_MINUTES = stringPreferencesKey("alert_offline_minutes")
        val ALERT_TRAFFIC_ENABLED = booleanPreferencesKey("alert_traffic_enabled")
        val ALERT_HIGH_LOAD_ENABLED = booleanPreferencesKey("alert_high_load_enabled")
        val APP_LOCK = booleanPreferencesKey("app_lock")
        val WIDGET_NAMES = booleanPreferencesKey("widget_names")
        val HIDE_SENSITIVE = booleanPreferencesKey("hide_sensitive")
        val LANGUAGE_TAG = stringPreferencesKey("language_tag")
        val CPU_THRESHOLD_PERCENT = intPreferencesKey("cpu_threshold_percent")
        val MEM_THRESHOLD_PERCENT = intPreferencesKey("mem_threshold_percent")
        val DND_ENABLED = booleanPreferencesKey("dnd_enabled")
        val DND_START_HOUR = intPreferencesKey("dnd_start_hour")
        val DND_END_HOUR = intPreferencesKey("dnd_end_hour")
    }

    val preferencesFlow: Flow<UserPreferences> = context.vigilDataStore.data.map { prefs ->
        UserPreferences(
            themeMode = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.key,
            archiveBannerDismissed = prefs[Keys.ARCHIVE_BANNER_DISMISSED] ?: false,
            monitorAllPanels = prefs[Keys.ALL_PANELS] ?: false,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: false,
            alertOfflineEnabled = prefs[Keys.ALERT_OFFLINE_ENABLED] ?: true,
            alertOfflineMinutes = prefs[Keys.ALERT_OFFLINE_MINUTES]?.toIntOrNull()?.coerceIn(1, 60) ?: 3,
            alertTrafficEnabled = prefs[Keys.ALERT_TRAFFIC_ENABLED] ?: true,
            alertHighLoadEnabled = prefs[Keys.ALERT_HIGH_LOAD_ENABLED] ?: false,
            appLock = prefs[Keys.APP_LOCK] ?: false,
            widgetNames = prefs[Keys.WIDGET_NAMES] ?: false,
            hideSensitive = prefs[Keys.HIDE_SENSITIVE] ?: true,
            languageTag = prefs[Keys.LANGUAGE_TAG] ?: "zh",
            cpuThresholdPercent = (prefs[Keys.CPU_THRESHOLD_PERCENT] ?: 90).coerceIn(50, 99),
            memThresholdPercent = (prefs[Keys.MEM_THRESHOLD_PERCENT] ?: 92).coerceIn(50, 99),
            dndEnabled = prefs[Keys.DND_ENABLED] ?: true,
            dndStartHour = (prefs[Keys.DND_START_HOUR] ?: 23).coerceIn(0, 23),
            dndEndHour = (prefs[Keys.DND_END_HOUR] ?: 7).coerceIn(0, 23),
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.vigilDataStore.edit { it[Keys.THEME_MODE] = mode.key }
    }

    suspend fun dismissArchiveBanner() {
        context.vigilDataStore.edit { it[Keys.ARCHIVE_BANNER_DISMISSED] = true }
    }

    suspend fun setAppLock(enabled: Boolean) {
        context.vigilDataStore.edit {
            it[Keys.APP_LOCK] = enabled
            if (enabled) it[Keys.WIDGET_NAMES] = false
        }
    }

    suspend fun setWidgetNames(enabled: Boolean) {
        context.vigilDataStore.edit { it[Keys.WIDGET_NAMES] = enabled }
    }

    suspend fun setMonitorAllPanels(enabled: Boolean) {
        context.vigilDataStore.edit { it[Keys.ALL_PANELS] = enabled }
    }

    suspend fun setAlertDefaults(
        notificationsEnabled: Boolean,
        offlineEnabled: Boolean,
        offlineMinutes: Int,
        trafficEnabled: Boolean,
        highLoadEnabled: Boolean,
    ) {
        context.vigilDataStore.edit {
            it[Keys.NOTIFICATIONS_ENABLED] = notificationsEnabled && (offlineEnabled || trafficEnabled || highLoadEnabled)
            it[Keys.ALERT_OFFLINE_ENABLED] = offlineEnabled
            it[Keys.ALERT_OFFLINE_MINUTES] = offlineMinutes.coerceIn(1, 60).toString()
            it[Keys.ALERT_TRAFFIC_ENABLED] = trafficEnabled
            it[Keys.ALERT_HIGH_LOAD_ENABLED] = highLoadEnabled
        }
    }

    suspend fun setLanguageTag(tag: String) {
        context.vigilDataStore.edit { it[Keys.LANGUAGE_TAG] = tag }
    }

    suspend fun setHideSensitive(enabled: Boolean) {
        context.vigilDataStore.edit { it[Keys.HIDE_SENSITIVE] = enabled }
    }

    suspend fun setAlertTuning(
        cpuPercent: Int,
        memPercent: Int,
        dndEnabled: Boolean,
        dndStartHour: Int,
        dndEndHour: Int,
    ) {
        context.vigilDataStore.edit {
            it[Keys.CPU_THRESHOLD_PERCENT] = cpuPercent.coerceIn(50, 99)
            it[Keys.MEM_THRESHOLD_PERCENT] = memPercent.coerceIn(50, 99)
            it[Keys.DND_ENABLED] = dndEnabled
            it[Keys.DND_START_HOUR] = dndStartHour.coerceIn(0, 23)
            it[Keys.DND_END_HOUR] = dndEndHour.coerceIn(0, 23)
        }
    }
}
