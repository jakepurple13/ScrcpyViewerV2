package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinRepositoryWriteTest {
    private val dir: Path = Files.createTempDirectory("skins")
    private val outside: Path = Files.createTempDirectory("elsewhere")
    private val scope = CoroutineScope(Job())
    private val repo = SkinRepository(dir, scope) { emptySet() }.apply { start() }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun folder(): Map<String, String> =
        Files.list(dir).use { s -> s.toList() }.associate { it.fileName.toString() to Files.readString(it) }

    private fun entry(name: String): SkinEntry = repo.entries.value.single { it.name == name }

    @Test
    fun `create writes a minimal file`() {
        val id = repo.create("My skin", "Equalizer").getOrThrow()
        assertEquals(SkinId("my-skin.json"), id)
        assertEquals(
            SkinJson.encode(SkinFile(name = "My skin", author = "You", extends = "Equalizer")),
            Files.readString(dir.resolve("my-skin.json")),
        )
        assertNull(entry("My skin").error)
    }

    @Test
    fun `reserved and taken names get a number`() {
        assertEquals(SkinId("candy-2.json"), repo.create("Candy", "Material").getOrThrow())
        assertEquals("Candy 2", entry("Candy 2").name)
        repo.create("Mine", "Material")
        assertEquals(SkinId("mine-2.json"), repo.create("mine", "Material").getOrThrow())
        assertEquals("mine 2", repo.entries.value.single { it.fileName == "mine-2.json" }.name)
    }

    @Test
    fun slugs() {
        assertEquals("my-skin", repo.slug("My skin"))
        assertEquals("pixel-noir", repo.slug("  Pixel   Noir!! "))
        assertEquals("skin", repo.slug("★★★"))
    }

    @Test
    fun `import clash asks, then keeps both or replaces`() {
        Files.writeString(dir.resolve("alpha.json"), minimal("Alpha"))
        repo.rescan()
        val source = outside.resolve("Alpha.json")
        Files.writeString(source, minimal("Alpha", ""","colors":{"primary":"#abcdef"}"""))
        assertEquals(ImportResult.Clash("Alpha"), repo.import(source))
        assertEquals(ImportResult.Imported(SkinId("alpha-2.json")), repo.import(source, ClashChoice.KeepBoth))
        assertEquals("Alpha 2", repo.entries.value.single { it.fileName == "alpha-2.json" }.name)
        assertEquals(ImportResult.Imported(SkinId("alpha.json")), repo.import(source, ClashChoice.Replace))
        assertEquals(Files.readString(source), Files.readString(dir.resolve("alpha.json")))
    }

    @Test
    fun `import of a sample's name is renamed without asking`() {
        val source = outside.resolve("candy.json")
        Files.writeString(source, minimal("Candy"))
        assertEquals(ImportResult.Imported(SkinId("candy-2.json")), repo.import(source))
        assertEquals("Candy 2", repo.entries.value.single { it.fileName == "candy-2.json" }.name)
    }

    @Test
    fun `import refuses bad files and missing parents`() {
        val txt = outside.resolve("notes.txt")
        Files.writeString(txt, "hello")
        val bad = assertIs<ImportResult.Invalid>(repo.import(txt))
        assertEquals(1, assertIs<SkinError.Parse>(bad.error).line)
        val orphan = outside.resolve("orphan.json")
        Files.writeString(orphan, minimal("Orphan", ""","extends":"Nowhere""""))
        assertEquals(ImportResult.Invalid(SkinError.MissingParent("Nowhere")), repo.import(orphan))
        assertEquals(emptyMap(), folder())
    }

    @Test
    fun `export flattens user parents only`() {
        Files.writeString(
            dir.resolve("parent.json"),
            minimal("Parent", ""","extends":"Equalizer","colors":{"primary":"#111111"},"components":{"card":{"corner":3}}"""),
        )
        Files.writeString(
            dir.resolve("child.json"),
            minimal("Child", ""","extends":"Parent","components":{"card":{"text":"#222222"}}"""),
        )
        repo.rescan()
        val target = outside.resolve("child.json")
        assertTrue(repo.export(SkinId("child.json"), target).isSuccess)
        val out = assertIs<SkinParse.Ok>(SkinParser.parse(Files.readString(target))).file
        assertEquals("Child", out.name)
        assertEquals("Equalizer", out.extends)
        assertEquals(SkinColor.Hex(0xFF111111), out.colors["primary"])
        assertEquals(Recipe(text = SkinColor.Hex(0xFF222222), corner = 3f), out.components[SkinSlot.Card])

        val alone = outside.resolve("parent.json")
        assertTrue(repo.export(SkinId("parent.json"), alone).isSuccess)
        assertEquals(Files.readString(dir.resolve("parent.json")), Files.readString(alone))
    }

    @Test
    fun `duplicate copies under a new name`() {
        val id = repo.duplicate(BuiltinSkins.first).getOrThrow()
        assertEquals(SkinId("equalizer-copy.json"), id)
        val copy = entry("Equalizer copy")
        assertEquals(BuiltinSkins.files.first().second.second.copy(name = "Equalizer copy"), copy.file)
        assertEquals(SkinId("equalizer-copy-2.json"), repo.duplicate(BuiltinSkins.first).getOrThrow())
    }

    @Test
    fun `save and delete refuse built-ins`() {
        assertTrue(repo.save(BuiltinSkins.first, minimal("Equalizer")).isFailure)
        assertTrue(repo.delete(BuiltinSkins.first).isFailure)
        val id = repo.create("Gone", "Material").getOrThrow()
        assertTrue(repo.delete(id).isSuccess)
        assertEquals(emptyMap(), folder())
        assertTrue(repo.entries.value.none { it.name == "Gone" })
    }

    @Test
    fun `write failures come back as results`() {
        assertTrue(repo.duplicate(SkinId("nothing.json")).isFailure)
        if (!java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) return
        java.nio.file.Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"))
        try {
            assertTrue(repo.create("Mine", "Material").isFailure)
            assertTrue(repo.duplicate(BuiltinSkins.first).isFailure)
            val source = outside.resolve("x.json")
            Files.writeString(source, minimal("Imported"))
            assertIs<ImportResult.Failed>(repo.import(source))
        } finally {
            java.nio.file.Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    @Test
    fun `creates at the same time never share a file`() {
        val ids = (1..16).map { java.util.concurrent.CompletableFuture.supplyAsync { repo.create("Same", "Material") } }
            .map { it.get().getOrThrow() }
        assertEquals(16, ids.toSet().size)
        assertEquals(16, folder().size)
    }

    @Test
    fun `saved text that doesn't parse is refused`() {
        val id = repo.create("Mine", "Material").getOrThrow()
        val before = Files.readString(dir.resolve(id.value))
        assertTrue(repo.save(id, "{").isFailure)
        assertEquals(before, Files.readString(dir.resolve(id.value)))
        assertTrue(repo.save(id, minimal("Mine", ""","shape":{"corner":4}""")).isSuccess)
        assertEquals(4f, entry("Mine").file!!.corner)
        assertTrue(folder().keys.none { it.endsWith(".tmp") })
    }
}
