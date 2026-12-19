package dev.vigil.komari.data.remote

import android.util.Log
import dev.vigil.komari.BuildConfig
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.model.PanelCapabilities
import dev.vigil.komari.domain.repository.ProbeResult
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

sealed class LoginResult {
    data class Success(val sessionToken: String) : LoginResult()
    data class Requires2FA(val message: String) : LoginResult()
    data class Error(val message: String) : LoginResult()
}

sealed interface SessionCheckResult {
    data object Valid : SessionCheckResult
    data object Invalid : SessionCheckResult
    data class TransientError(val message: String) : SessionCheckResult
}

/**
 * Komari authentication and capability probing service.
 * Never logs response bodies, passwords, API keys, or session tokens.
 */
class KomariAuthService(private val httpClient: HttpClient) {

    companion object {
        private const val TAG = "VigilAuth"
        private val USER_AGENT = "Vigil/${BuildConfig.VERSION_NAME}"
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Probes /api/version and /api/public to discover server version, privacy mode,
     * and retention window before asking the user to authenticate.
     */
    suspend fun probePanel(baseUrl: String): ProbeResult {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val wsValid = runCatching { buildKomariWebSocketEndpoint(cleanUrl, "/api/rpc2") }.isSuccess
        if (!wsValid) {
            return ProbeResult.Error("无效的面板地址")
        }
        val isHttps = cleanUrl.startsWith("https://", ignoreCase = true)

        return try {
            val versionResp = httpClient.get("$cleanUrl/api/version") {
                header("User-Agent", USER_AGENT)
            }
            if (versionResp.status.value !in 200..299) {
                return ProbeResult.Error("无法探测版本 (HTTP ${versionResp.status.value})")
            }
            val versionRoot = json.parseToJsonElement(versionResp.bodyAsText()).jsonObject
            val versionObj = unwrapDataObject(versionRoot)
            val version = versionObj["version"]?.jsonPrimitive?.contentOrNull.orEmpty()

            val publicResp = httpClient.get("$cleanUrl/api/public") {
                header("User-Agent", USER_AGENT)
            }
            val publicObj = if (publicResp.status.value in 200..299) {
                runCatching {
                    unwrapDataObject(json.parseToJsonElement(publicResp.bodyAsText()).jsonObject)
                }.getOrElse { JsonObject(emptyMap()) }
            } else {
                JsonObject(emptyMap())
            }

            val privateSite = publicObj["private_site"]?.jsonPrimitive?.booleanOrNull ?: false
            val corsCheck = publicObj["cors_origin_check_enabled"]?.jsonPrimitive?.booleanOrNull ?: false
            val recordEnabled = publicObj["record_enabled"]?.jsonPrimitive?.booleanOrNull ?: true
            val loadHours = publicObj["record_preserve_time"]?.jsonPrimitive?.intOrNull ?: 24
            val pingHours = publicObj["ping_record_preserve_time"]?.jsonPrimitive?.intOrNull ?: 24
            val siteName = publicObj["sitename"]?.jsonPrimitive?.contentOrNull.orEmpty()

            ProbeResult.Success(
                PanelCapabilities(
                    komariVersion = version,
                    siteName = siteName,
                    isHttps = isHttps,
                    wsEndpointValid = wsValid,
                    privateSite = privateSite,
                    corsOriginCheckEnabled = corsCheck,
                    recordEnabled = recordEnabled,
                    loadPreserveHours = loadHours.coerceAtLeast(1),
                    pingPreserveHours = pingHours.coerceAtLeast(1),
                    probedAtMs = System.currentTimeMillis(),
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Probe failed: ${e.javaClass.simpleName}")
            ProbeResult.Error(e.message ?: "无法连接到面板")
        }
    }

    suspend fun login(
        baseUrl: String,
        username: String,
        password: String,
        twoFaCode: String? = null,
    ): LoginResult {
        val url = baseUrl.trimEnd('/') + "/api/login"
        val requestBody = buildJsonObject {
            put("username", username)
            put("password", password)
            if (!twoFaCode.isNullOrBlank()) {
                put("2fa_code", twoFaCode)
            }
        }

        return try {
            val response = httpClient.post(url) {
                contentType(ContentType.Application.Json)
                header("User-Agent", USER_AGENT)
                setBody(requestBody.toString())
            }

            val setCookieHeaders = response.headers.getAll("Set-Cookie") ?: emptyList()
            val sessionToken = extractSessionToken(setCookieHeaders)

            if (sessionToken != null && response.status.value in 200..299) {
                Log.d(TAG, "Login succeeded")
                LoginResult.Success(sessionToken)
            } else {
                val statusCode = response.status.value
                val responseText = response.bodyAsText()
                val parsedMessage = runCatching {
                    val obj = json.parseToJsonElement(responseText).jsonObject
                    obj["message"]?.jsonPrimitive?.contentOrNull
                        ?: obj["error"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                val msg = (parsedMessage ?: responseText).trim().take(160)
                Log.w(TAG, "Login failed with HTTP $statusCode")

                val is2faPrompt = msg.contains("2fa", ignoreCase = true) ||
                    msg.contains("two-factor", ignoreCase = true) ||
                    msg.contains("two factor", ignoreCase = true) ||
                    msg.contains("totp", ignoreCase = true) ||
                    msg.contains("otp", ignoreCase = true) ||
                    msg.contains("两步验证", ignoreCase = true) ||
                    msg.contains("验证码", ignoreCase = true)

                when {
                    is2faPrompt && twoFaCode.isNullOrBlank() -> LoginResult.Requires2FA("需要输入两步验证码")
                    is2faPrompt -> LoginResult.Error("两步验证码无效或已过期")
                    else -> LoginResult.Error("登录失败 (HTTP $statusCode)${if (msg.isNotBlank()) ": $msg" else ""}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Login error: ${e.javaClass.simpleName}")
            LoginResult.Error("登录失败: ${e.message}")
        }
    }

    suspend fun validateApiKey(baseUrl: String, apiKey: String): Boolean {
        return try {
            val url = baseUrl.trimEnd('/') + "/api/rpc2"
            val rpcRequest = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "common:getVersion")
                put("id", 1)
            }
            val response = httpClient.post(url) {
                contentType(ContentType.Application.Json)
                applyAuth(apiKey, AuthType.API_KEY)
                header("User-Agent", USER_AGENT)
                setBody(rpcRequest.toString())
            }
            if (response.status.value !in 200..299) return false
            val parsed = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val result = parsed["result"]?.jsonObject
            val version = result?.get("version")?.jsonPrimitive?.contentOrNull
            !version.isNullOrBlank()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "API key validation error: ${e.javaClass.simpleName}")
            false
        }
    }

    suspend fun checkSession(baseUrl: String, sessionToken: String): SessionCheckResult {
        return try {
            val url = baseUrl.trimEnd('/') + "/api/rpc2"
            val rpcRequest = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "common:getMe")
                put("id", 1)
            }
            val response = httpClient.post(url) {
                contentType(ContentType.Application.Json)
                applyAuth(sessionToken, AuthType.PASSWORD)
                header("User-Agent", USER_AGENT)
                setBody(rpcRequest.toString())
            }
            val status = response.status.value
            if (status == 401 || status == 403) return SessionCheckResult.Invalid
            if (status !in 200..299) return SessionCheckResult.TransientError("HTTP $status")

            val parsed = json.parseToJsonElement(response.bodyAsText()).jsonObject
            val result = parsed["result"]?.jsonObject
            val loggedIn = result?.get("logged_in")?.jsonPrimitive?.booleanOrNull
            val username = result?.get("username")?.jsonPrimitive?.contentOrNull
            if (loggedIn == true && username != "Guest") {
                SessionCheckResult.Valid
            } else {
                SessionCheckResult.Invalid
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SessionCheckResult.TransientError(e.message ?: "network error")
        }
    }

    suspend fun logout(baseUrl: String, sessionToken: String) {
        try {
            val url = baseUrl.trimEnd('/') + "/api/logout"
            httpClient.post(url) {
                applyAuth(sessionToken, AuthType.PASSWORD)
                header("User-Agent", USER_AGENT)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Logout error: ${e.javaClass.simpleName}")
        }
    }

    private fun unwrapDataObject(root: JsonObject): JsonObject =
        (root["data"] as? JsonObject) ?: root

    private fun extractSessionToken(setCookieHeaders: List<String>): String? {
        for (header in setCookieHeaders) {
            val parts = header.split(";").map { it.trim() }
            for (part in parts) {
                if (part.startsWith("$SESSION_COOKIE_NAME=")) {
                    val token = part.removePrefix("$SESSION_COOKIE_NAME=")
                    if (token.isNotBlank()) return token
                }
            }
        }
        return null
    }
}
