package dev.vigil.komari.ui.screen.duty

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlertSettings(prefs: UserPreferences, onEvent: (DutyContract.Event) -> Unit) {
    val context = LocalContext.current
    val colors = VigilThemeTokens.colors
    var offline by rememberSaveable(prefs.alertOfflineEnabled) { mutableStateOf(prefs.alertOfflineEnabled) }
    var traffic by rememberSaveable(prefs.alertTrafficEnabled) { mutableStateOf(prefs.alertTrafficEnabled) }
    var load by rememberSaveable(prefs.alertHighLoadEnabled) { mutableStateOf(prefs.alertHighLoadEnabled) }
    var minutes by rememberSaveable(prefs.alertOfflineMinutes) { mutableIntStateOf(prefs.alertOfflineMinutes) }
    var cpuThreshold by rememberSaveable(prefs.cpuThresholdPercent) { mutableIntStateOf(prefs.cpuThresholdPercent) }
    var memThreshold by rememberSaveable(prefs.memThresholdPercent) { mutableIntStateOf(prefs.memThresholdPercent) }
    var dndEnabled by rememberSaveable(prefs.dndEnabled) { mutableStateOf(prefs.dndEnabled) }
    var dndStart by rememberSaveable(prefs.dndStartHour) { mutableIntStateOf(prefs.dndStartHour) }
    var dndEnd by rememberSaveable(prefs.dndEndHour) { mutableIntStateOf(prefs.dndEndHour) }
    var allowed by remember { mutableStateOf(AlertWorker.canPost(context)) }
    val power = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var ignoringBattery by remember { mutableStateOf(power?.isIgnoringBatteryOptimizations(context.packageName) == true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = AlertWorker.canPost(context)
        ignoringBattery = power?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    fun save(enabled: Boolean) {
        onEvent(
            DutyContract.Event.SaveAlertTuning(
                cpuPercent = cpuThreshold,
                memPercent = memThreshold,
                dndEnabled = dndEnabled,
                dndStartHour = dndStart,
                dndEndHour = dndEnd,
            )
        )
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1, 3, 5, 15).forEach { value ->
                QuietChip(value.toString(), value == minutes, { minutes = value })
            }
        }
    }
    Rule(stringResource(R.string.onboard_alert_traffic), traffic) { traffic = it }
    Rule(stringResource(R.string.onboard_alert_high_load), load) { load = it }
    if (load) {
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.alert_cpu_threshold, cpuThreshold), color = colors.inkMuted, style = VigilTextStyles.Caption)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(75, 80, 85, 90, 95).forEach { value ->
                QuietChip("$value%", value == cpuThreshold, { cpuThreshold = value })
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.alert_mem_threshold, memThreshold), color = colors.inkMuted, style = VigilTextStyles.Caption)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(80, 85, 90, 92, 95).forEach { value ->
                QuietChip("$value%", value == memThreshold, { memThreshold = value })
            }
        }
    }
    Rule(stringResource(R.string.alert_dnd_toggle), dndEnabled) { dndEnabled = it }
    if (dndEnabled) {
        Text(stringResource(R.string.alert_dnd_window, dndStart, dndEnd), color = colors.inkMuted, style = VigilTextStyles.Caption)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(22 to 7, 23 to 7, 0 to 8).forEach { (s, e) ->
                QuietChip(
                    label = "%02d:00–%02d:00".format(java.util.Locale.US, s, e),
                    selected = dndStart == s && dndEnd == e,
                    onClick = { dndStart = s; dndEnd = e },
                )
            }
        }
    }
    Text(
        text = stringResource(R.string.alert_criteria_dynamic, cpuThreshold, memThreshold),
        color = colors.inkMuted,
        style = VigilTextStyles.Caption,
        modifier = Modifier.padding(vertical = 3.dp),
    )
    Text(
        text = stringResource(R.string.onboard_alert_bg_warn),
        color = colors.inkMuted,
        style = VigilTextStyles.Caption,
        modifier = Modifier.padding(vertical = 3.dp),
    )
    if (!ignoringBattery) {
        Spacer(Modifier.height(4.dp))
        QuietOutlinedButton(
            text = stringResource(R.string.onboard_battery_action),
            onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            },
            modifier = Modifier.fillMaxWidth(),
            accentColor = colors.warn,
        )
    } else {
        Text(
            text = stringResource(R.string.onboard_battery_ok),
            color = colors.accent,
            style = VigilTextStyles.Caption,
            modifier = Modifier.padding(vertical = 2.dp),
        )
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
        Checkbox(checked, onCheckedChange = null, colors = quietCheckboxColors())
        Spacer(Modifier.width(12.dp))
        Text(label, style = VigilTextStyles.Body, color = VigilThemeTokens.colors.ink)
    }
}
