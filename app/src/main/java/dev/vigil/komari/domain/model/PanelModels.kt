package dev.vigil.komari.domain.model

data class PanelCapabilities(
    val komariVersion: String = "",
    val siteName: String = "",
    val isHttps: Boolean = true,
    val wsEndpointValid: Boolean = true,
    val privateSite: Boolean = false,
    val corsOriginCheckEnabled: Boolean = false,
    val recordEnabled: Boolean = true,
    val loadPreserveHours: Int = 24,
    val pingPreserveHours: Int = 24,
    val canAdmin: Boolean = false,
    val canTerminal: Boolean = false,
    val terminalNeeds2fa: Boolean = false,
    val probedAtMs: Long = 0L,
) {
    val isSupported16x: Boolean
        get() {
            val cleaned = komariVersion.trim().removePrefix("v")
            val parts = cleaned.split(".").mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
            if (parts.isEmpty()) return false
            val major = parts[0]
            val minor = parts.getOrElse(1) { 0 }
            return major > 1 || (major == 1 && minor >= 6)
        }
}

data class PanelInstance(
    val id: Long = 0L,
    val displayName: String,
    val baseUrl: String,
    val authType: AuthType,
    val username: String = "",
    val hasCredential: Boolean = false,
    val isActive: Boolean = false,
    val isDemo: Boolean = false,
    val capabilities: PanelCapabilities = PanelCapabilities(),
    val lastSyncedAtMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
)
