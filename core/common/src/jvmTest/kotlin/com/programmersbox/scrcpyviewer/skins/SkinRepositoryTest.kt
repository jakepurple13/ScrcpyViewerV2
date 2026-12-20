package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun minimal(name: String, extra: String = ""): String = """{"format":1,"name":"$name"$extra}"""

class SkinRepositoryTest {
    private val dir: Path = Files.createTempDirectory("skins")
    private val scope = CoroutineScope(Job())
    private fun repo(fonts: Set<String> = setOf("Chakra Petch", "VT323", "Archivo", "Nunito", "IBM Plex Mono")) =
        SkinRepository(dir, scope) { fonts }

    private fun write(file: String, text: String) {
        Files.writeString(dir.resolve(file), text)
    }

    private fun SkinRepository.entry(file: String): SkinEntry = entries.value.single { it.fileName == file }

    /** Waits for the folder watcher; 10 s for slow CI runners. */
    private fun SkinRepository.awaitEntries(predicate: (List<SkinEntry>) -> Boolean): List<SkinEntry> =
        runBlocking { withTimeout(10_000) { entries.first(predicate) } }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `lists built-ins first then files by name`() {
        write("b.json", minimal("beta"))
        write("a.json", minimal("Alpha"))
        val r = repo().apply { start() }
        assertEquals(
            listOf("Equalizer", "Brutal", "Candy", "Mainframe", "Alpha", "beta"),
            r.entries.value.map { it.name },
        )
        assertEquals(SkinId("builtin:equalizer"), BuiltinSkins.first)
        assertTrue(r.entries.value.take(4).all { it.id.isBuiltin && it.fileName == null && it.error == null })
        assertEquals(SkinId("a.json"), r.entry("a.json").id)
    }

    @Test
    fun `picks up a new file and a change`() {
        val r = repo().apply { start() }
        write("new.json", minimal("Fresh"))
        r.awaitEntries { list -> list.any { it.name == "Fresh" } }
        write("new.json", minimal("Renamed inside"))
        r.awaitEntries { list -> list.any { it.name == "Renamed inside" } && list.none { it.name == "Fresh" } }
    }

    @Test
    fun `broken picked file keeps the last good look`() {
        write("my.json", minimal("Mine", ""","colors":{"primary":"#123456"}"""))
        val r = repo().apply { start() }
        val id = SkinId("my.json")
        assertEquals(0xFF123456, r.resolve(id, false)!!.colors["primary"])
        write("my.json", "{\n  \"format\": 1,\n  \"name\": ")
        val broken = r.awaitEntries { list -> list.any { it.fileName == "my.json" && it.error != null } }
        val error = assertIs<SkinError.Parse>(broken.single { it.fileName == "my.json" }.error)
        assertNotNull(error.line)
        assertEquals(0xFF123456, r.resolve(id, false)!!.colors["primary"])
    }

    @Test
    fun `deleted picked file keeps the last good look`() {
        write("my.json", minimal("Mine", ""","colors":{"primary":"#123456"}"""))
        val r = repo().apply { start() }
        val id = SkinId("my.json")
        Files.delete(dir.resolve("my.json"))
        r.awaitEntries { list -> list.none { it.fileName == "my.json" } }
        assertEquals(0xFF123456, r.resolve(id, false)!!.colors["primary"])
        assertNull(r.resolve(SkinId("never.json"), false))
    }

    @Test
    fun `duplicate names`() {
        write("a.json", minimal("Same"))
        write("b.json", minimal("Same"))
        write("c.json", minimal("Child", ""","extends":"Same""""))
        val r = repo().apply { start() }
        assertNull(r.entry("a.json").error)
        assertEquals(SkinError.NameTaken("a.json"), r.entry("b.json").error)
        assertNull(r.entry("c.json").error)
        assertNotNull(r.resolve(SkinId("c.json"), false))
    }

    @Test
    fun `a file can't take a sample's name`() {
        write("candy.json", minimal("Candy"))
        val r = repo().apply { start() }
        assertEquals(SkinError.NameTaken("Candy"), r.entry("candy.json").error)
    }

    @Test
    fun `missing parent is an error on the row`() {
        write("x.json", minimal("X", ""","extends":"Nowhere""""))
        val r = repo().apply { start() }
        assertEquals(SkinError.MissingParent("Nowhere"), r.entry("x.json").error)
    }

    @Test
    fun `missing font is a warning`() {
        write("p.json", minimal("Pixel", ""","type":{"font":"Pixelify Sans"}"""))
        val r = repo(fonts = setOf("Geist")).apply { start() }
        assertTrue(SkinWarning.FontMissing("Pixelify Sans") in r.entry("p.json").warnings)
    }

    @Test
    fun `notes and contrast become warnings`() {
        write("fog.json", FogText)
        write("w.json", minimal("Wobbly", ""","wobble":1"""))
        val r = repo().apply { start() }
        assertTrue(r.entry("fog.json").warnings.any { it is SkinWarning.Contrast })
        assertTrue(r.entry("w.json").warnings.any { it is SkinWarning.Note && "wobble" in it.text })
        assertTrue(r.entries.value.take(4).all { it.warnings.isEmpty() }, r.entries.value.take(4).toString())
    }

    @Test
    fun `createFrom writes the canonical file`() {
        val r = repo()
        val file = SkinFile(name = "Mine", author = "You")
        val id = r.createFrom(file).getOrThrow()
        assertEquals("mine.json", id.value)
        assertEquals(SkinJson.encode(file), Files.readString(dir.resolve("mine.json")))
        assertEquals("Mine", r.entry("mine.json").name)
    }

    @Test
    fun `saving twice keeps both`() {
        val r = repo()
        val a = r.createFrom(SkinFile(name = "Mine")).getOrThrow()
        val b = r.createFrom(SkinFile(name = "Mine")).getOrThrow()
        assertTrue(a != b)
        assertEquals("Mine", r.entry(a.value).name)
        assertEquals("Mine 2", r.entry(b.value).name)
    }

    @Test
    fun `createFrom gives a sample's name a number`() {
        val r = repo()
        val id = r.createFrom(SkinFile(name = "Equalizer")).getOrThrow()
        assertEquals("Equalizer 2", r.entry(id.value).name)
    }

    @Test
    fun `createFrom failure leaves the folder alone`() {
        val r = repo()
        val blocker = dir.resolve("mine.json.tmp")
        Files.createDirectories(blocker)
        Files.writeString(blocker.resolve("keep"), "x")
        val before = Files.list(dir).use { l -> l.map { it.fileName.toString() }.sorted().toList() }
        assertTrue(r.createFrom(SkinFile(name = "Mine")).isFailure)
        val after = Files.list(dir).use { l -> l.map { it.fileName.toString() }.sorted().toList() }
        assertEquals(before, after)
        assertTrue(Files.exists(blocker.resolve("keep")))
    }

    @Test
    fun checkCleanSkinHasNoProblems() {
        val r = repo().apply { start() }
        val check = r.check(minimal("Clean", ""","colors":{"primary":"#6200EE"},"dark":{"colors":{"primary":"#BB86FC","onPrimary":"#000000"}}"""))
        assertNotNull(check.file)
        assertEquals(emptyList(), check.problems)
    }

    @Test
    fun checkReportsNotesErrorsAndDarkWarnings() {
        val r = repo().apply { start() }
        assertTrue(r.check(minimal("A", ""","wobble":1""")).problems.isNotEmpty(), "an unknown key is a problem")
        assertTrue(r.check(minimal("B", ""","extends":"Nope"""")).problems.isNotEmpty(), "a missing parent is a problem")
        val dark = r.check(minimal("C", ""","dark":{"colors":{"surface":"#202020","onSurface":"#202020"}}""")).problems
        assertTrue(dark.any { it.startsWith("Dark: ") }, "dark-only warnings are marked: $dark")
        assertTrue(dark.none { !it.startsWith("Dark: ") }, "light is clean: $dark")
        assertTrue(r.check("{").problems.isNotEmpty(), "text that doesn't parse is a problem")
    }

    @Test
    fun putFromInboxReplacesUserSkinByName() {
        val r = repo().apply { start() }
        val id = r.create("Vaporwave", "Material").getOrThrow()
        val file = SkinFile(name = "vaporwave", author = "AI", colors = mapOf("primary" to SkinColor.Hex(0xFFFF71CEL)))
        val (put, replaced) = r.putFromInbox(file).getOrThrow()
        assertEquals(id, put)
        assertTrue(replaced)
        assertEquals(file, SkinParser.parse(Files.readString(dir.resolve(id.value))).let { (it as SkinParse.Ok).file })
        assertEquals(1, r.entries.value.count { it.name.equals("vaporwave", ignoreCase = true) })
    }

    @Test
    fun putFromInboxNeverReplacesSample() {
        val r = repo().apply { start() }
        val sample = r.entries.value.single { it.name == "Equalizer" }
        val (id, replaced) = r.putFromInbox(SkinFile(name = "Equalizer")).getOrThrow()
        assertTrue(!replaced)
        assertTrue(!id.isBuiltin)
        assertEquals("Equalizer 2", r.entries.value.single { it.id == id }.name)
        assertEquals(sample, r.entries.value.single { it.id == sample.id })
    }

    @Test
    fun checkBeforeFirstScanStillSeesSamples() {
        val r = repo()
        assertEquals(emptyList(), r.check(minimal("Mine", ""","extends":"Equalizer"""")).problems)
    }

    @Test
    fun checkAcceptsSampleNameExtendingThatSample() {
        val r = repo().apply { start() }
        assertEquals(emptyList(), r.check(minimal("Equalizer", ""","extends":"Equalizer"""")).problems)
    }

    @Test
    fun checkReportsUnknownColorNames() {
        val r = repo().apply { start() }
        val problems = r.check(
            minimal("Typo", ""","colors":{"neon":"#FF71CE"},"components":{"button":{"text":"${'$'}primay","shadow":{"color":"${'$'}neon/50"},"states":{"hover":{"fill":{"gradient":["${'$'}neon","${'$'}glow"]}}}}}"""),
        ).problems
        assertTrue(problems.any { "\$primay" in it && "components.button.text" in it }, "$problems")
        assertTrue(problems.any { "\$glow" in it && "components.button.states.hover.fill" in it }, "$problems")
        assertTrue(problems.none { "\$neon" in it }, "$problems")
    }
}
