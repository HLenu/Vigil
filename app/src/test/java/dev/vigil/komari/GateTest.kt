package dev.vigil.komari

import dev.vigil.komari.ui.privacy.GateAction
import dev.vigil.komari.ui.privacy.ScreenGate
import org.junit.Assert.*
import org.junit.Test

class GateTest {
    @Test fun reentryAndProcessRecreationRequireAuthentication() {
        val gate = ScreenGate()
        assertFalse(gate.granted)
        assertNull(gate.success())
        assertTrue(gate.begin(GateAction.ENABLE))
        assertFalse(gate.begin(GateAction.DISABLE))
        assertEquals(GateAction.ENABLE, gate.success())
        assertTrue(gate.granted)
        gate.background()
        assertFalse(gate.granted)
        assertTrue(gate.begin(GateAction.UNLOCK))
        gate.cancel("cancelled")
        assertFalse(gate.granted)
        assertNull(gate.success())
        assertTrue(gate.begin(GateAction.UNLOCK))
        assertEquals(GateAction.UNLOCK, gate.success())
        assertTrue(gate.granted)
        assertFalse(ScreenGate().granted)
    }
}
