package com.programmersbox.scrcpyviewer.skins

import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.extension
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.writeText

/**
 * Watches [dir] (`<data dir>/skins-inbox`) for `*.json` skins and `*.vwrskin` packages that AI tools drop in. A clean
 * skin (see [SkinRepository.check] and [SkinRepository.checkPackage]) is written through [skins] and becomes the current look; each one is announced on
 * [messages]. A skin with any problem goes to `rejected/` with a `.error.txt` the AI reads and fixes.
 */
class SkinInbox(
    private val dir: Path,
    private val skins: SkinRepository,
    private val settings: AppSettings,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Throws so far per file name and modified time: a file that keeps throwing is given up on, not retried forever. */
    private val failures = HashMap<Pair<String, Long>, Int>()

    private val rejectedDir get() = dir.resolve("rejected")

    /** Starts polling. Never throws: a folder that can't be created is reported once and retried on each poll. */
    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            var reportedFolderError = false
            while (isActive) {
                try {
                    Files.createDirectories(rejectedDir)
                    reportedFolderError = false
                } catch (e: Exception) {
                    if (!reportedFolderError) System.err.println("Skins inbox folder can't be created: $e")
                    reportedFolderError = true
                    delay(POLL_MS)
                    continue
                }
                try {
                    processOnce()
                } catch (e: Exception) {
                    System.err.println("Skins inbox scan failed: $e")
                }
                delay(POLL_MS)
            }
        }
    }

    /** One scan of the inbox, oldest file first, so the newest skin is picked last. */
    fun processOnce() {
        val files = try {
            Files.list(dir).use { s ->
                s.filter { it.isRegularFile() && it.extension.lowercase().let { e -> e == "json" || e == "vwrskin" } }
                    .map { it to it.getLastModifiedTime().toMillis() }
                    .toList()
            }
        } catch (e: IOException) {
            return
        }
        failures.keys.retainAll(files.mapTo(mutableSetOf()) { (file, modified) -> file.name to modified })
        files.sortedWith(compareBy({ it.second }, { it.first.name })).forEach { (file, modified) ->
            try {
                if (file.extension.lowercase() == "vwrskin") processPackage(file, modified) else processFile(file, modified)
                failures.remove(file.name to modified)
            } catch (e: Exception) {
                val key = file.name to modified
                val count = (failures[key] ?: 0) + 1
                System.err.println("Skins inbox couldn't process ${file.name} (try $count of $MAX_THROWS): $e")
                if (count < MAX_THROWS) {
                    failures[key] = count
                } else {
                    failures.remove(key)
                    try {
                        reject(file, listOf("Couldn't read this skin: ${e.message ?: e}"))
                    } catch (e2: Exception) {
                        System.err.println("Skins inbox couldn't reject ${file.name}: $e2")
                    }
                }
            }
        }
    }

    private fun processFile(file: Path, modified: Long) {
        if (Files.size(file) > SkinParser.MAX_BYTES) return reject(file, listOf("The file is larger than 1 MB."))
        val check = skins.check(Files.readString(file))
        val skin = check.file
        if (skin == null) {
            // A writer may still be mid-write; give it a moment before calling the file bad.
            if (clock() - modified < RETRY_WINDOW_MS) return
            return reject(file, check.problems)
        }
        if (check.problems.isNotEmpty()) return reject(file, check.problems)
        // A loose file carries no pictures: it may only point at those of the folder skin it replaces.
        skins.inboxImageProblems(skin).takeIf { it.isNotEmpty() }?.let { return reject(file, it) }
        val (id, replaced) = skins.putFromInbox(skin).getOrElse {
            return reject(file, listOf("Could not save the skin: ${it.message}"))
        }
        settings.update { it.copy(themeStyle = ThemeStyle.Custom.name, customSkin = id.value) }
        Files.deleteIfExists(file)
        announce(skin, id, replaced)
    }

    private fun processPackage(file: Path, modified: Long) {
        // One unpack: the package is checked and, when clean, installed from the same unpacked folder.
        val (check, put) = skins.checkAndPutPackageFromInbox(file)
        val skin = check.file
        if (skin == null) {
            // A writer may still be mid-write; give it a moment before calling the package bad.
            if (clock() - modified < RETRY_WINDOW_MS) return
            return reject(file, check.problems)
        }
        if (check.problems.isNotEmpty()) return reject(file, check.problems)
        val (id, replaced) = put!!.getOrElse {
            return reject(file, listOf("Could not save the skin: ${it.message}"))
        }
        settings.update { it.copy(themeStyle = ThemeStyle.Custom.name, customSkin = id.value) }
        Files.deleteIfExists(file)
        announce(skin, id, replaced)
    }

    private fun announce(skin: SkinFile, id: SkinId, replaced: Boolean) {
        val name = skins.entries.value.firstOrNull { it.id == id }?.name ?: skin.name
        val author = skin.author?.takeIf { it.isNotBlank() } ?: "AI"
        _messages.tryEmit(if (replaced) "✦ $author updated the skin $name" else "✦ $author made the skin $name")
    }

    private fun reject(file: Path, problems: List<String>) {
        Files.createDirectories(rejectedDir)
        Files.move(file, rejectedDir.resolve(file.name), StandardCopyOption.REPLACE_EXISTING)
        rejectedDir.resolve("${file.name}.error.txt").writeText(problems.joinToString("\n") + "\n")
    }

    private companion object {
        const val POLL_MS = 1000L
        const val RETRY_WINDOW_MS = 2000L
        const val MAX_THROWS = 3
    }
}
