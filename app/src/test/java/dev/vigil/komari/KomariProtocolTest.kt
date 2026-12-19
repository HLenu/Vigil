package dev.vigil.komari

import dev.vigil.komari.data.repository.PanelRepositoryImpl
import dev.vigil.komari.data.remote.KomariAuthService
import dev.vigil.komari.data.remote.KomariRpcService
import dev.vigil.komari.data.remote.LoginResult
import dev.vigil.komari.data.remote.RpcException
import dev.vigil.komari.data.remote.SessionCheckResult
import dev.vigil.komari.data.remote.buildAuthHeader
import dev.vigil.komari.data.remote.buildKomariWebSocketEndpoint
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.repository.ProbeResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KomariProtocolTest {

    private fun mockHttpClient(handler: suspend (String, Map<String, String>) -> Triple<HttpStatusCode, String, Map<String, List<String>>>): HttpClient =
        HttpClient(MockEngine { request ->
            val hdrs = request.headers.entries().associate { it.key to it.value.joinToString(",") }
            val (status, body, respHeaders) = handler(request.url.encodedPath, hdrs)
            respond(
                content = body,
                status = status,
                headers = headersOf(
                    *respHeaders.entries.map { it.key to it.value }.toTypedArray(),
                    HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                ),
            )
        }) {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; isLenient = true })
            }
        }

    @Test
    fun authHeaders_respectAuthTypes() {
        assertNull(buildAuthHeader("", AuthType.PASSWORD))
        assertNull(buildAuthHeader("tok", AuthType.GUEST))
        val pw = buildAuthHeader("tok123", AuthType.PASSWORD)
        assertEquals("Cookie", pw?.name)
        assertEquals("session_token=tok123", pw?.value)
        val key = buildAuthHeader("ak_99", AuthType.API_KEY)
        assertEquals("Authorization", key?.name)
        assertEquals("Bearer ak_99", key?.value)
    }

    @Test
    fun wsEndpoint_handlesHttpsSubpathIpv6AndPorts() {
        val ep1 = buildKomariWebSocketEndpoint("https://status.example.com/sub/", "/api/rpc2")
        assertTrue(ep1.isSecure)
        assertEquals(443, ep1.port)
        assertEquals("/sub/api/rpc2", ep1.path)
        assertEquals("https://status.example.com", ep1.origin)

        val ep2 = buildKomariWebSocketEndpoint("http://[::1]:8080", "/api/rpc2")
        assertFalse(ep2.isSecure)
        assertEquals(8080, ep2.port)
        assertEquals("http://[::1]:8080", ep2.origin)

        val ep3 = buildKomariWebSocketEndpoint("https://status.example.com:443", "/api/rpc2")
        assertEquals("https://status.example.com", ep3.origin)
    }

    @Test
    fun probePanel_parsesWrappedAndFlatPayloads() = runTest {
        val client = mockHttpClient { path, _ ->
            when (path) {
                "/api/version" -> Triple(HttpStatusCode.OK, """{"data":{"version":"1.6.2"}}""", emptyMap())
                "/api/public" -> Triple(
                    HttpStatusCode.OK,
                    """{"data":{"private_site":true,"record_enabled":true,"record_preserve_time":24,"ping_record_preserve_time":48,"sitename":"Demo"}}""",
                    emptyMap(),
                )
                else -> Triple(HttpStatusCode.NotFound, "{}", emptyMap())
            }
        }
        val auth = KomariAuthService(client)
        val res = auth.probePanel("https://panel.example.com")
        assertTrue(res is ProbeResult.Success)
        val caps = (res as ProbeResult.Success).capabilities
        assertEquals("1.6.2", caps.komariVersion)
        assertTrue(caps.isSupported16x)
        assertTrue(caps.privateSite)
        assertEquals(24, caps.loadPreserveHours)
        assertEquals(48, caps.pingPreserveHours)
        assertEquals("Demo", caps.siteName)
    }

    @Test
    fun login_handlesSuccess2faPromptAndBadCode() = runTest {
        val okClient = mockHttpClient { _, _ ->
            Triple(
                HttpStatusCode.OK,
                """{"status":"ok"}""",
                mapOf("Set-Cookie" to listOf("session_token=abc_xyz; Path=/; HttpOnly")),
            )
        }
        assertEquals(
            LoginResult.Success("abc_xyz"),
            KomariAuthService(okClient).login("https://p.example", "admin", "pw"),
        )

        val need2faClient = mockHttpClient { _, _ ->
            Triple(HttpStatusCode.Unauthorized, """{"message":"2FA code required"}""", emptyMap())
        }
        assertTrue(KomariAuthService(need2faClient).login("https://p.example", "admin", "pw") is LoginResult.Requires2FA)
        assertTrue(KomariAuthService(need2faClient).login("https://p.example", "admin", "pw", "123456") is LoginResult.Error)
    }

    @Test
    fun checkSession_distinguishesInvalidAndTransientErrors() = runTest {
        val client500 = mockHttpClient { _, _ -> Triple(HttpStatusCode.InternalServerError, "err", emptyMap()) }
        assertTrue(KomariAuthService(client500).checkSession("https://p.example", "t") is SessionCheckResult.TransientError)

        val client401 = mockHttpClient { _, _ -> Triple(HttpStatusCode.Unauthorized, "{}", emptyMap()) }
        assertEquals(SessionCheckResult.Invalid, KomariAuthService(client401).checkSession("https://p.example", "t"))

        val clientGuest = mockHttpClient { _, _ ->
            Triple(HttpStatusCode.OK, """{"jsonrpc":"2.0","id":1,"result":{"logged_in":true,"username":"Guest"}}""", emptyMap())
        }
        assertEquals(SessionCheckResult.Invalid, KomariAuthService(clientGuest).checkSession("https://p.example", "t"))

        val clientValid = mockHttpClient { _, _ ->
            Triple(HttpStatusCode.OK, """{"jsonrpc":"2.0","id":1,"result":{"logged_in":true,"username":"admin"}}""", emptyMap())
        }
        assertEquals(SessionCheckResult.Valid, KomariAuthService(clientValid).checkSession("https://p.example", "t"))
    }

    @Test
    fun routeHistoryRequestsOneFixedUtcWindow() = runTest {
        val client = HttpClient(MockEngine { request ->
            val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            val params = body.getValue("params").jsonObject
            assertEquals("common:getRecords", body.getValue("method").jsonPrimitive.content)
            assertEquals("ping", params.getValue("type").jsonPrimitive.content)
            assertEquals("node-a", params.getValue("uuid").jsonPrimitive.content)
            assertEquals("2026-11-30T00:00:00Z", params.getValue("start").jsonPrimitive.content)
            assertEquals("2026-12-01T00:00:00Z", params.getValue("end").jsonPrimitive.content)
            respond("""{"id":1,"result":{"tasks":[{"id":7,"name":"example","total":1}],
                "records":[{"task_id":7,"time":"2026-11-30T23:00:00Z","value":0,"client":"node-a"}]}}""")
        }) {
            install(ContentNegotiation) { json() }
        }
        client.use {
            val result = KomariRpcService(it).getPingRecords(
                "https://panel.example", "", "node-a", 24, AuthType.GUEST,
                java.time.Instant.parse("2026-12-01T00:00:00Z").toEpochMilli(),
            )
            assertEquals(7, result.records.single().taskId)
            assertEquals(0.0, result.records.single().value, 0.0)
        }
    }

    @Test
    fun rpcService_decodesNullResultAndThrowsOnError() = runTest {
        val nullClient = mockHttpClient { _, _ ->
            Triple(HttpStatusCode.OK, """{"jsonrpc":"2.0","id":1,"result":null}""", emptyMap())
        }
        assertTrue(KomariRpcService(nullClient).getNodes("https://p.example", "t").isEmpty())

        val errClient = mockHttpClient { _, _ ->
            Triple(HttpStatusCode.OK, """{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"boom"}}""", emptyMap())
        }
        var caught: RpcException? = null
        try {
            KomariRpcService(errClient).getNodes("https://p.example", "t")
        } catch (e: RpcException) {
            caught = e
        }
        assertEquals(-32000, caught?.code)
    }

    @Test
    fun authIsExplicitPerRequestEvenOnSharedOrigins() = runTest {
        val headers = mutableListOf<Pair<String?, String?>>()
        val client = HttpClient(MockEngine { request ->
            headers += request.headers[HttpHeaders.Cookie] to request.headers[HttpHeaders.Authorization]
            respond("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        })
        val service = KomariRpcService(client)
        service.getNodes("https://panel.example.com/a", "token", AuthType.PASSWORD)
        service.getNodes("https://panel.example.com/a", "", AuthType.GUEST)
        service.getNodes("https://panel.example.com/b", "other", AuthType.API_KEY)
        service.getNodes("https://another.example.com", "ignored", AuthType.GUEST)
        assertEquals(listOf("session_token=token" to null, null to null, null to "Bearer other", null to null), headers)
        client.close()
    }

    @Test
    fun apiKeyNeedsAuthenticatedIdentity() = runTest {
        for ((body, expected) in listOf(
            """{"result":{"version":"1.6.2"}}""" to false,
            """{"result":{"logged_in":false,"username":"Guest"}}""" to false,
            """{"error":{"code":-32601}}""" to false,
            """{"result":{"logged_in":true,"username":"client","sso_type":"client"}}""" to false,
            """{"result":{"logged_in":true,"username":"api_key"}}""" to true,
        )) {
            val client = HttpClient(MockEngine { request ->
                assertEquals("/team/api/rpc2", request.url.encodedPath)
                val rpc = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                assertEquals("common:getMe", rpc.getValue("method").jsonPrimitive.content)
                assertEquals("Bearer test_key", request.headers[HttpHeaders.Authorization])
                assertNull(request.headers[HttpHeaders.Cookie])
                respond(body)
            })
            assertEquals(expected, KomariAuthService(client).validateApiKey("https://p.example/team", "test_key"))
            client.close()
        }
    }

    @Test
    fun invalidIdentityResponseDoesNotEraseStoredCredentials() = runTest {
        val client = mockHttpClient { _, _ -> Triple(HttpStatusCode.OK, """{"error":{"code":-32000}}""", emptyMap()) }
        assertTrue(KomariAuthService(client).checkSession("https://p.example", "t") is SessionCheckResult.TransientError)
        client.close()
    }

    @Test
    fun addressValidationPreservesProxyPathAndRejectsSecrets() {
        fun clean(s: String) = PanelRepositoryImpl.normalizeUrl(s)
        assertEquals("https://panel.example.com/team", clean(" PANEL.example.com:443/team/ "))
        assertEquals("https://[::1]:8443/edge", clean("https://[::1]:8443/edge/"))
        for (raw in listOf("ftp://p.example", "https://user:pw@p.example", "https://@p.example",
            "p.example?token=abc", "p.example#token", "p.example:70000", "p.example:", "/api",
            "https:///p.example", "https://", "p.example/path with space", "bad\\host", "")) {
            assertEquals(raw, "", clean(raw))
        }
    }
}
