package dev.vigil.komari.data.remote

import dev.vigil.komari.domain.model.AuthType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Injects auth header ONLY when request host + port match the active panel AND
 * caller did not already provide an explicit Authorization / session_token Cookie header.
 */
class SessionCookieInterceptor(private val sessionManager: SessionManager) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val sessionToken = sessionManager.getSessionToken()
        val activeBaseUrl = sessionManager.getBaseUrl()
        val authType = sessionManager.getAuthType() ?: AuthType.PASSWORD

        if (sessionToken.isNullOrBlank() || activeBaseUrl.isNullOrBlank()) {
            return chain.proceed(originalRequest)
        }

        val activeUrl = activeBaseUrl.toHttpUrlOrNull()
        val reqUrl = originalRequest.url
        if (activeUrl == null ||
            !activeUrl.host.equals(reqUrl.host, ignoreCase = true) ||
            activeUrl.port != reqUrl.port
        ) {
            return chain.proceed(originalRequest)
        }

        // Never inject existing panel credentials into public probe or new-login requests.
        val path = reqUrl.encodedPath.trimEnd('/')
        if (path.endsWith("/api/login") || path.endsWith("/api/version") || path.endsWith("/api/public")) {
            return chain.proceed(originalRequest)
        }

        if (!originalRequest.header("Authorization").isNullOrBlank() ||
            originalRequest.header("Cookie")?.contains("$SESSION_COOKIE_NAME=") == true
        ) {
            return chain.proceed(originalRequest)
        }

        val newRequest = when (authType) {
            AuthType.API_KEY -> {
                val authHeader = buildAuthHeader(sessionToken, authType)
                    ?: return chain.proceed(originalRequest)
                originalRequest.newBuilder()
                    .header(authHeader.name, authHeader.value)
                    .build()
            }
            AuthType.PASSWORD -> {
                val existingCookie = originalRequest.header("Cookie")
                val sessionCookie = buildSessionCookie(sessionToken)
                val fullCookie = if (existingCookie.isNullOrBlank()) {
                    sessionCookie
                } else {
                    "$existingCookie; $sessionCookie"
                }
                originalRequest.newBuilder()
                    .header("Cookie", fullCookie)
                    .build()
            }
            AuthType.GUEST -> originalRequest
        }
        return chain.proceed(newRequest)
    }
}
