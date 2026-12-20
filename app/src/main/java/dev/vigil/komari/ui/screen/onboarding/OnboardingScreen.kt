package dev.vigil.komari.ui.screen.onboarding

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.QuietBanner
import dev.vigil.komari.ui.components.QuietChip
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.QuietPrimaryButton
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.quietCheckboxColors
import dev.vigil.komari.ui.components.quietTextFieldColors
import dev.vigil.komari.ui.theme.ThemeMode
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import androidx.activity.compose.BackHandler

@Composable
fun OnboardingScreen(
    onNavigateHome: (demoMode: Boolean) -> Unit,
    connectId: Long = -1L,
    cancel: () -> Unit = {},
    viewModel: OnboardingViewModel = koinViewModel { parametersOf(connectId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = VigilThemeTokens.colors

    BackHandler(enabled = state.step > 1 || state.isLoading) {
        if (state.isLoading) viewModel.onEvent(OnboardingContract.Event.CancelLoading)
        else viewModel.onEvent(OnboardingContract.Event.BackClicked)
    }
    LaunchedEffect(Unit) {
        if (connectId > 0) return@LaunchedEffect
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = runCatching {
            clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()
        }.getOrNull()
        val looksLikeUrlOrHost = !clipText.isNullOrBlank() &&
            !clipText.any { it.isWhitespace() } &&
            (clipText.startsWith("https://", true) || ('.' in clipText && "://" !in clipText && !clipText.contains('@')))
        if (looksLikeUrlOrHost) {
            viewModel.onEvent(OnboardingContract.Event.ClipboardDetected(clipText))
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.effect.collect { effect ->
            when (effect) {
                is OnboardingContract.Effect.NavigateHome -> onNavigateHome(effect.demoMode)
            }
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { viewModel.onEvent(OnboardingContract.Event.FinishOnboarding(it)) },
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = VigilMetrics.PagePadding),
    ) {
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = VigilTextStyles.MonoStrong,
                color = colors.inkMuted,
                modifier = Modifier.weight(1f),
            )
            if (state.step == 1) {
                val nextTheme = ThemeMode.entries[(state.themeMode.ordinal + 1) % ThemeMode.entries.size]
                val themeLabelRes = when (state.themeMode) {
                    ThemeMode.SYSTEM -> R.string.theme_system
                    ThemeMode.LIGHT -> R.string.theme_light
                    ThemeMode.DARK -> R.string.theme_dark
                    ThemeMode.OLED -> R.string.theme_oled
                }
                QuietChip(
                    label = stringResource(themeLabelRes),
                    selected = false,
                    onClick = { viewModel.onEvent(OnboardingContract.Event.SetThemeMode(nextTheme)) },
                )
            }
            Text(
                text = stringResource(if (state.additional) R.string.sheet_step_hint else R.string.onboard_step_hint, state.step),
                style = VigilTextStyles.MonoSmall,
                color = colors.inkMuted,
            )
        }
        Spacer(Modifier.height(12.dp))
        // Step progress hairline
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (i in 1..(if (state.additional) 3 else 4)) {
                Spacer(
                    modifier = Modifier
                        .weight(1f)
                        .height(2.dp)
                        .background(if (i <= state.step) colors.ink else colors.line),
                )
            }
        }
        Spacer(Modifier.height(24.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            when (state.step) {
                1 -> StepUrl(state, viewModel::onEvent)
                2 -> StepProbe(state, viewModel::onEvent)
                3 -> StepLogin(state, viewModel::onEvent)
                4 -> StepAlerts(state, viewModel::onEvent)
            }

            state.errorMessage?.let { err ->
                Spacer(Modifier.height(16.dp))
                QuietBanner(
                    text = err,
                    accentColor = colors.crit,
                    tintColor = colors.critTint,
                )
            }
            Spacer(Modifier.height(24.dp))
        }

        HairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.additional && state.step == 1) {
                QuietOutlinedButton(stringResource(R.string.traffic_cancel), cancel, enabled = !state.isLoading)
            }
            if (state.step in 2..4) {
                QuietOutlinedButton(
                    text = stringResource(R.string.onboard_back),
                    onClick = { viewModel.onEvent(OnboardingContract.Event.BackClicked) },
                    enabled = !state.isLoading,
                )
            }
            Spacer(Modifier.weight(1f))
            when (state.step) {
                1 -> QuietPrimaryButton(
                    text = if (state.isLoading) stringResource(R.string.onboard_probing) else stringResource(R.string.onboard_next),
                    onClick = { viewModel.onEvent(OnboardingContract.Event.ProbeClicked) },
                    enabled = !state.isLoading && state.urlInput.isNotBlank(),
                )
                2 -> QuietPrimaryButton(
                    text = stringResource(R.string.onboard_continue),
                    onClick = { viewModel.onEvent(OnboardingContract.Event.ProceedToLogin) },
                )
                3 -> QuietPrimaryButton(
                    text = if (state.selectedAuthType == AuthType.GUEST) {
                        stringResource(R.string.onboard_guest_enter)
                    } else {
                        stringResource(R.string.onboard_sign_in)
                    },
                    onClick = { viewModel.onEvent(OnboardingContract.Event.SubmitAuth) },
                    enabled = !state.isLoading,
                )
                4 -> {
                    QuietOutlinedButton(
                        text = stringResource(R.string.onboard_skip_enter),
                        onClick = { viewModel.onEvent(OnboardingContract.Event.FinishOnboarding(false)) },
                    )
                    QuietPrimaryButton(
                        text = stringResource(R.string.onboard_allow_notifications),
                        onClick = {
                            if (!state.alertTrafficEnabled && !state.alertOfflineEnabled && !state.alertHighLoadEnabled) {
                                viewModel.onEvent(OnboardingContract.Event.FinishOnboarding(false))
                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.onEvent(OnboardingContract.Event.FinishOnboarding(true))
                            }
                        },
                    )
                }
            }
        }
        if (state.isLoading) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = colors.inkMuted,
                )
            }
        }
    }
}

@Composable
private fun StepUrl(
    state: OnboardingContract.State,
    onEvent: (OnboardingContract.Event) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    Text(
        text = stringResource(R.string.onboard_title),
        style = VigilTextStyles.StatusHeadline,
        color = colors.ink,
    )
    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.onboard_address_help),
        style = VigilTextStyles.Body,
        color = colors.inkMuted,
    )
    Spacer(Modifier.height(24.dp))

    OutlinedTextField(
        value = state.urlInput,
        enabled = !state.isLoading && !state.reconnect,
        onValueChange = { onEvent(OnboardingContract.Event.UrlChanged(it)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.onboard_url_label)) },
        placeholder = {
            Text(
                text = stringResource(R.string.onboard_url_placeholder),
                style = VigilTextStyles.Mono,
                color = colors.inkMuted.copy(alpha = 0.7f),
            )
        },
        textStyle = VigilTextStyles.Mono.copy(color = colors.ink),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        shape = RoundedCornerShape(VigilMetrics.CornerRadius),
        colors = quietTextFieldColors(),
    )

    state.clipboardUrl?.let { clip ->
        Spacer(Modifier.height(10.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                .clickable { onEvent(OnboardingContract.Event.UseClipboardUrl) },
            color = colors.surface,
            border = BorderStroke(VigilMetrics.Hairline, colors.line),
            shape = RoundedCornerShape(VigilMetrics.CornerRadius),
        ) {
            Text(
                text = stringResource(R.string.onboard_paste_clipboard, clip),
                style = VigilTextStyles.MonoSmall,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
    }

    if (state.additional) return
    Spacer(Modifier.height(32.dp))
    HairlineDivider()
    Spacer(Modifier.height(12.dp))
    TextButton(
        onClick = { onEvent(OnboardingContract.Event.EnterDemo) },
    ) {
        Text(
            text = stringResource(R.string.onboard_demo_entry),
            style = VigilTextStyles.Body,
            color = colors.inkMuted,
        )
    }
}

@Composable
private fun StepProbe(
    state: OnboardingContract.State,
    onEvent: (OnboardingContract.Event) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val caps = state.capabilities ?: return

    Text(
        text = stringResource(R.string.probe_title),
        style = VigilTextStyles.StatusHeadline,
        color = colors.ink,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = state.urlInput,
        style = VigilTextStyles.MonoSmall,
        color = colors.inkMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(16.dp))

    ProbeLine("✓ Komari ${caps.komariVersion.takeIf { it.isNotBlank() } ?: stringResource(R.string.probe_unknown)}", isWarning = !caps.isSupported16x)
    ProbeLine(
        text = stringResource(R.string.onboard_https_checked),
        isWarning = !caps.isHttps,
    )
    ProbeLine(
        text = if (caps.privateSite) stringResource(R.string.probe_private) else stringResource(R.string.probe_public),
        isWarning = false,
    )
    ProbeLine(
        text = stringResource(R.string.probe_history, caps.loadPreserveHours, caps.pingPreserveHours),
        isWarning = false,
    )
    Text(
        text = stringResource(R.string.onboard_archive_local),
        style = VigilTextStyles.Caption,
        color = colors.inkMuted,
    )

    Spacer(Modifier.height(24.dp))
    SectionHeader(label = stringResource(R.string.onboard_login_method))

    AuthOptionRow(
        label = stringResource(R.string.onboard_auth_password),
        selected = state.selectedAuthType == AuthType.PASSWORD,
        enabled = !state.reconnect,
        onClick = { onEvent(OnboardingContract.Event.AuthTypeSelected(AuthType.PASSWORD)) },
    )
    HairlineDivider()
    AuthOptionRow(
        label = stringResource(R.string.onboard_auth_api_key),
        selected = state.selectedAuthType == AuthType.API_KEY,
        enabled = !state.reconnect,
        onClick = { onEvent(OnboardingContract.Event.AuthTypeSelected(AuthType.API_KEY)) },
    )
    HairlineDivider()
    AuthOptionRow(
        label = stringResource(R.string.onboard_auth_guest),
        subtitle = if (caps.privateSite) stringResource(R.string.onboard_guest_disabled_private) else null,
        selected = state.selectedAuthType == AuthType.GUEST,
        enabled = !caps.privateSite && !state.reconnect,
        onClick = { onEvent(OnboardingContract.Event.AuthTypeSelected(AuthType.GUEST)) },
    )
}

@Composable
private fun StepLogin(
    state: OnboardingContract.State,
    onEvent: (OnboardingContract.Event) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    Text(
        text = when (state.selectedAuthType) {
            AuthType.PASSWORD -> stringResource(R.string.probe_password)
            AuthType.API_KEY -> stringResource(R.string.probe_key)
            AuthType.GUEST -> stringResource(R.string.probe_guest)
        },
        style = VigilTextStyles.StatusHeadline,
        color = colors.ink,
    )
    Spacer(Modifier.height(20.dp))

    when (state.selectedAuthType) {
        AuthType.PASSWORD -> {
            OutlinedTextField(
                value = state.username,
                onValueChange = { onEvent(OnboardingContract.Event.UsernameChanged(it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.onboard_username)) },
                singleLine = true,
                textStyle = VigilTextStyles.Mono.copy(color = colors.ink),
                shape = RoundedCornerShape(VigilMetrics.CornerRadius),
                colors = quietTextFieldColors(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = state.password,
                onValueChange = { onEvent(OnboardingContract.Event.PasswordChanged(it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.onboard_password)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                textStyle = VigilTextStyles.Mono.copy(color = colors.ink),
                shape = RoundedCornerShape(VigilMetrics.CornerRadius),
                colors = quietTextFieldColors(),
            )
            if (state.showTwoFaField) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = state.twoFaCode,
                    onValueChange = { onEvent(OnboardingContract.Event.TwoFaChanged(it)) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.onboard_2fa)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = VigilTextStyles.MonoLarge.copy(color = colors.ink),
                    shape = RoundedCornerShape(VigilMetrics.CornerRadius),
                    colors = quietTextFieldColors(),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.onboard_totp_notice),
                style = VigilTextStyles.Caption,
                color = colors.inkMuted,
            )
        }
        AuthType.API_KEY -> {
            QuietBanner(
                text = stringResource(R.string.onboard_api_key_warn),
                accentColor = colors.warn,
                tintColor = colors.warnTint,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = state.apiKey,
                onValueChange = { onEvent(OnboardingContract.Event.ApiKeyChanged(it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.onboard_api_key)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                textStyle = VigilTextStyles.Mono.copy(color = colors.ink),
                shape = RoundedCornerShape(VigilMetrics.CornerRadius),
                colors = quietTextFieldColors(),
            )
        }
        AuthType.GUEST -> {
            Text(
                text = stringResource(R.string.probe_guest_help),
                style = VigilTextStyles.Body,
                color = colors.inkMuted,
            )
        }
    }

    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = state.displayName,
        onValueChange = { onEvent(OnboardingContract.Event.DisplayNameChanged(it)) },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.onboard_display_name)) },
        singleLine = true,
        textStyle = VigilTextStyles.Body.copy(color = colors.ink),
        shape = RoundedCornerShape(VigilMetrics.CornerRadius),
        colors = quietTextFieldColors(),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepAlerts(
    state: OnboardingContract.State,
    onEvent: (OnboardingContract.Event) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    val ignoringBattery = remember(power, context) {
        power?.isIgnoringBatteryOptimizations(context.packageName) == true
    }
    Text(
        text = stringResource(R.string.onboard_alert_title),
        style = VigilTextStyles.StatusHeadline,
        color = colors.ink,
    )
    Spacer(Modifier.height(16.dp))

    CheckRow(
        label = stringResource(R.string.onboard_alert_offline, state.alertOfflineMinutes),
        checked = state.alertOfflineEnabled,
        onCheckedChange = { onEvent(OnboardingContract.Event.AlertOfflineToggled(it)) },
    )
    if (state.alertOfflineEnabled) {
        Text(
            text = stringResource(R.string.onboard_offline_minutes),
            style = VigilTextStyles.Caption,
            color = colors.inkMuted,
            modifier = Modifier.padding(start = 42.dp, bottom = 6.dp),
        )
        FlowRow(
            modifier = Modifier.padding(start = 42.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(1, 3, 5, 15).forEach { minutes ->
                QuietChip(
                    label = "$minutes",
                    selected = state.alertOfflineMinutes == minutes,
                    onClick = { onEvent(OnboardingContract.Event.AlertOfflineMinutesChanged(minutes)) },
                )
            }
        }
    }
    HairlineDivider()
    CheckRow(
        label = stringResource(R.string.onboard_alert_traffic),
        checked = state.alertTrafficEnabled,
        onCheckedChange = { onEvent(OnboardingContract.Event.AlertTrafficToggled(it)) },
    )
    HairlineDivider()
    CheckRow(
        label = stringResource(R.string.onboard_alert_high_load),
        checked = state.alertHighLoadEnabled,
        onCheckedChange = { onEvent(OnboardingContract.Event.AlertHighLoadToggled(it)) },
    )
    Spacer(Modifier.height(12.dp))
    Text(
        text = stringResource(R.string.onboard_alert_dnd),
        style = VigilTextStyles.Caption,
        color = colors.inkMuted,
    )
    Spacer(Modifier.height(20.dp))
    QuietBanner(
        text = if (ignoringBattery) {
            stringResource(R.string.onboard_battery_ok)
        } else {
            stringResource(R.string.onboard_alert_bg_warn)
        },
        accentColor = if (ignoringBattery) colors.accent else colors.warn,
        tintColor = if (ignoringBattery) colors.accentTint else colors.warnTint,
        actionLabel = if (ignoringBattery) null else stringResource(R.string.onboard_battery_action),
        onAction = if (ignoringBattery) null else {
            {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        },
    )
}

@Composable
private fun ProbeLine(text: String, isWarning: Boolean) {
    val colors = VigilThemeTokens.colors
    Text(
        text = text,
        style = VigilTextStyles.Mono,
        color = if (isWarning) colors.warn else colors.ink,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun AuthOptionRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    val colors = VigilThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(
                selectedColor = colors.ink,
                unselectedColor = colors.inkMuted,
                disabledSelectedColor = colors.inkMuted.copy(alpha = 0.5f),
                disabledUnselectedColor = colors.inkMuted.copy(alpha = 0.5f),
            ),
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = VigilTextStyles.Body,
                color = if (enabled) colors.ink else colors.inkMuted.copy(alpha = 0.6f),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                )
            }
        }
    }
}

@Composable
private fun CheckRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = quietCheckboxColors(),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            style = VigilTextStyles.Body,
            color = colors.ink,
        )
    }
}
