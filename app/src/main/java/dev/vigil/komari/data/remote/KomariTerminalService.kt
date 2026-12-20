package dev.vigil.komari.data.remote

import android.util.Log
import dev.vigil.komari.domain.model.AuthType
import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.statement.bodyAsText
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class FailureReason { INSECURE_URL, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, HTTP_ERROR, CONNECTION_FAILED }
enum class ClosedReason { LOCAL_CLOSED, REMOTE_TERMINATED, SESSION_EXPIRED }

sealed interface TerminalSessionState {
    data object Connecting : TerminalSessionState
    data object WaitingForAgent : TerminalSessionState
    data object Connected : TerminalSessionState
    data class Reconnecting(val attempt: Int) : TerminalSessionState
    data class Needs2Fa(val invalidCode: Boolean) : TerminalSessionState
    data class RateLimited(val retryAfterSeconds: Int) : TerminalSessionState
    data class Failed(val reason: FailureReason, val statusCode: Int? = null) : TerminalSessionState
    data class Closed(val reason: ClosedReason) : TerminalSessionState
}

interface TerminalConnection {
    val state: StateFlow<TerminalSessionState>

    /** Buffered PTY bytes for one consumer. A slow reader backpressures the socket. */
    val output: Flow<ByteArray>

    /** Throws IllegalStateException if the input queue is full or closed. */
    fun sendInput(bytes: ByteArray)
    fun sendText(text: String)
    fun resize(cols: Int, rows: Int)
    suspend fun close()
}

class KomariTerminalService(private val httpClient: HttpClient) {
    fun openSession(
        baseUrl: String,
        sessionToken: String,
        authType: AuthType,
        nodeUuid: String,
        initialCols: Int,
        initialRows: Int,
        twoFaCode: String? = null,
    ): TerminalConnection {
        val connection = SocketConnection(initialCols, initialRows)
        if (!baseUrl.trim().startsWith("https://", ignoreCase = true)) {
            connection.fail(FailureReason.INSECURE_URL)
            return connection
        }
        val endpoint = KomariTerminalProtocol.buildTerminalEndpoint(baseUrl, nodeUuid)
        val codeProvided = twoFaCode != null
        val headers = KomariTerminalProtocol.buildTerminalHeaders(null, twoFaCode).toMutableMap()
        connection.start(httpClient, endpoint, sessionToken, authType, headers, codeProvided)
        return connection
    }
}

private sealed interface OutboundFrame {
    class Stdin(val bytes: ByteArray) : OutboundFrame
    class Resize(val cols: Int, val rows: Int) : OutboundFrame
    data object Terminate : OutboundFrame
}

private class SocketConnection(cols: Int, rows: Int) : TerminalConnection {
    private val protocol = KomariTerminalProtocol
    private val mutableState = MutableStateFlow<TerminalSessionState>(TerminalSessionState.Connecting)
    private val outputChannel = Channel<ByteArray>(capacity = 1024)
    private val outbound = Channel<OutboundFrame>(capacity = 256)
    override val state = mutableState.asStateFlow()
    override val output = outputChannel.receiveAsFlow()

    private val clientId = UUID.randomUUID().toString()
    private val closing = AtomicBoolean(false)
    private val terminated = CompletableDeferred<Unit>()
    private var worker: Job? = null
    @Volatile private var size = OutboundFrame.Resize(cols, rows)
    @Volatile private var socketOpen = false

    private var requestId: String? = null
    private var attempt = 0
    private var expiry: Job? = null

    fun fail(reason: FailureReason) {
        mutableState.value = TerminalSessionState.Failed(reason)
        finish()
    }

    private fun finish() {
        outbound.cancel()
        outputChannel.close()
        terminated.complete(Unit)
        requestId = null
    }

    fun start(
        client: HttpClient,
        endpoint: KomariWebSocketEndpoint,
        token: String,
        authType: AuthType,
        headers: MutableMap<String, String>,
        codeProvided: Boolean,
    ) {
        worker = CoroutineScope(Dispatchers.IO).launch {
            try {
                while (isActive && !closing.get()) {
                    val reattaching = requestId != null
                    try {
                        client.connectKomariWebSocket(
                            endpoint, token, authType,
                            extraHeaders = if (reattaching) emptyMap() else headers,
                            queryParams = protocol.buildTerminalQueryParams(clientId, requestId),
                        ) {
                            headers.clear()
                            runSocket(this)
                        }
                    } catch (error: ResponseException) {
                        if (mutableState.value is TerminalSessionState.Closed) return@launch
                        val response = error.response
                        val status = response.status.value
                        val body = if (status == 401) {
                            try {
                                response.bodyAsText()
                            } catch (_: Exception) {
                                currentCoroutineContext().ensureActive()
                                ""
                            }
                        } else ""
                        Log.w("VigilTerminal", "WS ResponseException status=$status reattaching=$reattaching")
                        mutableState.value = protocol.classifyAuthFailure(
                            status, body, response.headers["Retry-After"], reattaching,
                            invalidCode = !reattaching && codeProvided,
                        )
                        return@launch
                    } catch (error: Exception) {
                        // A socket may cancel its own session while the connection is still live.
                        currentCoroutineContext().ensureActive()
                        val handshakeStatus = parseHandshakeStatus(error)
                        val safeMsg = error.message.orEmpty().replace(Regex("""https?://\S+|wss?://\S+"""), "<url>").take(140)
                        Log.w(
                            "VigilTerminal",
                            "WS connect error=${error.javaClass.simpleName} cause=${error.cause?.javaClass?.simpleName} status=$handshakeStatus reattaching=$reattaching msg=$safeMsg",
                        )
                        if (handshakeStatus != null) {
                            if (mutableState.value is TerminalSessionState.Closed) return@launch
                            mutableState.value = when {
                                handshakeStatus == 401 && !reattaching && authType == AuthType.PASSWORD ->
                                    TerminalSessionState.Needs2Fa(invalidCode = codeProvided)
                                else -> protocol.classifyAuthFailure(
                                    handshakeStatus, "", null, reattaching,
                                    invalidCode = !reattaching && codeProvided,
                                )
                            }
                            return@launch
                        }
                    } finally {
                        headers.clear()
                    }

                    if (closing.get() || mutableState.value is TerminalSessionState.Closed) return@launch
                    if (requestId == null) {
                        mutableState.value = TerminalSessionState.Failed(FailureReason.CONNECTION_FAILED)
                        return@launch
                    }
                    // One deadline covers all retries, including a stalled handshake or missing ready.
                    if (expiry == null) {
                        val connectionJob = coroutineContext[Job]!!
                        expiry = launch {
                            delay(300_000L)
                            connectionJob.cancel()
                        }
                    }
                    mutableState.value = TerminalSessionState.Reconnecting(++attempt)
                    delay(minOf(1_500L shl (attempt - 1).coerceAtMost(4), 20_000L))
                }
            } finally {
                expiry?.cancel()
                if (!isActive && !closing.get() && mutableState.value !is TerminalSessionState.Closed) {
                    mutableState.value = TerminalSessionState.Closed(ClosedReason.SESSION_EXPIRED)
                }
            }
        }
        // Also runs if close() cancels the worker before its first dispatch.
        worker!!.invokeOnCompletion {
            headers.clear()
            finish()
        }
    }

    private suspend fun runSocket(socket: DefaultClientWebSocketSession) = coroutineScope {
        socketOpen = true
        mutableState.value = TerminalSessionState.WaitingForAgent
        val heartbeat = launch {
            while (isActive) {
                delay(25_000L)
                socket.send(Frame.Text(protocol.encodeHeartbeat()))
            }
        }
        val writer = launch {
            for (item in outbound) {
                when (item) {
                    is OutboundFrame.Stdin -> socket.send(Frame.Binary(true, item.bytes))
                    is OutboundFrame.Resize -> if (item === size) sendSize(socket, item)
                    OutboundFrame.Terminate -> {
                        socket.send(Frame.Text(protocol.encodeTerminate()))
                        socket.flush()
                        terminated.complete(Unit)
                        break
                    }
                }
            }
        }
        try {
            for (frame in socket.incoming) {
                when (frame) {
                    is Frame.Binary -> outputChannel.send(frame.data)
                    is Frame.Text -> when (val control = protocol.parseControlFrame(frame.readText())) {
                        is TerminalControlFrame.Assigned -> requestId = control.requestId
                        TerminalControlFrame.Ready -> {
                            expiry?.cancel()
                            expiry = null
                            attempt = 0
                            mutableState.value = TerminalSessionState.Connected
                            sendSize(socket, size)
                        }
                        TerminalControlFrame.Abort ->
                            mutableState.value = TerminalSessionState.Reconnecting(0)
                        TerminalControlFrame.Terminate -> {
                            mutableState.value = TerminalSessionState.Closed(ClosedReason.REMOTE_TERMINATED)
                            socket.close()
                            break
                        }
                        is TerminalControlFrame.LegacyOutput -> outputChannel.send(control.text.encodeToByteArray())
                        TerminalControlFrame.Heartbeat, TerminalControlFrame.Meta,
                        is TerminalControlFrame.Unknown -> Unit
                    }
                    else -> Unit
                }
            }
            val reason = withTimeoutOrNull(500L) { socket.closeReason.await() }
            Log.w("VigilTerminal", "WS loop exited closeCode=${reason?.code} hasRequestId=${requestId != null} state=${mutableState.value.javaClass.simpleName}")
        } finally {
            socketOpen = false
            writer.cancel()
            heartbeat.cancel()
        }
    }

    private suspend fun sendSize(socket: DefaultClientWebSocketSession, value: OutboundFrame.Resize) {
        socket.send(Frame.Text(protocol.encodeResize(value.cols, value.rows)))
    }

    private fun parseHandshakeStatus(error: Throwable): Int? {
        var cur: Throwable? = error
        repeat(4) {
            if (cur == null) return null
            if (cur is java.net.ProtocolException || cur is io.ktor.client.plugins.websocket.WebSocketException) {
                val match = Regex("""(?:was\s+'?|HTTP[/ ]\d?(?:\.\d)?\s+)([45]\d\d)\b""").find(cur.message.orEmpty())
                if (match != null) return match.groupValues[1].toIntOrNull()
            }
            cur = cur.cause
        }
        return null
    }

    override fun sendInput(bytes: ByteArray) {
        if (closing.get() || !socketOpen) return
        outbound.trySend(OutboundFrame.Stdin(bytes.copyOf()))
    }

    override fun sendText(text: String) = sendInput(text.encodeToByteArray())

    override fun resize(cols: Int, rows: Int) {
        val latest = OutboundFrame.Resize(cols, rows)
        size = latest
        if (socketOpen && !closing.get()) {
            outbound.trySend(latest)
        }
    }

    override suspend fun close() {
        val job = worker ?: return
        withContext(NonCancellable) {
            if (closing.compareAndSet(false, true)) {
                if (socketOpen) {
                    withTimeoutOrNull(1_000L) {
                        try {
                            outbound.send(OutboundFrame.Terminate)
                            terminated.await()
                        } catch (_: ClosedSendChannelException) {
                            // The socket finished during close.
                        } catch (_: kotlinx.coroutines.CancellationException) {
                            currentCoroutineContext().ensureActive()
                        }
                    }
                }
                job.cancelAndJoin()
                when (mutableState.value) {
                    TerminalSessionState.Connecting, TerminalSessionState.WaitingForAgent,
                    TerminalSessionState.Connected, is TerminalSessionState.Reconnecting ->
                        mutableState.value = TerminalSessionState.Closed(ClosedReason.LOCAL_CLOSED)
                    else -> Unit
                }
            } else {
                job.join()
            }
        }
    }
}
