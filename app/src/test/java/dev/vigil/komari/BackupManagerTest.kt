package dev.vigil.komari

import dev.vigil.komari.data.local.crypto.BackupEnvelope
import dev.vigil.komari.data.local.crypto.BackupErrorCode
import dev.vigil.komari.data.local.crypto.BackupManager
import dev.vigil.komari.data.local.crypto.BackupPanel
import dev.vigil.komari.data.local.crypto.BackupPayload
import dev.vigil.komari.data.local.crypto.BackupPreferences
import dev.vigil.komari.data.local.crypto.BackupResult
import dev.vigil.komari.data.local.crypto.BackupSnippet
import dev.vigil.komari.data.local.crypto.BackupTrafficSetting
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class BackupManagerTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun samplePayload(includeCredentials: Boolean): BackupPayload = BackupPayload(
        version = 1,
        exportedAtMs = 1_766_200_000_000L,
        includeCredentials = includeCredentials,
        panels = listOf(
            BackupPanel(
                displayName = "Primary Komari",
                baseUrl = "https://panel.example.com",
                authType = "api_key",
                username = "admin",
                secret = if (includeCredentials) "super-secret-token" else null,
                komariVersion = "1.2.3",
                siteName = "Vigil Node",
                isHttps = true,
                wsValid = true,
                privateSite = true,
                corsCheck = false,
                recordEnabled = true,
                loadPreserveHours = 48,
                pingPreserveHours = 72,
                canAdmin = true,
                canTerminal = true,
                terminalNeeds2fa = false,
            ),
        ),
        trafficSettings = listOf(
            BackupTrafficSetting(
                panelBaseUrl = "https://panel.example.com",
                nodeUuid = "node-uuid-1",
                quota = 1_099_511_627_776L,
                resetDay = 15,
                localDeltas = true,
            ),
        ),
        preferences = BackupPreferences(
            themeMode = "dark",
            languageTag = "en",
            monitorAllPanels = true,
            alertOfflineEnabled = true,
            alertOfflineMinutes = 5,
            alertTrafficEnabled = true,
            alertHighLoadEnabled = true,
            hideSensitive = false,
            widgetNames = true,
            cpuThresholdPercent = 85,
            memThresholdPercent = 90,
            dndEnabled = false,
            dndStartHour = 22,
            dndEndHour = 6,
        ),
    )

    @Test
    fun roundTripWithCredentialsUsingDefaultIterations() {
        val payload = samplePayload(includeCredentials = true)
        val encrypted = BackupManager.encrypt(payload, "correct-horse-battery-staple")
        assertTrue(encrypted is BackupResult.Success)
        val envelopeJson = (encrypted as BackupResult.Success).value

        val decrypted = BackupManager.decrypt(envelopeJson, "correct-horse-battery-staple")
        assertEquals(BackupResult.Success(payload), decrypted)
    }

    @Test
    fun roundTripWithoutCredentialsStripsSecret() {
        val payloadWithStraySecret = samplePayload(includeCredentials = false).let { base ->
            base.copy(panels = base.panels.map { it.copy(secret = "should-be-stripped") })
        }
        val encrypted = BackupManager.encrypt(
            payloadWithStraySecret,
            "my-passphrase",
            iterations = BackupManager.MIN_ITERATIONS,
        )
        assertTrue(encrypted is BackupResult.Success)
        val envelopeJson = (encrypted as BackupResult.Success).value

        val decrypted = BackupManager.decrypt(envelopeJson, "my-passphrase")
        assertTrue(decrypted is BackupResult.Success)
        val restored = (decrypted as BackupResult.Success).value
        assertNull(restored.panels.single().secret)
        assertEquals(samplePayload(includeCredentials = false), restored)
    }

    @Test
    fun backupPreferencesMinimalJsonUsesBackwardsCompatibleDefaults() {
        val minimalPrefsJson = """
            {
              "themeMode": "system",
              "languageTag": "zh",
              "monitorAllPanels": false,
              "alertOfflineEnabled": true,
              "alertOfflineMinutes": 3,
              "alertTrafficEnabled": true,
              "alertHighLoadEnabled": false,
              "hideSensitive": true,
              "widgetNames": false
            }
        """.trimIndent()
        val decoded = json.decodeFromString<BackupPreferences>(minimalPrefsJson)
        assertEquals(90, decoded.cpuThresholdPercent)
        assertEquals(92, decoded.memThresholdPercent)
        assertEquals(true, decoded.dndEnabled)
        assertEquals(23, decoded.dndStartHour)
        assertEquals(7, decoded.dndEndHour)
    }

    @Test
    fun wrongPassphraseReturnsDecryptFailed() {
        val encrypted = BackupManager.encrypt(
            samplePayload(includeCredentials = true),
            "right-passphrase",
            iterations = BackupManager.MIN_ITERATIONS,
        ) as BackupResult.Success

        val result = BackupManager.decrypt(encrypted.value, "wrong-passphrase")
        assertTrue(result is BackupResult.Error)
        assertEquals(BackupErrorCode.DECRYPT_FAILED, (result as BackupResult.Error).code)
    }

    @Test
    fun tamperedCiphertextReturnsDecryptFailed() {
        val encrypted = BackupManager.encrypt(
            samplePayload(includeCredentials = false),
            "strong-passphrase",
            iterations = BackupManager.MIN_ITERATIONS,
        ) as BackupResult.Success

        val envelope = json.decodeFromString<BackupEnvelope>(encrypted.value)
        val bytes = Base64.getDecoder().decode(envelope.ciphertextB64)
        bytes[0] = (bytes[0].toInt() xor 0xFF).toByte()
        val tampered = json.encodeToString(
            envelope.copy(ciphertextB64 = Base64.getEncoder().encodeToString(bytes)),
        )

        val result = BackupManager.decrypt(tampered, "strong-passphrase")
        assertTrue(result is BackupResult.Error)
        assertEquals(BackupErrorCode.DECRYPT_FAILED, (result as BackupResult.Error).code)
    }

    @Test
    fun tamperedEnvelopeMetadataReturnsTypedErrors() {
        val encrypted = BackupManager.encrypt(
            samplePayload(includeCredentials = false),
            "strong-passphrase",
            iterations = BackupManager.MIN_ITERATIONS,
        ) as BackupResult.Success
        val envelope = json.decodeFromString<BackupEnvelope>(encrypted.value)

        val badFormat = json.encodeToString(envelope.copy(format = "other-format"))
        assertEquals(
            BackupErrorCode.INVALID_FORMAT,
            (BackupManager.decrypt(badFormat, "strong-passphrase") as BackupResult.Error).code,
        )

        val badVersion = json.encodeToString(envelope.copy(version = 99))
        assertEquals(
            BackupErrorCode.UNSUPPORTED_VERSION,
            (BackupManager.decrypt(badVersion, "strong-passphrase") as BackupResult.Error).code,
        )

        val badKdf = json.encodeToString(envelope.copy(kdf = "PBKDF2WithHmacSHA1"))
        assertEquals(
            BackupErrorCode.INVALID_FORMAT,
            (BackupManager.decrypt(badKdf, "strong-passphrase") as BackupResult.Error).code,
        )

        val lowIterations = json.encodeToString(envelope.copy(iterations = 9_999))
        assertEquals(
            BackupErrorCode.INVALID_FORMAT,
            (BackupManager.decrypt(lowIterations, "strong-passphrase") as BackupResult.Error).code,
        )

        val highIterations = json.encodeToString(envelope.copy(iterations = 1_000_001))
        assertEquals(
            BackupErrorCode.INVALID_FORMAT,
            (BackupManager.decrypt(highIterations, "strong-passphrase") as BackupResult.Error).code,
        )

        val badSalt = json.encodeToString(
            envelope.copy(saltB64 = Base64.getEncoder().encodeToString(ByteArray(8))),
        )
        assertEquals(
            BackupErrorCode.INVALID_FORMAT,
            (BackupManager.decrypt(badSalt, "strong-passphrase") as BackupResult.Error).code,
        )

        val badIv = json.encodeToString(
            envelope.copy(ivB64 = Base64.getEncoder().encodeToString(ByteArray(16))),
        )
        assertEquals(
            BackupErrorCode.INVALID_FORMAT,
            (BackupManager.decrypt(badIv, "strong-passphrase") as BackupResult.Error).code,
        )
    }

    @Test
    fun shortPassphraseReturnsEmptyOrShortPassphrase() {
        val payload = samplePayload(includeCredentials = false)
        assertEquals(
            BackupErrorCode.EMPTY_OR_SHORT_PASSPHRASE,
            (BackupManager.encrypt(payload, "") as BackupResult.Error).code,
        )
        assertEquals(
            BackupErrorCode.EMPTY_OR_SHORT_PASSPHRASE,
            (BackupManager.encrypt(payload, "12345") as BackupResult.Error).code,
        )
        assertEquals(
            BackupErrorCode.EMPTY_OR_SHORT_PASSPHRASE,
            (BackupManager.decrypt("{}", "12345") as BackupResult.Error).code,
        )
    }

    @Test
    fun oversizedInputReturnsTooLarge() {
        val oversized = "a".repeat(BackupManager.MAX_ENVELOPE_BYTES + 1)
        val result = BackupManager.decrypt(oversized, "strong-passphrase")
        assertTrue(result is BackupResult.Error)
        assertEquals(BackupErrorCode.TOO_LARGE, (result as BackupResult.Error).code)
    }

    @Test
    fun malformedJsonReturnsInvalidFormat() {
        val result = BackupManager.decrypt("{not-valid-json", "strong-passphrase")
        assertTrue(result is BackupResult.Error)
        assertEquals(BackupErrorCode.INVALID_FORMAT, (result as BackupResult.Error).code)
    }

    @Test
    fun snippetsRoundTripAndDefaultEmptyForOlderPayloads() {
        val withSnippets = samplePayload(includeCredentials = false).copy(
            snippets = listOf(BackupSnippet(name = "Logs", command = "journalctl -n 50", category = "ops", sortOrder = 1)),
        )
        val enc = BackupManager.encrypt(withSnippets, "my-passphrase", iterations = BackupManager.MIN_ITERATIONS)
        assertTrue(enc is BackupResult.Success)
        val dec = BackupManager.decrypt((enc as BackupResult.Success).value, "my-passphrase")
        assertEquals(BackupResult.Success(withSnippets), dec)

        val legacyPayloadJson = """
            {
              "exportedAtMs": 1766200000000,
              "includeCredentials": false,
              "panels": [],
              "trafficSettings": [],
              "preferences": {
                "themeMode": "dark",
                "languageTag": "zh",
                "monitorAllPanels": false,
                "alertOfflineEnabled": true,
                "alertOfflineMinutes": 3,
                "alertTrafficEnabled": true,
                "alertHighLoadEnabled": true,
                "hideSensitive": false,
                "widgetNames": true
              }
            }
        """.trimIndent()
        val parsed = json.decodeFromString<BackupPayload>(legacyPayloadJson)
        assertTrue(parsed.snippets.isEmpty())
    }
}
