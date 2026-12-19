package dev.vigil.komari.data.remote

import dev.vigil.komari.domain.model.AuthType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class PanelSession(
    val panelId: Long,
    val baseUrl: String,
    val sessionToken: String,
    val authType: AuthType = AuthType.PASSWORD,
)

/**
 * Multi-panel-ready in-memory session pool keyed by panelId.
 * Holds only runtime tokens/API keys; persistent credentials live encrypted in Room via KeyStore.
 */
class SessionManager {

    private val sessionsByPanel = ConcurrentHashMap<Long, PanelSession>()

    private val _activeSession = MutableStateFlow<PanelSession?>(null)
    val activeSession: StateFlow<PanelSession?> = _activeSession.asStateFlow()

    fun setSession(
        panelId: Long,
        baseUrl: String,
        sessionToken: String,
        authType: AuthType = AuthType.PASSWORD,
        makeActive: Boolean = true,
    ) {
        val session = PanelSession(
            panelId = panelId,
            baseUrl = baseUrl.trimEnd('/'),
            sessionToken = sessionToken,
            authType = authType,
        )
        sessionsByPanel[panelId] = session
        if (makeActive) {
            _activeSession.value = session
        }
    }

    fun getSession(panelId: Long): PanelSession? = sessionsByPanel[panelId]

    fun removeSession(panelId: Long) {
        sessionsByPanel.remove(panelId)
        if (_activeSession.value?.panelId == panelId) {
            _activeSession.value = null
        }
    }

    fun clearSession() {
        sessionsByPanel.clear()
        _activeSession.value = null
    }

    fun getSessionToken(): String? = _activeSession.value?.sessionToken
    fun getBaseUrl(): String? = _activeSession.value?.baseUrl
    fun getPanelId(): Long? = _activeSession.value?.panelId
    fun getAuthType(): AuthType? = _activeSession.value?.authType
}
