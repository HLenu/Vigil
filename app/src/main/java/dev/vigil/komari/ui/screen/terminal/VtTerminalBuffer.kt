package dev.vigil.komari.ui.screen.terminal

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.Collections

/** Colors are negative defaults, palette indices (0..255), or `ANSI_RGB_FLAG or 0xRRGGBB`. */
data class TerminalStyle(
    val fg: Int = DEFAULT_FG,
    val bg: Int = DEFAULT_BG,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
    val strikethrough: Boolean = false,
    val hidden: Boolean = false,
) {
    companion object {
        const val DEFAULT_FG = -1
        const val DEFAULT_BG = -2
        const val ANSI_RGB_FLAG = 0x01_000000
        val DEFAULT = TerminalStyle()

        fun isPaletteColor(c: Int): Boolean = c in 0..255
        fun isRgbColor(c: Int): Boolean = c in ANSI_RGB_FLAG..0x01_FFFFFF

        /** Low 24 bits, ready to combine with a Long ARGB alpha mask. */
        fun rgbOf(c: Int): Long = (c and 0xFF_FFFF).toLong()
    }
}

/** A width-two glyph owns the following cell, whose text is empty and width is zero. */
data class TerminalCell(
    val text: String = " ",
    val width: Int = 1,
    val style: TerminalStyle = TerminalStyle.DEFAULT,
)

/** Cursor coordinates are zero-based within the screen, excluding the scrollback prefix. */
data class TerminalSnapshot(
    val cols: Int,
    val rows: Int,
    val lines: List<List<TerminalCell>>,
    val scrollbackCount: Int,
    val cursorRow: Int,
    val cursorCol: Int,
    val cursorVisible: Boolean,
    val applicationCursorKeys: Boolean,
    val bracketedPaste: Boolean,
    val alternateScreen: Boolean,
    val title: String,
    val revision: Long,
)

private const val MAX_SEQUENCE = 4096
private const val MAX_TITLE = 128
private const val MAX_CELL_TEXT = 64
private val BLANK = TerminalCell()
private typealias Line = Array<TerminalCell>

class VtTerminalBuffer(
    initialCols: Int = 80,
    initialRows: Int = 24,
    private val maxScrollback: Int = 1500,
    private val onReply: (ByteArray) -> Unit = {},
) {
    init {
        require(maxScrollback >= 0) { "maxScrollback must be nonnegative" }
    }

    private var cols = initialCols.coerceAtLeast(10)
    private var rows = initialRows.coerceAtLeast(3)
    private var primary = Screen()
    private var alternate = Screen()
    private var screen = primary
    private val history = ArrayDeque<List<TerminalCell>>()
    private var cursorVisible = true
    private var appKeys = false
    private var paste = false
    private var autoWrap = true
    private var title = ""
    private var revision = 0L

    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private val tail = ByteArray(3)
    private var tailSize = 0

    private enum class State { TEXT, ESC, CHARSET, CSI, STRING, STRING_ESC }

    private var state = State.TEXT
    private val sequence = StringBuilder()
    private var discard = false

    @Synchronized
    fun feedBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length)
        if (length == 0) return
        revision++
        // A UTF-8 sequence can leave at most three unconsumed bytes at underflow.
        val input = ByteBuffer.allocate(minOf(length, 4096) + tail.size)
        val output = CharBuffer.allocate(input.capacity())
        input.put(tail, 0, tailSize)
        tailSize = 0
        var pos = offset
        val end = offset + length
        while (pos < end) {
            val count = minOf(end - pos, input.remaining())
            input.put(bytes, pos, count)
            pos += count
            input.flip()
            output.clear()
            // UTF-8 never produces more UTF-16 units than input bytes.
            check(decoder.decode(input, output, false).isUnderflow)
            input.compact()
            output.flip()
            consume(output)
        }
        input.flip()
        tailSize = input.remaining()
        input.get(tail, 0, tailSize)
    }

    @Synchronized
    fun feedText(text: String) {
        if (text.isEmpty()) return
        revision++
        consume(text)
    }

    private fun consume(text: CharSequence) {
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            accept(cp)
            i += Character.charCount(cp)
        }
    }

    @Synchronized
    fun resize(newCols: Int, newRows: Int) {
        val width = newCols.coerceAtLeast(10)
        val height = newRows.coerceAtLeast(3)
        if (width == cols && height == rows) return
        if (width != cols) {
            for (i in history.indices) history[i] = resizedLine(history[i], width).freeze()
        }
        primary.resize(width, height)
        alternate.resize(width, height)
        cols = width
        rows = height
        revision++
    }

    @Synchronized
    fun clear() {
        history.clear()
        screen.lines = Array(rows) { blankLine() }
        screen.move(0, 0)
        revision++
    }

    @Synchronized
    fun reset() {
        decoder.reset()
        tailSize = 0
        state = State.TEXT
        sequence.clear()
        discard = false
        history.clear()
        primary = Screen()
        alternate = Screen()
        screen = primary
        cursorVisible = true
        appKeys = false
        paste = false
        autoWrap = true
        title = ""
        revision++
    }

    @Synchronized
    fun applicationCursorKeys(): Boolean = appKeys

    @Synchronized
    fun bracketedPaste(): Boolean = paste

    @Synchronized
    fun snapshot(): TerminalSnapshot {
        val isAlt = screen === alternate
        val count = if (isAlt) 0 else history.size
        val lines = ArrayList<List<TerminalCell>>(count + rows)
        // Archived arrays are retired permanently. Only live rows need copying.
        if (!isAlt) lines.addAll(history)
        for (line in screen.lines) lines.add(line.copyOf().freeze())
        return TerminalSnapshot(
            cols, rows, Collections.unmodifiableList(lines), count, screen.row, screen.col,
            cursorVisible, appKeys, paste, isAlt, title, revision,
        )
    }

    private fun Line.freeze(): List<TerminalCell> = Collections.unmodifiableList(asList())

    private fun blankLine(blank: TerminalCell = BLANK): Line = Array(cols) { blank }

    private fun resizedLine(line: List<TerminalCell>, width: Int): Line {
        val result = Array(width) { line.getOrNull(it) ?: BLANK }
        if (result.last().width == 2) result[width - 1] = BLANK
        return result
    }

    private data class SavedCursor(
        val row: Int = 0,
        val col: Int = 0,
        val style: TerminalStyle = TerminalStyle.DEFAULT,
        val wrapPending: Boolean = false,
    )

    private inner class Screen {
        var lines = Array(rows) { blankLine() }
        var row = 0
        var col = 0
        var top = 0
        var bottom = rows - 1
        var wrapPending = false
        var style = TerminalStyle.DEFAULT
        private var saved = SavedCursor()

        fun resize(width: Int, height: Int) {
            lines = Array(height) { y ->
                when {
                    y >= rows -> Array(width) { BLANK }
                    width == cols -> lines[y]
                    else -> resizedLine(lines[y].asList(), width)
                }
            }
            bottom = if (bottom == rows - 1) height - 1 else minOf(bottom, height - 1)
            if (top >= bottom) {
                top = 0
                bottom = height - 1
            }
            row = minOf(row, height - 1)
            col = minOf(col, width - 1)
            wrapPending = false
            saved = saved.copy(
                row = minOf(saved.row, height - 1),
                col = minOf(saved.col, width - 1),
                wrapPending = false,
            )
        }

        fun move(y: Int = row, x: Int = col) {
            row = y.coerceIn(0, rows - 1)
            col = x.coerceIn(0, cols - 1)
            wrapPending = false
        }

        fun save() {
            saved = SavedCursor(row, col, style, wrapPending)
        }

        fun restore() {
            move(saved.row, saved.col)
            style = saved.style
            wrapPending = saved.wrapPending && autoWrap
        }

        fun index(reverse: Boolean = false) {
            wrapPending = false
            if (row == (if (reverse) top else bottom)) {
                scroll(1, down = reverse)
            } else {
                move(row + if (reverse) -1 else 1)
            }
        }

        private fun blank(): TerminalCell =
            if (style.bg == TerminalStyle.DEFAULT_BG) BLANK else TerminalCell(style = TerminalStyle(bg = style.bg))

        fun scroll(count: Int, down: Boolean, start: Int = top, edit: Boolean = false) {
            val end = bottom + 1
            val n = minOf(count, end - start)
            if (down) {
                lines.copyInto(lines, start + n, start, end - n)
            } else {
                if (!edit && this === primary && start == 0 && end == rows && maxScrollback > 0) {
                    for (i in 0 until n) {
                        if (history.size == maxScrollback) history.removeFirst()
                        history.addLast(lines[i].freeze())
                    }
                }
                lines.copyInto(lines, start, start + n, end)
            }
            val first = if (down) start else end - n
            val blank = blank()
            for (i in first until first + n) lines[i] = blankLine(blank)
        }

        // Split a glyph only when an edit boundary falls between its two cells.
        private fun Line.splitAt(x: Int, blank: TerminalCell) {
            if (x in 1 until cols && this[x].width == 0) {
                this[x - 1] = blank
                this[x] = blank
            }
        }

        fun erase(y: Int, from: Int, end: Int) {
            val line = lines[y]
            val blank = blank()
            line.splitAt(from, blank)
            line.splitAt(end, blank)
            line.fill(blank, from, end)
        }

        fun editChars(count: Int, insert: Boolean) {
            val n = minOf(count, cols - col)
            val line = lines[row]
            val blank = blank()
            line.splitAt(col, blank)
            if (insert) {
                line.splitAt(cols - n, blank)
                line.copyInto(line, col + n, col, cols - n)
                line.fill(blank, col, col + n)
            } else {
                line.splitAt(col + n, blank)
                line.copyInto(line, col, col + n, cols)
                line.fill(blank, cols - n, cols)
            }
        }

        fun write(cp: Int) {
            val text = if (cp <= 0xFFFF) cp.toChar().toString() else String(Character.toChars(cp))
            when (Character.getType(cp)) {
                Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.FORMAT.toInt() -> {
                    val line = lines[row]
                    var x = if (wrapPending) col else col - 1
                    if (x >= 0 && line[x].width == 0) x--
                    // Bound runs of zero-width marks even if the cursor never advances.
                    if (x >= 0 && line[x].text.length + text.length <= MAX_CELL_TEXT) {
                        line[x] = line[x].copy(text = line[x].text + text)
                    }
                    return
                }
            }
            val width = if (cp >= 0x1100 && isWide(cp)) 2 else 1
            if (wrapPending || (width == 2 && col == cols - 1)) {
                if (!autoWrap) {
                    erase(row, col, cols)
                    return
                }
                col = 0
                index()
            }
            val line = lines[row]
            line.splitAt(col, BLANK)
            line.splitAt(col + width, BLANK)
            line[col] = TerminalCell(text, width, style)
            if (width == 2) line[col + 1] = TerminalCell("", 0, style)
            col += width
            if (col == cols) {
                col--
                wrapPending = autoWrap
            }
        }
    }

    private fun accept(cp: Int) {
        when {
            cp == 0x18 || cp == 0x1A -> state = State.TEXT // CAN, SUB
            state == State.STRING || state == State.STRING_ESC -> acceptString(cp)
            cp == 0x1B -> state = State.ESC
            cp == 0x7F -> return
            cp < 0x20 -> when (cp) {
                8 -> screen.move(x = screen.col - 1)
                9 -> screen.move(x = (screen.col / 8 + 1) * 8)
                10, 11, 12 -> screen.index()
                13 -> screen.move(x = 0)
            }
            state == State.ESC -> escape(cp)
            state == State.CHARSET -> state = State.TEXT
            state == State.CSI -> {
                if (cp in 0x40..0x7E) {
                    state = State.TEXT
                    if (!discard) screen.csi(cp.toChar(), sequence.toString())
                } else if (cp in 0x20..0x3F && sequence.length < MAX_SEQUENCE) {
                    sequence.append(cp.toChar())
                } else {
                    discard = true
                }
            }
            cp !in 0x80..0x9F -> screen.write(cp)
        }
    }

    private fun escape(cp: Int) {
        state = State.TEXT
        if (cp > 0x7F) return
        when (val ch = cp.toChar()) {
            '[', ']', 'P', 'X', '^', '_' -> {
                sequence.clear()
                discard = ch != '[' && ch != ']'
                state = if (ch == '[') State.CSI else State.STRING
            }
            '7' -> screen.save()
            '8' -> screen.restore()
            'D' -> screen.index()
            'E' -> {
                screen.move(x = 0)
                screen.index()
            }
            'M' -> screen.index(reverse = true)
            'c' -> reset()
            in ' '..'/' -> state = State.CHARSET
        }
    }

    private fun acceptString(cp: Int) {
        when {
            cp == 7 || cp == 0x9C || (state == State.STRING_ESC && cp == '\\'.code) -> {
                state = State.TEXT
                if (!discard && (sequence.startsWith("0;") || sequence.startsWith("2;"))) {
                    val end = minOf(sequence.length, 2 + MAX_TITLE)
                    title = sequence.substring(2, if (sequence[end - 1].isHighSurrogate()) end - 1 else end)
                }
            }
            cp == 0x1B -> state = State.STRING_ESC
            else -> {
                state = State.STRING
                if (discard || cp < 0x20) return
                if (sequence.length + Character.charCount(cp) > MAX_SEQUENCE) {
                    discard = true
                } else {
                    sequence.appendCodePoint(cp)
                }
            }
        }
    }

    private fun Screen.csi(final: Char, raw: String) {
        val privateMode = raw.startsWith('?')
        val args = if (privateMode) raw.substring(1) else raw
        // Unsupported private markers and intermediates must not alias standard commands.
        if (args.any { it !in '0'..'9' && it != ';' && it != ':' }) return
        val params = args.split(';')
        if (!privateMode && final == 'm') {
            sgr(params)
            return
        }
        if (':' in args) return
        if (privateMode) {
            if (final == 'h' || final == 'l') {
                for (param in params) mode(param.toIntOrNull(), final == 'h')
            }
            return
        }

        fun param(index: Int, default: Int = 1): Int {
            val value = params.getOrNull(index)
            if (value.isNullOrEmpty()) return default
            val number = value.toIntOrNull() ?: Int.MAX_VALUE
            return if (number == 0) default else number
        }

        val n = minOf(param(0), maxOf(rows, cols))
        when (final) {
            'A', 'F' -> {
                val limit = if (row >= top) top else 0
                move(maxOf(row - n, limit), if (final == 'F') 0 else col)
            }
            'B', 'E' -> {
                val limit = if (row <= bottom) bottom else rows - 1
                move(minOf(row + n, limit), if (final == 'E') 0 else col)
            }
            'C' -> move(x = col + n)
            'D' -> move(x = col - n)
            'G' -> move(x = n - 1)
            'H', 'f' -> move(n - 1, param(1) - 1)
            'd' -> move(n - 1)
            'J', 'K' -> {
                wrapPending = false
                val how = param(0, 0)
                if (how == 3 && final == 'J') history.clear()
                val first = if (final == 'K') row else 0
                val last = if (final == 'K') row else rows - 1
                when (how) {
                    0 -> {
                        erase(row, col, cols)
                        for (y in row + 1..last) erase(y, 0, cols)
                    }
                    1 -> {
                        for (y in first until row) erase(y, 0, cols)
                        erase(row, 0, col + 1)
                    }
                    2, 3 -> if (how == 2 || final == 'J') {
                        for (y in first..last) erase(y, 0, cols)
                    }
                }
            }
            'L', 'M' -> if (row in top..bottom) {
                scroll(n, down = final == 'L', start = row, edit = true)
                move(x = 0)
            }
            'P', '@', 'X' -> {
                wrapPending = false
                if (final == 'X') erase(row, col, minOf(cols, col + n))
                else editChars(n, insert = final == '@')
            }
            'S', 'T' -> {
                wrapPending = false
                scroll(n, down = final == 'T')
            }
            'r' -> {
                val last = minOf(param(1, rows), rows) - 1
                if (n - 1 < last) {
                    top = n - 1
                    bottom = last
                    move(0, 0)
                }
            }
            's' -> save()
            'u' -> restore()
            'n' -> when (param(0, 0)) {
                5 -> reply("\u001b[0n")
                6 -> reply("\u001b[${row + 1};${col + 1}R")
            }
            'c' -> reply("\u001b[?1;2c")
        }
    }

    private fun reply(text: String) = onReply(text.toByteArray(Charsets.US_ASCII))

    private fun mode(number: Int?, enabled: Boolean) {
        when (number) {
            1 -> appKeys = enabled
            7 -> {
                autoWrap = enabled
                if (!enabled) {
                    primary.wrapPending = false
                    alternate.wrapPending = false
                }
            }
            25 -> cursorVisible = enabled
            47, 1047, 1049 -> {
                // Each screen owns its cursor, rendition, margins and DECSC save slot.
                if (enabled && screen === primary) {
                    if (number == 1049) alternate = Screen()
                    screen = alternate
                } else if (!enabled && screen === alternate) {
                    screen = primary
                    if (number == 1047) alternate = Screen()
                }
            }
            2004 -> paste = enabled
        }
    }

    private fun Screen.sgr(params: List<String>) {
        var i = 0
        while (i < params.size) {
            val token = params[i++]
            val code = if (token.isEmpty()) 0 else token.substringBefore(':').toIntOrNull() ?: continue
            when (code) {
                0 -> style = TerminalStyle.DEFAULT
                1 -> style = style.copy(bold = true)
                2 -> style = style.copy(dim = true)
                3 -> style = style.copy(italic = true)
                4, 24 -> style = style.copy(underline = code == 4)
                7, 27 -> style = style.copy(inverse = code == 7)
                8, 28 -> style = style.copy(hidden = code == 8)
                9, 29 -> style = style.copy(strikethrough = code == 9)
                22 -> style = style.copy(bold = false, dim = false)
                23 -> style = style.copy(italic = false)
                in 30..37 -> style = style.copy(fg = code - 30)
                in 40..47 -> style = style.copy(bg = code - 40)
                in 90..97 -> style = style.copy(fg = code - 90 + 8)
                in 100..107 -> style = style.copy(bg = code - 100 + 8)
                39 -> style = style.copy(fg = TerminalStyle.DEFAULT_FG)
                49 -> style = style.copy(bg = TerminalStyle.DEFAULT_BG)
                38, 48 -> {
                    val color = if (':' in token) {
                        val fields = token.split(':')
                        // ISO colon form can include an empty or explicit color-space id.
                        extendedColor(fields, 1, skipSpace = fields.size >= 6)
                    } else {
                        val start = i
                        i += when (params.getOrNull(i)) {
                            "5" -> 2
                            "2" -> 4
                            else -> 1
                        }
                        extendedColor(params, start, skipSpace = false)
                    } ?: continue
                    style = if (code == 38) style.copy(fg = color) else style.copy(bg = color)
                }
            }
        }
    }

    private fun extendedColor(fields: List<String>, start: Int, skipSpace: Boolean): Int? {
        fun component(i: Int) = fields.getOrNull(i)?.toIntOrNull()?.takeIf { it in 0..255 }
        return when (fields.getOrNull(start)) {
            "5" -> component(start + 1)
            "2" -> {
                val offset = start + if (skipSpace) 2 else 1
                val r = component(offset) ?: return null
                val g = component(offset + 1) ?: return null
                val b = component(offset + 2) ?: return null
                TerminalStyle.ANSI_RGB_FLAG or (r shl 16) or (g shl 8) or b
            }
            else -> null
        }
    }
}

// Unicode 15.0 East_Asian_Width W and F. Ambiguous characters occupy one column.
private fun isWide(cp: Int): Boolean = when (cp) {
    in 0x1100..0x115F, in 0x231A..0x231B, in 0x2329..0x232A, in 0x23E9..0x23EC, 0x23F0, 0x23F3,
    in 0x25FD..0x25FE, in 0x2614..0x2615, in 0x2648..0x2653, 0x267F, 0x2693, 0x26A1, in 0x26AA..0x26AB,
    in 0x26BD..0x26BE, in 0x26C4..0x26C5, 0x26CE, 0x26D4, 0x26EA, in 0x26F2..0x26F3, 0x26F5, 0x26FA,
    0x26FD, 0x2705, in 0x270A..0x270B, 0x2728, 0x274C, 0x274E, in 0x2753..0x2755, 0x2757,
    in 0x2795..0x2797, 0x27B0, 0x27BF, in 0x2B1B..0x2B1C, 0x2B50, 0x2B55, in 0x2E80..0x2E99,
    in 0x2E9B..0x2EF3, in 0x2F00..0x2FD5, in 0x2FF0..0x2FFB, in 0x3000..0x303E, in 0x3041..0x3096,
    in 0x3099..0x30FF, in 0x3105..0x312F, in 0x3131..0x318E, in 0x3190..0x31E3, in 0x31F0..0x321E,
    in 0x3220..0x3247, in 0x3250..0x4DBF, in 0x4E00..0xA48C, in 0xA490..0xA4C6, in 0xA960..0xA97C,
    in 0xAC00..0xD7A3, in 0xF900..0xFAFF, in 0xFE10..0xFE19, in 0xFE30..0xFE52, in 0xFE54..0xFE66,
    in 0xFE68..0xFE6B, in 0xFF01..0xFF60, in 0xFFE0..0xFFE6, in 0x16FE0..0x16FE4, in 0x16FF0..0x16FF1,
    in 0x17000..0x187F7, in 0x18800..0x18CD5, in 0x18D00..0x18D08, in 0x1AFF0..0x1AFF3,
    in 0x1AFF5..0x1AFFB, in 0x1AFFD..0x1AFFE, in 0x1B000..0x1B122, 0x1B132, in 0x1B150..0x1B152, 0x1B155,
    in 0x1B164..0x1B167, in 0x1B170..0x1B2FB, 0x1F004, 0x1F0CF, 0x1F18E, in 0x1F191..0x1F19A,
    in 0x1F200..0x1F202, in 0x1F210..0x1F23B, in 0x1F240..0x1F248, in 0x1F250..0x1F251,
    in 0x1F260..0x1F265, in 0x1F300..0x1F320, in 0x1F32D..0x1F335, in 0x1F337..0x1F37C,
    in 0x1F37E..0x1F393, in 0x1F3A0..0x1F3CA, in 0x1F3CF..0x1F3D3, in 0x1F3E0..0x1F3F0, 0x1F3F4,
    in 0x1F3F8..0x1F43E, 0x1F440, in 0x1F442..0x1F4FC, in 0x1F4FF..0x1F53D, in 0x1F54B..0x1F54E,
    in 0x1F550..0x1F567, 0x1F57A, in 0x1F595..0x1F596, 0x1F5A4, in 0x1F5FB..0x1F64F, in 0x1F680..0x1F6C5,
    0x1F6CC, in 0x1F6D0..0x1F6D2, in 0x1F6D5..0x1F6D7, in 0x1F6DC..0x1F6DF, in 0x1F6EB..0x1F6EC,
    in 0x1F6F4..0x1F6FC, in 0x1F7E0..0x1F7EB, 0x1F7F0, in 0x1F90C..0x1F93A, in 0x1F93C..0x1F945,
    in 0x1F947..0x1F9FF, in 0x1FA70..0x1FA7C, in 0x1FA80..0x1FA88, in 0x1FA90..0x1FABD,
    in 0x1FABF..0x1FAC5, in 0x1FACE..0x1FADB, in 0x1FAE0..0x1FAE8, in 0x1FAF0..0x1FAF8,
    in 0x20000..0x2FFFD, in 0x30000..0x3FFFD -> true
    else -> false
}
