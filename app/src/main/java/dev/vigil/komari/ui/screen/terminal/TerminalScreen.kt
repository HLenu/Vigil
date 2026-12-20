package dev.vigil.komari.ui.screen.terminal

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.QuietBanner
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.StatusDot
import dev.vigil.komari.ui.components.quietTextFieldColors
import dev.vigil.komari.ui.privacy.sensitiveClip
import dev.vigil.komari.ui.theme.JetBrainsMono
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private const val IME_SENTINEL = " "

@Composable
fun TerminalScreen(
    nodeUuid: String,
    nodeName: String,
    isDemo: Boolean,
    openSnippetsInitially: Boolean,
    onBack: () -> Unit,
    viewModel: TerminalViewModel = koinViewModel(key = "term:$nodeUuid:$isDemo") {
        parametersOf(nodeUuid, nodeName, isDemo, openSnippetsInitially)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var menuOpen by remember { mutableStateOf(false) }
    var imeValue by remember { mutableStateOf(TextFieldValue(IME_SENTINEL, TextRange(IME_SENTINEL.length))) }
    val copiedMsg = stringResource(R.string.term_copied)

    val isLightSurface = colors.bg.luminance() > 0.5f
    val termPalette = remember(isLightSurface, colors.bg) {
        if (isLightSurface) {
            TerminalPalette(
                bg = Color(0xFFF8FAFC),
                fg = Color(0xFF0F172A),
                cursorBg = Color(0xFF0369A1),
                cursorFg = Color(0xFFFFFFFF),
                ansi16 = LIGHT_ANSI_16,
            )
        } else {
            val pureBlack = colors.bg == Color.Black
            TerminalPalette(
                bg = if (pureBlack) Color.Black else Color(0xFF0D1117),
                fg = Color(0xFFE6EDF3),
                cursorBg = Color(0xFF58A6FF),
                cursorFg = Color(0xFF0D1117),
                ansi16 = DARK_ANSI_16,
            )
        }
    }

    val statusDotColor = when (state.status) {
        TerminalStatus.CONNECTED -> colors.downlink
        TerminalStatus.DEMO -> colors.warn
        TerminalStatus.CONNECTING,
        TerminalStatus.WAITING_AGENT,
        TerminalStatus.RECONNECTING -> colors.warn
        TerminalStatus.NEEDS_2FA,
        TerminalStatus.RATE_LIMITED,
        TerminalStatus.DISCONNECTED -> colors.crit
    }

    val statusLabel = when (state.status) {
        TerminalStatus.CONNECTING -> stringResource(R.string.term_status_connecting)
        TerminalStatus.WAITING_AGENT -> stringResource(R.string.term_status_waiting_agent)
        TerminalStatus.CONNECTED -> stringResource(R.string.term_status_connected)
        TerminalStatus.RECONNECTING -> stringResource(R.string.term_status_reconnecting, state.reconnectAttempt)
        TerminalStatus.DISCONNECTED -> stringResource(R.string.term_status_disconnected)
        TerminalStatus.DEMO -> stringResource(R.string.term_status_demo)
        TerminalStatus.NEEDS_2FA -> stringResource(R.string.term_status_2fa)
        TerminalStatus.RATE_LIMITED -> stringResource(R.string.term_status_rate_limited, state.rateLimitSeconds)
    }

    val bannerText = when (state.banner) {
        TerminalBannerKind.NONE -> null
        TerminalBannerKind.DEMO -> stringResource(R.string.term_banner_demo)
        TerminalBannerKind.RECONNECTING -> stringResource(R.string.term_banner_reconnecting)
        TerminalBannerKind.TERMINATED -> stringResource(R.string.term_banner_terminated)
        TerminalBannerKind.EXPIRED -> stringResource(R.string.term_banner_expired)
        TerminalBannerKind.FAILED_AUTH -> stringResource(R.string.term_banner_failed_auth)
        TerminalBannerKind.FAILED_FORBIDDEN -> stringResource(R.string.term_banner_failed_forbidden)
        TerminalBannerKind.FAILED_NOT_FOUND -> stringResource(R.string.term_banner_failed_not_found)
        TerminalBannerKind.FAILED_INSECURE -> stringResource(R.string.term_banner_failed_insecure)
        TerminalBannerKind.FAILED_GENERIC -> stringResource(R.string.term_banner_failed_generic)
    }

    val listState = rememberLazyListState()
    val snap = state.snapshot
    LaunchedEffect(snap.revision, snap.lines.size) {
        if (snap.lines.isNotEmpty()) {
            listState.scrollToItem(snap.lines.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .background(colors.surface)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "←",
                style = VigilTextStyles.MonoLarge,
                color = colors.ink,
                modifier = Modifier
                    .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.nodeName.ifBlank { stringResource(R.string.term_title_fallback) },
                    style = VigilTextStyles.PageTitle,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    StatusDot(color = statusDotColor)
                    Text(
                        text = "$statusLabel · ${snap.cols}×${snap.rows}",
                        style = VigilTextStyles.MonoSmall,
                        color = colors.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = "≡",
                style = VigilTextStyles.MonoLarge,
                color = colors.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                    .clickable { viewModel.onEvent(TerminalContract.Event.SetSnippetsOpen(true)) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Box {
                Text(
                    text = "⋯",
                    style = VigilTextStyles.MonoLarge,
                    color = colors.ink,
                    modifier = Modifier
                        .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                        .clickable { menuOpen = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = colors.surface,
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.term_font_inc)) },
                        onClick = {
                            menuOpen = false
                            viewModel.onEvent(TerminalContract.Event.FontInc)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.term_font_dec)) },
                        onClick = {
                            menuOpen = false
                            viewModel.onEvent(TerminalContract.Event.FontDec)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.term_copy_screen)) },
                        onClick = {
                            menuOpen = false
                            val visibleText = extractVisibleText(snap)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            if (cm != null && visibleText.isNotEmpty()) {
                                cm.setPrimaryClip(sensitiveClip("terminal", visibleText))
                                if (Build.VERSION.SDK_INT < 33) {
                                    Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.term_clear)) },
                        onClick = {
                            menuOpen = false
                            viewModel.onEvent(TerminalContract.Event.ClearScreen)
                        },
                    )
                    if (!state.isDemo) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.term_reconnect)) },
                            onClick = {
                                menuOpen = false
                                viewModel.onEvent(TerminalContract.Event.Reconnect)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.term_disconnect)) },
                            onClick = {
                                menuOpen = false
                                viewModel.onEvent(TerminalContract.Event.Disconnect)
                            },
                        )
                    }
                }
            }
        }
        HairlineDivider()

        if (state.status == TerminalStatus.CONNECTING ||
            state.status == TerminalStatus.WAITING_AGENT ||
            state.status == TerminalStatus.RECONNECTING
        ) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = colors.accent,
                trackColor = colors.line,
            )
        }

        if (bannerText != null) {
            val isWarn = state.banner == TerminalBannerKind.DEMO || state.banner == TerminalBannerKind.RECONNECTING
            val showReconnect = !state.isDemo && !isWarn
            QuietBanner(
                text = bannerText,
                accentColor = if (isWarn) colors.warn else colors.crit,
                tintColor = if (isWarn) colors.warnTint else colors.critTint,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                actionLabel = if (showReconnect) stringResource(R.string.term_reconnect) else null,
                onAction = if (showReconnect) ({ viewModel.onEvent(TerminalContract.Event.Reconnect) }) else null,
            )
        }

        // Terminal viewport + hidden IME bridge
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val termTextStyle = remember(state.fontSizeSp) {
            TextStyle(
                fontFamily = JetBrainsMono,
                fontSize = state.fontSizeSp.sp,
                lineHeight = (state.fontSizeSp * 1.32f).sp,
                fontFeatureSettings = "tnum",
            )
        }
        val renderedLines = remember(snap.revision, termPalette) {
            val cursorGlobalRow = snap.scrollbackCount + snap.cursorRow
            snap.lines.mapIndexed { rowIdx, cells ->
                buildAnnotatedTerminalLine(
                    cells = cells,
                    palette = termPalette,
                    cursorCol = if (snap.cursorVisible && rowIdx == cursorGlobalRow) snap.cursorCol else -1,
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(termPalette.bg)
                .clickable(
                    interactionSource = null,
                    indication = null,
                ) {
                    focusRequester.requestFocus()
                    keyboard?.show()
                },
        ) {
            val measuredProbe = remember(termTextStyle, density) {
                textMeasurer.measure("MMMMMMMMMM", style = termTextStyle)
            }
            val cellWidthPx = (measuredProbe.size.width / 10f).coerceAtLeast(1f)
            val lineHeightPx = measuredProbe.size.height.toFloat().coerceAtLeast(1f)
            val usableWidthPx = with(density) { (maxWidth - 16.dp).toPx() }.coerceAtLeast(cellWidthPx * 10)
            val usableHeightPx = with(density) { (maxHeight - 12.dp).toPx() }.coerceAtLeast(lineHeightPx * 3)
            val computedCols = (usableWidthPx / cellWidthPx).toInt().coerceIn(20, 200)
            val computedRows = (usableHeightPx / lineHeightPx).toInt().coerceIn(6, 100)

            LaunchedEffect(computedCols, computedRows) {
                viewModel.onEvent(TerminalContract.Event.ViewportChanged(computedCols, computedRows))
            }

            // Hidden IME bridge supporting ASCII, CJK composition, backspace, and enter.
            BasicTextField(
                value = imeValue,
                onValueChange = { next ->
                    if (next.composition != null) {
                        imeValue = next
                        return@BasicTextField
                    }
                    val prevText = imeValue.text
                    val nextText = next.text
                    when {
                        nextText.length < prevText.length -> {
                            val count = (prevText.length - nextText.length).coerceAtMost(32)
                            repeat(count) {
                                viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.BACKSPACE))
                            }
                        }
                        nextText.length > prevText.length -> {
                            val added = if (nextText.startsWith(IME_SENTINEL)) {
                                nextText.substring(IME_SENTINEL.length)
                            } else {
                                nextText.replaceFirst(IME_SENTINEL, "")
                            }
                            if (added.isNotEmpty()) {
                                viewModel.onEvent(TerminalContract.Event.TextInput(added))
                            }
                        }
                    }
                    imeValue = TextFieldValue(IME_SENTINEL, TextRange(IME_SENTINEL.length))
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(
                    onSend = {
                        viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.ENTER))
                    },
                ),
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f)
                    .focusRequester(focusRequester),
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                itemsIndexed(renderedLines, key = { idx, _ -> idx }) { _, line ->
                    Text(
                        text = line,
                        style = termTextStyle,
                        softWrap = false,
                        maxLines = 1,
                    )
                }
            }
        }

        // Extra-keys accessory toolbar
        HairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccessoryKey("Esc") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.ESC)) }
            AccessoryKey("Tab") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.TAB)) }
            AccessoryKey("Ctrl", active = state.ctrlLatched) { viewModel.onEvent(TerminalContract.Event.ToggleCtrl) }
            AccessoryKey("Alt", active = state.altLatched) { viewModel.onEvent(TerminalContract.Event.ToggleAlt) }
            AccessoryKey("^C") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.CTRL_C)) }
            AccessoryKey("^D") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.CTRL_D)) }
            AccessoryKey("^L") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.CTRL_L)) }
            AccessoryKey("↑") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.UP)) }
            AccessoryKey("↓") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.DOWN)) }
            AccessoryKey("←") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.LEFT)) }
            AccessoryKey("→") { viewModel.onEvent(TerminalContract.Event.SpecialKey(TerminalSpecialKey.RIGHT)) }
            AccessoryKey("|") { viewModel.onEvent(TerminalContract.Event.TextInput("|")) }
            AccessoryKey("/") { viewModel.onEvent(TerminalContract.Event.TextInput("/")) }
            AccessoryKey("-") { viewModel.onEvent(TerminalContract.Event.TextInput("-")) }
            AccessoryKey("~") { viewModel.onEvent(TerminalContract.Event.TextInput("~")) }
            AccessoryKey(stringResource(R.string.term_paste)) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (clipText.isNotEmpty()) {
                    viewModel.onEvent(TerminalContract.Event.Paste(clipText))
                }
            }
            AccessoryKey(stringResource(R.string.term_keyboard)) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
    }

    if (state.showSnippetsSheet) {
        SnippetSheet(
            snippets = state.snippets,
            onDismiss = { viewModel.onEvent(TerminalContract.Event.SetSnippetsOpen(false)) },
            onApply = { cmd, runNow ->
                viewModel.onEvent(TerminalContract.Event.ApplySnippet(cmd, runNow))
                viewModel.onEvent(TerminalContract.Event.SetSnippetsOpen(false))
            },
            onSave = { id, name, cmd, cat ->
                viewModel.onEvent(TerminalContract.Event.SaveSnippet(id, name, cmd, cat))
            },
            onDelete = { id ->
                viewModel.onEvent(TerminalContract.Event.DeleteSnippet(id))
            },
        )
    }

    if (state.show2faDialog) {
        var otpCode by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {
                otpCode = ""
                viewModel.onEvent(TerminalContract.Event.Dismiss2Fa)
            },
            containerColor = colors.surface,
            titleContentColor = colors.ink,
            textContentColor = colors.ink,
            title = { Text(stringResource(R.string.term_2fa_title), style = VigilTextStyles.PageTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.term_2fa_desc),
                        style = VigilTextStyles.Caption,
                        color = colors.inkMuted,
                    )
                    if (state.twoFaInvalid) {
                        Text(
                            text = stringResource(R.string.term_2fa_invalid),
                            style = VigilTextStyles.Caption,
                            color = colors.crit,
                        )
                    }
                    OutlinedTextField(
                        value = otpCode,
                        onValueChange = { otpCode = it.filter { ch -> ch.isDigit() }.take(8) },
                        label = { Text(stringResource(R.string.term_2fa_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        textStyle = VigilTextStyles.MonoLarge,
                        colors = quietTextFieldColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        otpCode = ""
                        viewModel.onEvent(TerminalContract.Event.Dismiss2Fa)
                    },
                ) {
                    Text(stringResource(R.string.snippets_cancel), color = colors.inkMuted)
                }
            },
            confirmButton = {
                QuietOutlinedButton(
                    text = stringResource(R.string.term_2fa_connect),
                    enabled = otpCode.length >= 6,
                    onClick = {
                        val submitted = otpCode
                        otpCode = ""
                        viewModel.onEvent(TerminalContract.Event.Submit2Fa(submitted))
                    },
                )
            },
        )
    }
}

@Composable
private fun AccessoryKey(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (active) colors.accentTint else colors.surfaceTonal)
            .border(1.dp, if (active) colors.accent else colors.line, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = VigilTextStyles.MonoSmall,
            color = if (active) colors.accent else colors.ink,
            maxLines = 1,
        )
    }
}

private data class TerminalPalette(
    val bg: Color,
    val fg: Color,
    val cursorBg: Color,
    val cursorFg: Color,
    val ansi16: IntArray,
)

private val DARK_ANSI_16 = intArrayOf(
    0xFF21262D.toInt(), 0xFFFF7B72.toInt(), 0xFF3FB950.toInt(), 0xFFD29922.toInt(),
    0xFF58A6FF.toInt(), 0xFFBC8CFF.toInt(), 0xFF39C5CF.toInt(), 0xFFB1BAC4.toInt(),
    0xFF6E7681.toInt(), 0xFFFFA198.toInt(), 0xFF56D364.toInt(), 0xFFE3B341.toInt(),
    0xFF79C0FF.toInt(), 0xFFD2A8FF.toInt(), 0xFF56D4DD.toInt(), 0xFFF0F6FC.toInt(),
)

private val LIGHT_ANSI_16 = intArrayOf(
    0xFF0F172A.toInt(), 0xFFB91C1C.toInt(), 0xFF15803D.toInt(), 0xFFA16207.toInt(),
    0xFF1D4ED8.toInt(), 0xFF7E22CE.toInt(), 0xFF0F766E.toInt(), 0xFF475569.toInt(),
    0xFF64748B.toInt(), 0xFFDC2626.toInt(), 0xFF16A34A.toInt(), 0xFFCA8A04.toInt(),
    0xFF2563EB.toInt(), 0xFF9333EA.toInt(), 0xFF0D9488.toInt(), 0xFF94A3B8.toInt(),
)

private fun resolveAnsiColor(code: Int, fallback: Color, palette: TerminalPalette): Color {
    if (code < 0) return fallback
    if (TerminalStyle.isRgbColor(code)) {
        return Color(0xFF000000L or TerminalStyle.rgbOf(code))
    }
    if (code in 0..15) return Color(palette.ansi16[code])
    if (code in 16..231) {
        val idx = code - 16
        val r = idx / 36
        val g = (idx % 36) / 6
        val b = idx % 6
        val levels = intArrayOf(0, 95, 135, 175, 215, 255)
        return Color(red = levels[r], green = levels[g], blue = levels[b])
    }
    if (code in 232..255) {
        val gray = 8 + (code - 232) * 10
        return Color(red = gray, green = gray, blue = gray)
    }
    return fallback
}

private fun buildAnnotatedTerminalLine(
    cells: List<TerminalCell>,
    palette: TerminalPalette,
    cursorCol: Int,
): AnnotatedString {
    if (cells.isEmpty()) return AnnotatedString("")
    val lastNonBlank = if (cursorCol >= 0) {
        maxOf(cursorCol, cells.indexOfLast { it.width > 0 && it.text != " " || it.style.bg != TerminalStyle.DEFAULT_BG })
    } else {
        cells.indexOfLast { it.width > 0 && it.text != " " || it.style.bg != TerminalStyle.DEFAULT_BG }
    }
    if (lastNonBlank < 0) return AnnotatedString("")

    val builder = AnnotatedString.Builder()
    var runStyle: SpanStyle? = null
    var runStart = 0

    for (col in 0..minOf(lastNonBlank, cells.lastIndex)) {
        val cell = cells[col]
        if (cell.width == 0) continue
        val isCursor = col == cursorCol
        val baseFg = resolveAnsiColor(cell.style.fg, palette.fg, palette)
        val baseBg = resolveAnsiColor(cell.style.bg, Color.Transparent, palette)
        val fg = when {
            isCursor -> palette.cursorFg
            cell.style.hidden -> if (baseBg == Color.Transparent) palette.bg else baseBg
            cell.style.inverse -> if (baseBg == Color.Transparent) palette.bg else baseBg
            else -> baseFg
        }
        val bg = when {
            isCursor -> palette.cursorBg
            cell.style.inverse -> baseFg
            else -> baseBg
        }
        val deco = when {
            cell.style.underline && cell.style.strikethrough -> TextDecoration.combine(
                listOf(TextDecoration.Underline, TextDecoration.LineThrough),
            )
            cell.style.underline -> TextDecoration.Underline
            cell.style.strikethrough -> TextDecoration.LineThrough
            else -> TextDecoration.None
        }
        val span = SpanStyle(
            color = if (cell.style.dim && !isCursor) fg.copy(alpha = 0.65f) else fg,
            background = bg,
            fontWeight = if (cell.style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (cell.style.italic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = deco,
        )
        if (span != runStyle) {
            if (runStyle != null && builder.length > runStart) {
                builder.addStyle(runStyle, runStart, builder.length)
            }
            runStyle = span
            runStart = builder.length
        }
        builder.append(cell.text)
    }
    if (runStyle != null && builder.length > runStart) {
        builder.addStyle(runStyle, runStart, builder.length)
    }
    return builder.toAnnotatedString()
}

private fun extractVisibleText(snap: TerminalSnapshot): String {
    val start = snap.scrollbackCount.coerceIn(0, snap.lines.size)
    return snap.lines.subList(start, snap.lines.size).joinToString("\n") { row ->
        row.filter { it.width > 0 }.joinToString("") { it.text }.trimEnd()
    }.trimEnd()
}
