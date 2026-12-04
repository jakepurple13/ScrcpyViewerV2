package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.PACKAGE
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.files.shellQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64

private const val EXIT = "__svwr_exit="
private const val MB = 1024L * 1024
private const val MAX_FILE_BYTES = 200 * MB
internal const val MAX_CONTENT_BYTES = 5 * MB
private const val MAX_NAME_BYTES = 255
private const val SHOWN_OUTPUT = 300
private const val CHIP_NAME = 60
private const val DOWNLOAD = "/sdcard/Download"
private const val HOP = "/data/local/tmp/svwr_"

/** `push_file`: copies a file from the agent or this computer to the phone's Download folder or a debuggable app's files. */
internal fun AgentToolsImpl.pushTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "push_file",
        "Copies a file to the phone: into /sdcard/Download, or with package into files/ of that debuggable app's data " +
            "folder. Give the file's name and either content (text, or base64 with encoding) or path, an absolute path " +
            "of a file on this computer (up to ${MAX_FILE_BYTES / MB} MB). A file with the same name is replaced, and " +
            "the answer says so. Large content may exceed the MCP message limit (about 4 MB): save it to a file and " +
            "pass path instead.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "name" to str("The file's name on the phone, like notes.txt: no folders (no / or \\), not . or .."),
            "content" to str("The file's content. Leave out when you pass path."),
            "encoding" to str("How content is written: text (UTF-8, the default) or base64 for binary files.", listOf("text", "base64")),
            "path" to str("An absolute path of a file on this computer to copy. Leave out when you pass content."),
            "package" to str("A debuggable app's package name, like com.example.app: the file goes into its files/ folder."),
            required = listOf("name"),
        ),
        readOnly = false, switch = AgentSwitch.FilesPush,
    ) {
        val name = fileName()
        val pkg = string("package")?.also {
            if (!PACKAGE.matches(it)) throw BadArgs("package must be an Android package name like com.example.app.")
        }
        val source = source() ?: return@tool Reply.Refused(
            "That content is over ${MAX_CONTENT_BYTES / MB} MB. Save it to a file on this computer and pass path instead.",
        )
        if (source is Source.Local && source.size > MAX_FILE_BYTES) {
            return@tool Reply.Refused(
                "${source.path} is ${formatSize(source.size)}; push_file copies files up to ${MAX_FILE_BYTES / MB} MB.",
            )
        }
        val where = if (pkg == null) "Download" else "$pkg's files"
        change(AgentSwitch.FilesPush, "copy ${name.take(CHIP_NAME)} to $where")?.let { return@tool it }
        val serial = phoneSerial()
        if (pkg != null) notDebuggable(serial, pkg)?.let { return@tool it }

        // Where the file lands, and the command (inside the app for a package) that says what is there now.
        val target = if (pkg == null) "$DOWNLOAD/$name" else "./files/$name"
        val shown = if (pkg == null) target else "files/$name in $pkg's data folder"
        val probe = (if (pkg == null) "" else "run-as $pkg ") + "stat -c %F ${shellQuote(target)}"
        val (probeOut, probeExit) = runWithExit(serial, probe)
        val existing = if (probeExit == 0) probeOut.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() } else null
        if (existing != null && !existing.startsWith("regular")) {
            val kind = if (existing == "directory" || existing.isEmpty()) "folder" else existing
            throw BadArgs("${if (pkg == null) target else "files/$name"} is a $kind on the phone; pick another name.")
        }

        val local = when (source) {
            is Source.Local -> source.path
            is Source.Content -> withContext(Dispatchers.IO) {
                val dir = Files.createDirectories(phone.pushCacheDir())
                Files.createTempFile(dir, "push-", ".tmp").also { Files.write(it, source.bytes) }
            }
        }
        val size = source.size
        val failure = try {
            if (pkg == null) phone.adb.push(serial, local, target) else pushIntoApp(serial, pkg, local, target)
        } finally {
            if (source is Source.Content) withContext(NonCancellable + Dispatchers.IO) { Files.deleteIfExists(local) }
        }
        if (failure != null) return@tool Reply.Error("Couldn't copy $name to the phone: $failure", "$serial · failed")
        val sized = formatSize(size)
        val text = if (existing != null) {
            "Replaced $shown ($sized): a file with that name was already there."
        } else {
            "Copied $sized to $shown."
        }
        Reply.Ok(text, "$serial · $name · $sized${if (existing != null) " · replaced" else ""}")
    }
}

/**
 * Pushes [local] to a one-off file in /data/local/tmp, then copies it into [pkg]'s [target] with run-as (an app can't
 * be pushed to directly). The hop is removed whatever happens. Null on success, else what went wrong.
 */
private suspend fun AgentToolsImpl.pushIntoApp(serial: String, pkg: String, local: Path, target: String): String? {
    val hop = HOP + randomHex()
    try {
        phone.adb.push(serial, local, hop)?.let { return it }
        // adb push keeps the local file's mode (often 600, owned by shell): the app must be able to read it.
        val (chmodOut, chmodExit) = runWithExit(serial, "chmod 644 ${shellQuote(hop)}")
        if (chmodExit != 0) return detail(chmodOut, chmodExit)
        val copy = "mkdir -p files && cp ${shellQuote(hop)} ${shellQuote(target)}"
        val (out, exit) = runWithExit(serial, "run-as $pkg sh -c ${shellQuote(copy)}")
        return if (exit == 0) null else detail(out, exit)
    } finally {
        withContext(NonCancellable) { runCatching { phone.adb.shell(serial, "rm -f ${shellQuote(hop)} 2>&1; echo $EXIT\$?") } }
    }
}

private fun detail(out: String, exit: Int?): String =
    out.trim().ifEmpty { if (exit == null) "no answer from the phone" else "exit code $exit" }.take(SHOWN_OUTPUT)

private val random = SecureRandom()

private fun randomHex(): String = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }

/** What to push: bytes the agent sent, or a file on this computer. */
private sealed interface Source {
    val size: Long

    class Content(val bytes: ByteArray) : Source {
        override val size: Long get() = bytes.size.toLong()
    }

    class Local(val path: Path, override val size: Long) : Source
}

/** The `name` argument: one plain file name, never a path. */
private fun AgentToolsImpl.Call.fileName(): String {
    val name = string("name") ?: throw BadArgs("Pass name: the file's name on the phone, like notes.txt.")
    if (name == "." || name == "..") throw BadArgs("name must be a file name, not . or ..")
    if (name.any { it == '/' || it == '\\' }) throw BadArgs("name can't hold / or \\: it is a file name, not a path.")
    if (name.any { it.isISOControl() }) throw BadArgs("name can't hold a line break, NUL or other control characters.")
    if (name.toByteArray().size > MAX_NAME_BYTES) throw BadArgs("name is at most $MAX_NAME_BYTES bytes.")
    return name
}

/** Exactly one of `content` and `path`, checked; null when content is over [MAX_CONTENT_BYTES]. */
private suspend fun AgentToolsImpl.Call.source(): Source? {
    val content = rawString("content")
    val path = string("path")
    if ((content == null) == (path == null)) throw BadArgs("Pass either content or path (exactly one).")
    if (content != null) return decodeContent(content, string("encoding") ?: "text")?.let { Source.Content(it) }
    val file = try {
        Path.of(path!!)
    } catch (_: Exception) {
        throw BadArgs("path isn't a valid file path on this computer.")
    }
    if (!file.isAbsolute) throw BadArgs("path must be an absolute path on this computer.")
    return withContext(Dispatchers.IO) {
        when {
            Files.isSymbolicLink(file) -> throw BadArgs("path is a link; pass the file it points to.")
            Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS) -> throw BadArgs("path is a folder; push_file copies one file.")
            !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) -> throw BadArgs("path isn't a file on this computer.")
            !Files.isReadable(file) -> throw BadArgs("path can't be read.")
        }
        Source.Local(file, Files.size(file))
    }
}

/**
 * [content] as bytes: UTF-8 for `text`, decoded for `base64` (whitespace and line breaks ignored). Null when the bytes
 * would be over [max]; bad base64 or an unknown encoding is [BadArgs].
 */
internal fun decodeContent(content: String, encoding: String, max: Long = MAX_CONTENT_BYTES): ByteArray? = when (encoding) {
    "text" -> content.toByteArray().takeIf { it.size <= max }
    "base64" -> {
        val compact = content.filterNot { it.isWhitespace() }
        // Four base64 characters make three bytes: refuse before decoding what is clearly too big.
        if (compact.length / 4 * 3 > max + 3) {
            null
        } else {
            val bytes = try {
                Base64.getDecoder().decode(compact)
            } catch (_: IllegalArgumentException) {
                throw BadArgs("content isn't valid base64.")
            }
            bytes.takeIf { it.size <= max }
        }
    }
    else -> throw BadArgs("encoding must be \"text\" or \"base64\".")
}

/** Refuses [pkg] when it isn't debuggable (run-as would fail); null when it is. */
private suspend fun AgentToolsImpl.notDebuggable(serial: String, pkg: String): Reply? {
    val info = parseAppInfo(phone.adb.shell(serial, "dumpsys package $pkg"), pkg)
        ?: throw BadArgs("$pkg isn't installed on $serial.")
    if (info.debuggable) return null
    return Reply.Refused("$pkg isn't debuggable, so files can't be put in its data folder. Leave out package to use Download.")
}

/** Runs [cmd] with its exit code echoed after it: the output before the marker, and the code (null when missing). */
private suspend fun AgentToolsImpl.runWithExit(serial: String, cmd: String): Pair<String, Int?> {
    val raw = phone.adb.shell(serial, "$cmd 2>&1; echo $EXIT\$?")
    val at = raw.lastIndexOf(EXIT)
    if (at < 0) return raw to null
    return raw.substring(0, at) to raw.substring(at + EXIT.length).trim().toIntOrNull()
}
