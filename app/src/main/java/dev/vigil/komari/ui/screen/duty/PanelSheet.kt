package dev.vigil.komari.ui.screen.duty

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.QuietChip
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.theme.ThemeMode
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PanelSheet(
    state: DutyContract.State,
    onEvent: (DutyContract.Event) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val panel = state.panel
    var confirm by remember(panel?.id) { mutableStateOf(false) }
    if (confirm && panel != null && !state.isDemo) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = colors.surface,
            titleContentColor = colors.ink,
            textContentColor = colors.ink,
            title = { Text(stringResource(R.string.sheet_remove_title, panel.displayName)) },
            text = { Text(stringResource(R.string.sheet_remove_detail)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    onEvent(DutyContract.Event.DisconnectPanel)
                }) { Text(stringResource(R.string.sheet_confirm_remove), color = colors.crit) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.traffic_cancel)) }
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        contentColor = colors.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VigilMetrics.PagePadding)
                .padding(bottom = 28.dp),
        ) {
            if (panel != null) {
                Text(
                    text = panel.displayName,
                    style = VigilTextStyles.PageTitle,
                    color = colors.ink,
                )
                Spacer(Modifier.height(2.dp))
                dev.vigil.komari.ui.privacy.ProtectedAddress("URL", panel.baseUrl, url = true)
                Spacer(Modifier.height(12.dp))
                SectionHeader(label = stringResource(R.string.sheet_capabilities))
                val caps = panel.capabilities
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = "Komari ${caps.komariVersion.ifBlank { "?" }}",
                        style = VigilTextStyles.MonoSmall,
                        color = colors.ink,
                    )
                    Text(
                        text = "Load ${caps.loadPreserveHours}h · Ping ${caps.pingPreserveHours}h",
                        style = VigilTextStyles.MonoSmall,
                        color = colors.inkMuted,
                    )
                    Text(
                        text = panel.authType.name,
                        style = VigilTextStyles.MonoSmall,
                        color = colors.inkMuted,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            if (state.isDemo) {
                SectionHeader(label = stringResource(R.string.sheet_demo_scenarios))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DemoScenario.entries.forEach { scenario ->
                        QuietChip(
                            label = if (state.languageTag.startsWith("en")) scenario.labelEn else scenario.labelZh,
                            selected = state.demoScenario == scenario,
                            onClick = { onEvent(DutyContract.Event.SwitchDemoScenario(scenario)) },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            if (!state.isDemo && panel != null) {
                PanelSelector(state, onEvent)
                Spacer(Modifier.height(16.dp))
                dev.vigil.komari.ui.privacy.LockSetting(state.preferences.appLock)
                if (!state.preferences.appLock) Rule(stringResource(R.string.widget_names), state.preferences.widgetNames) {
                    onEvent(DutyContract.Event.SetWidgetNames(it))
                }
                Rule(stringResource(R.string.privacy_hide_sensitive), state.preferences.hideSensitive) {
                    onEvent(DutyContract.Event.SetHideSensitive(it))
                }
                Spacer(Modifier.height(12.dp))
                AlertSettings(state.preferences, onEvent)
                Spacer(Modifier.height(16.dp))
                BackupSection()
                Spacer(Modifier.height(16.dp))
            }

            SectionHeader(label = stringResource(R.string.sheet_appearance))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf(
                    ThemeMode.SYSTEM to R.string.theme_system,
                    ThemeMode.LIGHT to R.string.theme_light,
                    ThemeMode.DARK to R.string.theme_dark,
                    ThemeMode.OLED to R.string.theme_oled,
                )
                options.forEach { (mode, labelRes) ->
                    QuietChip(
                        label = stringResource(labelRes),
                        selected = state.themeMode == mode,
                        onClick = { onEvent(DutyContract.Event.SetThemeMode(mode)) },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionHeader(label = stringResource(R.string.sheet_language))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietChip(
                    label = "中文",
                    selected = !state.languageTag.startsWith("en"),
                    onClick = { onEvent(DutyContract.Event.SetLanguage("zh")) },
                )
                QuietChip(
                    label = "English",
                    selected = state.languageTag.startsWith("en"),
                    onClick = { onEvent(DutyContract.Event.SetLanguage("en")) },
                )
            }

            Spacer(Modifier.height(20.dp))
            HairlineDivider()
            Spacer(Modifier.height(14.dp))
            QuietOutlinedButton(
                text = if (state.isDemo) {
                    stringResource(R.string.sheet_exit_demo)
                } else {
                    stringResource(R.string.sheet_disconnect)
                },
                onClick = {
                    if (state.isDemo) onEvent(DutyContract.Event.DisconnectPanel)
                    else confirm = true
                },
                modifier = Modifier.fillMaxWidth(),
                accentColor = colors.crit,
            )
        }
    }
}
