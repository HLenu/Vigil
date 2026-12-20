package dev.vigil.komari.data.local.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupPayload(
    val version: Int = BackupManager.CURRENT_VERSION,
    val exportedAtMs: Long,
    val includeCredentials: Boolean,
    val panels: List<BackupPanel>,
    val trafficSettings: List<BackupTrafficSetting>,
    val preferences: BackupPreferences,
    val snippets: List<BackupSnippet> = emptyList(),
)

@Serializable
data class BackupSnippet(
    val name: String,
    val command: String,
    val category: String = "",
    val sortOrder: Int = 0,
)

@Serializable
data class BackupPanel(
    val displayName: String,
    val baseUrl: String,
    val authType: String,
    val username: String = "",
    val secret: String? = null,
    val komariVersion: String = "",
    val siteName: String = "",
    val isHttps: Boolean = true,
    val wsValid: Boolean = true,
    val privateSite: Boolean = false,
    val corsCheck: Boolean = false,
    val recordEnabled: Boolean = true,
    val loadPreserveHours: Int = 24,
    val pingPreserveHours: Int = 24,
    val canAdmin: Boolean = false,
    val canTerminal: Boolean = false,
    val terminalNeeds2fa: Boolean = false,
)

@Serializable
data class BackupTrafficSetting(
    val panelBaseUrl: String,
    val nodeUuid: String,
    val quota: Long,
    val resetDay: Int,
    val localDeltas: Boolean,
)

@Serializable
data class BackupPreferences(
    val themeMode: String,
    val languageTag: String,
    val monitorAllPanels: Boolean,
    val alertOfflineEnabled: Boolean,
    val alertOfflineMinutes: Int,
    val alertTrafficEnabled: Boolean,
    val alertHighLoadEnabled: Boolean,
    val hideSensitive: Boolean,
    val widgetNames: Boolean,
    val cpuThresholdPercent: Int = 90,
    val memThresholdPercent: Int = 92,
    val dndEnabled: Boolean = true,
    val dndStartHour: Int = 23,
    val dndEndHour: Int = 7,
)

@Serializable
data class BackupEnvelope(
    val format: String = BackupManager.FORMAT_ID,
    val version: Int = BackupManager.CURRENT_VERSION,
    val kdf: String = BackupManager.KDF_ALGORITHM,
    val iterations: Int = BackupManager.DEFAULT_ITERATIONS,
    val saltB64: String,
    val ivB64: String,
    val ciphertextB64: String,
)

enum class BackupErrorCode {
    EMPTY_OR_SHORT_PASSPHRASE,
    INVALID_FORMAT,
    UNSUPPORTED_VERSION,
    DECRYPT_FAILED,
    TOO_LARGE,
}

sealed interface BackupResult<out T> {
    data class Success<T>(val value: T) : BackupResult<T>
    data class Error(val code: BackupErrorCode, val detail: String) : BackupResult<Nothing>
}

object BackupManager {
    const val FORMAT_ID = "vigil-encrypted-backup"
    const val CURRENT_VERSION = 1
    const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    const val DEFAULT_ITERATIONS = 210_000
    const val MIN_ITERATIONS = 10_000
    const val MAX_ITERATIONS = 1_000_000
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val KEY_BITS = 256
    const val GCM_TAG_BITS = 128
    const val MIN_PASSPHRASE_LENGTH = 6
    const val MAX_ENVELOPE_BYTES = 2 * 1024 * 1024

    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private val AAD = "vigil-encrypted-backup:v1".toByteArray(Charsets.UTF_8)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val secureRandom = SecureRandom()

    fun encrypt(
        payload: BackupPayload,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
    ): BackupResult<String> {
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            return BackupResult.Error(
                BackupErrorCode.EMPTY_OR_SHORT_PASSPHRASE,
                "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters",
            )
        }
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            return BackupResult.Error(
                BackupErrorCode.INVALID_FORMAT,
                "PBKDF2 iterations must be in $MIN_ITERATIONS..$MAX_ITERATIONS",
            )
        }

        val sanitizedPayload = if (payload.includeCredentials) {
            payload
        } else {
            payload.copy(panels = payload.panels.map { it.copy(secret = null) })
        }

        val plaintext = json.encodeToString(sanitizedPayload).toByteArray(Charsets.UTF_8)
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }

        val ciphertext = try {
            val key = deriveKey(passphrase, salt, iterations)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD)
            cipher.doFinal(plaintext)
        } catch (e: GeneralSecurityException) {
            return BackupResult.Error(BackupErrorCode.DECRYPT_FAILED, e.message ?: "Encryption failed")
        }

        val encoder = Base64.getEncoder()
        val envelope = BackupEnvelope(
            format = FORMAT_ID,
            version = CURRENT_VERSION,
            kdf = KDF_ALGORITHM,
            iterations = iterations,
            saltB64 = encoder.encodeToString(salt),
            ivB64 = encoder.encodeToString(iv),
            ciphertextB64 = encoder.encodeToString(ciphertext),
        )
        val envelopeJson = json.encodeToString(envelope)
        if (envelopeJson.toByteArray(Charsets.UTF_8).size > MAX_ENVELOPE_BYTES) {
            return BackupResult.Error(
                BackupErrorCode.TOO_LARGE,
                "Encrypted backup exceeds $MAX_ENVELOPE_BYTES bytes",
            )
        }
        return BackupResult.Success(envelopeJson)
    }

    fun decrypt(
        envelopeJson: String,
        passphrase: String,
    ): BackupResult<BackupPayload> {
        if (envelopeJson.length > MAX_ENVELOPE_BYTES ||
            envelopeJson.toByteArray(Charsets.UTF_8).size > MAX_ENVELOPE_BYTES
        ) {
            return BackupResult.Error(
                BackupErrorCode.TOO_LARGE,
                "Backup exceeds maximum allowed size of $MAX_ENVELOPE_BYTES bytes",
            )
        }
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            return BackupResult.Error(
                BackupErrorCode.EMPTY_OR_SHORT_PASSPHRASE,
                "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters",
            )
        }

        val envelope = try {
            json.decodeFromString<BackupEnvelope>(envelopeJson)
        } catch (e: SerializationException) {
            return BackupResult.Error(BackupErrorCode.INVALID_FORMAT, "Malformed backup JSON: ${e.message}")
        } catch (e: IllegalArgumentException) {
            return BackupResult.Error(BackupErrorCode.INVALID_FORMAT, "Malformed backup JSON: ${e.message}")
        }

        validateEnvelope(envelope)?.let { return it }

        val decoder = Base64.getDecoder()
        val salt: ByteArray
        val iv: ByteArray
        val ciphertext: ByteArray
        try {
            salt = decoder.decode(envelope.saltB64)
            iv = decoder.decode(envelope.ivB64)
            ciphertext = decoder.decode(envelope.ciphertextB64)
        } catch (e: IllegalArgumentException) {
            return BackupResult.Error(BackupErrorCode.INVALID_FORMAT, "Invalid Base64 encoding: ${e.message}")
        }

        if (salt.size != SALT_BYTES) {
            return BackupResult.Error(
                BackupErrorCode.INVALID_FORMAT,
                "Invalid salt length: expected $SALT_BYTES bytes, got ${salt.size}",
            )
        }
        if (iv.size != IV_BYTES) {
            return BackupResult.Error(
                BackupErrorCode.INVALID_FORMAT,
                "Invalid IV length: expected $IV_BYTES bytes, got ${iv.size}",
            )
        }
        if (ciphertext.size <= GCM_TAG_BITS / 8) {
            return BackupResult.Error(BackupErrorCode.INVALID_FORMAT, "Ciphertext is too short")
        }

        val plaintextBytes = try {
            val key = deriveKey(passphrase, salt, envelope.iterations)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(AAD)
            cipher.doFinal(ciphertext)
        } catch (e: GeneralSecurityException) {
            return BackupResult.Error(
                BackupErrorCode.DECRYPT_FAILED,
                "Decryption failed (wrong passphrase or corrupted data)",
            )
        }

        val payload = try {
            json.decodeFromString<BackupPayload>(String(plaintextBytes, Charsets.UTF_8))
        } catch (e: SerializationException) {
            return BackupResult.Error(BackupErrorCode.INVALID_FORMAT, "Malformed backup payload: ${e.message}")
        } catch (e: IllegalArgumentException) {
            return BackupResult.Error(BackupErrorCode.INVALID_FORMAT, "Malformed backup payload: ${e.message}")
        }

        if (payload.version != CURRENT_VERSION) {
            return BackupResult.Error(
                BackupErrorCode.UNSUPPORTED_VERSION,
                "Unsupported payload version: ${payload.version}",
            )
        }

        return BackupResult.Success(payload)
    }

    private fun validateEnvelope(envelope: BackupEnvelope): BackupResult.Error? {
        if (envelope.format != FORMAT_ID) {
            return BackupResult.Error(
                BackupErrorCode.INVALID_FORMAT,
                "Unexpected backup format: ${envelope.format}",
            )
        }
        if (envelope.version != CURRENT_VERSION) {
            return BackupResult.Error(
                BackupErrorCode.UNSUPPORTED_VERSION,
                "Unsupported backup version: ${envelope.version}",
            )
        }
        if (envelope.kdf != KDF_ALGORITHM) {
            return BackupResult.Error(
                BackupErrorCode.INVALID_FORMAT,
                "Unsupported KDF algorithm: ${envelope.kdf}",
            )
        }
        if (envelope.iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            return BackupResult.Error(
                BackupErrorCode.INVALID_FORMAT,
                "Invalid PBKDF2 iteration count: ${envelope.iterations}",
            )
        }
        return null
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val keyBytes = factory.generateSecret(spec).encoded
            SecretKeySpec(keyBytes, "AES")
        } finally {
            chars.fill('\u0000')
            spec.clearPassword()
        }
    }
}
