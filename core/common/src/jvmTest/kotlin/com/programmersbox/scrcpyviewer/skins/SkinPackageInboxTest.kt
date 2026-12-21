package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SkinPackageInboxTest {
    private val dir: Path = Files.createTempDirectory("skininbox")
    private val work: Path = Files.createTempDirectory("skininboxwork")
    private val scope = CoroutineScope(Job())
    private fun repo() = SkinRepository(dir, scope, imageColor = ::firstPixel) { setOf("Archivo") }

    /** The image's first pixel, read from the file the repository asks about, so a test only passes when the package's picture was resolved. */
    private fun firstPixel(file: Path, slice: List<Int>): Long? {
        assertTrue(file.startsWith(dir), "image asked for outside the skins folder: $file")
        return ImageIO.read(file.toFile())?.getRGB(0, 0)?.toLong()?.and(0xFFFFFFFFL)
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun png(w: Int = 4, h: Int = 4, color: Color = Color.WHITE): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = color
        g.fillRect(0, 0, w, h)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun skin(name: String, text: String = "#000000") =
        """{"format":2,"name":"$name","colors":{"onSurface":"#000000"},"dark":{"colors":{"onSurface":"#000000"}},"components":{"panel":{"fill":{"image":"images/p.png"},"text":"$text"}}}"""

    private fun zip(name: String, entries: List<Pair<String, ByteArray>>): Path {
        val p = work.resolve(name)
        ZipOutputStream(Files.newOutputStream(p)).use { z ->
            for ((n, b) in entries) {
                z.putNextEntry(ZipEntry(n))
                z.write(b)
                z.closeEntry()
            }
        }
        return p
    }

    private fun pkg(name: String, json: String, image: ByteArray = png()) =
        zip("$name.vwrskin", listOf("skin.json" to json.toByteArray(), "images/p.png" to image))

    private fun tree(root: Path): List<String> = Files.walk(root).use { w -> w.map { root.relativize(it).joinToString("/") }.toList().sorted() }

    private fun leftovers(prefix: String) = Files.list(dir).use { s -> s.filter { it.fileName.toString().startsWith(prefix) }.toList() }

    @Test
    fun unwrapsOneTopFolder() {
        val z = zip(
            "finder.zip",
            listOf(
                "oak/skin.json" to skin("Oak").toByteArray(),
                "oak/images/a.png" to png(),
                "__MACOSX/oak/._a.png" to byteArrayOf(1, 2),
            ),
        )
        val out = Files.createTempDirectory(work, "into")
        assertTrue(SkinPackage.unpack(z, out).isSuccess)
        assertEquals(listOf("", "images", "images/a.png", "skin.json"), tree(out))
    }

    @Test
    fun twoTopFoldersAreNotUnwrapped() {
        val z = zip("two.vwrskin", listOf("a/skin.json" to skin("A").toByteArray(), "b/x.png" to png()))
        val check = repo().checkPackage(z)
        assertEquals(null, check.file)
        assertEquals(listOf("The package has no skin.json."), check.problems)
    }

    @Test
    fun checkPackageCleanForGoodSkin() {
        val check = repo().checkPackage(pkg("good", skin("Good")))
        assertNotNull(check.file)
        assertEquals(emptyList(), check.problems)
    }

    @Test
    fun checkPackageWarnsOverImage() {
        val check = repo().checkPackage(pkg("pale", skin("Pale", text = "#fefefe")))
        assertTrue(check.problems.any { it.contains("(panel)") && it.contains("contrast") }, "${check.problems}")
    }

    @Test
    fun checkPackageNamesBadImage() {
        val z = zip("big.vwrskin", listOf("skin.json" to skin("Big").toByteArray(), "images/big.png" to png(4097, 1)))
        val check = repo().checkPackage(z)
        assertEquals(null, check.file)
        assertEquals(1, check.problems.size)
        assertTrue(check.problems.single().startsWith("images/big.png: "), check.problems.single())
    }

    @Test
    fun checkPackageLeavesNoTemp() {
        val r = repo()
        r.checkPackage(pkg("good", skin("Good")))
        r.checkPackage(zip("bad.vwrskin", listOf("x.txt" to byteArrayOf(1))))
        r.checkPackage(work.resolve("missing.vwrskin"))
        assertEquals(emptyList(), leftovers(".import-"))
    }

    @Test
    fun putPackageReplacesSameName() {
        val folder = dir.resolve("oak")
        Files.createDirectories(folder.resolve("images"))
        Files.writeString(folder.resolve("skin.json"), skin("Oak"))
        Files.write(folder.resolve("images/p.png"), png(4, 4, Color.WHITE))
        val r = repo().apply { rescan() }
        val newImage = png(6, 6, Color.WHITE)
        val result = r.putPackageFromInbox(pkg("oak", skin("Oak"), newImage))
        assertEquals(SkinId("oak/") to true, result.getOrThrow())
        assertContentEquals(newImage, Files.readAllBytes(dir.resolve("oak/images/p.png")))
        assertEquals(emptyList(), leftovers(".replaced-"))
        assertEquals(emptyList(), leftovers(".import-"))
    }

    @Test
    fun putPackageNumbersSampleName() {
        val r = repo().apply { rescan() }
        val sample = r.entries.value.first { it.id.isBuiltin }.name
        val (id, replaced) = r.putPackageFromInbox(pkg("s", skin(sample))).getOrThrow()
        assertFalse(replaced)
        assertEquals("$sample 2", r.entries.value.single { it.id == id }.name)
    }

    @Test
    fun hugeSkippedEntryUnderOneFolderStopsDraining() {
        val p = work.resolve("zeros.vwrskin")
        ZipOutputStream(Files.newOutputStream(p)).use { z ->
            z.putNextEntry(ZipEntry("oak/big.bin"))
            val chunk = ByteArray(1024 * 1024)
            repeat(100) { z.write(chunk) }
            z.closeEntry()
        }
        var drained = -1L
        assertEquals(null, SkinPackage.topFolder(p) { drained = it })
        assertTrue(drained in 1..SkinPackage.MAX_TOTAL + 16 * 1024, "drained $drained")
        val check = repo().checkPackage(p)
        assertTrue(check.problems.single().contains("larger than 32 MB"), "${check.problems}")
    }

    @Test
    fun directoryEntryDataCountsTowardTheTotal() {
        val p = work.resolve("dirbomb.vwrskin")
        ZipOutputStream(Files.newOutputStream(p)).use { z ->
            z.putNextEntry(ZipEntry("foo/"))
            val chunk = ByteArray(1024 * 1024)
            repeat(100) { z.write(chunk) }
            z.closeEntry()
            z.putNextEntry(ZipEntry("skin.json")); z.write(skin("Oak").toByteArray()); z.closeEntry()
        }
        val r = SkinPackage.unpack(p, Files.createTempDirectory(work, "into"))
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("larger than 32 MB"), "${r.exceptionOrNull()}")
    }

    @Test
    fun strippedNameStillCannotEscape() {
        val doubled = zip("d.zip", listOf("oak//images/x.png" to png(), "oak/skin.json" to skin("Oak").toByteArray()))
        val out = Files.createTempDirectory(work, "into")
        assertTrue(SkinPackage.unpack(doubled, out).isFailure)
        assertEquals(emptyList(), tree(work).filter { it.startsWith("images") }, "nothing written beside the target")
        assertFalse(Files.exists(Path.of("/images/x.png")))
        val dots = zip("e.zip", listOf("oak/../skin.json" to skin("Oak").toByteArray(), "oak/x.txt" to byteArrayOf(1)))
        assertTrue(SkinPackage.unpack(dots, Files.createTempDirectory(work, "into")).isFailure)
    }

    @Test
    fun putPackageFromInboxFailureKeepsOldSkin() {
        val folder = dir.resolve("oak")
        Files.createDirectories(folder.resolve("images"))
        Files.writeString(folder.resolve("skin.json"), skin("Oak"))
        Files.write(folder.resolve("images/p.png"), png())
        val before = tree(dir).associateWith { p -> dir.resolve(p).takeIf { Files.isRegularFile(it) }?.let(Files::readAllBytes)?.toList() }
        val r = repo().apply { rescan() }
        val bad = zip("bad.vwrskin", listOf("skin.json" to skin("Oak").toByteArray(), "images/p.png" to png(), "images/big.png" to png(4097, 1)))
        assertTrue(r.putPackageFromInbox(bad).isFailure)
        val after = tree(dir).associateWith { p -> dir.resolve(p).takeIf { Files.isRegularFile(it) }?.let(Files::readAllBytes)?.toList() }
        assertEquals(before, after)
    }

    @Test
    fun startPutsBackSkinLeftOnlyInReplaced() {
        val aside = dir.resolve(".replaced-123e4567-e89b-12d3-a456-426614174000-oak")
        Files.createDirectories(aside.resolve("images"))
        Files.writeString(aside.resolve("skin.json"), skin("Oak"))
        Files.write(aside.resolve("images/p.png"), png())
        repo().start()
        assertTrue(Files.isRegularFile(dir.resolve("oak/skin.json")))
        assertTrue(Files.isRegularFile(dir.resolve("oak/images/p.png")))
        assertEquals(emptyList(), leftovers(".replaced-"))
    }

    @Test
    fun startDropsReplacedWhenSkinIsBack() {
        val folder = dir.resolve("oak")
        Files.createDirectories(folder)
        Files.writeString(folder.resolve("skin.json"), skin("Oak"))
        val aside = dir.resolve(".replaced-123e4567-e89b-12d3-a456-426614174000-oak")
        Files.createDirectories(aside)
        Files.writeString(aside.resolve("skin.json"), skin("Old"))
        repo().start()
        assertTrue(Files.readString(folder.resolve("skin.json")).contains("\"Oak\""))
        assertEquals(emptyList(), leftovers(".replaced-"))
    }

    @Test
    fun startDropsAsideWhoseSkinLivesUnderAnotherFileName() {
        val folder = dir.resolve("oak")
        Files.createDirectories(folder)
        Files.writeString(folder.resolve("skin.json"), skin("Oak"))
        val aside = dir.resolve(".replaced-123e4567-e89b-12d3-a456-426614174000-oak.json")
        Files.writeString(aside, skin("Oak"))
        repo().start()
        assertFalse(Files.exists(dir.resolve("oak.json")))
        assertEquals(emptyList(), leftovers(".replaced-"))
        assertTrue(Files.isRegularFile(folder.resolve("skin.json")))
    }
}
