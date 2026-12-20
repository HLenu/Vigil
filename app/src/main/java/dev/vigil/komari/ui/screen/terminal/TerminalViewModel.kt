package dev.vigil.komari.ui.screen.terminal

import androidx.lifecycle.viewModelScope
import dev.vigil.komari.core.mvi.MviViewModel
import dev.vigil.komari.data.local.dao.SnippetDao
import dev.vigil.komari.data.local.entity.CommandSnippetEntity
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.data.remote.ClosedReason
import dev.vigil.komari.data.remote.FailureReason
import dev.vigil.komari.data.remote.KomariTerminalService
import dev.vigil.komari.data.remote.TerminalConnection
import dev.vigil.komari.data.remote.TerminalSessionState
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.repository.PanelRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TerminalViewModel(
    private val nodeUuid: String,
    private val nodeName: String,
    private val isDemo: Boolean,
    openSnippetsInitially: Boolean,
    private val panelRepository: PanelRepository,
    private val terminalService: KomariTerminalService,
    private val snippetDao: SnippetDao,
    private val prefsRepository: UserPreferencesRepository,
) : MviViewModel<TerminalContract.State, TerminalContract.Event, TerminalContract.Effect>(
    TerminalContract.State(
        nodeUuid = nodeUuid,
        nodeName = nodeName,
        isDemo = isDemo,
        showSnippetsSheet = openSnippetsInitially,
        status = if (isDemo) TerminalStatus.DEMO else TerminalStatus.CONNECTING,
        banner = if (isDemo) TerminalBannerKind.DEMO else TerminalBannerKind.NONE,
    )
) {

    private var activeConnection: TerminalConnection? = null
    private var stateJob: Job? = null
    private var outputJob: Job? = null
    private var connectJob: Job? = null
    private var cols = 80
    private var rows = 24
    private var demoShell: TerminalDemoShell? = null

    private val vt = VtTerminalBuffer(
        initialCols = cols,
        initialRows = rows,
        maxScrollback = 1500,
        onReply = { reply -> sendRawBytes(reply) },
    )

    init {
        viewModelScope.launch {
            prefsRepository.preferencesFlow.collect { prefs ->
                setState { copy(languageTag = prefs.languageTag) }
            }
        }
        viewModelScope.launch {
            snippetDao.observeAll().collect { items ->
                setState { copy(snippets = items) }
            }
        }
        if (isDemo) {
            val shell = TerminalDemoShell(nodeName)
            demoShell = shell
            vt.feedBytes(shell.banner())
            publishSnapshot()
        } else {
            connect(twoFaCode = null)
        }
    }

    override fun onEvent(event: TerminalContract.Event) {
        when (event) {
            is TerminalContract.Event.ViewportChanged -> {
                if (event.cols != cols || event.rows != rows) {
                    cols = event.cols
                    rows = event.rows
                    vt.resize(cols, rows)
                    activeConnection?.resize(cols, rows)
                    publishSnapshot()
                }
            }
            is TerminalContract.Event.TextInput -> {
                val ctrl = currentState.ctrlLatched
                val alt = currentState.altLatched
                if (ctrl || alt) setState { copy(ctrlLatched = false, altLatched = false) }
                sendRawBytes(TerminalKeyEncoder.encodeInput(event.text, ctrl = ctrl, alt = alt))
            }
            is TerminalContract.Event.SpecialKey -> {
                setState { copy(ctrlLatched = false, altLatched = false) }
                sendRawBytes(
                    TerminalKeyEncoder.encodeSpecialKey(
                        key = event.key,
                        applicationCursorKeys = vt.applicationCursorKeys(),
                    )
                )
            }
            is TerminalContract.Event.Paste -> {
                setState { copy(ctrlLatched = false, altLatched = false) }
                sendRawBytes(TerminalKeyEncoder.encodePaste(event.text, vt.bracketedPaste()))
            }
            TerminalContract.Event.ToggleCtrl -> setState { copy(ctrlLatched = !ctrlLatched) }
            TerminalContract.Event.ToggleAlt -> setState { copy(altLatched = !altLatched) }
            TerminalContract.Event.FontInc -> setState { copy(fontSizeSp = (fontSizeSp + 1f).coerceAtMost(20f)) }
            TerminalContract.Event.FontDec -> setState { copy(fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(9.5f)) }
            TerminalContract.Event.ClearScreen -> {
                vt.clear()
                publishSnapshot()
            }
            TerminalContract.Event.Reconnect -> if (!isDemo) connect(twoFaCode = null)
            TerminalContract.Event.Disconnect -> if (!isDemo) disconnect()
            is TerminalContract.Event.Submit2Fa -> {
                setState { copy(show2faDialog = false, twoFaInvalid = false) }
                connect(twoFaCode = event.code)
            }
            TerminalContract.Event.Dismiss2Fa -> setState {
                copy(
                    show2faDialog = false,
                    status = TerminalStatus.DISCONNECTED,
                    banner = TerminalBannerKind.TERMINATED,
                )
            }
            is TerminalContract.Event.SetSnippetsOpen -> setState { copy(showSnippetsSheet = event.open) }
            is TerminalContract.Event.ApplySnippet -> {
                val payload = if (event.runImmediately) "${event.command}\r" else event.command
                sendRawBytes(TerminalKeyEncoder.encodeInput(payload))
            }
            is TerminalContract.Event.SaveSnippet -> saveSnippet(event)
            is TerminalContract.Event.DeleteSnippet -> viewModelScope.launch(Dispatchers.IO) {
                snippetDao.deleteById(event.id)
            }
        }
    }

    private fun connect(twoFaCode: String?) {
        connectJob?.cancel()
        disconnectInternal()
        setState {
            copy(
                status = TerminalStatus.CONNECTING,
                banner = TerminalBannerKind.NONE,
                reconnectAttempt = 0,
                rateLimitSeconds = 0,
                show2faDialog = false,
            )
        }
        connectJob = viewModelScope.launch {
            val panel = panelRepository.getActivePanel()
            if (panel == null || panel.authType == AuthType.GUEST) {
                setState {
                    copy(
                        status = TerminalStatus.DISCONNECTED,
                        banner = TerminalBannerKind.FAILED_FORBIDDEN,
                    )
                }
                return@launch
            }
            if (!panel.baseUrl.trim().startsWith("https://", ignoreCase = true)) {
                setState {
                    copy(
                        status = TerminalStatus.DISCONNECTED,
                        banner = TerminalBannerKind.FAILED_INSECURE,
                    )
                }
                return@launch
            }
            val token = panelRepository.ensureSession(panel)
            if (token.isNullOrBlank()) {
                setState {
                    copy(
                        status = TerminalStatus.DISCONNECTED,
                        banner = TerminalBannerKind.FAILED_AUTH,
                    )
                }
                return@launch
            }
            val conn = terminalService.openSession(
                baseUrl = panel.baseUrl,
                sessionToken = token,
                authType = panel.authType,
                nodeUuid = nodeUuid,
                initialCols = cols,
                initialRows = rows,
                twoFaCode = twoFaCode,
            )
            activeConnection = conn
            stateJob = launch {
                conn.state.collect { sessionState -> handleSessionState(sessionState) }
            }
            outputJob = launch(Dispatchers.Default) {
                conn.output.collect { chunk ->
                    vt.feedBytes(chunk)
                    publishSnapshot()
                }
            }
        }
    }

    private fun handleSessionState(sessionState: TerminalSessionState) {
        when (sessionState) {
            TerminalSessionState.Connecting -> setState {
                copy(status = TerminalStatus.CONNECTING, banner = TerminalBannerKind.NONE)
            }
            TerminalSessionState.WaitingForAgent -> setState {
                copy(status = TerminalStatus.WAITING_AGENT, banner = TerminalBannerKind.NONE)
            }
            TerminalSessionState.Connected -> setState {
                copy(status = TerminalStatus.CONNECTED, banner = TerminalBannerKind.NONE, reconnectAttempt = 0)
            }
            is TerminalSessionState.Reconnecting -> setState {
                copy(
                    status = TerminalStatus.RECONNECTING,
                    banner = TerminalBannerKind.RECONNECTING,
                    reconnectAttempt = sessionState.attempt,
                )
            }
            is TerminalSessionState.Needs2Fa -> setState {
                copy(
                    status = TerminalStatus.NEEDS_2FA,
                    banner = TerminalBannerKind.NONE,
                    show2faDialog = true,
                    twoFaInvalid = sessionState.invalidCode,
                )
            }
            is TerminalSessionState.RateLimited -> setState {
                copy(
                    status = TerminalStatus.RATE_LIMITED,
                    banner = TerminalBannerKind.NONE,
                    rateLimitSeconds = sessionState.retryAfterSeconds,
                )
            }
            is TerminalSessionState.Failed -> {
                val banner = when (sessionState.reason) {
                    FailureReason.INSECURE_URL -> TerminalBannerKind.FAILED_INSECURE
                    FailureReason.UNAUTHORIZED -> TerminalBannerKind.FAILED_AUTH
                    FailureReason.FORBIDDEN -> TerminalBannerKind.FAILED_FORBIDDEN
                    FailureReason.NOT_FOUND -> TerminalBannerKind.FAILED_NOT_FOUND
                    FailureReason.HTTP_ERROR,
                    FailureReason.CONNECTION_FAILED -> TerminalBannerKind.FAILED_GENERIC
                }
                setState { copy(status = TerminalStatus.DISCONNECTED, banner = banner) }
            }
            is TerminalSessionState.Closed -> {
                val banner = when (sessionState.reason) {
                    ClosedReason.SESSION_EXPIRED -> TerminalBannerKind.EXPIRED
                    ClosedReason.LOCAL_CLOSED,
                    ClosedReason.REMOTE_TERMINATED -> TerminalBannerKind.TERMINATED
                }
                setState { copy(status = TerminalStatus.DISCONNECTED, banner = banner) }
            }
        }
    }

    private fun sendRawBytes(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (isDemo) {
            val reply = demoShell?.onInput(bytes) ?: return
            if (reply.isNotEmpty()) {
                vt.feedBytes(reply)
                publishSnapshot()
            }
            return
        }
        if (currentState.status == TerminalStatus.CONNECTED) {
            activeConnection?.sendInput(bytes)
        }
    }

    private fun saveSnippet(event: TerminalContract.Event.SaveSnippet) {
        val name = event.name.trim()
        val command = event.command.trim()
        if (name.isEmpty() || command.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val existing = snippetDao.getAll().firstOrNull { it.id == event.id }
            snippetDao.upsert(
                CommandSnippetEntity(
                    id = event.id,
                    name = name.take(80),
                    command = command.take(4096),
                    category = event.category.trim().take(40),
                    sortOrder = existing?.sortOrder ?: snippetDao.getAll().size,
                    createdAtMs = existing?.createdAtMs ?: now,
                    updatedAtMs = now,
                )
            )
        }
    }

    private fun disconnect() {
        connectJob?.cancel()
        disconnectInternal()
        setState { copy(status = TerminalStatus.DISCONNECTED, banner = TerminalBannerKind.TERMINATED) }
    }

    private fun disconnectInternal() {
        stateJob?.cancel()
        stateJob = null
        outputJob?.cancel()
        outputJob = null
        val closing = activeConnection
        activeConnection = null
        if (closing != null) {
            cleanupScope.launch { closing.close() }
        }
    }

    private fun publishSnapshot() {
        setState { copy(snapshot = vt.snapshot()) }
    }

    override fun onCleared() {
        disconnectInternal()
        super.onCleared()
    }

    private companion object {
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
