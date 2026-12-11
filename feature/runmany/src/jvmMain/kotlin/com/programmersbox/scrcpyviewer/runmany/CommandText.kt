package com.programmersbox.scrcpyviewer.runmany

/**
 * Splits [text] into words the way a POSIX shell does: single quotes keep everything literal, double quotes keep
 * spaces and take `\"`, `\\`, `\$` and `` \` `` escapes, and a backslash outside quotes escapes the next character.
 * Nothing is expanded. Returns null when a quote isn't closed.
 */
fun splitAdbArgs(text: String): List<String>? {
    val words = mutableListOf<String>()
    val word = StringBuilder()
    var inWord = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c.isWhitespace() -> {
                if (inWord) words += word.toString()
                word.clear()
                inWord = false
            }
            c == '\'' -> {
                val end = text.indexOf('\'', i + 1)
                if (end < 0) return null
                word.append(text, i + 1, end)
                inWord = true
                i = end
            }
            c == '"' -> {
                i++
                while (true) {
                    if (i >= text.length) return null
                    val d = text[i]
                    if (d == '"') break
                    if (d == '\\' && i + 1 < text.length && text[i + 1] in DOUBLE_QUOTE_ESCAPES) {
                        word.append(text[i + 1])
                        i += 2
                    } else {
                        word.append(d)
                        i++
                    }
                }
                inWord = true
            }
            c == '\\' -> {
                if (i + 1 < text.length) {
                    i++
                    word.append(text[i])
                } else {
                    word.append(c)
                }
                inWord = true
            }
            else -> {
                word.append(c)
                inWord = true
            }
        }
        i++
    }
    if (inWord) words += word.toString()
    return words
}

private const val DOUBLE_QUOTE_ESCAPES = "\"\\$`"

/** What the adb field's text becomes when run on every picked phone. */
sealed interface AdbCheck {
    /** Run `adb -s <serial>` followed by [args]. */
    data class Ok(val args: List<String>) : AdbCheck

    /** Not run; [message] shows under the field. */
    data class Refused(val message: String) : AdbCheck

    /** The text began with `shell`: [command] belongs in the Shell tab. */
    data class MoveToShell(val command: String) : AdbCheck
}

private const val DEVICE_FLAG_MESSAGE = "Scrcpy Vwr fills in each phone. Leave out -s."
private const val HOST_COMMAND_MESSAGE = "This adb command isn't for one phone."
private const val UNCLOSED_QUOTE_MESSAGE = "A quote isn't closed."

/** adb's global options that pick a device or a server. */
private val DEVICE_FLAGS = setOf("-s", "-t", "-d", "-e", "-H", "-P", "-L")

/** adb commands that talk to the adb server or the host rather than one phone. */
private val HOST_COMMANDS = setOf(
    "devices", "connect", "disconnect", "pair", "start-server", "kill-server", "version", "help", "mdns",
    "host-features",
)

private val SHELL_PREFIX = Regex("""^\s*shell(\s+|$)""")

/** Checks the adb field's text: device flags and host commands are refused, `shell …` moves to the Shell tab. */
fun checkAdb(text: String): AdbCheck {
    val args = splitAdbArgs(text) ?: return AdbCheck.Refused(UNCLOSED_QUOTE_MESSAGE)
    val first = args.firstOrNull() ?: return AdbCheck.Ok(args)
    return when {
        first in DEVICE_FLAGS -> AdbCheck.Refused(DEVICE_FLAG_MESSAGE)
        first in HOST_COMMANDS -> AdbCheck.Refused(HOST_COMMAND_MESSAGE)
        first == "reconnect" && args.size > 1 -> AdbCheck.Refused(HOST_COMMAND_MESSAGE)
        first == "shell" -> {
            // Keep the user's own quoting when the prefix is plain; otherwise rebuild from the split words.
            val match = SHELL_PREFIX.find(text)
            val command = match?.let { text.substring(it.range.last + 1).trim() } ?: args.drop(1).joinToString(" ")
            AdbCheck.MoveToShell(command)
        }
        else -> AdbCheck.Ok(args)
    }
}

private val RISKY = Regex(
    """\b(rm|pm\s+clear|pm\s+uninstall|uninstall|reboot|wipe|format|dd|settings\s+delete)\b|\bsetprop\s+persist\.""",
)

/** True when Shell or adb text changes or erases data, so Run asks to confirm first. */
fun isRisky(text: String): Boolean = RISKY.containsMatchIn(text)
