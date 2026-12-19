package dev.vigil.komari.data.repository

import dev.vigil.komari.data.local.crypto.CryptoManager
import dev.vigil.komari.data.local.dao.PanelDao
import dev.vigil.komari.data.local.entity.PanelEntity
import dev.vigil.komari.data.remote.KomariAuthService
import dev.vigil.komari.data.remote.KomariRpcService
import dev.vigil.komari.data.remote.LoginResult
import dev.vigil.komari.data.remote.SessionCheckResult
import dev.vigil.komari.data.remote.SessionManager
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.model.PanelCapabilities
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.domain.repository.PanelAuthResult
import dev.vigil.komari.domain.repository.PanelRepository
import dev.vigil.komari.domain.repository.ProbeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.URI

class PanelRepositoryImpl(
    private val panelDao: PanelDao,
    private val cryptoManager: CryptoManager,
    private val authService: KomariAuthService,
    private val rpcService: KomariRpcService,
    private val sessionManager: SessionManager,
) : PanelRepository {

    companion object {
        private const val SESSION_CHECK_CACHE_MS = 120_000L

        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            return if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }

        fun extractHost(url: String): String =
            runCatching { URI(url).host.orEmpty() }.getOrDefault(url).ifBlank { url }
    }

    private val sessionMutex = Mutex()
    private var lastVerifiedPanelId: Long = -1L
    private var lastVerifiedAtMs: Long = 0L

    override fun observePanels(): Flow<List<PanelInstance>> =
        panelDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override suspend fun getActivePanel(): PanelInstance? = withContext(Dispatchers.IO) {
        panelDao.getActive()?.toDomain()
    }

    override suspend fun probePanel(baseUrl: String): ProbeResult = withContext(Dispatchers.IO) {
        authService.probePanel(normalizeUrl(baseUrl))
    }

    override suspend fun connectPassword(
        baseUrl: String,
        displayName: String,
        username: String,
        password: String,
        twoFaCode: String?,
        capabilities: PanelCapabilities,
    ): PanelAuthResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeUrl(baseUrl)
        when (val res = authService.login(cleanUrl, username.trim(), password, twoFaCode?.trim())) {
            is LoginResult.Requires2FA -> PanelAuthResult.Requires2FA(res.message)
            is LoginResult.Error -> PanelAuthResult.Error(res.message)
            is LoginResult.Success -> {
                val adminClients = rpcService.fetchAdminClientsIfAllowed(
                    baseUrl = cleanUrl,
                    sessionToken = res.sessionToken,
                    authType = AuthType.PASSWORD,
                )
                val finalCaps = capabilities.copy(
                    canAdmin = adminClients != null,
                    canTerminal = capabilities.isSupported16x,
                    terminalNeeds2fa = !twoFaCode.isNullOrBlank(),
                    probedAtMs = System.currentTimeMillis(),
                )
                val encrypted = cryptoManager.encrypt(res.sessionToken)
                val existingId = panelDao.getByBaseUrl(cleanUrl)?.id ?: 0L
                val entity = PanelEntity(
                    id = existingId,
                    displayName = displayName.ifBlank { extractHost(cleanUrl) },
                    baseUrl = cleanUrl,
                    authType = AuthType.PASSWORD.name,
                    username = username.trim(),
                    encryptedCredential = encrypted,
                    isActive = true,
                    komariVersion = finalCaps.komariVersion,
                    siteName = finalCaps.siteName,
                    isHttps = finalCaps.isHttps,
                    wsValid = finalCaps.wsEndpointValid,
                    privateSite = finalCaps.privateSite,
                    corsCheck = finalCaps.corsOriginCheckEnabled,
                    recordEnabled = finalCaps.recordEnabled,
                    loadPreserveHours = finalCaps.loadPreserveHours,
                    pingPreserveHours = finalCaps.pingPreserveHours,
                    canAdmin = finalCaps.canAdmin,
                    canTerminal = finalCaps.canTerminal,
                    terminalNeeds2fa = finalCaps.terminalNeeds2fa,
                    probedAtMs = finalCaps.probedAtMs,
                )
                panelDao.deactivateAll()
                val newId = panelDao.upsert(entity)
                sessionManager.setSession(newId, cleanUrl, res.sessionToken, AuthType.PASSWORD)
                lastVerifiedPanelId = newId
                lastVerifiedAtMs = System.currentTimeMillis()
                PanelAuthResult.Success(entity.copy(id = newId).toDomain())
            }
        }
    }

    override suspend fun connectApiKey(
        baseUrl: String,
        displayName: String,
        apiKey: String,
        capabilities: PanelCapabilities,
    ): PanelAuthResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeUrl(baseUrl)
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) {
            return@withContext PanelAuthResult.Error("API Key 不能为空")
        }
        val valid = authService.validateApiKey(cleanUrl, trimmedKey)
        if (!valid) {
            return@withContext PanelAuthResult.Error("API Key 验证失败，请检查地址与密钥")
        }
        val adminClients = rpcService.fetchAdminClientsIfAllowed(
            baseUrl = cleanUrl,
            sessionToken = trimmedKey,
            authType = AuthType.API_KEY,
        )
        val finalCaps = capabilities.copy(
            canAdmin = adminClients != null,
            canTerminal = capabilities.isSupported16x,
            terminalNeeds2fa = false,
            probedAtMs = System.currentTimeMillis(),
        )
        val encrypted = cryptoManager.encrypt(trimmedKey)
        val existingId = panelDao.getByBaseUrl(cleanUrl)?.id ?: 0L
        val entity = PanelEntity(
            id = existingId,
            displayName = displayName.ifBlank { extractHost(cleanUrl) },
            baseUrl = cleanUrl,
            authType = AuthType.API_KEY.name,
            username = "",
            encryptedCredential = encrypted,
            isActive = true,
            komariVersion = finalCaps.komariVersion,
            siteName = finalCaps.siteName,
            isHttps = finalCaps.isHttps,
            wsValid = finalCaps.wsEndpointValid,
            privateSite = finalCaps.privateSite,
            corsCheck = finalCaps.corsOriginCheckEnabled,
            recordEnabled = finalCaps.recordEnabled,
            loadPreserveHours = finalCaps.loadPreserveHours,
            pingPreserveHours = finalCaps.pingPreserveHours,
            canAdmin = finalCaps.canAdmin,
            canTerminal = finalCaps.canTerminal,
            terminalNeeds2fa = false,
            probedAtMs = finalCaps.probedAtMs,
        )
        panelDao.deactivateAll()
        val newId = panelDao.upsert(entity)
        sessionManager.setSession(newId, cleanUrl, trimmedKey, AuthType.API_KEY)
        lastVerifiedPanelId = newId
        lastVerifiedAtMs = System.currentTimeMillis()
        PanelAuthResult.Success(entity.copy(id = newId).toDomain())
    }

    override suspend fun connectGuest(
        baseUrl: String,
        displayName: String,
        capabilities: PanelCapabilities,
    ): PanelAuthResult = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeUrl(baseUrl)
        if (capabilities.privateSite) {
            return@withContext PanelAuthResult.Error("该面板为私有站点，不支持游客访问")
        }
        val finalCaps = capabilities.copy(
            canAdmin = false,
            canTerminal = false,
            terminalNeeds2fa = false,
            probedAtMs = System.currentTimeMillis(),
        )
        val existingId = panelDao.getByBaseUrl(cleanUrl)?.id ?: 0L
        val entity = PanelEntity(
            id = existingId,
            displayName = displayName.ifBlank { extractHost(cleanUrl) },
            baseUrl = cleanUrl,
            authType = AuthType.GUEST.name,
            username = "Guest",
            encryptedCredential = "",
            isActive = true,
            komariVersion = finalCaps.komariVersion,
            siteName = finalCaps.siteName,
            isHttps = finalCaps.isHttps,
            wsValid = finalCaps.wsEndpointValid,
            privateSite = false,
            corsCheck = finalCaps.corsOriginCheckEnabled,
            recordEnabled = finalCaps.recordEnabled,
            loadPreserveHours = finalCaps.loadPreserveHours,
            pingPreserveHours = finalCaps.pingPreserveHours,
            canAdmin = false,
            canTerminal = false,
            terminalNeeds2fa = false,
            probedAtMs = finalCaps.probedAtMs,
        )
        panelDao.deactivateAll()
        val newId = panelDao.upsert(entity)
        sessionManager.setSession(newId, cleanUrl, "", AuthType.GUEST)
        lastVerifiedPanelId = newId
        lastVerifiedAtMs = System.currentTimeMillis()
        PanelAuthResult.Success(entity.copy(id = newId).toDomain())
    }

    override suspend fun ensureSession(panel: PanelInstance): String? = sessionMutex.withLock {
        if (panel.isDemo || panel.authType == AuthType.GUEST) {
            sessionManager.setSession(panel.id, panel.baseUrl, "", AuthType.GUEST)
            return@withLock ""
        }
        val existing = sessionManager.getSession(panel.id)
        val now = System.currentTimeMillis()
        if (existing != null &&
            existing.sessionToken.isNotBlank() &&
            lastVerifiedPanelId == panel.id &&
            now - lastVerifiedAtMs < SESSION_CHECK_CACHE_MS
        ) {
            return@withLock existing.sessionToken
        }

        val entity = withContext(Dispatchers.IO) { panelDao.getById(panel.id) } ?: return@withLock null
        if (entity.encryptedCredential.isBlank()) return@withLock null
        val decrypted = runCatching { cryptoManager.decrypt(entity.encryptedCredential) }
            .getOrElse { return@withLock null }

        sessionManager.setSession(panel.id, panel.baseUrl, decrypted, panel.authType)

        if (panel.authType == AuthType.PASSWORD) {
            try {
                when (authService.checkSession(panel.baseUrl, decrypted)) {
                    SessionCheckResult.Valid -> {
                        lastVerifiedPanelId = panel.id
                        lastVerifiedAtMs = now
                    }
                    SessionCheckResult.Invalid -> {
                        sessionManager.removeSession(panel.id)
                        withContext(Dispatchers.IO) { panelDao.clearCredential(panel.id) }
                        return@withLock null
                    }
                    is SessionCheckResult.TransientError -> {
                        // Preserve credential across offline/timeout conditions
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        } else {
            lastVerifiedPanelId = panel.id
            lastVerifiedAtMs = now
        }
        decrypted
    }

    override suspend fun disconnectActivePanel() = withContext(Dispatchers.IO) {
        val active = panelDao.getActive()
        if (active != null) {
            if (active.authType == AuthType.PASSWORD.name && active.encryptedCredential.isNotBlank()) {
                runCatching {
                    val token = cryptoManager.decrypt(active.encryptedCredential)
                    authService.logout(active.baseUrl, token)
                }
            }
            panelDao.deleteById(active.id)
        }
        sessionManager.clearSession()
        lastVerifiedPanelId = -1L
        lastVerifiedAtMs = 0L
    }

    private fun PanelEntity.toDomain(): PanelInstance = PanelInstance(
        id = id,
        displayName = displayName,
        baseUrl = baseUrl,
        authType = runCatching { AuthType.valueOf(authType) }.getOrElse { AuthType.PASSWORD },
        username = username,
        hasCredential = encryptedCredential.isNotBlank(),
        isActive = isActive,
        isDemo = false,
        capabilities = PanelCapabilities(
            komariVersion = komariVersion,
            siteName = siteName,
            isHttps = isHttps,
            wsEndpointValid = wsValid,
            privateSite = privateSite,
            corsOriginCheckEnabled = corsCheck,
            recordEnabled = recordEnabled,
            loadPreserveHours = loadPreserveHours,
            pingPreserveHours = pingPreserveHours,
            canAdmin = canAdmin,
            canTerminal = canTerminal,
            terminalNeeds2fa = terminalNeeds2fa,
            probedAtMs = probedAtMs,
        ),
        lastSyncedAtMs = lastSyncedAtMs,
        createdAtMs = createdAtMs,
    )
}
