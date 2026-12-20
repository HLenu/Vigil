package dev.vigil.komari.ui.screen.terminal

/**
 * Honest, strictly-local simulated shell used ONLY when entering the terminal screen
 * from Demo Mode (no network calls, no fake SSH). Lets users test ANSI rendering,
 * special keys, scrollback, and command snippets safely offline.
 */
class TerminalDemoShell(private val hostName: String) {
    private val lineBuf = StringBuilder()
    private val prompt: String
        get() = "\u001b[1;36mvigil\u001b[0m@\u001b[1;32m${hostName.ifBlank { "tokyo-a2" }}\u001b[0m:\u001b[34m~\u001b[0m\$ "

    fun banner(): ByteArray = buildString {
        append("\u001b[1;33m[DEMO]\u001b[0m Local shell: \u001b[1m")
        append(hostName.ifBlank { "tokyo-a2" })
        append("\u001b[0m (offline)\r\n")
        append("Type \u001b[36mhelp\u001b[0m or tap ≡ for Snippets.\r\n\r\n")
        append(prompt)
    }.toByteArray(Charsets.UTF_8)

    fun onInput(bytes: ByteArray): ByteArray {
        val out = StringBuilder()
        val text = bytes.toString(Charsets.UTF_8)
        for (ch in text) {
            when (ch) {
                '\r', '\n' -> {
                    out.append("\r\n")
                    val cmd = lineBuf.toString().trim()
                    lineBuf.clear()
                    if (cmd == "clear") {
                        out.append("\u001b[2J\u001b[H")
                    } else if (cmd.isNotEmpty()) {
                        out.append(runCommand(cmd))
                    }
                    out.append(prompt)
                }
                '\u007f', '\b' -> {
                    if (lineBuf.isNotEmpty()) {
                        lineBuf.deleteCharAt(lineBuf.length - 1)
                        out.append("\b \b")
                    }
                }
                '\u0003' -> {
                    lineBuf.clear()
                    out.append("^C\r\n").append(prompt)
                }
                '\u000c' -> {
                    out.append("\u001b[2J\u001b[H").append(prompt).append(lineBuf)
                }
                else -> if (ch >= ' ') {
                    lineBuf.append(ch)
                    out.append(ch)
                }
            }
        }
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    private fun runCommand(cmd: String): String = when {
        cmd == "help" ->
            "Available: \u001b[36mhelp, ls, uptime, uname -a, free -h, df -h, ss -tulpn, systemctl --failed, clear\u001b[0m\r\n"
        cmd == "ls" || cmd == "ls -la" ->
            "\u001b[1;34mbin/\u001b[0m  \u001b[1;34metc/\u001b[0m  \u001b[1;34mlogs/\u001b[0m  \u001b[32magent.sh\u001b[0m  config.yaml  notes.md\r\n"
        cmd == "uptime" ->
            " 13:12:04 up 42 days,  5:18,  1 user,  load average: \u001b[32m0.34, 0.41, 0.38\u001b[0m\r\n"
        cmd.startsWith("uname") ->
            "Linux ${hostName.ifBlank { "tokyo-a2" }} 6.8.0-49-generic #49-Ubuntu SMP x86_64 GNU/Linux\r\n"
        cmd.startsWith("free") ->
            "               total        used        free      shared  buff/cache   available\r\n" +
                "Mem:           3.8Gi       1.2Gi       1.4Gi        18Mi       1.2Gi       2.4Gi\r\n" +
                "Swap:          1.0Gi          0B       1.0Gi\r\n"
        cmd.startsWith("df") ->
            "Filesystem      Size  Used Avail Use% Mounted on\r\n" +
                "/dev/vda1        40G   14G   24G  \u001b[32m37%\u001b[0m /\r\n" +
                "tmpfs           1.9G     0  1.9G   0% /dev/shm\r\n"
        cmd.startsWith("ss") ->
            "Netid State  Local Address:Port   Process\r\n" +
                "tcp   LISTEN 0.0.0.0:22           sshd\r\n" +
                "tcp   LISTEN 0.0.0.0:443          caddy\r\n"
        cmd.startsWith("systemctl") ->
            "\u001b[32m0 loaded units listed.\u001b[0m\r\n"
        cmd == "exit" ->
            "\u001b[33mDemo session stays open — use the back or disconnect button to leave.\u001b[0m\r\n"
        else ->
            "[demo] simulated output for: $cmd\r\n"
    }
}
