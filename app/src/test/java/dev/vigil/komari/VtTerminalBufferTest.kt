package dev.vigil.komari

import dev.vigil.komari.ui.screen.terminal.TerminalCell
import dev.vigil.komari.ui.screen.terminal.TerminalSnapshot
import dev.vigil.komari.ui.screen.terminal.TerminalStyle
import dev.vigil.komari.ui.screen.terminal.VtTerminalBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ESC = "\u001b"
private const val BEL = "\u0007"

class VtTerminalBufferTest {
    private fun TerminalSnapshot.text() = lines.map { line -> line.joinToString("") { it.text }.trimEnd() }

    private fun VtTerminalBuffer.assertScreen(vararg expected: String) {
        val snap = snapshot()
        assertEquals(expected.toList(), snap.text().drop(snap.scrollbackCount))
    }

    private fun VtTerminalBuffer.assertCursor(row: Int, col: Int) {
        val snap = snapshot()
        assertEquals(row, snap.cursorRow)
        assertEquals(col, snap.cursorCol)
    }

    private fun checkGrid(snap: TerminalSnapshot) {
        assertEquals(snap.rows + snap.scrollbackCount, snap.lines.size)
        assertTrue(snap.cursorRow in 0 until snap.rows)
        assertTrue(snap.cursorCol in 0 until snap.cols)
        for (line in snap.lines) {
            assertEquals(snap.cols, line.size)
            line.forEachIndexed { x, cell ->
                when (cell.width) {
                    0 -> {
                        assertEquals("", cell.text)
                        assertEquals(2, line.getOrNull(x - 1)?.width)
                    }
                    1 -> assertTrue(cell.text.isNotEmpty())
                    2 -> assertEquals(TerminalCell("", 0, cell.style), line.getOrNull(x + 1))
                    else -> error("Unexpected width $cell")
                }
            }
        }
    }

    @Test
    fun controlsAndCharsetDesignatorsDoNotPrint() {
        val vt = VtTerminalBuffer(12, 4)
        vt.feedText("abc\bX\tT\r\nx\u000by\u000cz")
        vt.assertScreen("abX     T", "x", " y", "  z")
        vt.feedText("\r$BEL\u000e\u000f$ESC=$ESC>$ESC(B$ESC)0$ESC*A$ESC+B!")
        vt.assertScreen("abX     T", "x", " y", "! z")
        vt.assertCursor(3, 1)
    }

    @Test
    fun wrapWaitsForPrintableInputAndCrLfAdvancesOnlyOnce() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("0123456789")
        vt.assertCursor(0, 9)
        vt.feedText("\r\nabcdefghij$ESC[31m$BEL")
        vt.assertCursor(1, 9)
        vt.feedText("Z")
        vt.assertScreen("0123456789", "abcdefghij", "Z")
        assertEquals(0, vt.snapshot().scrollbackCount)
        assertEquals(1, vt.snapshot().lines[2][0].style.fg)
        vt.feedText("$ESC[?7l\r1234567890AB")
        vt.assertScreen("0123456789", "abcdefghij", "123456789B")
        vt.feedText("$ESC[?7hCD")
        vt.assertScreen("abcdefghij", "123456789C", "D")
    }

    @Test
    fun utf8FramesCanSplitEveryByteIncludingSupplementaryGlyphs() {
        val vt = VtTerminalBuffer(12, 3)
        val bytes = "!A中𠀀e\u0301?".encodeToByteArray()
        for (i in 1 until bytes.lastIndex) vt.feedBytes(bytes, i, 1)
        vt.assertScreen("A中𠀀e\u0301", "", "")
        vt.assertCursor(0, 6)
        val line = vt.snapshot().lines.first()
        assertEquals(TerminalCell("中", 2), line[1])
        assertEquals(TerminalCell("", 0), line[2])
        assertEquals(TerminalCell("𠀀", 2), line[3])
        assertEquals("e\u0301", line[5].text)
        vt.feedText("🙂")
        assertEquals(TerminalCell("🙂", 2), vt.snapshot().lines[0][6])
        checkGrid(vt.snapshot())
    }

    @Test
    fun decoderCarriesOnlyIncompleteSequencesAndResetDropsThem() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedBytes(byteArrayOf(0xE4.toByte()))
        vt.assertCursor(0, 0)
        vt.reset()
        vt.feedBytes(byteArrayOf(65, 0xFF.toByte(), 66))
        vt.assertScreen("A\uFFFDB", "", "")
        vt.feedBytes(("x".repeat(4096) + "\u001bc好").encodeToByteArray())
        vt.assertScreen("好", "", "")
        assertThrows(IllegalArgumentException::class.java) { vt.feedBytes(byteArrayOf(1), 1, 1) }
    }

    @Test
    fun widePartnersAreClearedOnOverwriteEraseAndShift() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("中日文$ESC[2Gx$ESC[3Gy")
        vt.assertScreen(" xy 文", "", "")
        vt.feedText("$ESC[6G$ESC[X")
        vt.assertScreen(" xy", "", "")
        vt.feedText("\r$ESC[32m中日文界好$ESC[2G$ESC[@")
        vt.assertScreen("   日文界", "", "")
        checkGrid(vt.snapshot())
        vt.feedText("$ESC[4G$ESC[2P")
        checkGrid(vt.snapshot())
        vt.feedText("$ESC[2;10H界")
        vt.assertScreen("   文界", "", "界")
        vt.assertCursor(2, 2)
        vt.feedText("$ESC[?7l$ESC[3;10H文")
        vt.assertCursor(2, 9)
        assertEquals(TerminalCell(), vt.snapshot().lines[2].last())
        checkGrid(vt.snapshot())
    }

    @Test
    fun relativeAndAbsoluteCursorMovesClampAndSupportBothSaveForms() {
        val vt = VtTerminalBuffer(12, 5)
        vt.feedText("$ESC[3;5H$ESC[2A$ESC[3C")
        vt.assertCursor(0, 7)
        vt.feedText("$ESC[B$ESC[2D$ESC[s$ESC[99E")
        vt.assertCursor(4, 0)
        vt.feedText("$ESC[2F$ESC[9G")
        vt.assertCursor(2, 8)
        vt.feedText("$ESC[1d")
        vt.assertCursor(0, 8)
        vt.feedText("$ESC[u")
        vt.assertCursor(1, 5)
        vt.feedText("$ESC[31m\u001b7$ESC[4;3f$ESC[0mX\u001b8Y")
        vt.assertScreen("", "     Y", "", "  X", "")
        assertEquals(1, vt.snapshot().lines[1][5].style.fg)
        vt.feedText("$ESC[0;0H$ESC[0C")
        vt.assertCursor(0, 1)
    }

    @Test
    fun eraseLineIsInclusiveAndDoesNotMoveCursor() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("abcdef$ESC[3G$ESC[K")
        vt.assertScreen("ab", "", "")
        vt.feedText("\rabcdef$ESC[3G$ESC[1K")
        vt.assertScreen("   def", "", "")
        vt.feedText("$ESC[2K")
        vt.assertScreen("", "", "")
        vt.assertCursor(0, 2)
    }

    @Test
    fun eraseDisplayRespectsHistoryAndCursor() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("old\r\nabc\r\ndef\r\nghi$ESC[2;2H$ESC[J")
        vt.assertScreen("abc", "d", "")
        vt.feedText("ef\r\nghi$ESC[2;2H$ESC[1J")
        vt.assertScreen("", "  f", "ghi")
        vt.feedText("$ESC[2J")
        assertEquals(listOf("old", "", "", ""), vt.snapshot().text())
        vt.feedText("X$ESC[3J")
        assertEquals(listOf("", "", ""), vt.snapshot().text())
        vt.assertCursor(1, 2)
    }

    @Test
    fun insertDeleteAndEraseCharactersPreserveCursorAndClipCounts() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("abcdefghij$ESC[3G$ESC[2@")
        vt.assertScreen("ab  cdefgh", "", "")
        vt.feedText("$ESC[3P")
        vt.assertScreen("abdefgh", "", "")
        vt.feedText("$ESC[2X")
        vt.assertScreen("ab  fgh", "", "")
        vt.feedText("$ESC[999@")
        vt.assertScreen("ab", "", "")
        vt.assertCursor(0, 2)
    }

    @Test
    fun lineEditingAndScrollingStayInsideMargins() {
        val vt = VtTerminalBuffer(10, 5)
        vt.feedText("A\r\nB\r\nC\r\nD\r\nE$ESC[2;4r")
        vt.assertCursor(0, 0)
        vt.feedText("$ESC[3;1H$ESC[L")
        vt.assertScreen("A", "B", "", "C", "E")
        vt.feedText("$ESC[M")
        vt.assertScreen("A", "B", "C", "", "E")
        vt.feedText("$ESC[4;1HD\r\nX")
        vt.assertScreen("A", "C", "D", "X", "E")
        vt.feedText("$ESC[2;1H\u001bM")
        vt.assertScreen("A", "", "C", "D", "E")
        vt.feedText("$ESC[S")
        vt.assertScreen("A", "C", "D", "", "E")
        vt.feedText("$ESC[2T")
        vt.assertScreen("A", "", "", "C", "E")
        assertEquals(0, vt.snapshot().scrollbackCount)
        vt.feedText("$ESC[r$ESC[5;3H\u001bD")
        vt.assertCursor(4, 2)
        assertEquals(1, vt.snapshot().scrollbackCount)
        vt.feedText("\u001bE")
        vt.assertCursor(4, 0)
    }

    @Test
    fun sgrFlagsStandardBrightColorsAndSelectiveReset() {
        val vt = VtTerminalBuffer()
        vt.feedText("$ESC[1;2;3;4;7;8;9;31;44mA$ESC[22;23;24;27;28;29;96;103mB")
        vt.feedText("$ESC[39;49mC$ESC[1;7;91;107mD$ESC[mE")
        val line = vt.snapshot().lines.first()
        assertEquals(
            TerminalStyle(
                fg = 1, bg = 4, bold = true, dim = true, italic = true,
                underline = true, inverse = true, strikethrough = true, hidden = true,
            ),
            line[0].style,
        )
        assertEquals(TerminalStyle(fg = 14, bg = 11), line[1].style)
        assertEquals(TerminalStyle.DEFAULT, line[2].style)
        assertEquals(TerminalStyle(fg = 9, bg = 15, bold = true, inverse = true), line[3].style)
        assertEquals(TerminalStyle.DEFAULT, line[4].style)
    }

    @Test
    fun extendedColorsKeepPaletteIndicesDistinctFromRgbAndDefaults() {
        val vt = VtTerminalBuffer()
        vt.feedText("$ESC[38;5;255;48;2;1;2;3mA$ESC[38:2::12:34:56;48:5:17;4mB")
        vt.feedText("$ESC[38;2;0;0;0;48:2:255:128:0mC$ESC[0mD")
        val line = vt.snapshot().lines.first()
        assertEquals(TerminalStyle(fg = 255, bg = 0x01_010203), line[0].style)
        assertEquals(TerminalStyle(fg = 0x01_0C2238, bg = 17, underline = true), line[1].style)
        assertEquals(TerminalStyle.ANSI_RGB_FLAG, line[2].style.fg)
        assertEquals(0xFF8000L, TerminalStyle.rgbOf(line[2].style.bg))
        assertTrue(TerminalStyle.isPaletteColor(line[0].style.fg))
        assertTrue(TerminalStyle.isRgbColor(line[2].style.fg))
        assertFalse(TerminalStyle.isPaletteColor(line[2].style.fg))
        assertFalse(TerminalStyle.isRgbColor(line[3].style.fg))
        assertEquals(-1, line[3].style.fg)
        assertEquals(-2, line[3].style.bg)
    }

    @Test
    fun alternateScreenIsIsolatedAndRestoresPrimaryCursorAndRendition() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("old\r\none\r\ntwo\r\n$ESC[32mthree")
        val primary = vt.snapshot()
        vt.feedText("$ESC[?1049h")
        vt.assertCursor(0, 0)
        vt.assertScreen("", "", "")
        vt.feedText("A\r\nB\r\nC\r\nD$ESC[2;7H$ESC[s")
        val alt = vt.snapshot()
        assertTrue(alt.alternateScreen)
        assertEquals(0, alt.scrollbackCount)
        assertEquals(listOf("B", "C", "D"), alt.text())
        vt.feedText("$ESC[?1049l")
        val restored = vt.snapshot()
        assertFalse(restored.alternateScreen)
        assertEquals(primary.lines, restored.lines)
        vt.assertCursor(2, 5)
        vt.feedText("!")
        assertEquals(2, vt.snapshot().lines.last()[5].style.fg)
        vt.feedText("$ESC[?1049h")
        vt.assertScreen("", "", "")
    }

    @Test
    fun legacyAlternateModesRetainOrClearTheirContents() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("main$ESC[?47halt$ESC[?47l")
        vt.assertScreen("main", "", "")
        vt.feedText("$ESC[?47h")
        vt.assertScreen("alt", "", "")
        vt.feedText("$ESC[?1047l$ESC[?1047h")
        vt.assertScreen("", "", "")
    }

    @Test
    fun privateModesUpdateSnapshotsAndInputGettersTogether() {
        val vt = VtTerminalBuffer()
        vt.feedText("$ESC[?1;2004h$ESC[?25l")
        assertTrue(vt.applicationCursorKeys())
        assertTrue(vt.bracketedPaste())
        val snap = vt.snapshot()
        assertTrue(snap.applicationCursorKeys)
        assertTrue(snap.bracketedPaste)
        assertFalse(snap.cursorVisible)
        vt.feedText("$ESC[?1l$ESC[?2004l$ESC[?25h")
        assertFalse(vt.applicationCursorKeys())
        assertFalse(vt.bracketedPaste())
        assertTrue(vt.snapshot().cursorVisible)
    }

    @Test
    fun titleAndIgnoredControlStringsCanSpanFrames() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("a$ESC]0;host$BEL$ESC]633;A;ignored$ESC")
        vt.feedText("\\b")
        assertEquals("host", vt.snapshot().title)
        for (tag in "PX^_") {
            vt.feedText("$ESC$tag payload$ESC[2J$ESC")
            vt.feedText("\\$ESC$tag ignored$BEL")
        }
        vt.feedText("$ESC]2;新;host$ESC\\c")
        assertEquals("新;host", vt.snapshot().title)
        vt.feedText("$ESC]2;" + "x".repeat(127) + "🙂$BEL")
        assertEquals("x".repeat(127), vt.snapshot().title)
        vt.assertScreen("abc", "", "")
    }

    @Test
    fun repliesUseOneBasedScreenCoordinatesAndIgnoreSecondaryDa() {
        val replies = mutableListOf<String>()
        val vt = VtTerminalBuffer(10, 3) { replies.add(it.toString(Charsets.US_ASCII)) }
        vt.feedText("a\r\nb\r\nc\r\nd$ESC[6")
        vt.feedBytes("n$ESC[5n$ESC[c$ESC[>c$ESC[?99n".encodeToByteArray())
        assertEquals(listOf("$ESC[3;2R", "$ESC[0n", "$ESC[?1;2c"), replies)
        vt.assertScreen("b", "c", "d")
    }

    @Test
    fun resizingClipsWideGlyphsAndClampsBothScreensAndSavedCursors() {
        val vt = VtTerminalBuffer(12, 5)
        vt.feedText("123456789中\r\n123456789中\r\nB\r\nC\r\nD\r\nE")
        vt.feedText("$ESC[4;5r$ESC[5;12H$ESC[s$ESC[?1049h123456789界$ESC[5;11H")
        vt.resize(1, -10)
        val small = vt.snapshot()
        assertEquals(10, small.cols)
        assertEquals(3, small.rows)
        vt.assertCursor(2, 9)
        vt.assertScreen("123456789", "", "")
        checkGrid(small)
        vt.feedText("$ESC[?1049l$ESC[u")
        vt.assertCursor(2, 9)
        assertEquals(listOf("123456789", "123456789", "B", "C"), vt.snapshot().text())
        checkGrid(vt.snapshot())
        vt.resize(17, 6)
        vt.feedText("$ESC[6;17H界")
        vt.assertCursor(5, 2)
        checkGrid(vt.snapshot())
        vt.feedText("$ESC[?47h$ESC[6;17H!")
        vt.assertScreen("123456789", "", "", "", "", "                !")
        checkGrid(vt.snapshot())
        assertEquals(10, small.cols)
        assertEquals("123456789", small.text().first())
    }

    @Test
    fun boundedScrollbackAndImmutableSnapshotsSurviveLaterEdits() {
        val vt = VtTerminalBuffer(10, 3, maxScrollback = 2)
        vt.feedText("0\r\n1\r\n2\r\n3\r\n4\r\n5")
        val before = vt.snapshot()
        assertEquals(2, before.scrollbackCount)
        assertEquals(listOf("1", "2", "3", "4", "5"), before.text())
        assertThrows(UnsupportedOperationException::class.java) {
            (before.lines as MutableList<List<TerminalCell>>).clear()
        }
        for (line in listOf(before.lines.first(), before.lines.last())) {
            assertThrows(UnsupportedOperationException::class.java) {
                (line as MutableList<TerminalCell>)[0] = TerminalCell("!")
            }
        }
        vt.feedText("\rX\r\n6")
        vt.resize(15, 5)
        vt.clear()
        vt.assertScreen("", "", "", "", "")
        vt.assertCursor(0, 0)
        assertEquals(0, vt.snapshot().scrollbackCount)
        assertTrue(vt.snapshot().revision > before.revision)
        assertEquals(listOf("1", "2", "3", "4", "5"), before.text())
        checkGrid(before)
        val noHistory = VtTerminalBuffer(0, 0, maxScrollback = 0)
        noHistory.feedText("a\r\nb\r\nc\r\nd")
        assertEquals(listOf("b", "c", "d"), noHistory.snapshot().text())
    }

    @Test
    fun risResetsModesMarginsStyleTitleAndHistoryWithoutRewindingRevision() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("a\r\nb\r\nc\r\nd$ESC]0;title$BEL$ESC[?1;2004h$ESC[?7;25l")
        vt.feedText("$ESC[?1049h$ESC[2;3r$ESC[31mX")
        val revision = vt.snapshot().revision
        vt.feedText("\u001bc0123456789Z")
        val snap = vt.snapshot()
        assertTrue(snap.revision > revision)
        assertFalse(snap.alternateScreen)
        assertFalse(snap.applicationCursorKeys)
        assertFalse(snap.bracketedPaste)
        assertTrue(snap.cursorVisible)
        assertEquals("", snap.title)
        assertEquals(0, snap.scrollbackCount)
        assertEquals(TerminalStyle.DEFAULT, snap.lines.first().first().style)
        vt.assertScreen("0123456789", "Z", "")
    }

    @Test
    fun malformedOversizedAndUnterminatedSequencesStayContainedAndRecover() {
        val vt = VtTerminalBuffer(10, 3)
        vt.feedText("a$ESC[!p$ESC[1 q$ESC[?99z$ESC[>0m$ESC[38;2;1m")
        vt.feedText("$ESC[" + "9;".repeat(50_000))
        vt.assertScreen("a", "", "")
        vt.feedText("Jb$ESC]2;" + "ignored".repeat(20_000))
        vt.assertScreen("ab", "", "")
        vt.feedText("$ESC\\c$ESC[9999999999999999999C$ESC[2147483647P")
        vt.assertCursor(0, 9)
        vt.feedText("$ESC[12;$ESC[4Gd$ESC]unfinished\u0018e")
        vt.assertScreen("abcde", "", "")
        checkGrid(vt.snapshot())
        vt.feedText("$ESC[123")
        vt.reset()
        vt.feedText("ok")
        vt.assertScreen("ok", "", "")
    }
}
