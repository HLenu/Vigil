package dev.vigil.komari.ui.screen.terminal

import dev.vigil.komari.core.mvi.UiEffect
import dev.vigil.komari.core.mvi.UiEvent
import dev.vigil.komari.core.mvi.UiState
import dev.vigil.komari.data.local.entity.CommandSnippetEntity

enum class TerminalStatus {
    CONNECTING,
    WAITING_AGENT,
    CONNECTED,
    RECONNECTING,
    NEEDS_2FA,
    RATE_LIMITED,
    DISCONNECTED,
    DEMO,
}

enum class TerminalBannerKind {
    NONE,
    DEMO,
    RECONNECTING,
    TERMINATED,
    EXPIRED,
    FAILED_AUTH,
    FAILED_FORBIDDEN,
    FAILED_NOT_FOUND,
    FAILED_INSECURE,
    FAILED_GENERIC,
}

data class BuiltinSnippet(
    val name: String,
    val command: String,
    val category: String,
)

val BUILTIN_DIAGNOSTIC_SNIPPETS: List<BuiltinSnippet> = listOf(
    BuiltinSnippet("Uptime & Load", "uptime", "sys"),
    BuiltinSnippet("Memory", "free -h", "sys"),
    BuiltinSnippet("Disk", "df -h", "sys"),
    BuiltinSnippet("Listening Ports", "ss -tulpn", "net"),
    BuiltinSnippet("Failed Units", "systemctl --failed", "svc"),
    BuiltinSnippet("Recent Logs", "journalctl -n 50 --no-pager", "log"),
)

object TerminalContract {
    data class State(
        val nodeUuid: String = "",
        val nodeName: String = "",
        val isDemo: Boolean = false,
        val status: TerminalStatus = TerminalStatus.CONNECTING,
        val banner: TerminalBannerKind = TerminalBannerKind.NONE,
        val reconnectAttempt: Int = 0,
        val rateLimitSeconds: Int = 0,
        val show2faDialog: Boolean = false,
        val twoFaInvalid: Boolean = false,
        val showSnippetsSheet: Boolean = false,
        val snippets: List<CommandSnippetEntity> = emptyList(),
        val ctrlLatched: Boolean = false,
        val altLatched: Boolean = false,
        val fontSizeSp: Float = 12.5f,
        val languageTag: String = "zh",
        val snapshot: TerminalSnapshot = TerminalSnapshot(
            cols = 80,
            rows = 24,
            lines = emptyList(),
            scrollbackCount = 0,
            cursorRow = 0,
            cursorCol = 0,
            cursorVisible = true,
            applicationCursorKeys = false,
            bracketedPaste = false,
            alternateScreen = false,
            title = "",
            revision = 0L,
        ),
    ) : UiState

    sealed interface Event : UiEvent {
        data class ViewportChanged(val cols: Int, val rows: Int) : Event
        data class TextInput(val text: String) : Event
        data class SpecialKey(val key: TerminalSpecialKey) : Event
        data class Paste(val text: String) : Event
        data object ToggleCtrl : Event
        data object ToggleAlt : Event
        data object FontInc : Event
        data object FontDec : Event
        data object ClearScreen : Event
        data object Reconnect : Event
        data object Disconnect : Event
        data class Submit2Fa(val code: String) : Event
        data object Dismiss2Fa : Event
        data class SetSnippetsOpen(val open: Boolean) : Event
        data class ApplySnippet(val command: String, val runImmediately: Boolean) : Event
        data class SaveSnippet(
            val id: Long = 0L,
            val name: String,
            val command: String,
            val category: String,
        ) : Event
        data class DeleteSnippet(val id: Long) : Event
    }

    sealed interface Effect : UiEffect
}
