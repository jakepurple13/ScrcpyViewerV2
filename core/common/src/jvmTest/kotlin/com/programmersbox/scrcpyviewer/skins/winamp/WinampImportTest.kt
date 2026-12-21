package com.programmersbox.scrcpyviewer.skins.winamp

import com.programmersbox.scrcpyviewer.skins.ClashChoice
import com.programmersbox.scrcpyviewer.skins.ImportResult
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WinampImportTest {
    private val root: Path = Files.createTempDirectory("winamp-import")
    private val skinsDir = root.resolve("skins")
    private val scope = CoroutineScope(Job())
    private val repo = SkinRepository(skinsDir, scope) { setOf("Arial") }.apply { start() }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun write(name: String, bytes: ByteArray): Path = root.resolve(name).also { Files.write(it, bytes) }

    private fun wsz(name: String = "Bronze Age.wsz") = write(name, TestWinampSkin.skinZip())

    private fun userEntries() = repo.entries.value.filter { !it.id.isBuiltin }

    @Test
    fun wszImportsAsFolderSkin() {
        val settings = AppSettings(root.resolve("settings.json"))
        val before = settings.settings.value.customSkin
        val r = assertIs<ImportResult.Imported>(repo.import(wsz()))
        assertNotNull(r.winamp)
        val entry = repo.entries.value.first { it.id == r.id }
        assertEquals("Bronze Age", entry.name)
        assertEquals("Imported from Winamp", entry.file?.author)
        assertTrue(r.id.value.endsWith("/"))
        assertEquals(before, settings.settings.value.customSkin)
    }

    @Test
    fun zipRouting() {
        val z = write("Plain.zip", TestWinampSkin.skinZip())
        assertNotNull(assertIs<ImportResult.Imported>(repo.import(z)).winamp)
        assertTrue(repo.isWinamp(z))

        val json = """{"format":2,"name":"Pkg Skin","author":"x","colors":{"onSurface":"#000000"},"dark":{"colors":{"onSurface":"#000000"}}}"""
        val pkg = write("pkg.vwrskin", TestWinampSkin.zip(mapOf("skin.json" to json.toByteArray())))
        val asZip = root.resolve("pkg.zip")
        Files.copy(pkg, asZip)
        assertTrue(!repo.isWinamp(asZip))
        val res = repo.import(asZip)
        val r = assertIs<ImportResult.Imported>(res, res.toString())
        assertNull(r.winamp)
    }

    @Test
    fun clashAsksThenReplaces() {
        val f = wsz()
        assertIs<ImportResult.Imported>(repo.import(f))
        assertEquals(ImportResult.Clash("Bronze Age"), repo.import(f))
        assertIs<ImportResult.Imported>(repo.import(f, ClashChoice.Replace))
        assertEquals(1, userEntries().count { it.name == "Bronze Age" })
        assertIs<ImportResult.Imported>(repo.import(f, ClashChoice.KeepBoth))
        assertEquals(setOf("Bronze Age", "Bronze Age 2"), userEntries().map { it.name }.toSet())
    }

    @Test
    fun sampleNameGetsNumber() {
        val r = assertIs<ImportResult.Imported>(repo.import(wsz("Equalizer.wsz")))
        assertEquals("Equalizer 2", repo.entries.value.first { it.id == r.id }.name)
    }

    @Test
    fun contrastWarningsListedNotBlocking() {
        val z = TestWinampSkin.zip(
            linkedMapOf(
                "Main.BMP" to TestWinampSkin.main(),
                "GEN.bmp" to TestWinampSkin.gen(),
                "GenEx.bmp" to TestWinampSkin.genex(),
                "PLEdit.BMP" to TestWinampSkin.pledit(),
                "PlEdit.txt" to TestWinampSkin.pleditTxt(normal = "808080", normalBg = "808080").toByteArray(),
            ),
        )
        val r = assertIs<ImportResult.Imported>(repo.import(write("Gray.wsz", z)))
        val rows = r.winamp!!.rows
        assertTrue(rows.any { it.kind == WinampRow.Kind.Warning && it.title == "Contrast" }, rows.toString())
    }

    @Test
    fun darkPleditHasNoWarnings() {
        // No genex.bmp: its unpainted test pixels would be colors the skin chose.
        val z = TestWinampSkin.zip(
            linkedMapOf(
                "main.bmp" to TestWinampSkin.main(),
                "gen.bmp" to TestWinampSkin.gen(),
                "pledit.bmp" to TestWinampSkin.pledit(),
                "pledit.txt" to TestWinampSkin.pleditTxt().toByteArray(),
            ),
        )
        val r = assertIs<ImportResult.Imported>(repo.import(write("Dark.wsz", z)))
        val warnings = r.winamp!!.rows.filter { it.kind == WinampRow.Kind.Warning }
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun onlyContrastLinesAreTitledContrast() {
        val contrast = "Body text on panes (panel): contrast 1.20:1, needs 4.5:1"
        assertEquals(WinampRow(WinampRow.Kind.Warning, "Contrast", contrast), WinampRow.fromCheckLine(contrast))
        val dark = "Dark: $contrast"
        assertEquals("Contrast", WinampRow.fromCheckLine(dark).title)
        assertEquals("Note", WinampRow.fromCheckLine("Ignored: something").title)
        assertEquals("Note", WinampRow.fromCheckLine("Font not installed on this computer: Foo").title)
        assertEquals(WinampRow.Kind.Warning, WinampRow.fromCheckLine("Ignored: x").kind)
    }

    @Test
    fun nonAsciiEntryNamesImport() {
        val z = TestWinampSkin.zip(
            linkedMapOf(
                "main.bmp" to TestWinampSkin.main(),
                "gen.bmp" to TestWinampSkin.gen(),
                "pledit.txt" to TestWinampSkin.pleditTxt().toByteArray(),
                "\u0081cr\u00E9dits.txt" to byteArrayOf(1),
            ),
            Charsets.ISO_8859_1,
        )
        assertIs<ImportResult.Imported>(repo.import(write("Old.wsz", z)))
    }

    @Test
    fun otherSkinsUntouched() {
        val other = repo.createFrom(SkinFile(name = "Other")).getOrThrow()
        val path = repo.pathOf(other)
        val before = path.readBytes()
        assertIs<ImportResult.Imported>(repo.import(wsz()))
        assertContentEquals(before, path.readBytes())
    }

    @Test
    fun failedConversionLeavesNoTemp() {
        val z = write("Junk.wsz", TestWinampSkin.zip(mapOf("readme.txt" to "hi".toByteArray())))
        assertIs<ImportResult.Invalid>(repo.import(z))
        val left = Files.list(skinsDir).use { s -> s.filter { it.name.startsWith(".import-") }.toList() }
        assertTrue(left.isEmpty(), left.toString())
    }

    @Test
    fun progressCallback() {
        val seen = mutableListOf<Float>()
        assertIs<ImportResult.Imported>(repo.import(wsz()) { seen += it })
        assertEquals(1f, seen.last())
        assertTrue(seen.dropLast(1).all { it < 1f } && seen.size > 1, seen.toString())
    }

    @Test
    fun blankNameBecomesWinampSkin() {
        val r = assertIs<ImportResult.Imported>(repo.import(write(".wsz", TestWinampSkin.skinZip())))
        assertEquals("Winamp skin", repo.entries.value.first { it.id == r.id }.name)
    }

    @Test
    fun conversionDoesNotHoldTheScanLock() {
        val inConversion = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val file = wsz()
        val importer = Thread { repo.import(file) { if (it > 0f) { inConversion.countDown(); release.await() } } }
        importer.start()
        try {
            assertTrue(inConversion.await(30, java.util.concurrent.TimeUnit.SECONDS))
            val other = Thread { repo.rescan() }
            other.start()
            other.join(30_000)
            assertTrue(!other.isAlive, "rescan blocked while converting")
        } finally {
            release.countDown()
            importer.join(30_000)
        }
    }
}
