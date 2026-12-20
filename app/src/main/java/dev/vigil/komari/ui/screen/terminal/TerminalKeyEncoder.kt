package dev.vigil.komari.ui.screen.terminal

enum class TerminalSpecialKey {
    ESC,
    TAB,
    UP,
    DOWN,
    LEFT,
    RIGHT,
    HOME,
    END,
    PAGE_UP,
    PAGE_DOWN,
    BACKSPACE,
    DELETE,
    ENTER,
    CTRL_C,
    CTRL_D,
    CTRL_L,
    CTRL_Z,
}

/**
 * Pure-Kotlin encoder converting soft-keyboard text, sticky Ctrl/Alt modifiers,
 * and accessory toolbar keys into raw UTF-8/VT100 byte sequences for PTY stdin.
 */
object TerminalKeyEncoder {

    fun encodeSpecialKey(
        key: TerminalSpecialKey,
        applicationCursorKeys: Boolean = false,
    ): ByteArray {
        val seq = when (key) {
            TerminalSpecialKey.ESC -> "\u001b"
            TerminalSpecialKey.TAB -> "\t"
            TerminalSpecialKey.UP -> if (applicationCursorKeys) "\u001bOA" else "\u001b[A"
            TerminalSpecialKey.DOWN -> if (applicationCursorKeys) "\u001bOB" else "\u001b[B"
            TerminalSpecialKey.RIGHT -> if (applicationCursorKeys) "\u001bOC" else "\u001b[C"
            TerminalSpecialKey.LEFT -> if (applicationCursorKeys) "\u001bOD" else "\u001b[D"
            TerminalSpecialKey.HOME -> if (applicationCursorKeys) "\u001bOH" else "\u001b[H"
            TerminalSpecialKey.END -> if (applicationCursorKeys) "\u001bOF" else "\u001b[F"
            TerminalSpecialKey.PAGE_UP -> "\u001b[5~"
            TerminalSpecialKey.PAGE_DOWN -> "\u001b[6~"
            TerminalSpecialKey.BACKSPACE -> "\u007f"
            TerminalSpecialKey.DELETE -> "\u001b[3~"
            TerminalSpecialKey.ENTER -> "\r"
            TerminalSpecialKey.CTRL_C -> "\u0003"
            TerminalSpecialKey.CTRL_D -> "\u0004"
            TerminalSpecialKey.CTRL_L -> "\u000c"
            TerminalSpecialKey.CTRL_Z -> "\u001a"
        }
        return seq.toByteArray(Charsets.UTF_8)
    }

    /**
     * Encodes text typed via IME or pasted. Sticky Ctrl/Alt modifiers apply to a single
     * leading ASCII character (matching mobile SSH terminal conventions).
     */
    fun encodeInput(
        text: String,
        ctrl: Boolean = false,
        alt: Boolean = false,
    ): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        val normalized = text.replace("\r\n", "\r").replace('\n', '\r')
        if (!ctrl && !alt) return normalized.toByteArray(Charsets.UTF_8)

        val ch = normalized[0]
        val rest = normalized.substring(1)
        val prefix = mutableListOf<Byte>()
        if (alt) prefix.add(0x1b)
        val firstByte = if (ctrl) toCtrlByte(ch) else null
        val headBytes = if (firstByte != null) {
            byteArrayOf(firstByte)
        } else {
            ch.toString().toByteArray(Charsets.UTF_8)
        }
        val tailBytes = rest.toByteArray(Charsets.UTF_8)
        return ByteArray(prefix.size + headBytes.size + tailBytes.size).also { out ->
            prefix.forEachIndexed { i, b -> out[i] = b }
            headBytes.copyInto(out, prefix.size)
            tailBytes.copyInto(out, prefix.size + headBytes.size)
        }
    }

    fun encodePaste(text: String, bracketedPaste: Boolean): ByteArray {
        val normalized = text.replace("\r\n", "\r").replace('\n', '\r')
        if (!bracketedPaste) return normalized.toByteArray(Charsets.UTF_8)
        // Strip ESC sequences matching bracketed paste end marker to prevent paste injection.
        val safe = normalized.replace("\u001b[201~", "")
        return ("\u001b[200~" + safe + "\u001b[201~").toByteArray(Charsets.UTF_8)
    }

    fun toCtrlByte(ch: Char): Byte? = when (ch) {
        in 'a'..'z' -> (ch.code - 'a'.code + 1).toByte()
        in 'A'..'Z' -> (ch.code - 'A'.code + 1).toByte()
        ' ', '@' -> 0x00
        '[' -> 0x1b
        '\\' -> 0x1c
        ']' -> 0x1d
        '^' -> 0x1e
        '_' -> 0x1f
        '?' -> 0x7f
        else -> null
    }
}
