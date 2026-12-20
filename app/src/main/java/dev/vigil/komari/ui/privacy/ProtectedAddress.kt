package dev.vigil.komari.ui.privacy

import android.content.ClipData
import android.os.PersistableBundle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.vigil.komari.R
import dev.vigil.komari.domain.model.PrivacyMask
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import kotlinx.coroutines.delay

internal fun sensitiveClip(label: String, value: String): ClipData =
    ClipData.newPlainText(label, value).also {
        it.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProtectedAddress(label: String, address: String, url: Boolean = false) {
    var visible by remember(address) { mutableStateOf(false) }
    LifecycleResumeEffect(address) {
        onPauseOrDispose { visible = false }
    }
    LaunchedEffect(address, visible) {
        if (visible) {
            delay(15_000L)
            visible = false
        }
    }
    val hint = stringResource(if (visible) R.string.address_hide else R.string.detail_ip_hint)
    val text = if (url) PrivacyMask.maskDomainOrUrl(address, !visible)
        else PrivacyMask.maskIpAddress(address, !visible)
    val colors = VigilThemeTokens.colors
    Column(Modifier.fillMaxWidth().combinedClickable(
        onClick = { visible = false },
        onLongClickLabel = hint,
        onLongClick = { visible = !visible },
    ).padding(vertical = 8.dp)) {
        Text("$label    ·    $hint", style = VigilTextStyles.Caption, color = colors.inkMuted)
        Text(text, style = VigilTextStyles.MonoSmall, color = colors.ink)
    }
}
