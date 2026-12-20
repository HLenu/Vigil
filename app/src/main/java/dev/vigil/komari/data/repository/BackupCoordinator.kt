package dev.vigil.komari.data.repository

import androidx.room.withTransaction
import dev.vigil.komari.data.local.TrafficSetting
import dev.vigil.komari.data.local.VigilDatabase
import dev.vigil.komari.data.local.crypto.BackupErrorCode
import dev.vigil.komari.data.local.crypto.BackupManager
import dev.vigil.komari.data.local.crypto.BackupPanel
import dev.vigil.komari.data.local.crypto.BackupPayload
import dev.vigil.komari.data.local.crypto.BackupPreferences
import dev.vigil.komari.data.local.crypto.BackupResult
import dev.vigil.komari.data.local.crypto.BackupSnippet
import dev.vigil.komari.data.local.crypto.BackupTrafficSetting
import dev.vigil.komari.data.local.crypto.CryptoManager
import dev.vigil.komari.data.local.entity.CommandSnippetEntity
import dev.vigil.komari.data.local.entity.PanelEntity
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class BackupExportSummary(
    val envelopeJson: String,
    val panelCount: Int,
)

data class BackupImportSummary(
    val totalPanels: Int,
    val addedPanels: Int,
)

class BackupCoordinator(
    private val db: VigilDatabase,
    private val cryptoManager: CryptoManager,
    private val prefsRepo: UserPreferencesRepository,
) {
    suspend fun export(
        passphrase: String,
        includeCredentials: Boolean,
    ): BackupResult<BackupExportSummary> = withContext(Dispatchers.IO) {
        val panels = db.panelDao().observeAll().first()
        val archiveDao = db.archiveDao()
        val prefs = prefsRepo.preferencesFlow.first()

        val backupPanels = panels.map { entity ->
            val decrypted = if (includeCredentials && entity.encryptedCredential.isNotBlank()) {
                runCatching { cryptoManager.decrypt(entity.encryptedCredential) }.getOrNull()
            } else null
            BackupPanel(
                displayName = entity.displayName,
                baseUrl = entity.baseUrl,
                authType = entity.authType,
                username = entity.username,
                secret = decrypted,
                komariVersion = entity.komariVersion,
                siteName = entity.siteName,
                isHttps = entity.isHttps,
                wsValid = entity.wsValid,
                privateSite = entity.privateSite,
                corsCheck = entity.corsCheck,
                recordEnabled = entity.recordEnabled,
                loadPreserveHours = entity.loadPreserveHours,
                pingPreserveHours = entity.pingPreserveHours,
                canAdmin = entity.canAdmin,
                canTerminal = entity.canTerminal,
                terminalNeeds2fa = entity.terminalNeeds2fa,
            )
        }

        val trafficSettings = panels.flatMap { panel ->
            archiveDao.settings(panel.id).first().map { setting ->
                BackupTrafficSetting(
                    panelBaseUrl = panel.baseUrl,
                    nodeUuid = setting.uuid,
                    quota = setting.quota,
                    resetDay = setting.resetDay,
                    localDeltas = setting.localDeltas,
                )
            }
        }

        val backupSnippets = db.snippetDao().getAll().map { snippet ->
            BackupSnippet(
                name = snippet.name,
                command = snippet.command,
                category = snippet.category,
                sortOrder = snippet.sortOrder,
            )
        }

        val payload = BackupPayload(
            exportedAtMs = System.currentTimeMillis(),
            includeCredentials = includeCredentials,
            panels = backupPanels,
            trafficSettings = trafficSettings,
            snippets = backupSnippets,
            preferences = BackupPreferences(
                themeMode = prefs.themeMode,
                languageTag = prefs.languageTag,
                monitorAllPanels = prefs.monitorAllPanels,
                alertOfflineEnabled = prefs.alertOfflineEnabled,
                alertOfflineMinutes = prefs.alertOfflineMinutes,
                alertTrafficEnabled = prefs.alertTrafficEnabled,
                alertHighLoadEnabled = prefs.alertHighLoadEnabled,
                hideSensitive = prefs.hideSensitive,
                widgetNames = prefs.widgetNames,
                cpuThresholdPercent = prefs.cpuThresholdPercent,
                memThresholdPercent = prefs.memThresholdPercent,
                dndEnabled = prefs.dndEnabled,
                dndStartHour = prefs.dndStartHour,
                dndEndHour = prefs.dndEndHour,
            ),
        )

        when (val res = BackupManager.encrypt(payload, passphrase)) {
            is BackupResult.Success -> BackupResult.Success(BackupExportSummary(res.value, backupPanels.size))
            is BackupResult.Error -> res
        }
    }

    suspend fun import(
        envelopeJson: String,
        passphrase: String,
    ): BackupResult<BackupImportSummary> = withContext(Dispatchers.IO) {
        val payload = when (val res = BackupManager.decrypt(envelopeJson, passphrase)) {
            is BackupResult.Success -> res.value
            is BackupResult.Error -> return@withContext res
        }

        val validPanels = payload.panels.mapNotNull { panel ->
            val cleanUrl = PanelRepositoryImpl.normalizeUrl(panel.baseUrl)
            if (!cleanUrl.startsWith("https://", ignoreCase = true)) null
            else panel.copy(baseUrl = cleanUrl)
        }
        if (payload.panels.isNotEmpty() && validPanels.isEmpty()) {
            return@withContext BackupResult.Error(BackupErrorCode.INVALID_FORMAT, "No valid HTTPS panel URLs in backup")
        }

        var added = 0
        val panelIdsByUrl = mutableMapOf<String, Long>()
        db.withTransaction {
            val panelDao = db.panelDao()
            val archiveDao = db.archiveDao()
            val hasActive = panelDao.getActive() != null
            validPanels.forEachIndexed { idx, p ->
                val existing = panelDao.getByBaseUrl(p.baseUrl)
                val encryptedCred = when {
                    payload.includeCredentials && !p.secret.isNullOrBlank() -> cryptoManager.encrypt(p.secret)
                    existing != null -> existing.encryptedCredential
                    else -> ""
                }
                val entity = PanelEntity(
                    id = existing?.id ?: 0L,
                    displayName = p.displayName.ifBlank { PanelRepositoryImpl.extractHost(p.baseUrl) },
                    baseUrl = p.baseUrl,
                    authType = runCatching { AuthType.valueOf(p.authType).name }.getOrElse { AuthType.PASSWORD.name },
                    username = p.username,
                    encryptedCredential = encryptedCred,
                    isActive = existing?.isActive ?: (!hasActive && idx == 0),
                    komariVersion = p.komariVersion,
                    siteName = p.siteName,
                    isHttps = true,
                    wsValid = p.wsValid,
                    privateSite = p.privateSite,
                    corsCheck = p.corsCheck,
                    recordEnabled = p.recordEnabled,
                    loadPreserveHours = p.loadPreserveHours.coerceAtLeast(1),
                    pingPreserveHours = p.pingPreserveHours.coerceAtLeast(1),
                    canAdmin = p.canAdmin,
                    canTerminal = p.canTerminal,
                    terminalNeeds2fa = p.terminalNeeds2fa,
                    createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis(),
                    lastSyncedAtMs = existing?.lastSyncedAtMs ?: 0L,
                )
                val id = panelDao.upsert(entity)
                if (existing == null) added++
                panelIdsByUrl[p.baseUrl] = id
            }

            payload.trafficSettings.forEach { setting ->
                val cleanUrl = PanelRepositoryImpl.normalizeUrl(setting.panelBaseUrl)
                val panelId = panelIdsByUrl[cleanUrl] ?: panelDao.getByBaseUrl(cleanUrl)?.id ?: return@forEach
                archiveDao.putSetting(
                    TrafficSetting(
                        panelId = panelId,
                        uuid = setting.nodeUuid,
                        quota = setting.quota.coerceAtLeast(0L),
                        resetDay = setting.resetDay.coerceIn(0, 31),
                        localDeltas = setting.localDeltas,
                    )
                )
            }

            val snippetDao = db.snippetDao()
            payload.snippets.forEach { snippet ->
                val cleanName = snippet.name.trim()
                val cleanCmd = snippet.command
                if (cleanName.isNotEmpty() && cleanCmd.isNotBlank()) {
                    val existing = snippetDao.findByNameAndCommand(cleanName, cleanCmd)
                    if (existing == null) {
                        snippetDao.upsert(
                            CommandSnippetEntity(
                                name = cleanName.take(80),
                                command = cleanCmd.take(4096),
                                category = snippet.category.trim().take(40),
                                sortOrder = snippet.sortOrder,
                            )
                        )
                    }
                }
            }
        }

        val bp = payload.preferences
        prefsRepo.setThemeMode(ThemeMode.fromKey(bp.themeMode))
        prefsRepo.setLanguageTag(if (bp.languageTag.startsWith("en")) "en" else "zh")
        prefsRepo.setMonitorAllPanels(bp.monitorAllPanels)
        prefsRepo.setHideSensitive(bp.hideSensitive)
        prefsRepo.setWidgetNames(bp.widgetNames)
        prefsRepo.setAlertTuning(
            cpuPercent = bp.cpuThresholdPercent,
            memPercent = bp.memThresholdPercent,
            dndEnabled = bp.dndEnabled,
            dndStartHour = bp.dndStartHour,
            dndEndHour = bp.dndEndHour,
        )
        prefsRepo.setAlertDefaults(
            notificationsEnabled = false,
            offlineEnabled = bp.alertOfflineEnabled,
            offlineMinutes = bp.alertOfflineMinutes,
            trafficEnabled = bp.alertTrafficEnabled,
            highLoadEnabled = bp.alertHighLoadEnabled,
        )

        BackupResult.Success(BackupImportSummary(validPanels.size, added))
    }
}
