package dev.vigil.komari

import dev.vigil.komari.data.local.entity.PanelEntity
import dev.vigil.komari.data.remote.SessionManager
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SessionPoolTest {
    private val a = PanelEntity(1, "A", "https://a.invalid", "PASSWORD", encryptedCredential = "first")
    private val b = a.copy(id = 2, baseUrl = "https://b.invalid")

    @Test fun verificationExpiresPerPanelAndBindsToStoredLogin() {
        var clock = 1L
        val pool = SessionManager { clock }
        pool.remember(a, "a")
        clock += 30_000L
        pool.remember(b, "b")
        assertEquals("a", pool.verifiedToken(a))
        assertNull(pool.verifiedToken(a.copy(encryptedCredential = "new")))
        assertNull(pool.verifiedToken(a.copy(authType = "API_KEY")))
        assertNull(pool.verifiedToken(a.copy(baseUrl = b.baseUrl)))
        clock += 90_000L
        assertNull(pool.verifiedToken(a))
        assertEquals("b", pool.verifiedToken(b))
        pool.removed(b.id)
        assertNull(pool.verifiedToken(b))
    }

    @Test fun concurrentChecksShareOneVerificationOnlyWithinSamePanel() = runBlocking {
        val pool = SessionManager()
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            pool.checking(a.id) {
                release.await()
                pool.remember(a, "ok")
            }
        }
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            pool.checking(a.id) { pool.verifiedToken(a) }
        }
        assertFalse(waiting.isCompleted)
        withTimeout(2_000) { pool.checking(b.id) { pool.remember(b, "other") } }
        release.complete(Unit)
        first.join()
        assertEquals("ok", waiting.await())
        pool.removed(a.id)
        assertEquals("other", pool.verifiedToken(b))
    }
}
