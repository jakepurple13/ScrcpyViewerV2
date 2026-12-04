package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.files.Listing
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.files.hostFileName
import com.programmersbox.scrcpyviewer.files.hostUniquePath
import com.programmersbox.scrcpyviewer.files.listCommand
import com.programmersbox.scrcpyviewer.files.parseListing
import com.programmersbox.scrcpyviewer.files.shellQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path

@Serializable
data class FileEntryDto(val name: String, val dir: Boolean, val size: Long, val modified: Long, val locked: Boolean? = null)

@Serializable
data class FileListDto(val entries: List<FileEntryDto>, val truncated: Boolean, val note: String? = null)

@Serializable
data class PulledFileDto(val path: String, val size: Long, val text: String? = null)

private const val MAX_ENTRIES = 500
private const val MAX_PULL_BYTES = 200L * 1024 * 1024
private const val MAX_INLINE_BYTES = 64 * 1024
private const val EXIT = "__svwr_exit="

private const val PATH_HELP =
    "an absolute path on the phone (/sdcard/Download), or with package, a path inside the app's data folder (files/notes.txt)"

/** `list_dir` and `pull_file`: the phone's folders, and copies of its files in `~/Downloads/Scrcpy Vwr/agent`. */
internal fun AgentToolsImpl.fileTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "list_dir",
        "Lists a folder on the phone: each entry's name, whether it is a folder, size in bytes and modified time " +
            "(epoch ms). Give an absolute path, or package and a path inside that debuggable app's data folder. " +
            "At most $MAX_ENTRIES entries.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "path" to str("The folder: $PATH_HELP. Use . for the app's data folder itself."),
            "package" to str("A debuggable app's package name, e.g. com.example.app: path is then inside its data folder."),
            required = listOf("path"),
        ),
        readOnly = true, switch = AgentSwitch.FilesPull,
    ) {
        val target = phonePath()
        val serial = phoneSerial()
        target.pkg?.let { pkg -> notDebuggable(serial, pkg)?.let { return@tool it } }
        val (output, exit) = runWithExit(serial, target.shell(listCommand(target.path)))
        when (val listing = parseListing(output, exit)) {
            is Listing.Blocked -> AgentToolsImpl.Reply.Error(
                "Android won't let adb list ${target.path}: ${listing.message}", "$serial · blocked",
            )
            is Listing.Failed -> AgentToolsImpl.Reply.Error("Couldn't list ${target.path}: ${listing.reason}", "$serial · failed")
            is Listing.Entries -> {
                val all = listing.entries
                val shown = all.take(MAX_ENTRIES).map { FileEntryDto(it.name, it.isDir, it.size, it.mtimeMillis, it.locked.takeIf { l -> l }) }
                val truncated = all.size > MAX_ENTRIES
                val note = if (truncated) "Showing the first $MAX_ENTRIES of ${all.size} entries." else null
                val count = if (truncated) "$MAX_ENTRIES of ${all.size} entries" else "${all.size} entries"
                ok(FileListDto(shown, truncated, note), "$serial · $count")
            }
        }
    }
    reg.tool(
        "pull_file",
        "Copies one file from the phone to Downloads/Scrcpy Vwr/agent on this computer (never overwriting: a clashing " +
            "name gets \" (1)\"). Give an absolute path, or package and a path inside that debuggable app's data folder. " +
            "Files over ${MAX_PULL_BYTES / 1024 / 1024} MB are refused. Returns the saved path and size, and the text " +
            "when the file is UTF-8 text of at most ${MAX_INLINE_BYTES / 1024} KB.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "path" to str("The file: $PATH_HELP."),
            "package" to str("A debuggable app's package name, e.g. com.example.app: path is then inside its data folder."),
            required = listOf("path"),
        ),
        readOnly = true, switch = AgentSwitch.FilesPull,
    ) {
        val target = phonePath()
        // The saved name is the path's last segment only, never the raw path.
        val name = target.path.trimEnd('/').substringAfterLast('/')
        if (name.isEmpty() || name == "." || name == "..") throw BadArgs("path must name a file, like /sdcard/Download/photo.jpg.")
        val serial = phoneSerial()
        target.pkg?.let { pkg -> notDebuggable(serial, pkg)?.let { return@tool it } }
        val (statOut, statExit) = runWithExit(serial, target.direct("stat -L -c '%F|%s' ${shellQuote(target.path)}"))
        val line = statOut.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }.orEmpty()
        val type = line.substringBeforeLast('|', "")
        val size = line.substringAfterLast('|').toLongOrNull()
        if (statExit != 0 || size == null) {
            return@tool AgentToolsImpl.Reply.Error("Couldn't read ${target.path}: ${line.ifEmpty { "no answer" }}", "$serial · failed")
        }
        if (type == "directory") throw BadArgs("${target.path} is a folder; pull_file copies one file. Call list_dir to see what's in it.")
        if (!type.startsWith("regular")) throw BadArgs("${target.path} is a $type, not a regular file.")
        if (size > MAX_PULL_BYTES) {
            return@tool AgentToolsImpl.Reply.Refused(
                "${target.path} is ${formatSize(size)}; pull_file copies files up to ${MAX_PULL_BYTES / 1024 / 1024} MB.",
            )
        }
        val dir = phone.agentDownloads()
        val file = withContext(Dispatchers.IO) { createUnique(dir, hostFileName(name)) }
        // hostFileName keeps "/" out of the name; this is a second guard that the file lands in the agent folder.
        check(file.parent == dir) { "The file would land outside the agent folder" }
        val failure = try {
            if (target.pkg == null) {
                phone.adb.pull(serial, target.path, file)
            } else {
                val bytes = readInApp(serial, target)
                if (bytes != null) withContext(Dispatchers.IO) { Files.write(file, bytes) }
                if (bytes == null) "run-as couldn't read it." else null
            }
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { Files.deleteIfExists(file) }
            throw e
        }
        if (failure != null) {
            withContext(Dispatchers.IO) { Files.deleteIfExists(file) }
            return@tool AgentToolsImpl.Reply.Error("Couldn't copy ${target.path}: $failure", "$serial · failed")
        }
        val (saved, text) = withContext(Dispatchers.IO) { Files.size(file) to inlineText(file) }
        ok(PulledFileDto(file.toString(), saved, text), "$serial · ${file.fileName} · ${formatSize(saved)}")
    }
}

/**
 * Creates an empty file named [name] in [dir] (made when missing), or `name (1)`, `name (2)`, … when taken. Atomic, so
 * two pulls running at once never get the same file.
 */
private fun createUnique(dir: Path, name: String): Path {
    Files.createDirectories(dir)
    while (true) {
        try {
            return Files.createFile(hostUniquePath(dir, name))
        } catch (_: FileAlreadyExistsException) {
            // Another pull took the name between the check and the create: pick again.
        }
    }
}

/**
 * [target]'s bytes read inside its app with run-as, or null when the read failed. `exec:` merges stderr into the
 * bytes, so errors go to /dev/null and the exit code follows the file as a marker, which is cut off.
 */
private suspend fun AgentToolsImpl.readInApp(serial: String, target: PhonePath): ByteArray? {
    val raw = phone.adb.execOut(serial, target.shell("cat ${shellQuote(target.path)} 2>/dev/null; printf $EXIT%s \$?"))
    val marker = EXIT.toByteArray()
    val at = lastIndexOf(raw, marker)
    if (at < 0) return null
    val exit = String(raw, at + marker.size, raw.size - at - marker.size).trim().toIntOrNull()
    return if (exit == 0) raw.copyOf(at) else null
}

/** The last index of [needle] in [bytes], or -1. */
private fun lastIndexOf(bytes: ByteArray, needle: ByteArray): Int {
    for (i in bytes.size - needle.size downTo 0) {
        if (needle.indices.all { bytes[i + it] == needle[it] }) return i
    }
    return -1
}

/** A checked phone path: absolute, or relative to [pkg]'s data folder (read through run-as). */
private class PhonePath(val path: String, val pkg: String?) {
    /** [cmd] as it runs on the phone: inside the app through run-as when there is a package. */
    fun shell(cmd: String): String = if (pkg == null) cmd else "run-as $pkg sh -c ${shellQuote(cmd)}"

    /** One plain command (no shell syntax) [cmd], run as the app when there is a package. */
    fun direct(cmd: String): String = if (pkg == null) cmd else "run-as $pkg $cmd"
}

private fun AgentToolsImpl.Call.phonePath(): PhonePath {
    val path = string("path")?.takeIf { it.isNotEmpty() } ?: throw BadArgs("Pass path: $PATH_HELP.")
    if (path.any { it == '\u0000' || it == '\n' || it == '\r' }) throw BadArgs("path can't hold a line break or NUL.")
    val pkg = string("package") ?: run {
        if (!path.startsWith("/")) throw BadArgs("path must start with / (or pass package for a path inside an app's data folder).")
        return PhonePath(path, null)
    }
    if (!AgentToolsImpl.PACKAGE.matches(pkg)) throw BadArgs("package must be an Android package name like com.example.app.")
    if (path.startsWith("/")) throw BadArgs("With package, path is inside the app's data folder: leave out the leading /.")
    if (path.split('/').any { it == ".." }) throw BadArgs("With package, path can't hold .. segments.")
    // "./" first, so a path starting with "-" is never read as an option.
    return PhonePath(if (path == "." || path.startsWith("./")) path else "./$path", pkg)
}

/** Refuses [pkg] when it isn't debuggable (run-as would fail); null when it is. */
private suspend fun AgentToolsImpl.notDebuggable(serial: String, pkg: String): AgentToolsImpl.Reply? {
    val info = parseAppInfo(phone.adb.shell(serial, "dumpsys package $pkg"), pkg)
        ?: throw BadArgs("$pkg isn't installed on $serial.")
    if (info.debuggable) return null
    return AgentToolsImpl.Reply.Refused(
        "$pkg isn't debuggable, so its data folder can't be read. Pass an absolute path in shared storage instead.",
    )
}

/** Runs [cmd] with its exit code echoed after it: the output before the marker, and the code (null when missing). */
private suspend fun AgentToolsImpl.runWithExit(serial: String, cmd: String): Pair<String, Int?> {
    val raw = phone.adb.shell(serial, "$cmd 2>&1; echo $EXIT\$?")
    val at = raw.lastIndexOf(EXIT)
    if (at < 0) return raw to null
    return raw.substring(0, at) to raw.substring(at + EXIT.length).trim().toIntOrNull()
}

/** The file's text when it is at most [MAX_INLINE_BYTES] of valid UTF-8 without NUL; else null. */
private fun inlineText(file: Path): String? {
    if (Files.size(file) > MAX_INLINE_BYTES) return null
    val bytes = Files.readAllBytes(file)
    if (bytes.any { it == 0.toByte() }) return null
    return try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
