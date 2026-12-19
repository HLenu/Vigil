package dev.vigil.komari

import dev.vigil.komari.domain.model.*
import dev.vigil.komari.ui.widget.*
import org.junit.Assert.*
import org.junit.Test

class WidgetContentTest {
    private val now = 1_770_000_000_000L
    private val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, now).single()
        .copy(panelId = 1, isOnline = false, name = "private.example")
    private fun content(age: Long = 0, muted: Boolean = false, reveal: Boolean = false) =
        widgetContent(1, listOf(node, node.copy(panelId = 2)), if (muted) mapOf(node.uuid to now + HOUR_MS) else emptyMap(),
            now, now - age, true, reveal)

    @Test fun privateByDefaultAndPanelScoped() {
        val status = content()
        assertEquals("1", status.count)
        assertEquals(WidgetTone.CRITICAL, status.tone)
        assertFalse(status.toString().contains(node.name))
        assertTrue(content(reveal = true).rows.single().contains(node.name))
        assertEquals(WidgetTone.MUTED, content(muted = true).tone)
    }

    @Test fun staleOrRemovedPanelCannotShowOldAlarms() {
        assertTrue(content(HOUR_MS).rows.isEmpty())
        assertTrue(content(-HOUR_MS).rows.isEmpty())
        val empty = widgetContent(null, listOf(node), emptyMap(), now, now, true, true)
        assertTrue(empty.rows.isEmpty())
        assertEquals(WidgetTone.MUTED, empty.tone)
    }
}
