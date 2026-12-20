package dev.vigil.komari

import dev.vigil.komari.data.remote.ClosedReason
import dev.vigil.komari.data.remote.FailureReason
import dev.vigil.komari.data.remote.KomariTerminalProtocol as Protocol
import dev.vigil.komari.data.remote.TerminalControlFrame as Control
import dev.vigil.komari.data.remote.TerminalSessionState as State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KomariTerminalProtocolTest {
    private val baseUrl = "https://panel.example"

    @Test
    fun httpsEndpointUsesSecureDefaults() {
        val endpoint = Protocol.buildTerminalEndpoint(baseUrl, "node-1")
        assertTrue(endpoint.isSecure)
        assertEquals("panel.example", endpoint.host)
        assertEquals(443, endpoint.port)
        assertEquals(baseUrl, endpoint.origin)
        assertEquals("/api/admin/client/node-1/terminal", endpoint.path)
    }

    @Test
    fun preservesProxyPrefixAndCustomPort() {
        val endpoint = Protocol.buildTerminalEndpoint("$baseUrl:8443/komari/", "node")
        assertEquals(8443, endpoint.port)
        assertEquals("$baseUrl:8443", endpoint.origin)
        assertEquals("/komari/api/admin/client/node/terminal", endpoint.path)
    }

    @Test
    fun bracketsIpv6ExactlyOnce() {
        val endpoint = Protocol.buildTerminalEndpoint("https://[2001:db8::1]:9443", "node")
        assertEquals("https://[2001:db8::1]:9443", endpoint.origin)
        assertEquals("wss://[2001:db8::1]:9443/api/admin/client/node/terminal", endpoint.displayUrl)
    }

    @Test
    fun encodesUuidAsOneUtf8Segment() {
        val endpoint = Protocol.buildTerminalEndpoint(baseUrl, "a b+?#%*~中")
        assertEquals("/api/admin/client/a%20b%2B%3F%23%25%2A~%E4%B8%AD/terminal", endpoint.path)
        assertEquals(
            "/api/admin/client/%252F/terminal",
            Protocol.buildTerminalEndpoint(baseUrl, "%2F").path,
        )
    }

    @Test
    fun rejectsInsecureOrUnsupportedSchemes() {
        for (scheme in listOf("http", "ws", "wss", "ftp")) {
            assertThrows(IllegalArgumentException::class.java) {
                Protocol.buildTerminalEndpoint("$scheme://panel.example", "node")
            }
        }
    }

    @Test
    fun rejectsEmptyAndUnsafeSegments() {
        for (uuid in listOf("", " \t", ".", " .. ", "../node", "a/b", "a\\b", "a\nb")) {
            assertThrows(IllegalArgumentException::class.java) {
                Protocol.buildTerminalEndpoint(baseUrl, uuid)
            }
        }
    }

    @Test
    fun newSessionSendsCodeOnlyInHeader() {
        assertEquals(mapOf("X-2FA-Code" to "012345"), Protocol.buildTerminalHeaders(null, "012345"))
        assertEquals(
            mapOf("shell_integration" to "0", "client_id" to "client"),
            Protocol.buildTerminalQueryParams("client", null),
        )
        for (code in listOf(null, "", "  ")) {
            assertTrue(Protocol.buildTerminalHeaders(null, code).isEmpty())
        }
    }

    @Test
    fun reattachOmitsCodeAndAddsRequestId() {
        assertTrue(Protocol.buildTerminalHeaders("session", "012345").isEmpty())
        assertEquals(
            mapOf("shell_integration" to "0", "client_id" to "client", "request_id" to "session"),
            Protocol.buildTerminalQueryParams("client", "session"),
        )
    }

    @Test
    fun resizeClampsEachDimensionIndependently() {
        assertEquals("""{"type":"resize","cols":80,"rows":24}""", Protocol.encodeResize(80, 24))
        assertEquals("""{"type":"resize","cols":10,"rows":300}""", Protocol.encodeResize(-1, 301))
        assertEquals("""{"type":"resize","cols":500,"rows":3}""", Protocol.encodeResize(501, 0))
        assertEquals("""{"type":"resize","cols":10,"rows":3}""", Protocol.encodeResize(10, 3))
        assertEquals("""{"type":"resize","cols":500,"rows":300}""", Protocol.encodeResize(500, 300))
    }

    @Test
    fun simpleOutboundFramesAreExact() {
        assertEquals("""{"type":"heartbeat"}""", Protocol.encodeHeartbeat())
        assertEquals("""{"type":"terminate"}""", Protocol.encodeTerminate())
    }

    @Test
    fun parsesAssignedAndIgnoresInvalidIds() {
        assertEquals(
            Control.Assigned("session"),
            Protocol.parseControlFrame("""{"type":"assigned","request_id":"session"}"""),
        )
        for (id in listOf("null", "42", "\"\"", "\"  \"")) {
            assertEquals(
                Control.Unknown("assigned"),
                Protocol.parseControlFrame("""{"type":"assigned","request_id":$id}"""),
            )
        }
    }

    @Test
    fun recognizesSimpleControlsAndKeepsUnknownTypesOutOfOutput() {
        val controls = mapOf(
            "ready" to Control.Ready,
            "abort" to Control.Abort,
            "terminate" to Control.Terminate,
            "heartbeat" to Control.Heartbeat,
            "meta" to Control.Meta,
            "foo_bar" to Control.Unknown("foo_bar"),
        )
        for ((type, expected) in controls) {
            assertEquals(expected, Protocol.parseControlFrame("""{"type":"$type","extra":true}"""))
        }
    }

    @Test
    fun legacyOutputPreservesOriginalText() {
        for (text in listOf(
            "", "  ", "\r\n", "shell $ ", "{broken", """{"type":"ready" """,
            "null", "[]", "{}", """{"value":1}""", """{"type":"  "}""",
            """{"type":null}""", """{"type":123}""", """{"type":{}}""",
        )) {
            assertEquals(Control.LegacyOutput(text), Protocol.parseControlFrame(text))
        }
    }

    @Test
    fun distinguishesMissingAndInvalidCodesForAllMarkers() {
        for (marker in listOf("2FA", "Two-Factor", "TWO FACTOR", "Totp", "OTP")) {
            val body = """{"error":"$marker required"}"""
            assertEquals(State.Needs2Fa(false), Protocol.classifyAuthFailure(401, body))
            assertEquals(State.Needs2Fa(true), Protocol.classifyAuthFailure(401, body, invalidCode = true))
        }
    }

    @Test
    fun mapsHttpErrorsAndKeepsStatus() {
        for ((status, reason) in mapOf(
            400 to FailureReason.HTTP_ERROR,
            401 to FailureReason.UNAUTHORIZED,
            403 to FailureReason.FORBIDDEN,
            404 to FailureReason.NOT_FOUND,
            500 to FailureReason.HTTP_ERROR,
            599 to FailureReason.HTTP_ERROR,
        )) {
            assertEquals(State.Failed(reason, status), Protocol.classifyAuthFailure(status, "denied"))
        }
        assertEquals(
            State.Closed(ClosedReason.SESSION_EXPIRED),
            Protocol.classifyAuthFailure(404, reattaching = true),
        )
    }

    @Test
    fun rateLimitAcceptsNonnegativeSecondsAndDefaultsToThirty() {
        assertEquals(State.RateLimited(42), Protocol.classifyAuthFailure(429, retryAfter = "42"))
        assertEquals(State.RateLimited(0), Protocol.classifyAuthFailure(429, retryAfter = "0"))
        for (value in listOf(null, "", "-1", "later", "1.5", "999999999999")) {
            assertEquals(State.RateLimited(30), Protocol.classifyAuthFailure(429, retryAfter = value))
        }
    }
}
