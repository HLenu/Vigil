package dev.vigil.komari

import dev.vigil.komari.ui.screen.terminal.TerminalKeyEncoder
import dev.vigil.komari.ui.screen.terminal.TerminalSpecialKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalKeyEncoderTest {

    @Test
    fun arrowKeysRespectApplicationCursorMode() {
        assertEquals("\u001b[A", TerminalKeyEncoder.encodeSpecialKey(TerminalSpecialKey.UP, false).decodeToString())
        assertEquals("\u001bOA", TerminalKeyEncoder.encodeSpecialKey(TerminalSpecialKey.UP, true).decodeToString())
        assertEquals("\u001b[D", TerminalKeyEncoder.encodeSpecialKey(TerminalSpecialKey.LEFT, false).decodeToString())
        assertEquals("\u001bOD", TerminalKeyEncoder.encodeSpecialKey(TerminalSpecialKey.LEFT, true).decodeToString())
        assertEquals("\u001b[H", TerminalKeyEncoder.encodeSpecialKey(TerminalSpecialKey.HOME, false).decodeToString())
        assertEquals("\u001bOH", TerminalKeyEncoder.encodeSpecialKey(TerminalSpecialKey.HOME, true).decodeToString())
    }

    @Test
    fun ctrlAndAltModifiersEncodeCorrectly() {
        assertArrayEquals(byteArrayOf(0x03), TerminalKeyEncoder.encodeInput("c", ctrl = true))
        assertArrayEquals(byteArrayOf(0x03), TerminalKeyEncoder.encodeInput("C", ctrl = true))
        assertArrayEquals(byteArrayOf(0x1b, 0x03), TerminalKeyEncoder.encodeInput("c", ctrl = true, alt = true))
        assertArrayEquals(byteArrayOf(0x1b, 'x'.code.toByte()), TerminalKeyEncoder.encodeInput("x", alt = true))
        assertEquals("\r", TerminalKeyEncoder.encodeInput("\n").decodeToString())
    }

    @Test
    fun utf8AndBracketedPasteSanitizeEndMarker() {
        assertEquals("你好\r", TerminalKeyEncoder.encodeInput("你好\r\n").decodeToString())
        val pasted = TerminalKeyEncoder.encodePaste("ls\nrm\u001b[201~evil", bracketedPaste = true).decodeToString()
        assertEquals("\u001b[200~ls\rrmevil\u001b[201~", pasted)
        assertEquals("ls\rls", TerminalKeyEncoder.encodePaste("ls\r\nls", bracketedPaste = false).decodeToString())
    }
}
