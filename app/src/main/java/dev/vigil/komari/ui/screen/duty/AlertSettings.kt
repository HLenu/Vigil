package dev.vigil.komari.ui.screen.duty

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.vigil.komari.R
import dev.vigil.komari.data.local.preferences.UserPreferences
import dev.vigil.komari.data.work.AlertWorker
import dev.vigil.komari.ui.components.*
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
internal fun AlertSettings(prefs: UserPreferences, onEvent: (DutyContract.Event) -> Unit) {
    val context = LocalContext.current
    val colors = VigilThemeTokens.colors
    var offline by rememberSaveable(prefs.alertOfflineEnabled) { mutableStateOf(prefs.alertOfflineEnabled) }
    var traffic by rememberSaveable(prefs.alertTrafficEnabled) { mutableStateOf(prefs.alertTrafficEnabled) }
    var load by rememberSaveable(prefs.alertHighLoadEnabled) { mutableStateOf(prefs.alertHighLoadEnabled) }
    var minutes by rememberSaveable(prefs.alertOfflineMinutes) { mutableIntStateOf(prefs.alertOfflineMinutes) }
    var allowed by remember { mutableStateOf(AlertWorker.canPost(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = AlertWorker.canPost(context) }
    fun save(enabled: Boolean) {
        onEvent(DutyContract.Event.SaveAlerts(prefs.copy(notificationsEnabled = enabled, alertOfflineEnabled = offline,
            alertOfflineMinutes = minutes, alertHighLoadEnabled = load, alertTrafficEnabled = traffic)))
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it && AlertWorker.canPost(context)
        if (allowed) save(true)
    }
    SectionHeader(stringResource(R.string.onboard_alert_title))
    Rule(stringResource(R.string.onboard_alert_offline, minutes), offline) { offline = it }
    if (offline) {
        Text(stringResource(R.string.alert_minutes), color = colors.inkMuted, style = VigilTextStyles.Caption)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 5, 15).forEach { value ->
                QuietChip(value.toString(), value == minutes, { minutes = value })
            }
        }
    }
    Rule(stringResource(R.string.onboard_alert_traffic), traffic) { traffic = it }
    Rule(stringResource(R.string.onboard_alert_high_load), load) { load = it }
    for (res in listOf(R.string.onboard_alert_dnd, R.string.alert_criteria, R.string.onboard_alert_bg_warn)) {
        Text(stringResource(res), color = colors.inkMuted, style = VigilTextStyles.Caption,
            modifier = Modifier.padding(vertical = 3.dp))
    }
    if (!allowed) {
        Text(stringResource(R.string.alert_denied), color = colors.warn, style = VigilTextStyles.Body,
            modifier = Modifier.clickable {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }.padding(vertical = 12.dp))
    }
    val any = offline || load || traffic
    if (!any) Text(stringResource(R.string.alert_empty), color = colors.warn, style = VigilTextStyles.Caption)
    Spacer(Modifier.height(8.dp))
    if (any) QuietOutlinedButton(
        stringResource(if (prefs.notificationsEnabled) R.string.alert_save else R.string.alert_enable),
        onClick = {
            if (Build.VERSION.SDK_INT >= 33 && !allowed) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else if (allowed) save(true)
        }, modifier = Modifier.fillMaxWidth(),
    )
    if (prefs.notificationsEnabled) {
        Spacer(Modifier.height(6.dp))
        QuietOutlinedButton(stringResource(R.string.alert_disable), { save(false) }, Modifier.fillMaxWidth())
    }
}

@Composable
internal fun Rule(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { change(!checked) },
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(label, style = VigilTextStyles.Body, color = VigilThemeTokens.colors.ink)
    }
}
