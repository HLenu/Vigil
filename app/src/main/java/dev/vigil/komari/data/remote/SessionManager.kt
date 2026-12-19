package dev.vigil.komari.data.remote

import dev.vigil.komari.data.local.entity.PanelEntity
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A slow panel must never hold up another panel or a user's switch/removal. */
class SessionManager(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private class Session(
        val url: String,
        val authType: String,
        val credential: String,
        val token: String,
        val verifiedAt: Long,
    )

    private val sessions = ConcurrentHashMap<Long, Session>()
    private val checks = ConcurrentHashMap<Long, Mutex>()

    suspend fun <T> checking(id: Long, block: suspend () -> T): T =
        checks.computeIfAbsent(id) { Mutex() }.withLock { block() }

    fun remember(panel: PanelEntity, token: String) {
        if (panel.encryptedCredential.isBlank() || token.isBlank()) {
            forget(panel.id)
            return
        }
        sessions[panel.id] = Session(panel.baseUrl, panel.authType, panel.encryptedCredential, token, now())
    }

    fun verifiedToken(panel: PanelEntity): String? {
        val session = sessions[panel.id] ?: return null
        return session.token.takeIf {
            session.url == panel.baseUrl && session.authType == panel.authType &&
                session.credential == panel.encryptedCredential &&
                now() - session.verifiedAt in 0L until 120_000L
        }
    }

    fun forget(id: Long) {
        sessions.remove(id)
    }

    fun removed(id: Long) {
        forget(id)
        checks.remove(id)
    }
}
