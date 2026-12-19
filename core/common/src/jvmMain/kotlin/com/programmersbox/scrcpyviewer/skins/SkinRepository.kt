package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.extension
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.name

/** Why a skin can't be picked or extended. */
sealed interface SkinError {
    data class Parse(val message: String, val line: Int?) : SkinError
    data class MissingParent(val name: String) : SkinError
    data class Cycle(val names: List<String>) : SkinError
    data object TooDeep : SkinError

    /** Another skin ([by]: its file name, or a sample's name) already has this name. */
    data class NameTaken(val by: String) : SkinError

    /** The picked skin's file is gone. */
    data object Missing : SkinError
}

/** What the skin's row and the editor warn about; the skin still works. */
sealed interface SkinWarning {
    data class Contrast(val warning: ContrastWarning) : SkinWarning
    data class FontMissing(val family: String) : SkinWarning
    data class Note(val text: String) : SkinWarning
}

/**
 * One skin in the list. [fileName] is null for a sample. [file] is null when the text doesn't parse; [error] is set
 * when the skin can't be used.
 */
data class SkinEntry(
    val id: SkinId,
    val name: String,
    val fileName: String?,
    val text: String,
    val file: SkinFile?,
    val error: SkinError?,
    val warnings: List<SkinWarning>,
)

/**
 * The sample skins and the user's skins in [dir] (`<data dir>/skins`). [start] scans the folder and keeps watching
 * it: a change is picked up within about a second and a half. A skin that breaks or disappears keeps its last good
 * look for the session ([resolve]).
 */
class SkinRepository(
    private val dir: Path,
    private val scope: CoroutineScope,
    installedFonts: () -> Set<String> = ::systemFontFamilies,
) {
    private val fonts by lazy { installedFonts().mapTo(mutableSetOf()) { it.lowercase() } }
    private val _entries = MutableStateFlow(emptyList<SkinEntry>())
    private val lastGood = ConcurrentHashMap<Pair<SkinId, Boolean>, ResolvedSkinSpec>()
    private val started = AtomicBoolean(false)
    private val scanLock = Any()

    /** The folder as the last scan saw it. */
    @Volatile private var scanned = emptyList<Triple<String, Long, Long>>()

    /** Samples first, then user skins by name, case ignored. */
    val entries: StateFlow<List<SkinEntry>> get() = _entries

    fun start() {
        if (!started.compareAndSet(false, true)) return
        rescan()
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(POLL_MS)
                if (fingerprint() == scanned) continue
                delay(DEBOUNCE_MS)
                rescan()
            }
        }
    }

    fun rescan() = synchronized(scanLock) {
        // Taken before reading, so a change made during the scan is seen by the next poll.
        scanned = fingerprint()
        val builtins = BuiltinSkins.files.map { (id, pair) ->
            val (text, file) = pair
            Loaded(id, file.name, null, text, file, emptyList(), null)
        }
        val users = userFiles().map(::load)
        val taken = mutableMapOf<String, String>()
        builtins.forEach { taken[it.name.lowercase()] = it.name }
        val named = users.map { u ->
            if (u.file == null) return@map u
            val by = taken[u.name.lowercase()]
            if (by != null) u.copy(error = SkinError.NameTaken(by)) else u.also { taken[u.name.lowercase()] = u.fileName!! }
        }
        val all = builtins + named
        val lookup: (String) -> SkinFile? = { name ->
            all.firstOrNull { it.error == null && it.file != null && it.name.equals(name, ignoreCase = true) }?.file
        }
        val entries = all.map { l ->
            if (l.file == null || l.error != null) return@map l.entry(emptyList())
            val light = SkinResolver.resolve(l.file, false, lookup)
            val error = light.toError()
            if (error != null) return@map l.copy(error = error).entry(emptyList())
            val spec = (light as SkinResolve.Ok).spec
            lastGood[l.id to false] = spec
            (SkinResolver.resolve(l.file, true, lookup) as? SkinResolve.Ok)?.let { lastGood[l.id to true] = it.spec }
            l.entry(warnings(spec, l.notes))
        }
        _entries.value = entries.take(builtins.size) +
            entries.drop(builtins.size).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** The skin [id] drawn light or [dark]: as it is now, or its last good look this session; null if it never had one. */
    fun resolve(id: SkinId, dark: Boolean): ResolvedSkinSpec? = lastGood[id to dark]

    internal fun userFiles(): List<Path> = try {
        if (!Files.isDirectory(dir)) emptyList()
        else Files.list(dir).use { s -> s.filter { it.extension == "json" && Files.isRegularFile(it) }.toList() }
            .sortedBy { it.name }
    } catch (e: IOException) {
        emptyList()
    }

    private fun load(path: Path): Loaded {
        val id = SkinId(path.name)
        val fallbackName = path.name.removeSuffix(".json")
        val text = try {
            if (Files.size(path) > SkinParser.MAX_BYTES) {
                return Loaded(id, fallbackName, path.name, "", null, emptyList(),
                    SkinError.Parse("The file is larger than 1 MB.", null))
            }
            Files.readString(path)
        } catch (e: IOException) {
            return Loaded(id, fallbackName, path.name, "", null, emptyList(),
                SkinError.Parse("Could not read the file: ${e.message}", null))
        }
        return when (val p = SkinParser.parse(text)) {
            is SkinParse.Ok -> Loaded(id, p.file.name, path.name, text, p.file, p.notes, null)
            is SkinParse.Failed -> Loaded(id, fallbackName, path.name, text, null, emptyList(), SkinError.Parse(p.message, p.line))
        }
    }

    private fun warnings(spec: ResolvedSkinSpec, notes: List<String>): List<SkinWarning> {
        val families = listOfNotNull(spec.type.font, spec.type.display) +
            spec.recipes.values.flatMap { r -> listOf(r) + r.states.values }.mapNotNull { it.font }
                .filter { it != "display" }
        val missing = families.distinct().filter { it.lowercase() !in fonts }.map { SkinWarning.FontMissing(it) }
        return contrastWarnings(spec).map { SkinWarning.Contrast(it) } + missing + notes.map { SkinWarning.Note(it) }
    }

    private fun fingerprint(): List<Triple<String, Long, Long>> = userFiles().map { p ->
        try {
            Triple(p.name, Files.size(p), p.getLastModifiedTime().toMillis())
        } catch (e: IOException) {
            Triple(p.name, -1L, -1L)
        }
    }

    private fun SkinResolve.toError(): SkinError? = when (this) {
        is SkinResolve.Ok -> null
        is SkinResolve.MissingParent -> SkinError.MissingParent(name)
        is SkinResolve.Cycle -> SkinError.Cycle(names)
        SkinResolve.TooDeep -> SkinError.TooDeep
    }

    private data class Loaded(
        val id: SkinId,
        val name: String,
        val fileName: String?,
        val text: String,
        val file: SkinFile?,
        val notes: List<String>,
        val error: SkinError?,
    ) {
        fun entry(warnings: List<SkinWarning>) = SkinEntry(id, name, fileName, text, file, error, warnings)
    }

    private companion object {
        const val POLL_MS = 1_000L
        const val DEBOUNCE_MS = 300L
    }
}

/** The font families installed on this computer. */
fun systemFontFamilies(): Set<String> =
    GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
