package com.programmersbox.scrcpyviewer.skins

import com.programmersbox.scrcpyviewer.skins.winamp.WinampConversion
import com.programmersbox.scrcpyviewer.skins.winamp.WinampConverter
import com.programmersbox.scrcpyviewer.skins.winamp.WinampFiles
import com.programmersbox.scrcpyviewer.skins.winamp.WinampRow
import com.programmersbox.scrcpyviewer.skins.winamp.WinampZip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.FontMgr
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileVisitOption
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.extension
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.relativeTo

sealed interface ImportResult {
    /** [notes] name what the import left out of a package, such as `Skipped readme.txt`. */
    data class Imported(
        val id: SkinId,
        val notes: List<String> = emptyList(),
        /** Set when the file was a Winamp skin: what the converter made and its summary rows. */
        val winamp: WinampConversion? = null,
    ) : ImportResult

    /** A user skin named [existing] is already here: ask Replace or Keep both. */
    data class Clash(val existing: String) : ImportResult
    data class Invalid(val error: SkinError) : ImportResult

    /** The skin was fine but couldn't be written. */
    data class Failed(val message: String) : ImportResult
}

enum class ClashChoice { Replace, KeepBoth }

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

/** The error in words, for a row's tag and the import refusal. */
fun SkinError.label(): String = when (this) {
    is SkinError.Parse -> if (line != null) "Line $line: $message" else message
    is SkinError.MissingParent -> "Extends missing $name"
    is SkinError.Cycle -> "Extends loop: ${names.joinToString(" → ")}"
    SkinError.TooDeep -> "Extends chain too deep"
    is SkinError.NameTaken -> "Name already used by $by"
    SkinError.Missing -> "File missing"
}

/** A file name stem for [name]: lower case, other characters to `-`, `skin` when nothing is left. */
fun skinSlug(name: String): String =
    name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "skin" }

/** What the skin's row and the editor warn about; the skin still works. */
sealed interface SkinWarning {
    data class Contrast(val warning: ContrastWarning) : SkinWarning
    data class FontMissing(val family: String) : SkinWarning
    data class Note(val text: String) : SkinWarning
}

/** One warning in words, for the skins inbox's `.error.txt`. */
fun SkinWarning.describe(): String = when (this) {
    is SkinWarning.Contrast -> {
        val c = warning.check
        val where = c.slot.json + (c.state?.let { ".${it.json}" } ?: "")
        "${c.label} ($where): contrast ${"%.2f".format(java.util.Locale.ROOT, warning.ratio)}:1, needs ${c.needed}:1"
    }
    is SkinWarning.FontMissing -> "Font not installed on this computer: $family"
    is SkinWarning.Note -> "Ignored: $text"
}

/** What [SkinRepository.check] found; no [problems] means the skin is clean. [file] is null when the text doesn't parse. */
data class SkinCheck(val file: SkinFile?, val problems: List<String>)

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
    /** The opaque `0xFFRRGGBB` average of an image's middle (inside the slice), or null when it can't be read. */
    private val imageColor: (file: Path, slice: List<Int>) -> Long? = { _, _ -> null },
    installedFonts: () -> Set<String> = ::systemFontFamilies,
) {
    /** The user's skins folder, for Open skins folder. It may not exist until the first skin is written. */
    val skinsDir: Path get() = dir

    private val fonts by lazy { installedFonts().mapTo(mutableSetOf()) { it.lowercase() } }
    private val _entries = MutableStateFlow(emptyList<SkinEntry>())
    private val lastGood = ConcurrentHashMap<Pair<SkinId, Boolean>, ResolvedSkinSpec>()
    private val started = AtomicBoolean(false)
    private val scanLock = Any()

    /** How many packages [readPackage] has unpacked: a test seam for "a clean inbox package is unpacked once". */
    internal val unpacks = AtomicInteger()

    /** How many times a Winamp zip was scanned; a test seam. */
    internal val winampScans = AtomicInteger()

    /** The last zip [isWinamp] scanned, kept for the import that follows so one import scans once. */
    private class Inspected(val source: Path, val size: Long, val modified: Long, val result: Result<WinampFiles?>)

    @Volatile
    private var inspected: Inspected? = null

    /** How many times a Winamp skin was converted; a test seam. */
    internal val winampConversions = AtomicInteger()

    /**
     * A conversion whose install found a clash only afterwards (a skin of that name arrived while it converted): kept, in
     * its `.import-*` folder, for the answer, so the answered import installs it instead of converting again.
     */
    private class Converted(val source: Path, val size: Long, val modified: Long, val temp: Path, val conversion: WinampConversion)

    private var converted: Converted? = null
    private val imageColors = ConcurrentHashMap<Triple<Path, Long, List<Int>>, Long>()

    /** The [imageColors] keys the scan in progress asked for; what it didn't ask for is dropped when it ends. */
    private val colorsUsed = ConcurrentHashMap.newKeySet<Triple<Path, Long, List<Int>>>()

    /** The folder as the last scan saw it. */
    @Volatile private var scanned = emptyList<Triple<String, Long, Long>>()

    /** Samples first, then user skins by name, case ignored. */
    val entries: StateFlow<List<SkinEntry>> get() = _entries

    fun start() {
        if (!started.compareAndSet(false, true)) return
        sweepLeftovers()
        rescan()
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(POLL_MS)
                poll()
            }
        }
    }

    /** Removes the `.import-*`, `.replaced-*` and `.edit-*` folders an import or editor that was cut short left; links are removed, never followed. */
    private fun sweepLeftovers() {
        runCatching {
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return
            val stale = Files.list(dir).use { s -> s.filter { it.name.startsWith(".import-") || it.name.startsWith(".replaced-") || it.name.startsWith(EDIT_PREFIX) }.toList() }
            if (stale.any { it.name.startsWith(".replaced-") }) rescan()
            val listed = _entries.value.filter { !it.id.isBuiltin }.mapTo(mutableSetOf()) { it.name.lowercase() }
            stale.forEach { leftover ->
                runCatching {
                    // A skin set aside by a replace that never finished is the only copy: put it back when nothing took its place.
                    // A crash after the new skin landed leaves the old one's aside too: restoring it would list the name twice.
                    val origin = asideOrigin(leftover.name)
                    val asideName = origin?.let { asideSkinName(leftover) }?.lowercase()
                    if (origin != null && !Files.exists(dir.resolve(origin), LinkOption.NOFOLLOW_LINKS) && (asideName == null || asideName !in listed)) {
                        Files.move(leftover, dir.resolve(origin))
                        asideName?.let(listed::add)
                    } else {
                        deleteTree(leftover)
                    }
                }
            }
            recoverImageSwaps()
        }
    }

    /** The skin name inside an aside (its `skin.json`, or the file itself), or null when it can't be read. */
    private fun asideSkinName(aside: Path): String? = runCatching {
        val text = if (Files.isDirectory(aside, LinkOption.NOFOLLOW_LINKS)) {
            Files.readString(aside.resolve(SKIN_JSON))
        } else {
            Files.readString(aside)
        }
        (SkinParser.parse(text) as? SkinParse.Ok)?.file?.name
    }.getOrNull()

    /** The skin's own file or folder name inside a `.replaced-<uuid>-<name>` aside, or null for any other name. */
    private fun asideOrigin(asideName: String): String? {
        val rest = asideName.removePrefix(".replaced-")
        if (rest == asideName || rest.length <= UUID_LENGTH + 1 || rest[UUID_LENGTH] != '-') return null
        return rest.substring(UUID_LENGTH + 1).takeIf { !it.startsWith(".") && '/' !in it && '\\' !in it }
    }

    /**
     * A save cut short mid-swap leaves `.images-old-*` (the real pictures) and maybe `.images-new-*` in a skin folder:
     * each old picture that `images/` lacks goes back (never over one it has), the rest of the old folder is dropped; the new and failed ones are always dropped.
     */
    private fun recoverImageSwaps() {
        val folders = Files.list(dir).use { s ->
            s.filter { !it.name.startsWith(".") && Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.toList()
        }
        for (folder in folders) runCatching {
            val leftovers = Files.list(folder).use { s -> s.filter { it.name.startsWith(".images-") }.toList() }
            val images = folder.resolve("images")
            val olds = leftovers.filter { it.name.startsWith(".images-old-") }.sortedBy { it.name }
            if (!Files.exists(images, LinkOption.NOFOLLOW_LINKS) && olds.isNotEmpty()) Files.createDirectories(images)
            // Whatever images/ lacks comes back from the old pictures (no overwrite); the rest is dropped.
            for (old in olds) {
                runCatching {
                    if (Files.isDirectory(old, LinkOption.NOFOLLOW_LINKS)) {
                        Files.walk(old).use { w ->
                            w.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList().forEach { file ->
                                val dest = images.resolve(old.relativize(file).toString())
                                if (!Files.exists(dest, LinkOption.NOFOLLOW_LINKS)) {
                                    Files.createDirectories(dest.parent)
                                    Files.move(file, dest)
                                }
                            }
                        }
                    }
                }
                runCatching { deleteTree(old) }
            }
            leftovers.filter { it.name.startsWith(".images-failed-") }.forEach { runCatching { deleteTree(it) } }
            leftovers.filter { it.name.startsWith(".images-new-") }.forEach { runCatching { deleteTree(it) } }
        }
    }

    /** One look at the folder: a change is rescanned after a short wait. */
    internal suspend fun poll() {
        // A scan that fails (a file changing under it) must not end the watching, and the next poll must retry it:
        // rescan() records the folder before reading it, so a failed scan is made to look unseen.
        try {
            if (fingerprint() == scanned) return
            delay(DEBOUNCE_MS)
            rescan()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            scanned = UNSCANNED
        }
    }

    /** Test seam: moves an unpacked package folder (first) to its place (second). */
    internal var install: (Path, Path) -> Unit = { from, to -> Files.move(from, to) }

    /** Test seam: removes the unpacked temp folder of a package import. */
    internal var cleanup: (Path) -> Unit = { deleteTree(it) }

    /** Test seam: runs in a save after the old `images/` is set aside, before the new one is moved in. */
    internal var afterOldMoved: () -> Unit = {}

    /** Test seam: runs inside [rescan] after the folder is recorded, before it is read. */
    internal var duringScan: () -> Unit = {}

    fun rescan() = synchronized(scanLock) {
        // Taken before reading, so a change made during the scan is seen by the next poll.
        scanned = fingerprint()
        colorsUsed.clear()
        duringScan()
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
        // An image that didn't change keeps its average (the key holds its stamp); one that went away or changed is dropped.
        imageColors.keys.retainAll(colorsUsed)
        _entries.value = entries.take(builtins.size) +
            entries.drop(builtins.size).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** The skin [id] drawn light or [dark]: as it is now, or its last good look this session; null if it never had one. */
    fun resolve(id: SkinId, dark: Boolean): ResolvedSkinSpec? = lastGood[id to dark]

    /** Writes a new skin that extends [startFrom] (a skin's name, or `"Material"`) and returns its id. */
    fun create(name: String, startFrom: String): Result<SkinId> = writing {
        val unique = uniqueName(name.trim().ifEmpty { "My skin" })
        val path = uniqueFile(slug(unique))
        writeAtomic(path, SkinJson.encode(SkinFile(name = unique, author = "You", extends = startFrom)))
        rescan()
        SkinId(path.name)
    }

    /** Writes [file] as a new skin under a name no other skin has (a number is added on a clash) and returns its id. */
    fun createFrom(file: SkinFile): Result<SkinId> = writing {
        val unique = uniqueName(file.name)
        val path = uniqueFile(slug(unique))
        writeAtomic(path, SkinJson.encode(file.copy(name = unique)))
        rescan()
        SkinId(path.name)
    }

    /**
     * Everything that would keep [text] from being a clean skin here: parse errors, ignored entries, a missing or
     * looping `extends`, and the warnings of light and dark. Dark lines that light doesn't share start with `Dark: `.
     */
    fun check(text: String): SkinCheck {
        val parsed = SkinParser.parse(text)
        if (parsed is SkinParse.Failed) return SkinCheck(null, listOf(SkinError.Parse(parsed.message, parsed.line).label()))
        return checkParsed(parsed as SkinParse.Ok)
    }

    private fun checkParsed(ok: SkinParse.Ok): SkinCheck {
        // The samples come with the first scan; a check that runs before it would miss every `extends`.
        if (_entries.value.isEmpty()) rescan()
        val lookup = lookup()
        // A sample's name is saved under the next free name (putFromInbox), so resolve it as that: a skin named
        // "Equalizer" that extends the sample isn't a loop.
        val sampleNamed = _entries.value.any { it.id.isBuiltin && it.name.equals(ok.file.name, ignoreCase = true) }
        val asSaved = if (sampleNamed) ok.file.copy(name = uniqueName(ok.file.name)) else ok.file
        val light = SkinResolver.resolve(asSaved, false, lookup)
        light.toError()?.let { return SkinCheck(ok.file, listOf(it.label())) }
        val lightSpec = (light as SkinResolve.Ok).spec
        val lightLines = warnings(lightSpec, ok.notes).map { it.describe() } +
            unknownColors(ok.file, lightSpec.colors.keys)
        val dark = SkinResolver.resolve(asSaved, true, lookup)
        val darkLines = (dark as? SkinResolve.Ok)?.let { d -> warnings(d.spec, emptyList()).map { it.describe() } }
            ?: listOfNotNull(dark.toError()?.label())
        return SkinCheck(ok.file, (lightLines + darkLines.filter { it !in lightLines }.map { "Dark: $it" }).distinct())
    }

    /** A line for each `$name` in [file]'s own recipes that isn't one of the [known] colors: it would draw nothing. */
    private fun unknownColors(file: SkinFile, known: Set<String>): List<String> = buildList {
        fun color(c: SkinColor?, path: String) {
            if (c is SkinColor.Token && c.name !in known) add("Unknown color \$${c.name} in $path")
        }
        fun recipe(r: Recipe, path: String) {
            when (val f = r.fill) {
                is SkinFill.Solid -> color(f.color, "$path.fill")
                is SkinFill.Gradient -> f.colors.forEach { color(it, "$path.fill") }
                is SkinFill.Pattern -> {
                    color(f.color, "$path.fill")
                    color(f.on, "$path.fill")
                }
                is SkinFill.Image, null -> Unit
            }
            color(r.text, "$path.text")
            color(r.border?.color, "$path.border")
            r.shadow?.forEach { color(it.color, "$path.shadow") }
            r.states.forEach { (state, over) -> recipe(over, "$path.states.${state.json}") }
        }
        file.components.forEach { (slot, r) -> recipe(r, "components.${slot.json}") }
    }.distinct()

    /**
     * Writes a skin an AI tool dropped in the inbox. A user skin with the same name (any case) gets its text replaced
     * and keeps its id; otherwise it is a new skin, numbered when a sample has the name. The Boolean is true for a
     * replace.
     */
    fun putFromInbox(file: SkinFile): Result<Pair<SkinId, Boolean>> = writing {
        val mine = entries.value.firstOrNull { !it.id.isBuiltin && it.name.equals(file.name, ignoreCase = true) }
        if (mine != null) {
            writeAtomic(pathOf(mine.id), SkinJson.encode(file))
            rescan()
            mine.id to true
        } else {
            val unique = uniqueName(file.name)
            val path = uniqueFile(slug(unique))
            writeAtomic(path, SkinJson.encode(file.copy(name = unique)))
            rescan()
            SkinId(path.name) to false
        }
    }

    /** Replaces a user skin's text. Refuses samples and text that doesn't parse; the file is left as it was. */
    fun save(id: SkinId, text: String): Result<Unit> = writing {
        require(!id.isBuiltin) { "Samples are read only." }
        val parsed = SkinParser.parse(text)
        require(parsed is SkinParse.Ok) { (parsed as SkinParse.Failed).message }
        writeAtomic(pathOf(id), text)
        rescan()
    }

    /**
     * Makes `<dir>/.edit-<uuid>/images/` holding a copy of folder skin [id]'s `images/` (links are not followed); a loose
     * skin or a sample gets it empty. Returns the `.edit-<uuid>` folder.
     */
    fun stageImages(id: SkinId): Path = synchronized(scanLock) {
        Files.createDirectories(dir)
        val staging = inside(dir.resolve("$EDIT_PREFIX${UUID.randomUUID()}"))
        val images = staging.resolve("images")
        Files.createDirectories(images)
        try {
            val source = folderOf(id)?.resolve("images")
            if (source != null && Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) copyTree(source, images)
        } catch (e: Exception) {
            runCatching { deleteTree(staging) }
            throw e
        }
        staging
    }

    /**
     * Brings [staging]'s `images/` up to what skin [id] has on disk: each file of the skin's `images/` whose name isn't in
     * [added] and whose bytes differ replaces the staged one. Nothing staged is deleted (undo still draws it).
     */
    fun refreshStaging(id: SkinId, staging: Path, added: Set<String> = emptySet()) = synchronized(scanLock) {
        requireStaging(staging)
        val source = folderOf(id)?.resolve("images")?.takeIf { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) } ?: return@synchronized
        val target = staging.resolve("images")
        Files.createDirectories(target)
        val skip = added.map { it.removePrefix("images/") }.toSet()
        val files = Files.walk(source).use { w -> w.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList() }
        for (file in files) {
            val rel = source.relativize(file).toString().replace('\\', '/')
            if (rel in skip) continue
            val dest = target.resolve(rel)
            if (Files.isRegularFile(dest, LinkOption.NOFOLLOW_LINKS) && Files.mismatch(file, dest) == -1L) continue
            Files.createDirectories(dest.parent)
            Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * Copies [source] (and its `@2x` sibling when that passes the checks) into [staging]'s `images/` under a name that
     * is never taken: the source name lowered and reduced to `[a-z0-9_.-]`, with a lower case extension, `-2`, `-3`… on a clash
     * ignoring case. Returns `images/<name>`; a source that fails [SkinImageFiles.check] is refused with its reason.
     */
    fun addImage(staging: Path, source: Path): Result<String> = synchronized(scanLock) {
        runCatching {
            requireStaging(staging)
            SkinImageFiles.check(source)?.let { throw IllegalArgumentException(it) }
            val images = staging.resolve("images")
            Files.createDirectories(images)
            val fileName = source.name
            val dot = fileName.lastIndexOf('.')
            val stem = (if (dot > 0) fileName.substring(0, dot) else fileName).lowercase().replace(Regex("[^a-z0-9_.-]"), "-")
            val given = (if (dot > 0) fileName.substring(dot + 1) else "").lowercase()
            // The parser takes only png, jpg and jpeg; any other name gets the extension of what the file is.
            val ext = if (given in setOf("png", "jpg", "jpeg")) given else sniffExtension(source)
            fun named(n: Int) = (if (n == 1) stem else "$stem-$n") + if (ext.isEmpty()) "" else ".$ext"
            val existing = Files.list(images).use { s -> s.map { it.name.lowercase() }.toList() }.toSet()
            val name = generateSequence(1) { it + 1 }.map(::named).first { n ->
                n.lowercase() !in existing && SkinImageFiles.hiDpi(Path.of(n)).name.lowercase() !in existing
            }
            val target = images.resolve(name)
            Files.copy(source, target)
            val hi = SkinImageFiles.hiDpi(source)
            if (Files.isRegularFile(hi, LinkOption.NOFOLLOW_LINKS) && SkinImageFiles.check(hi) == null) {
                Files.copy(hi, SkinImageFiles.hiDpi(target))
            }
            "images/$name"
        }
    }

    /** `png` when [file] starts with the PNG signature, else `jpg` (it already passed [SkinImageFiles.check]). */
    private fun sniffExtension(file: Path): String {
        val head = Files.newInputStream(file).use { it.readNBytes(8) }
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        return if (head.contentEquals(png)) "png" else "jpg"
    }

    /** Deletes the [staging] tree, best-effort. A path that isn't a direct child of the skins folder named `.edit-*` is refused. */
    fun discardStaging(staging: Path) {
        if (!isStaging(staging)) return
        runCatching { deleteTree(staging) }
    }

    private fun isStaging(path: Path): Boolean {
        val n = path.toAbsolutePath().normalize()
        return n.parent == dir.toAbsolutePath().normalize() && n.name.startsWith(EDIT_PREFIX)
    }

    private fun requireStaging(path: Path) = require(isStaging(path)) { "Not an editor staging folder: $path" }

    /**
     * Saves [text] as skin [id] with the images it uses, taken from [staging]. The skin's `images/` becomes exactly
     * those images (and their `@2x` siblings); a loose skin that uses images becomes a folder skin (the returned id),
     * its `.json` deleted last. A failure leaves the skin as it was. A used picture that exists nowhere is skipped (its
     * reference stays in the text). A picture whose name isn't in [added] (what the session brought in) is taken from the
     * skin's `images/` on disk when it is there, since it may have changed since staging; else from [staging].
     */
    fun saveWithImages(id: SkinId, text: String, staging: Path, added: Set<String> = emptySet()): Result<SkinId> = writing {
        require(!id.isBuiltin) { "Samples are read only." }
        requireStaging(staging)
        val parsed = SkinParser.parse(text)
        require(parsed is SkinParse.Ok) { (parsed as SkinParse.Failed).message }
        val oldFolder = folderOf(id)
        val fills = parsed.file.imageFills()
        if (fills.isEmpty() && oldFolder == null) {
            save(id, text).getOrThrow()
            return@writing id
        }
        val conversion = oldFolder == null
        val loose = if (conversion) pathOf(id) else null
        val target = oldFolder ?: uniqueFolder(slug(parsed.file.name), loose)
        val stagedImages = staging.resolve("images").toAbsolutePath().normalize()
        val used = fills.flatMap { listOfNotNull(it.path, it.dark) }.distinct()
        val fresh = target.resolve(".images-new-${UUID.randomUUID()}")
        val old = target.resolve(".images-old-${UUID.randomUUID()}")
        val images = target.resolve("images")
        var movedOld = false
        var movedNew = false
        try {
            Files.createDirectories(fresh)
            val addedNames = added.map { it.removePrefix("images/") }.toSet()
            for (path in used) {
                val rel = path.removePrefix("images/")
                if (!stagedImages.resolve(rel).normalize().startsWith(stagedImages)) continue
                val onDisk = oldFolder?.resolve("images")?.toAbsolutePath()?.normalize()
                for (name in listOf(rel, SkinImageFiles.hiDpi(Path.of(rel)).toString().replace('\\', '/'))) {
                    // A picture the session didn't add may have changed on disk since staging: the disk copy wins.
                    val candidates = buildList {
                        if (name !in addedNames && onDisk != null) add(onDisk.resolve(name).normalize().takeIf { it.startsWith(onDisk) })
                        add(stagedImages.resolve(name).normalize())
                    }.filterNotNull()
                    val src = candidates.firstOrNull { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) } ?: continue
                    val dest = fresh.resolve(name)
                    Files.createDirectories(dest.parent)
                    Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING)
                }
            }
            if (Files.exists(images, LinkOption.NOFOLLOW_LINKS)) {
                Files.move(images, old)
                movedOld = true
            }
            afterOldMoved()
            Files.move(fresh, images)
            movedNew = true
            writeAtomic(target.resolve(SKIN_JSON), text)
        } catch (e: Throwable) {
            runCatching {
                if (conversion) {
                    deleteTree(target)
                } else {
                    // Aside first (a rename), so a half-failed delete can't block the restore.
                    val aside = target.resolve(".images-failed-${UUID.randomUUID()}")
                    if (movedNew) Files.move(images, aside)
                    if (movedOld) Files.move(old, images)
                    runCatching { deleteTree(aside) }
                    runCatching { deleteTree(fresh) }
                }
            }
            throw e
        }
        runCatching { deleteTree(old) }
        // The folder skin is complete; a loose file that can't be deleted is not a failed save.
        if (loose != null) runCatching { Files.deleteIfExists(loose) }
        rescan()
        if (conversion) SkinId(target.name + "/") else id
    }

    /**
     * Copies [source] into the folder. A name a user skin already has is a [ImportResult.Clash] until [onClash] says
     * what to do; a sample's name gets a number without asking. A file that doesn't parse or whose parent isn't here
     * is refused and nothing is copied.
     */
    fun import(source: Path, onClash: ClashChoice? = null, progress: (Float) -> Unit = {}): ImportResult {
        return try {
            // A Winamp skin converts without the lock; only its install takes it.
            if (isWinamp(source)) importWinamp(source, onClash, progress) else synchronized(scanLock) { importLocked(source, onClash) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Whatever went wrong is the user's to read, never an exception loose in the caller's scope.
            ImportResult.Failed("Could not copy the skin: ${e.message}")
        }
    }

    /** True for a `.wsz`, and for a `.zip` that looks like a classic Winamp skin rather than a package. */
    fun isWinamp(source: Path): Boolean = when (source.extension.lowercase()) {
        "wsz" -> true
        "zip" -> inspect(source).getOrNull() != null
        else -> false
    }

    /** One scan of [source], remembered for the import of the same unchanged file. */
    private fun inspect(source: Path): Result<WinampFiles?> {
        val size = runCatching { Files.size(source) }.getOrDefault(-1L)
        val modified = runCatching { Files.getLastModifiedTime(source).toMillis() }.getOrDefault(-1L)
        inspected?.takeIf { it.source == source && it.size == size && it.modified == modified }?.let { return it.result }
        winampScans.incrementAndGet()
        val result = WinampZip.inspect(source)
        inspected = Inspected(source, size, modified, result)
        return result
    }

    /** The files of the Winamp skin [source]: from the scan [isWinamp] just made, or a new one. */
    private fun winampFiles(source: Path): Result<WinampFiles> {
        if (source.extension.equals("zip", ignoreCase = true)) {
            return inspect(source).mapCatching { it ?: throw IOException("This isn't a Winamp skin.") }
        }
        winampScans.incrementAndGet()
        return WinampZip.read(source)
    }

    /**
     * Converts the Winamp skin [source] into `.import-<uuid>`, then installs it as a package is. The skin is named for
     * the file, and a name a user skin already has is a [ImportResult.Clash] before anything converts. Contrast lines
     * over the new pictures are added to the summary; they never refuse the import.
     */
    private fun importWinamp(source: Path, onClash: ClashChoice?, progress: (Float) -> Unit): ImportResult {
        Files.createDirectories(dir)
        val size = runCatching { Files.size(source) }.getOrDefault(-1L)
        val modified = runCatching { Files.getLastModifiedTime(source).toMillis() }.getOrDefault(-1L)
        val kept = synchronized(scanLock) {
            converted.also { converted = null }
        }?.let { k ->
            if (onClash != null && k.source == source && k.size == size && k.modified == modified) k
            else {
                cleanUpQuietly(k.temp)
                null
            }
        }
        val temp = kept?.temp ?: dir.resolve(".import-${UUID.randomUUID()}")
        var keep = false
        try {
            val withRows = if (kept != null) {
                kept.conversion
            } else {
                Files.createDirectory(temp)
                val files = winampFiles(source).getOrElse {
                    return ImportResult.Invalid(SkinError.Parse(it.message ?: "Could not read the skin.", null))
                }
                val skinName = source.nameWithoutExtension.trim().ifEmpty { "Winamp skin" }
                if (onClash == null) {
                    val existing = synchronized(scanLock) {
                        rescan()
                        // A sample's name is numbered at install, never asked about: same order as installPrepared.
                        val named = entries.value.filter { it.name.equals(skinName, ignoreCase = true) }
                        if (named.any { it.id.isBuiltin }) null else named.firstOrNull()
                    }
                    // The answer comes back as another import of the same file: keep its scan for that.
                    if (existing != null) return ImportResult.Clash(existing.name)
                }
                inspected = null
                winampConversions.incrementAndGet()
                // The converter fills the first 90%; the last tenth is the install.
                val conversion = WinampConverter.convert(files, skinName, fonts, temp) { progress(it * 0.9f) }.getOrElse {
                    return ImportResult.Invalid(SkinError.Parse(it.message ?: "Could not convert the skin.", null))
                }
                val (resolved, _) = draftImages(conversion.file, temp)
                val contrast = checkParsed(SkinParse.Ok(resolved, emptyList())).problems
                    .map { WinampRow.fromCheckLine(it) }
                conversion.copy(rows = conversion.rows + contrast)
            }
            val result = synchronized(scanLock) {
                installPrepared(temp, withRows.file, emptyList(), onClash) {}.also {
                    if (it is ImportResult.Clash) {
                        converted = Converted(source, size, modified, temp, withRows)
                        keep = true
                    }
                }
            }
            progress(1f)
            return if (result is ImportResult.Imported) result.copy(winamp = withRows) else result
        } finally {
            if (!keep) cleanUpQuietly(temp)
        }
    }

    private fun importLocked(source: Path, onClash: ClashChoice?): ImportResult {
        if (source.extension.equals(SkinPackage.EXTENSION, ignoreCase = true) || source.extension.equals("zip", ignoreCase = true)) {
            return importPackage(source, onClash)
        }
        val text = try {
            if (Files.size(source) > SkinParser.MAX_BYTES) {
                return ImportResult.Invalid(SkinError.Parse("The file is larger than 1 MB.", null))
            }
            Files.readString(source)
        } catch (e: IOException) {
            return ImportResult.Invalid(SkinError.Parse("Could not read the file: ${e.message}", null))
        }
        val file = when (val p = SkinParser.parse(text)) {
            is SkinParse.Ok -> p.file
            is SkinParse.Failed -> return ImportResult.Invalid(SkinError.Parse(p.message, p.line))
        }
        if (file.usesImages()) return ImportResult.Invalid(SkinError.Parse(IMAGES_NEED_FOLDER, null))
        rescan()
        val current = entries.value
        val sample = current.firstOrNull { it.id.isBuiltin && it.name.equals(file.name, ignoreCase = true) }
        val existing = current.firstOrNull { !it.id.isBuiltin && it.name.equals(file.name, ignoreCase = true) }
        var name = file.name
        var target: Path? = null
        var replaced: SkinEntry? = null
        when {
            sample != null -> name = uniqueName(file.name)
            existing != null -> when (onClash) {
                null -> return ImportResult.Clash(existing.name)
                ClashChoice.KeepBoth -> name = uniqueName(file.name)
                ClashChoice.Replace -> if (folderOf(existing.id) == null) target = pathOf(existing.id) else replaced = existing
            }
        }
        val renamed = file.copy(name = name)
        SkinResolver.resolve(renamed, false, lookupIn(current)).toError()?.let { return ImportResult.Invalid(it) }
        // A folder skin replaced by a loose file goes entirely first; the new file takes a fresh id.
        replaced?.let { remove(it.id) }
        val path = target ?: uniqueFile(slug(name))
        writeAtomic(path, if (name == file.name) text else SkinJson.encode(renamed))
        rescan()
        return ImportResult.Imported(SkinId(path.name))
    }

    /** Removes user skin [id]'s file, or its whole folder (links inside are removed, never followed). */
    private fun remove(id: SkinId) {
        val folder = folderOf(id)
        if (folder != null) deleteTree(folder) else Files.deleteIfExists(pathOf(id))
    }

    /** What [remove] would delete: the skin's folder, or its file. */
    private fun pathToRemove(id: SkinId): Path = folderOf(id) ?: pathOf(id)

    /**
     * Imports a `.vwrskin`: unpacked into `.import-<uuid>` beside the skins, read, run through the same clash rules as
     * a `.json`, then moved to its folder. The temp folder never outlasts the call.
     */
    private fun importPackage(source: Path, onClash: ClashChoice?, onReplace: () -> Unit = {}): ImportResult {
        Files.createDirectories(dir)
        val temp = dir.resolve(".import-${UUID.randomUUID()}")
        try {
            Files.createDirectory(temp)
            val read = readPackage(source, temp)
            val file = read.file ?: return ImportResult.Invalid(read.error!!)
            return installPrepared(temp, file, read.notes, onClash, onReplace)
        } finally {
            // Best effort: a stuck temp folder must not hide the real result (start() sweeps leftovers).
            cleanUpQuietly(temp)
        }
    }

    /**
     * The step after a skin is unpacked into [temp]: clash rules, resolve, set the old skin aside, move [temp] to its
     * folder. [temp] is the caller's to clean up.
     */
    private fun installPrepared(temp: Path, file: SkinFile, notes: List<String>, onClash: ClashChoice?, onReplace: () -> Unit): ImportResult {
        val skinJson = temp.resolve(SKIN_JSON)
        rescan()
        val current = entries.value
        val sample = current.firstOrNull { it.id.isBuiltin && it.name.equals(file.name, ignoreCase = true) }
        val existing = current.firstOrNull { !it.id.isBuiltin && it.name.equals(file.name, ignoreCase = true) }
        var name = file.name
        var replaced: SkinEntry? = null
        when {
            sample != null -> name = uniqueName(file.name)
            existing != null -> when (onClash) {
                null -> return ImportResult.Clash(existing.name)
                ClashChoice.KeepBoth -> name = uniqueName(file.name)
                ClashChoice.Replace -> {
                    replaced = existing
                    onReplace()
                }
            }
        }
        val renamed = file.copy(name = name)
        SkinResolver.resolve(renamed, false, lookupIn(current)).toError()?.let { return ImportResult.Invalid(it) }
        if (name != file.name) writeAtomic(skinJson, SkinJson.encode(renamed))
        // The old skin is set aside, not deleted, until the new one is in place.
        // Its name keeps the original's, so a crash before the new skin is in place can put the old one back (start()).
        val aside = replaced?.let {
            val old = pathToRemove(it.id)
            dir.resolve(".replaced-${UUID.randomUUID()}-${old.name}").also { a -> Files.move(old, a) }
        }
        val folder = uniqueFolder(slug(name))
        try {
            install(temp, folder)
        } catch (e: Exception) {
            if (aside != null) Files.move(aside, pathToRemove(replaced.id))
            throw e
        }
        aside?.let(::deleteTree)
        rescan()
        return ImportResult.Imported(SkinId(folder.name + "/"), notes)
    }

    /** What [readPackage] found: the parsed skin and the skipped-file notes, or the error. */
    private class PackageRead(val parsed: SkinParse.Ok?, val notes: List<String>, val error: SkinError?) {
        val file: SkinFile? get() = parsed?.file
    }

    /** Unpacks [source] into the existing [temp], reads its `skin.json` and checks every picture. */
    private fun readPackage(source: Path, temp: Path): PackageRead {
        fun fail(e: SkinError) = PackageRead(null, emptyList(), e)
        unpacks.incrementAndGet()
        val notes = SkinPackage.unpack(source, temp).getOrElse {
            return fail(SkinError.Parse(it.message ?: "Could not read the package.", null))
        }
        val skinJson = temp.resolve(SKIN_JSON)
        if (!Files.isRegularFile(skinJson, LinkOption.NOFOLLOW_LINKS)) {
            return fail(SkinError.Parse("The package has no skin.json.", null))
        }
        val parsed = when (val p = SkinParser.parse(Files.readString(skinJson))) {
            is SkinParse.Ok -> p
            is SkinParse.Failed -> return fail(SkinError.Parse(p.message, p.line))
        }
        // A package comes from anyone: every picture in it must pass the limits a scan would apply, used or not.
        packageImageProblem(temp, parsed.file)?.let { return fail(SkinError.Parse(it, null)) }
        return PackageRead(parsed, notes, null)
    }

    /**
     * Problems with the pictures an inbox `.json` [file] names, which has no package to carry them: one line each, in
     * `images/x.png: reason` form. Pictures can only come from the user skin of the same name that already has a
     * folder, so a skin without one gets the one line that says to send a package. No pictures in use: no lines.
     */
    fun inboxImageProblems(file: SkinFile): List<String> {
        if (file.imageFills().isEmpty()) return emptyList()
        if (_entries.value.isEmpty()) rescan()
        val mine = _entries.value.firstOrNull { !it.id.isBuiltin && it.name.equals(file.name, ignoreCase = true) }
        val folder = mine?.let { folderOf(it.id) } ?: return listOf("Images need a .vwrskin package (see Image skins).")
        return badImages(file, folder).map { (path, why) -> "$path: $why" }
    }

    /**
     * What [check] says about the package [source]'s `skin.json` with its pictures, so contrast is judged over them.
     * A package that can't be read gives its reason as the only line. Nothing is installed and the temp folder is
     * removed. Skipped files are not lines.
     */
    fun checkPackage(source: Path): SkinCheck = synchronized(scanLock) {
        val temp = dir.resolve(".import-${UUID.randomUUID()}")
        try {
            Files.createDirectories(dir)
            Files.createDirectory(temp)
            val read = readPackage(source, temp)
            val parsed = read.parsed ?: return SkinCheck(null, listOf(read.error!!.label()))
            val (resolved, _) = draftImages(parsed.file, temp)
            checkParsed(parsed.copy(file = resolved))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SkinCheck(null, listOf("Could not read the package: ${e.message}"))
        } finally {
            cleanUpQuietly(temp)
        }
    }

    /**
     * [checkPackage] and [putPackageFromInbox] in one unpack: the package is unpacked, checked, and installed from that
     * same folder when the check is clean (a skin and no problems). The result is null when nothing was installed.
     */
    fun checkAndPutPackageFromInbox(source: Path): Pair<SkinCheck, Result<Pair<SkinId, Boolean>>?> = synchronized(scanLock) {
        val temp = dir.resolve(".import-${UUID.randomUUID()}")
        try {
            Files.createDirectories(dir)
            Files.createDirectory(temp)
            val read = readPackage(source, temp)
            val parsed = read.parsed ?: return SkinCheck(null, listOf(read.error!!.label())) to null
            val (resolved, _) = draftImages(parsed.file, temp)
            val check = checkParsed(parsed.copy(file = resolved))
            if (check.file == null || check.problems.isNotEmpty()) return check to null
            var replaced = false
            val put = writing {
                when (val r = installPrepared(temp, parsed.file, read.notes, ClashChoice.Replace) { replaced = true }) {
                    is ImportResult.Imported -> r.id to replaced
                    is ImportResult.Invalid -> error(r.error.label())
                    is ImportResult.Failed -> error(r.message)
                    is ImportResult.Clash -> error("A skin named ${r.existing} exists.")
                }
            }
            check to put
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SkinCheck(null, listOf("Could not read the package: ${e.message}")) to null
        } finally {
            cleanUpQuietly(temp)
        }
    }

    /** Installs the `.vwrskin` [source] from the inbox: a user skin of the same name is replaced, a sample's name gets a number. */
    fun putPackageFromInbox(source: Path): Result<Pair<SkinId, Boolean>> = writing {
        var replaced = false
        when (val r = importPackage(source, ClashChoice.Replace) { replaced = true }) {
            is ImportResult.Imported -> r.id to replaced
            is ImportResult.Invalid -> error(r.error.label())
            is ImportResult.Failed -> error(r.message)
            is ImportResult.Clash -> error("A skin named ${r.existing} exists.")
        }
    }

    private fun cleanUpQuietly(temp: Path) {
        try {
            cleanup(temp)
        } catch (e: Exception) {
            // Left for start() to sweep.
        }
    }

    /** `<image path>: <reason>` for the first picture under [folder] that is over a limit, or null when all are fine. */
    private fun packageImageProblem(folder: Path, file: SkinFile): String? {
        val images = folder.resolve("images")
        val found = if (!Files.isDirectory(images, LinkOption.NOFOLLOW_LINKS)) emptyList() else
            Files.walk(images).use { w -> w.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList() }
        for (f in found.sortedBy { it.toString() }) {
            SkinImageFiles.check(f)?.let { return "${f.relativeTo(folder).joinToString("/")}: $it" }
        }
        return badImages(file, folder).entries.firstOrNull()?.let { (path, why) -> "$path: $why" }
    }

    /**
     * Skin [id] with the user parents folded in (a sample or Material parent stays an `extends`), and whether any
     * were folded. Throws when the skin can't be exported.
     */
    private fun flattened(id: SkinId): Pair<SkinFile, Boolean> {
        val current = entries.value
        val entry = current.firstOrNull { it.id == id } ?: error("No skin $id")
        val self = entry.file ?: error("Skin $id can't be read")
        check(entry.error == null) { "Fix the skin's error first." }
        val chain = mutableListOf(self)
        var extends = self.extends
        while (extends != null && !extends.equals(SkinResolver.MATERIAL, ignoreCase = true)) {
            val parentName: String = extends
            val parent = current.firstOrNull { it.error == null && it.file != null && it.name.equals(parentName, ignoreCase = true) }
                ?: error("Missing parent $parentName")
            if (parent.id.isBuiltin) break
            chain += parent.file!!
            check(chain.size <= SkinResolver.MAX_LEVELS) { "Too many levels" }
            extends = parent.file.extends
        }
        if (chain.size == 1) return self to false
        return flatten(chain.asReversed()).copy(name = self.name, author = self.author, extends = extends) to true
    }

    /** `"vwrskin"` when skin [id], parents folded in, uses images (it exports as a package); else `"json"`. */
    fun exportExtension(id: SkinId): String {
        if (id.isBuiltin) return "json"
        val uses = runCatching { flattened(id).first.usesImages() }.getOrDefault(false)
        return if (uses) SkinPackage.EXTENSION else "json"
    }

    /**
     * Writes skin [id] to [target]. Parents that are user skins are folded in, so the file works on a computer that
     * doesn't have them; a sample or Material parent stays an `extends`.
     */
    fun export(id: SkinId, target: Path): Result<Unit> = writing {
        val entry = entries.value.firstOrNull { it.id == id } ?: error("No skin $id")
        if (entry.file == null || entry.id.isBuiltin) {
            writeAtomic(target, entry.text)
            return@writing
        }
        val (flat, folded) = flattened(id)
        // A skin with pictures only ever leaves as a package, whatever the target is called.
        if (flat.usesImages()) return@writing exportPackage(entry, flat, folded, target)
        writeAtomic(target, if (folded) SkinJson.encode(flat) else entry.text)
    }

    /** Packs [flat]: each picture (and its `@2x`) is copied from its fill's folder, renamed when two share a name. */
    private fun exportPackage(entry: SkinEntry, flat: SkinFile, folded: Boolean, target: Path) {
        val images = linkedMapOf<String, Path>()
        val nameOf = mutableMapOf<Path, String>()
        fun add(base: String?, path: String): String {
            val root = Path.of(base ?: error("Image $path has no folder")).toAbsolutePath().normalize()
            val source = root.resolve(path).normalize()
            require(source.startsWith(root) && source.startsWith(dir.toAbsolutePath().normalize())) { "Image $path is outside its skin." }
            nameOf[source]?.let { return it }
            fun free(n: String) = images.keys.none { it.equals(n, ignoreCase = true) } &&
                images.keys.none { it.equals(SkinImageFiles.hiDpi(Path.of(n)).toString().replace('\\', '/'), ignoreCase = true) }
            val stem = path.substringBeforeLast('.')
            val ext = path.substringAfterLast('.')
            val name = generateSequence(1) { it + 1 }
                .map { if (it == 1) path else "$stem-$it.$ext" }
                .first(::free)
            images[name] = source
            nameOf[source] = name
            val hi = SkinImageFiles.hiDpi(source)
            if (Files.isRegularFile(hi, LinkOption.NOFOLLOW_LINKS)) {
                images[SkinImageFiles.hiDpi(Path.of(name)).toString().replace('\\', '/')] = hi
            }
            return name
        }
        val renamed = flat.mapImageFills { f ->
            f.copy(path = add(f.base, f.path), dark = f.dark?.let { add(f.base, it) }, base = null, stamp = 0L)
        }
        // The text can only stay as written when no picture changed its name.
        val renamedAny = renamed.imageFills().map { it.path to it.dark } != flat.imageFills().map { it.path to it.dark }
        SkinPackage.pack(if (folded || renamedAny) SkinJson.encode(renamed) else entry.text, images, target).getOrThrow()
    }

    /** Copies skin [id] as "<name> copy" (numbered when taken) and returns the copy's id. */
    fun duplicate(id: SkinId): Result<SkinId> = writing {
        val file = entries.value.firstOrNull { it.id == id }?.file ?: error("Skin $id can't be read")
        val name = uniqueName("${file.name} copy")
        val folder = folderOf(id)
        if (folder == null) {
            val path = uniqueFile(slug(name))
            writeAtomic(path, SkinJson.encode(file.copy(name = name)))
            rescan()
            return@writing SkinId(path.name)
        }
        // From the text, not the checked file: an image that is missing now still belongs in the copy.
        val own = (SkinParser.parse(entries.value.first { it.id == id }.text) as? SkinParse.Ok)?.file ?: file
        val target = uniqueFolder(slug(name))
        copyTree(folder, target) { !it.name.startsWith(".images-") }
        writeAtomic(target.resolve(SKIN_JSON), SkinJson.encode(own.copy(name = name)))
        rescan()
        SkinId(target.name + "/")
    }

    /** Deletes a user skin's file, or its whole folder. Refuses samples. */
    fun delete(id: SkinId): Result<Unit> = writing {
        require(!id.isBuiltin) { "Samples are read only." }
        val folder = folderOf(id)
        if (folder != null) deleteTree(folder) else Files.deleteIfExists(pathOf(id))
        rescan()
    }

    /** The file that holds skin [id]'s JSON: `<dir>/<folder>/skin.json` for a folder skin, else `<dir>/<file>`. */
    fun pathOf(id: SkinId): Path {
        val v = id.value
        require(!id.isBuiltin) { "A sample has no file." }
        folderOf(id)?.let { return inside(it.resolve(SKIN_JSON)) }
        require(v.endsWith(".json") && v != ".json" && !v.startsWith(".") && '/' !in v && '\\' !in v) {
            "Not a skin id: $v"
        }
        return inside(dir.resolve(v))
    }

    /** [path] when it is inside [dir] (and not [dir] itself); anything else is refused. */
    private fun inside(path: Path): Path {
        val root = dir.toAbsolutePath().normalize()
        val n = path.toAbsolutePath().normalize()
        require(n != root && n.startsWith(root)) { "Outside the skins folder: $path" }
        return path
    }

    /**
     * The folder of a folder skin; null for a loose file, a sample, or an id that isn't exactly `<one folder name>/`
     * (so an id can never point at the skins folder itself or outside it).
     */
    fun folderOf(id: SkinId): Path? {
        val v = id.value
        if (id.isBuiltin || !v.endsWith("/")) return null
        val name = v.removeSuffix("/")
        if (name.isEmpty() || "/" in name || '\\' in name || name.startsWith(".")) return null
        return try {
            inside(dir.resolve(name))
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** A file name stem for [name]: lower case, other characters to `-`, `skin` when nothing is left. */
    fun slug(name: String): String = skinSlug(name)

    /**
     * Runs a write op under the scan lock, after a fresh scan, so two ops never pick the same name or file; anything it
     * throws (a full disk, a read-only folder) comes back as a failure.
     */
    private inline fun <T> writing(crossinline op: () -> T): Result<T> = synchronized(scanLock) {
        runCatching {
            rescan()
            op()
        }
    }

    private fun uniqueName(name: String): String {
        val taken = entries.value.mapTo(mutableSetOf()) { it.name.lowercase() }
        if (name.lowercase() !in taken) return name
        return generateSequence(2) { it + 1 }.map { "$name $it" }.first { it.lowercase() !in taken }
    }

    private fun uniqueFolder(slug: String, ownLoose: Path? = null): Path {
        Files.createDirectories(dir)
        return generateSequence(1) { it + 1 }
            .map { if (it == 1) slug else "$slug-$it" }
            .first {
                !Files.exists(dir.resolve(it), LinkOption.NOFOLLOW_LINKS) &&
                    (dir.resolve("$it.json") == ownLoose || !Files.exists(dir.resolve("$it.json"), LinkOption.NOFOLLOW_LINKS))
            }
            .let { inside(dir.resolve(it)) }
    }

    /** Copies [from] into a new [to], files and folders only: links are skipped, never followed. */
    private fun copyTree(from: Path, to: Path, keep: (Path) -> Boolean = { true }) {
        Files.walk(from).use { walk ->
            walk.filter { !Files.isSymbolicLink(it) && it.relativeTo(from).none { part -> !keep(part) } }.forEach { p ->
                val target = to.resolve(p.relativeTo(from).toString())
                require(target.normalize().startsWith(to.normalize())) { "Outside the copy: $p" }
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(target)
                else Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    /** Deletes [root] and what is in it; a link is removed itself, its target is left alone. */
    private fun deleteTree(root: Path) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(root).use { walk -> walk.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }

    private fun uniqueFile(slug: String): Path {
        Files.createDirectories(dir)
        return generateSequence(1) { it + 1 }
            .map { dir.resolve(if (it == 1) "$slug.json" else "$slug-$it.json") }
            .first { !Files.exists(it) }
    }

    /** Lays [layers] (top ancestor first) into one file. */
    private fun flatten(layers: List<SkinFile>): SkinFile = layers.reduce { below, above ->
        val components = (below.components.keys + above.components.keys).associateWith { slot ->
            val b = below.components[slot]
            val a = above.components[slot]
            if (b == null) a!! else if (a == null) b else b.overlay(a)
        }
        SkinFile(
            name = above.name,
            colors = below.colors + above.colors,
            darkColors = if (below.darkColors == null && above.darkColors == null) null
            else below.darkColors.orEmpty() + above.darkColors.orEmpty(),
            type = SkinType(
                font = above.type.font ?: below.type.font,
                display = above.type.display ?: below.type.display,
                titleWeight = above.type.titleWeight ?: below.type.titleWeight,
                scale = above.type.scale ?: below.type.scale,
            ),
            corner = above.corner ?: below.corner,
            components = SkinSlot.entries.mapNotNull { slot -> components[slot]?.let { slot to it } }.toMap(),
        )
    }

    /** Finds a valid skin's file by name (any case), for resolving a skin's `extends`. */
    fun lookup(): (String) -> SkinFile? = lookupIn(_entries.value)

    private fun lookupIn(list: List<SkinEntry>): (String) -> SkinFile? = { name ->
        list.firstOrNull { it.error == null && it.file != null && it.name.equals(name, ignoreCase = true) }?.file
    }

    /** Temp file beside [path], then a move over it, atomic where the file system allows. */
    private fun writeAtomic(path: Path, text: String) {
        path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        val tmp = path.resolveSibling(path.name + ".tmp")
        Files.writeString(tmp, text)
        try {
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /** Loose `*.json` files and the `skin.json` of each folder that has one. Names that start with `.` are skipped. */
    internal fun userFiles(): List<Path> = try {
        if (!Files.isDirectory(dir)) emptyList()
        else Files.list(dir).use { s ->
            s.filter { !it.name.startsWith(".") }.map { p ->
                when {
                    Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) -> p.resolve(SKIN_JSON).takeIf { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                    p.extension == "json" && Files.isRegularFile(p) -> p
                    else -> null
                }
            }.toList().filterNotNull()
        }.sortedBy { it.relativeTo(dir).toString() }
    } catch (e: IOException) {
        emptyList()
    }

    /** Skin ids: a folder's is `<folder>/`, a loose file's its name. */
    private fun idOf(path: Path): String = if (path.parent == dir) path.name else path.parent.name + "/"

    private fun load(path: Path): Loaded {
        val idValue = idOf(path)
        val id = SkinId(idValue)
        val isFolder = idValue.endsWith("/")
        val fallbackName = if (isFolder) idValue.removeSuffix("/") else path.name.removeSuffix(".json")
        val text = try {
            if (Files.size(path) > SkinParser.MAX_BYTES) {
                return Loaded(id, fallbackName, idValue, "", null, emptyList(),
                    SkinError.Parse("The file is larger than 1 MB.", null))
            }
            Files.readString(path)
        } catch (e: IOException) {
            return Loaded(id, fallbackName, idValue, "", null, emptyList(),
                SkinError.Parse("Could not read the file: ${e.message}", null))
        }
        return when (val p = SkinParser.parse(text)) {
            is SkinParse.Ok -> when {
                isFolder -> {
                    val (checked, notes) = draftImages(p.file, path.parent)
                    Loaded(id, p.file.name, idValue, text, checked, p.notes + notes, null)
                }
                p.file.usesImages() -> Loaded(id, p.file.name, idValue, text, p.file, p.notes, SkinError.Parse(IMAGES_NEED_FOLDER, null))
                else -> Loaded(id, p.file.name, idValue, text, p.file, p.notes, null)
            }
            is SkinParse.Failed -> Loaded(id, fallbackName, idValue, text, null, emptyList(), SkinError.Parse(p.message, p.line))
        }
    }

    /**
     * The images [file] uses that can't be drawn, by path in [folder] terms (`images/a.png`), each with its reason: it
     * fails [SkinImageFiles.check], or it would take the skin past [SkinImageFiles.MAX_SKIN_PIXELS]. Images count in
     * slot order, state fills after their recipe's, so the same ones are dropped on every scan. An image used twice
     * counts once, with its `@2x` sibling when there is one.
     */
    private fun badImages(file: SkinFile, folder: Path): Map<String, String> {
        val bad = linkedMapOf<String, String>()
        val counted = mutableSetOf<String>()
        var pixels = 0L
        fun ok(path: String): Boolean {
            if (path in bad) return false
            if (path in counted) return true
            val image = folder.resolve(path)
            SkinImageFiles.check(image)?.let { bad[path] = it; return false }
            val cost = listOf(image, SkinImageFiles.hiDpi(image)).sumOf { f -> SkinImageFiles.size(f)?.let { (w, h) -> w * h } ?: 0L }
            if (pixels + cost > SkinImageFiles.MAX_SKIN_PIXELS) {
                bad[path] = "skin images larger than ${SkinImageFiles.MAX_SKIN_PIXELS / (1024 * 1024)} M pixels in all"
                return false
            }
            pixels += cost
            counted += path
            return true
        }
        for (fill in file.imageFills()) {
            if (ok(fill.path)) fill.dark?.let { ok(it) }
        }
        return bad
    }

    /** [file] with its image fills checked against [staging] (see [checkImages]), for the editor's live preview. */
    fun draftImages(file: SkinFile, staging: Path): Pair<SkinFile, List<String>> = checkImages(file, staging)

    /**
     * [file] with each image fill checked against [folder]: a fill whose image fails is dropped, a failing dark image
     * is dropped alone, and the rest get `base` and `stamp`. The second value is a note for each failure.
     */
    private fun checkImages(file: SkinFile, folder: Path): Pair<SkinFile, List<String>> {
        val bad = badImages(file, folder)
        val checked = file.mapImageFills { fill ->
            if (fill.path in bad) return@mapImageFills null
            val dark = fill.dark?.takeIf { it !in bad }
            val files = listOfNotNull(folder.resolve(fill.path), dark?.let(folder::resolve)).flatMap { listOf(it, SkinImageFiles.hiDpi(it)) }
            fill.copy(dark = dark, base = folder.toString(), stamp = SkinImageFiles.stamp(files))
        }
        val used = file.imageFills().flatMap { listOfNotNull(it.path, it.dark) }.toSet()
        return checked to bad.filterKeys { it in used }.map { (path, why) -> "Image $path: $why" }
    }

    private fun warnings(spec: ResolvedSkinSpec, notes: List<String>): List<SkinWarning> {
        val families = listOfNotNull(spec.type.font, spec.type.display) +
            spec.recipes.values.flatMap { r -> listOf(r) + r.states.values }.mapNotNull { it.font }
                .filter { it != "display" }
        val missing = families.distinct().filter { it.lowercase() !in fonts }.map { SkinWarning.FontMissing(it) }
        return contrastWarnings(spec, ::averageOf).map { SkinWarning.Contrast(it) } + missing + notes.map { SkinWarning.Note(it) }
    }

    /** The middle color of [fill]'s picture (already the dark one in a dark spec), cached by file, stamp and slice. */
    private fun averageOf(fill: SkinFill.Image): Long? {
        val base = fill.base ?: return null
        val file = Path.of(base).resolve(fill.path)
        val key = Triple(file, fill.stamp, fill.slice)
        colorsUsed += key
        val cached = imageColors.getOrPut(key) { imageColor(file, fill.slice) ?: UNREADABLE }
        return cached.takeIf { it != UNREADABLE }
    }

    /** Every skin file with its size and mtime; a folder skin's `images/` files too. */
    private fun fingerprint(): List<Triple<String, Long, Long>> = userFiles().flatMap { p ->
        val folder = if (p.parent == dir) null else p.parent
        val images = folder?.resolve("images")?.takeIf { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }?.let { root ->
            try {
                Files.walk(root).use { w -> w.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.toList() }
            } catch (e: IOException) {
                emptyList()
            }
        }.orEmpty()
        (listOf(p) + images.sortedBy { it.toString() }).map { f ->
            val name = f.relativeTo(dir).toString()
            try {
                Triple(name, Files.size(f), f.getLastModifiedTime().toMillis())
            } catch (e: IOException) {
                Triple(name, -1L, -1L)
            }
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
        /** Cached for an image that could not be read (real colors are never negative). */
        const val UNREADABLE = -1L
        val UNSCANNED = listOf(Triple("", -2L, -2L))
        const val UUID_LENGTH = 36
        const val POLL_MS = 1_000L
        const val DEBOUNCE_MS = 300L
        const val SKIN_JSON = "skin.json"
        const val EDIT_PREFIX = ".edit-"
        const val IMAGES_NEED_FOLDER = "Images need a skin folder or a .vwrskin"
    }
}

/**
 * The font families installed on this computer, as Skia (which draws Compose) sees them. Not AWT's
 * `GraphicsEnvironment`: the repository first scans on the main thread before the Tao event loop starts, and starting
 * AWT there on macOS takes the AppKit loop, so the app runs with no window and no tray icon.
 */
fun systemFontFamilies(): Set<String> {
    val fonts = FontMgr.default
    return (0 until fonts.familiesCount).mapNotNullTo(mutableSetOf()) { fonts.getFamilyName(it) }
}
