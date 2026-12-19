package dev.vigil.komari.data.remote

import android.util.Log
import dev.vigil.komari.BuildConfig
import dev.vigil.komari.data.remote.dto.LoadRecordsResponseDto
import dev.vigil.komari.data.remote.dto.ManagedClientSummaryDto
import dev.vigil.komari.data.remote.dto.NodeInfoDto
import dev.vigil.komari.data.remote.dto.NodeStatusDto
import dev.vigil.komari.data.remote.dto.PingRecordsResponseDto
import dev.vigil.komari.data.remote.dto.RecentStatusItemDto
import dev.vigil.komari.domain.model.AuthType
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class KomariRpcService(private val httpClient: HttpClient) {

    companion object {
        private const val TAG = "VigilRpc"
        private val USER_AGENT = "Vigil/${BuildConfig.VERSION_NAME}"
        const val WS_POLL_INTERVAL_MS = 3_000L
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun getNodes(
        baseUrl: String,
        sessionToken: String,
        authType: AuthType = AuthType.PASSWORD,
    ): Map<String, NodeInfoDto> {
        val envelope = callRpcHttp(baseUrl, sessionToken, "common:getNodes", authType = authType)
        return decodeOptionalRpcResult(
            envelope,
            MapSerializer(String.serializer(), NodeInfoDto.serializer()),
            emptyMap(),
        )
    }

    suspend fun getNodesLatestStatus(
        baseUrl: String,
        sessionToken: String,
        authType: AuthType = AuthType.PASSWORD,
    ): Map<String, NodeStatusDto> {
        val envelope = callRpcHttp(baseUrl, sessionToken, "common:getNodesLatestStatus", authType = authType)
        return decodeOptionalRpcResult(
            envelope,
            MapSerializer(String.serializer(), NodeStatusDto.serializer()),
            emptyMap(),
        )
    }

    suspend fun getVersion(
        baseUrl: String,
        sessionToken: String,
        authType: AuthType = AuthType.PASSWORD,
    ): String {
        val envelope = callRpcHttp(baseUrl, sessionToken, "common:getVersion", authType = authType)
        val result = decodeRpcResult(envelope, RpcVersionResult.serializer())
        return result.version.ifBlank { throw RpcException(-1, "Invalid version response") }
    }

    suspend fun getNodeRecentStatus(
        baseUrl: String,
        sessionToken: String,
        uuid: String,
        authType: AuthType = AuthType.PASSWORD,
    ): List<RecentStatusItemDto> {
        val url = baseUrl.trimEnd('/') + "/api/recent/$uuid"
        val response = httpClient.get(url) {
            applyAuth(sessionToken, authType)
            header("User-Agent", USER_AGENT)
        }
        if (response.status.value !in 200..299) return emptyList()
        return json.decodeFromString(RecentStatusResponse.serializer(), response.bodyAsText()).data
    }

    suspend fun getLoadRecords(
        baseUrl: String,
        sessionToken: String,
        uuid: String,
        hours: Int,
        authType: AuthType = AuthType.PASSWORD,
        loadType: String? = null,
        windowEndMs: Long? = null,
    ): LoadRecordsResponseDto {
        val params = buildJsonObject {
            put("uuid", uuid)
            put("type", "load")
            if (windowEndMs != null) {
                put("start", Instant.ofEpochMilli(windowEndMs - hours * 3_600_000L).toString())
                put("end", Instant.ofEpochMilli(windowEndMs).toString())
            }
            put("hours", hours)
            if (!loadType.isNullOrBlank()) put("load_type", loadType)
        }
        val envelope = callRpcHttp(baseUrl, sessionToken, "common:getRecords", params, authType)
        return decodeOptionalRpcResult(
            envelope,
            LoadRecordsResponseDto.serializer(),
            LoadRecordsResponseDto(),
        )
    }

    suspend fun getPingRecords(
        baseUrl: String,
        sessionToken: String,
        uuid: String,
        hours: Int,
        authType: AuthType = AuthType.PASSWORD,
        windowEndMs: Long? = null,
    ): PingRecordsResponseDto {
        val params = buildJsonObject {
            put("uuid", uuid)
            put("type", "ping")
            if (windowEndMs != null) {
                put("start", Instant.ofEpochMilli(windowEndMs - hours * 3_600_000L).toString())
                put("end", Instant.ofEpochMilli(windowEndMs).toString())
            }
            put("hours", hours)
        }
        val envelope = callRpcHttp(baseUrl, sessionToken, "common:getRecords", params, authType)
        return decodeOptionalRpcResult(
            envelope,
            PingRecordsResponseDto.serializer(),
            PingRecordsResponseDto(),
        )
    }

    /**
     * Optional capability probe + enrichment (ipv4/ipv6/agentVersion/publicRemark).
     * Returns null when the account lacks admin permission.
     */
    suspend fun fetchAdminClientsIfAllowed(
        baseUrl: String,
        sessionToken: String,
        authType: AuthType,
    ): List<ManagedClientSummaryDto>? {
        if (authType == AuthType.GUEST) return null
        return try {
            val url = baseUrl.trimEnd('/') + "/api/admin/client/list"
            val response = httpClient.get(url) {
                applyAuth(sessionToken, authType)
                header("User-Agent", USER_AGENT)
            }
            if (response.status.value !in 200..299) return null
            val element = json.parseToJsonElement(response.bodyAsText())
            val array = when (element) {
                is JsonArray -> element
                is JsonObject -> element["data"] as? JsonArray
                else -> null
            } ?: return null
            json.decodeFromJsonElement(ListSerializer(ManagedClientSummaryDto.serializer()), array)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    sealed interface KomariWsEvent {
        data class Status(val statusMap: Map<String, NodeStatusDto>) : KomariWsEvent
    }

    fun observeNodesLatestStatus(
        baseUrl: String,
        sessionToken: String,
        authType: AuthType = AuthType.PASSWORD,
        pollIntervalMs: Long = WS_POLL_INTERVAL_MS,
    ): Flow<KomariWsEvent> = channelFlow {
        val endpoint = buildKomariWebSocketEndpoint(baseUrl, "/api/rpc2")
        val safeIntervalMs = pollIntervalMs.coerceAtLeast(1_500L)
        var requestId = 1

        val wsBlock: suspend DefaultClientWebSocketSession.() -> Unit = {
            while (isActive && !isClosedForSend) {
                val reqStatusId = requestId++
                val rpcRequest = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", "common:getNodesLatestStatus")
                    put("id", reqStatusId)
                }
                send(Frame.Text(rpcRequest.toString()))

                var matched = false
                while (!matched && isActive) {
                    val frame = withTimeoutOrNull(10_000) { incoming.receive() } ?: break
                    if (frame is Frame.Text) {
                        try {
                            val envelope = decodeRpcEnvelope(frame.readText())
                            if (rpcEnvelopeId(envelope) == reqStatusId.toString()) {
                                val statusMap = decodeOptionalRpcResult(
                                    envelope,
                                    MapSerializer(String.serializer(), NodeStatusDto.serializer()),
                                    emptyMap(),
                                )
                                if (statusMap.isNotEmpty()) {
                                    send(KomariWsEvent.Status(statusMap))
                                }
                                matched = true
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "WS frame parse error: ${e.javaClass.simpleName}")
                        }
                    }
                }
                delay(safeIntervalMs)
            }
        }

        httpClient.runKomariWebSocketLifecycle(
            endpoint = endpoint,
            sessionToken = sessionToken,
            authType = authType,
            loggerTag = TAG,
            reconnectDelayMs = 5_000L,
            maxReconnectDelayMs = 30_000L,
            reconnectJitterMs = 1_000L,
            reconnectOnNormalClose = true,
            block = wsBlock,
        )
    }

    private suspend fun callRpcHttp(
        baseUrl: String,
        sessionToken: String,
        method: String,
        params: JsonObject? = null,
        authType: AuthType = AuthType.PASSWORD,
    ): RpcEnvelope {
        val url = baseUrl.trimEnd('/') + "/api/rpc2"
        val requestBody = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            if (params != null) put("params", params)
            put("id", 1)
        }
        val response = httpClient.post(url) {
            contentType(ContentType.Application.Json)
            applyAuth(sessionToken, authType)
            header("User-Agent", USER_AGENT)
            setBody(requestBody.toString())
        }
        if (response.status.value == 401 || response.status.value == 403) {
            throw RpcException(response.status.value, "Unauthorized (${response.status.value})")
        }
        if (response.status.value !in 200..299) {
            throw RpcException(response.status.value, "HTTP ${response.status.value}")
        }
        return decodeRpcEnvelope(response.bodyAsText())
    }

    private fun decodeRpcEnvelope(rawText: String): RpcEnvelope =
        json.decodeFromString(RpcEnvelope.serializer(), rawText)

    private fun rpcEnvelopeId(envelope: RpcEnvelope): String? =
        envelope.id?.jsonPrimitive?.contentOrNull

    private fun ensureNoRpcError(envelope: RpcEnvelope) {
        val error = envelope.error ?: return
        throw RpcException(error.code ?: -1, error.message ?: "Unknown RPC error")
    }

    private fun <T> decodeRpcResult(envelope: RpcEnvelope, serializer: KSerializer<T>): T {
        ensureNoRpcError(envelope)
        val result = envelope.result ?: throw RpcException(-1, "Missing RPC result")
        return json.decodeFromJsonElement(serializer, result)
    }

    private fun <T> decodeOptionalRpcResult(
        envelope: RpcEnvelope,
        serializer: KSerializer<T>,
        defaultValue: T,
    ): T {
        ensureNoRpcError(envelope)
        val result = envelope.result ?: return defaultValue
        return json.decodeFromJsonElement(serializer, result)
    }
}

@Serializable
private data class RpcEnvelope(
    val jsonrpc: String? = null,
    val id: JsonElement? = null,
    val result: JsonElement? = null,
    val error: RpcErrorPayload? = null,
)

@Serializable
private data class RpcErrorPayload(
    val code: Int? = null,
    val message: String? = null,
)

@Serializable
private data class RpcVersionResult(val version: String = "")

@Serializable
private data class RecentStatusResponse(val data: List<RecentStatusItemDto> = emptyList())

class RpcException(val code: Int, override val message: String) :
    Exception("RPC Error [$code]: $message")
