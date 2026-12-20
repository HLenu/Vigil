package dev.vigil.komari.ui.privacy

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.vigil.komari.MainActivity
import dev.vigil.komari.R
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.QuietPrimaryButton
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
fun LockScreen(gate: ScreenGate, unlock: () -> Unit) {
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    val lockUnavailableMsg = stringResource(R.string.lock_unavailable)
    Column(Modifier.fillMaxSize().background(colors.bg).safeDrawingPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Vigil", color = colors.ink, style = VigilTextStyles.StatusHeadline)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.lock_reason), color = colors.inkMuted, style = VigilTextStyles.Body)
        Spacer(Modifier.height(24.dp))
        QuietPrimaryButton(stringResource(R.string.lock_open), unlock, enabled = gate.pending == null)
        gate.message?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = colors.warn, style = VigilTextStyles.Caption)
            Spacer(Modifier.height(12.dp))
            QuietOutlinedButton(stringResource(R.string.lock_settings), {
                val settings = Intent(Settings.ACTION_SECURITY_SETTINGS)
                try { context.startActivity(settings) } catch (_: android.content.ActivityNotFoundException) {
                    gate.cancel(lockUnavailableMsg)
                }
            })
        }
    }
}

@Composable
fun LockSetting(enabled: Boolean) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val colors = VigilThemeTokens.colors
    QuietOutlinedButton(stringResource(if (enabled) R.string.lock_disable else R.string.lock_enable),
        { activity.requestLockChange(!enabled) }, Modifier.fillMaxWidth(), enabled = activity.gate.pending == null)
    Text(stringResource(R.string.lock_explain), style = VigilTextStyles.Caption, color = colors.inkMuted,
        modifier = Modifier.padding(vertical = 8.dp))
    activity.gate.message?.let { Text(it, style = VigilTextStyles.Caption, color = colors.warn) }
}
