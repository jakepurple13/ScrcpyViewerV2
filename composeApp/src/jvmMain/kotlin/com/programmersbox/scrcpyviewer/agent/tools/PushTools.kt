package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.PACKAGE
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.serialOr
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

private const val MB = 1024L * 1024
private const val MAX_FILE_BYTES = 200 * MB
internal const val MAX_CONTENT_BYTES = 3 * MB
private const val MAX_NAME_BYTES = 255
private const val CHIP_NAME = 60
private const val CHIP_PATH = 120
private const val DOWNLOAD = "/sdcard/Download"
private const val HOP = "/data/local/tmp/svwr_"

/** `push_file`: copies a file from the agent or this computer to the phone's Download folder or a debuggable app's files. */
internal fun AgentToolsImpl.pushTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "push_file",
        "Copies a file to the phone: into /sdcard/Download, or with package into files/ of that debuggable app's data " +
            "folder. Give the file's name and either content (text, or base64 with encoding; up to " +
            "${MAX_CONTENT_BYTES / MB} MB) or path, an absolute path of a file in the user's home folder on this " +
            "computer, outside hidden folders (up to ${MAX_FILE_BYTES / MB} MB). A file with the same name is replaced, " +
            "and the answer says so.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "name" to str("The file's name on the phone, like notes.txt: no folders (no / or \\), not . or .."),
            "content" to str("The file's content. Leave out when you pass path."),
            "encoding" to str("How content is written: text (UTF-8, the default) or base64 for binary files.", listOf("text", "base64")),
            "path" to str("An absolute path of a file in the user's home folder on this computer. Leave out when you pass content."),
            "package" to str("A debuggable app's package name, like com.example.app: the file goes into its files/ folder."),
            required = listOf("name"),
        ),
        readOnly = false, switch = AgentSwitch.FilesPush,
    ) {
        val name = fileName()
        val pkg = string("package")?.also {
            if (!PACKAGE.matches(it)) throw BadArgs("package must be an Android package name like com.example.app.")
        }
        val home = phone.home()
        val source = source(home) ?: return@tool Reply.Refused(
            "That content is over ${MAX_CONTENT_BYTES / MB} MB. Save it to a file in the user's home folder and pass path instead.",
        )
        if (source is Source.Local) tooBig(source)?.let { return@tool it }
        val where = if (pkg == null) "Download" else "$pkg's files"
        val from = if (source is Source.Local) "${source.shown.take(CHIP_PATH)} as " else ""
        // Where the file lands, and the command (inside the app for a package) that says what is there now.
        val target = if (pkg == null) "$DOWNLOAD/$name" else "./files/$name"
        val shown = if (pkg == null) target else "files/$name in $pkg's data folder"
        // The phone checks are reads: once before asking, so the user is never asked about a push that can't
        // happen, and again after, since the phone may have changed while the user was asked.
        val asked = phoneSerial()
        if (pkg != null) notDebuggable(asked, pkg)?.let { return@tool it }
        existingKind(asked, pkg, name, target)
        val serial = change(AgentSwitch.FilesPush, "copy $from${name.take(CHIP_NAME)} to $where", asked).serialOr { return@tool it }
        if (pkg != null) notDebuggable(serial, pkg)?.let { return@tool it }
        val existing = existingKind(serial, pkg, name, target)

        // The file may have changed while the user was asked: check it again, and push its real path.
        val checked = when (source) {
            is Source.Local -> localFile(source.path, home).also { now -> tooBig(now)?.let { return@tool it } }
            is Source.Content -> source
        }
        val local = when (checked) {
            is Source.Local -> checked.real
            is Source.Content -> withContext(Dispatchers.IO) { tempCopy(phone.pushCacheDir(), checked.bytes) }
        }
        val size = checked.size
        val failure = try {
            if (pkg == null) phone.adb.push(serial, local, target) else pushIntoApp(serial, pkg, local, target)
        } finally {
            if (checked is Source.Content) withContext(NonCancellable + Dispatchers.IO) { Files.deleteIfExists(local) }
        }
        if (failure != null) return@tool Reply.Error("Couldn't copy $name to the phone: $failure", "$serial · failed")
        val sized = formatSize(size)
        val text = if (existing != null) {
            "Replaced $shown ($sized): a file with that name was already there."
        } else {
            "Copied $sized to $shown."
        }
        val what = if (checked is Source.Local) "${checked.shown} → $name" else name
        Reply.Ok(text, "$serial · $what · $sized${if (existing != null) " · replaced" else ""}")
    }
}

/**
 * What is at [target] on the phone now ("regular file", …), inside [pkg] when given; null when nothing is. Refuses
 * a folder or anything else that isn't a plain file, since the push can't replace it.
 */
private suspend fun AgentToolsImpl.existingKind(serial: String, pkg: String?, name: String, target: String): String? {
    val probe = (if (pkg == null) "" else "run-as $pkg ") + "stat -c %F ${shellQuote(target)}"
    val (probeOut, probeExit) = runWithExit(serial, probe)
    val existing = if (probeExit == 0) probeOut.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() } else null
    if (existing != null && !existing.startsWith("regular")) {
        val kind = if (existing == "directory") "folder" else existing
        throw BadArgs("${if (pkg == null) target else "files/$name"} is a $kind on the phone; pick another name.")
    }
    return existing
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
        if (chmodExit != 0) return exitDetail(chmodOut, chmodExit)
        val copy = "mkdir -p files && cp ${shellQuote(hop)} ${shellQuote(target)}"
        val (out, exit) = runWithExit(serial, "run-as $pkg sh -c ${shellQuote(copy)}")
        return if (exit == 0) null else exitDetail(out, exit)
    } finally {
        withContext(NonCancellable) { runCatching { phone.adb.shell(serial, "rm -f ${shellQuote(hop)} 2>&1; echo $EXIT_MARKER\$?") } }
    }
}

private val random = SecureRandom()

private fun randomHex(): String = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }

/** What to push: bytes the agent sent, or a file on this computer. */
private sealed interface Source {
    val size: Long

    class Content(val bytes: ByteArray) : Source {
        override val size: Long get() = bytes.size.toLong()
    }

    /** [path] as given; [real] with every link resolved; [shown] as `~/Documents/a.txt`. */
    class Local(val path: Path, val real: Path, val shown: String, override val size: Long) : Source
}

/** Folders right below home that hold other apps' data: never pushed from. */
private val SECRET_FOLDERS = listOf("Library", "AppData")

private const val OUTSIDE_HOME = "push_file only copies files from your home folder, outside hidden folders. Ask the user " +
    "to copy that file somewhere in their home folder first."

/** Refuses [file] over [MAX_FILE_BYTES]; null when it fits. */
private fun tooBig(file: Source.Local): Reply? = if (file.size <= MAX_FILE_BYTES) {
    null
} else {
    Reply.Refused("${file.shown} is ${formatSize(file.size)}; push_file copies files up to ${MAX_FILE_BYTES / MB} MB.")
}

/** [bytes] in a new temp file in [dir]; the file is removed when writing fails. */
private fun tempCopy(dir: Path, bytes: ByteArray): Path {
    val file = Files.createTempFile(Files.createDirectories(dir), "push-", ".tmp")
    try {
        Files.write(file, bytes)
    } catch (t: Throwable) {
        Files.deleteIfExists(file)
        throw t
    }
    return file
}

/** Deletes `push_file`'s leftover temp copies: at app start and when the agent server stops. */
fun sweepAgentPushCache(dir: Path) {
    runCatching { dir.toFile().deleteRecursively() }
}

/**
 * [file] checked as a computer file push_file may send: absolute, not a link, a readable regular file, and (links in
 * its folders resolved) inside [home] with no hidden folder or name below it.
 */
private suspend fun localFile(file: Path, home: Path): Source.Local = withContext(Dispatchers.IO) {
    if (!file.isAbsolute) throw BadArgs("path must be an absolute path on this computer.")
    if (Files.isSymbolicLink(file)) throw BadArgs("path is a link; pass the file it points to.")
    val real = try {
        file.toRealPath()
    } catch (_: Exception) {
        throw BadArgs("path isn't a file on this computer.")
    }
    val realHome = try {
        home.toRealPath()
    } catch (_: Exception) {
        throw BadArgs(OUTSIDE_HOME)
    }
    if (!real.startsWith(realHome) || real == realHome) throw BadArgs(OUTSIDE_HOME)
    val below = realHome.relativize(real)
    if (below.any { it.toString().startsWith(".") }) throw BadArgs(OUTSIDE_HOME)
    // Library (macOS) and AppData (Windows) hold other apps' data and secrets.
    if (SECRET_FOLDERS.any { it.equals(below.first().toString(), ignoreCase = true) }) throw BadArgs(OUTSIDE_HOME)
    when {
        Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS) -> throw BadArgs("path is a folder; push_file copies one file.")
        !Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS) -> throw BadArgs("path isn't a file on this computer.")
        !Files.isReadable(real) -> throw BadArgs("path can't be read.")
    }
    Source.Local(file, real, "~/" + below.joinToString("/"), Files.size(real))
}

/** The `name` argument: one plain file name, never a path. */
private fun AgentToolsImpl.Call.fileName(): String {
    val name = string("name") ?: throw BadArgs("Pass name: the file's name on the phone, like notes.txt.")
    if (name == "." || name == "..") throw BadArgs("name must be a file name, not . or ..")
    if (name.any { it == '/' || it == '\\' }) throw BadArgs("name can't hold / or \\: it is a file name, not a path.")
    if (name.any { it.isISOControl() }) throw BadArgs("name can't hold a line break, NUL or other control characters.")
    if (name.any { Character.getType(it) == Character.FORMAT.toInt() }) {
        throw BadArgs("name can't hold invisible formatting characters (direction marks, zero-width spaces).")
    }
    if (name.toByteArray().size > MAX_NAME_BYTES) throw BadArgs("name is at most $MAX_NAME_BYTES bytes.")
    return name
}

/** Exactly one of `content` and `path`, checked; null when content is over [MAX_CONTENT_BYTES]. */
private suspend fun AgentToolsImpl.Call.source(home: Path): Source? {
    val encoding = string("encoding") ?: "text"
    if (encoding != "text" && encoding != "base64") throw BadArgs("encoding must be \"text\" or \"base64\".")
    val content = rawString("content")
    val path = string("path")
    if ((content == null) == (path == null)) throw BadArgs("Pass either content or path (exactly one).")
    if (content != null) return decodeContent(content, encoding)?.let { Source.Content(it) }
    val file = try {
        Path.of(path!!)
    } catch (_: Exception) {
        throw BadArgs("path isn't a valid file path on this computer.")
    }
    return localFile(file, home)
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
