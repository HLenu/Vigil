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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
            val input = raw.trim()
            if (input.isBlank() || input.startsWith('/') || input.any { it.isWhitespace() || it == '\\' || it.isISOControl() }) return ""
            val candidate = if ("://" in input) input else "https://$input"
            if (!candidate.startsWith("https://", true) && !candidate.startsWith("http://", true)) return ""
            val authority = candidate.substringAfter("://").substringBefore('/')
            if (authority.isBlank() || '@' in authority || authority.endsWith(':')) return ""
            val url = candidate.toHttpUrlOrNull() ?: return ""
            if (url.query != null || url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return ""
            return url.toString().trimEnd('/')
        }

        fun extractHost(url: String): String = url.toHttpUrlOrNull()?.host.orEmpty()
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
        val clean = normalizeUrl(baseUrl)
        if (clean.isEmpty()) return@withContext ProbeResult.Error("面板地址格式无效")
        if (!clean.startsWith("https://")) return@withContext ProbeResult.Error("请使用 HTTPS 面板地址，当前应用未启用明文连接")
        authService.probePanel(clean)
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
        if (!cleanUrl.startsWith("https://")) return@withContext PanelAuthResult.Error("请检查 HTTPS 面板地址")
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
        if (!cleanUrl.startsWith("https://")) return@withContext PanelAuthResult.Error("请检查 HTTPS 面板地址")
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
        if (!cleanUrl.startsWith("https://")) return@withContext PanelAuthResult.Error("请检查 HTTPS 面板地址")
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
        val newId = panelDao.upsert(entity)
        sessionManager.setSession(newId, cleanUrl, "", AuthType.GUEST)
        lastVerifiedPanelId = newId
        lastVerifiedAtMs = System.currentTimeMillis()
        PanelAuthResult.Success(entity.copy(id = newId).toDomain())
    }

    override suspend fun ensureSession(panel: PanelInstance): String? = sessionMutex.withLock {
        if (panel.isDemo) return@withLock null
        val entity = panelDao.getById(panel.id) ?: return@withLock null
        if (entity.baseUrl != panel.baseUrl || entity.authType != panel.authType.name ||
            !panel.baseUrl.startsWith("https://", ignoreCase = true) || normalizeUrl(panel.baseUrl).isEmpty()) return@withLock null
        if (panel.authType == AuthType.GUEST) {
            sessionManager.setSession(panel.id, panel.baseUrl, "", AuthType.GUEST)
            return@withLock ""
        }
        if (entity.encryptedCredential.isBlank()) return@withLock null
        val existing = sessionManager.getSession(panel.id)
        val now = System.currentTimeMillis()
        if (existing != null &&
            existing.baseUrl == panel.baseUrl && existing.authType == panel.authType &&
            existing.sessionToken.isNotBlank() &&
            lastVerifiedPanelId == panel.id &&
            now - lastVerifiedAtMs in 0L until SESSION_CHECK_CACHE_MS
        ) {
            return@withLock existing.sessionToken
        }

        val decrypted = runCatching { cryptoManager.decrypt(entity.encryptedCredential) }
            .getOrElse { return@withLock null }

        when (authService.checkSession(panel.baseUrl, decrypted, panel.authType)) {
            SessionCheckResult.Valid -> {
                lastVerifiedPanelId = panel.id
                lastVerifiedAtMs = now
                sessionManager.setSession(panel.id, panel.baseUrl, decrypted, panel.authType)
            }
            SessionCheckResult.Invalid -> {
                sessionManager.removeSession(panel.id)
                panelDao.clearCredentialIfUnchanged(panel.id, entity.encryptedCredential)
                return@withLock null
            }
            is SessionCheckResult.TransientError -> {
                // Keep encrypted credentials on a transport or protocol failure.
                return@withLock null
            }
        }
        decrypted
    }

    override suspend fun disconnectActivePanel() = withContext(Dispatchers.IO) {
        val active = sessionMutex.withLock {
            val entity = panelDao.getActive()
            if (entity != null) panelDao.deleteById(entity.id)
            sessionManager.clearSession()
            lastVerifiedPanelId = -1L
            lastVerifiedAtMs = 0L
            entity
        } ?: return@withContext
        if (active.authType == AuthType.PASSWORD.name && active.encryptedCredential.isNotBlank() &&
            active.baseUrl.startsWith("https://", ignoreCase = true) && normalizeUrl(active.baseUrl).isNotBlank()) {
            kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                try {
                    authService.logout(active.baseUrl, cryptoManager.decrypt(active.encryptedCredential))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Local removal already succeeded. A failed network logout must not restore the panel.
                }
            }
        }
        Unit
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
