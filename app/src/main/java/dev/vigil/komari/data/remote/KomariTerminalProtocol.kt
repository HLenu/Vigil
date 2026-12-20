package dev.vigil.komari.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder

sealed interface TerminalControlFrame {
    data class Assigned(val requestId: String) : TerminalControlFrame
    data object Ready : TerminalControlFrame
    data object Abort : TerminalControlFrame
    data object Terminate : TerminalControlFrame
    data object Heartbeat : TerminalControlFrame
    data object Meta : TerminalControlFrame
    data class Unknown(val type: String) : TerminalControlFrame
    data class LegacyOutput(val text: String) : TerminalControlFrame
}

object KomariTerminalProtocol {
    internal fun buildTerminalEndpoint(baseUrl: String, uuid: String): KomariWebSocketEndpoint {
        val segment = uuid.trim()
        require(segment.isNotBlank() && segment != "." && segment != "..")
        require(segment.none { it == '/' || it == '\\' || it.isISOControl() })
        val encoded = URLEncoder.encode(segment, "UTF-8")
            .replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
        val endpoint = buildKomariWebSocketEndpoint(baseUrl, "/api/admin/client/$encoded/terminal")
        require(endpoint.isSecure) { "Terminal requires HTTPS" }
        return endpoint
    }

    fun buildTerminalHeaders(requestId: String?, twoFaCode: String?): Map<String, String> =
        if (requestId == null && !twoFaCode.isNullOrBlank()) {
            mapOf("X-2FA-Code" to twoFaCode)
        } else {
            emptyMap()
        }

    fun buildTerminalQueryParams(clientId: String, requestId: String?): Map<String, String> =
        buildMap {
            put("shell_integration", "0")
            put("client_id", clientId)
            if (requestId != null) put("request_id", requestId)
        }

    fun encodeResize(cols: Int, rows: Int): String =
        """{"type":"resize","cols":${cols.coerceIn(10, 500)},"rows":${rows.coerceIn(3, 300)}}"""

    fun encodeHeartbeat(): String = """{"type":"heartbeat"}"""

    fun encodeTerminate(): String = """{"type":"terminate"}"""

    fun parseControlFrame(text: String): TerminalControlFrame {
        val message = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        val type = message?.nonBlankString("type") ?: return TerminalControlFrame.LegacyOutput(text)
        return when (type) {
            "assigned" -> message.nonBlankString("request_id")?.let { TerminalControlFrame.Assigned(it) }
                ?: TerminalControlFrame.Unknown(type)
            "ready" -> TerminalControlFrame.Ready
            "abort" -> TerminalControlFrame.Abort
            "terminate" -> TerminalControlFrame.Terminate
            "heartbeat" -> TerminalControlFrame.Heartbeat
            "meta" -> TerminalControlFrame.Meta
            else -> TerminalControlFrame.Unknown(type)
        }
    }

    private fun JsonObject.nonBlankString(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    fun classifyAuthFailure(
        statusCode: Int,
        body: String = "",
        retryAfter: String? = null,
        reattaching: Boolean = false,
        invalidCode: Boolean = false,
    ): TerminalSessionState = when (statusCode) {
        401 -> if (twoFaMarkers.any { body.contains(it, ignoreCase = true) }) {
            TerminalSessionState.Needs2Fa(invalidCode)
        } else {
            TerminalSessionState.Failed(FailureReason.UNAUTHORIZED, statusCode)
        }
        403 -> TerminalSessionState.Failed(FailureReason.FORBIDDEN, statusCode)
        404 -> if (reattaching) {
            TerminalSessionState.Closed(ClosedReason.SESSION_EXPIRED)
        } else {
            TerminalSessionState.Failed(FailureReason.NOT_FOUND, statusCode)
        }
        429 -> TerminalSessionState.RateLimited(
            retryAfter?.trim()?.toIntOrNull()?.takeIf { it >= 0 } ?: 30,
        )
        else -> TerminalSessionState.Failed(FailureReason.HTTP_ERROR, statusCode)
    }

    private val twoFaMarkers = listOf("2fa", "two-factor", "two factor", "totp", "otp")
}
