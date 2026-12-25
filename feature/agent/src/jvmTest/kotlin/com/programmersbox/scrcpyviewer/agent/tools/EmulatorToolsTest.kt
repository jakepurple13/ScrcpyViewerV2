package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AppQuestion
import com.programmersbox.scrcpyviewer.agent.AppQuestions
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withLevel
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.EmulatorControl
import com.programmersbox.scrcpyviewer.emulator.EmulatorRig
import com.programmersbox.scrcpyviewer.emulator.GB
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmulatorToolsTest {
    private val rig = EmulatorRig()
    private val questions = AppQuestions()
    private var harness: AgentHarness? = null
    private val h get() = harness!!
    private val emulatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var control: EmulatorControl

    @AfterTest
    fun tearDown() {
        harness?.close()
        rig.deleteFiles()
    }

    /** Create, run and delete are at Ask unless [configure] says otherwise. */
    private suspend fun client(withEmulators: Boolean = true, configure: (AgentSettings) -> AgentSettings = { it }): Client {
        control = rig.newControl(emulatorScope, { 0 })
        val none = PhoneDeps.None
        val made = AgentHarness(
            PhoneDeps(
                none.adb, none.devices, null, none.bugReportDir, none.cacheDir, none.actions, none.logcat,
                emulators = control.takeIf { withEmulators },
            ),
            questions = questions,
        )
        harness = made
        val changes = listOf(AgentSwitch.EmulatorsRun, AgentSwitch.EmulatorsCreate, AgentSwitch.EmulatorsDelete)
        made.settings = configure(changes.fold(made.settings) { s, switch -> s.withLevel(switch, ChangeLevel.Ask) })
        val c = made.connect(made.start(), "claude-code")
        made.cleanup += { emulatorScope.cancel() }
        return c
    }

    private suspend fun question(): AppQuestion = withTimeout(10_000) { questions.current.filterNotNull().first() }

    private fun Client.calling(name: String, vararg args: Pair<String, Any?>): Deferred<CallToolResult> = h.bg().async { call(name, *args) }

    /** Makes the call, does [meanwhile] while its question is open, and answers that. */
    private suspend fun Client.answered(
        answer: AgentAnswer,
        name: String,
        vararg args: Pair<String, Any?>,
        meanwhile: suspend (AppQuestion) -> Unit = {},
    ): CallToolResult {
        val call = calling(name, *args)
        val q = question()
        meanwhile(q)
        questions.answer(q.id, answer)
        return withTimeout(10_000) { call.await() }
    }

    private suspend fun Client.allowed(name: String, vararg args: Pair<String, Any?>, meanwhile: suspend (AppQuestion) -> Unit = {}) =
        answered(AgentAnswer.Allowed, name, *args, meanwhile = meanwhile)

    /** For a call that must not ask: one that did would not end. */
    private suspend fun Client.unasked(name: String, vararg args: Pair<String, Any?>): CallToolResult =
        withTimeout(10_000) { call(name, *args) }.also { assertNull(questions.current.value) }

    private suspend fun Client.emulators() = unasked("list_emulators").ok().obj["emulators"]!!.jsonArray.map { it.jsonObject }
    private suspend fun Client.only() = emulators().single()
    private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.content
    private val CallToolResult.emulator get() = obj["emulator"]!!.jsonObject
    private val CallToolResult.message get() = obj.text("message")

    private val avds get() = if (Files.exists(rig.avdHome)) rig.avdHome.toFile().list()!!.filter { it.endsWith(".avd") } else emptyList()

    private suspend fun up(id: String, serial: String) {
        rig.devices.value = listOf(rig.emulator(serial))
        h.until { rig.launcher.stateOf(id) == AvdState.Running(serial) }
    }

    @Test
    fun `each switch that is off is named`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("Pixel")
        val c = client { s ->
            listOf(AgentSwitch.EmulatorsList, AgentSwitch.EmulatorsRun, AgentSwitch.EmulatorsCreate, AgentSwitch.EmulatorsDelete)
                .fold(s) { now, switch -> now.withSwitch(switch, false) }
        }
        val calls = mapOf(
            "list_emulators" to AgentSwitch.EmulatorsList, "list_android_versions" to AgentSwitch.EmulatorsList,
            "create_emulator" to AgentSwitch.EmulatorsCreate, "start_emulator" to AgentSwitch.EmulatorsRun,
            "stop_emulator" to AgentSwitch.EmulatorsRun, "delete_emulator" to AgentSwitch.EmulatorsDelete,
        )
        // Before the arguments: these have none.
        for ((tool, switch) in calls) assertEquals(AgentToolsImpl.switchOff(switch), c.unasked(tool).error(), tool)
    }

    @Test
    fun `no emulators to work with is said`(): Unit = runBlocking {
        assertEquals("Emulators aren't available here.", client(withEmulators = false).unasked("list_emulators").error())
    }

    @Test
    fun `wrong arguments are refused before any question, with what there is`(): Unit = runBlocking {
        rig.sdk()
        rig.installImage("36.1")
        rig.avd("Pixel", "Mine")
        val c = client()
        suspend fun create(vararg args: Pair<String, Any?>) = c.unasked("create_emulator", *args).error()
        assertEquals("Pass kind: phone, tablet, watch or tv.", create())
        assertEquals("There is no kind \"car seat\": use phone, tablet, watch or tv.", create("kind" to "car\nseat"))
        assertEquals("There is no kind \"car\": use phone, tablet, watch or tv.", c.unasked("list_android_versions", "kind" to "car").error())
        assertEquals(
            "There is no such phone. Choose one of: Pixel 9, Pixel 9 Pro, Pixel 9 Pro Fold, Pixel 8a, Medium phone, Small phone.",
            create("kind" to "phone", "device" to "Nokia"),
        )
        assertEquals(
            "There is no Android version API 12 for a phone with the Play Store. Choose one of: 36.1.",
            create("kind" to "phone", "api" to "12"),
        )
        assertTrue(create("kind" to "phone", "api" to "9".repeat(5_000)).length < 200)
        assertEquals("Storage is 6, 16 or 32 GB.", create("kind" to "phone", "storage_gb" to 7))
        assertEquals("storage_gb must be a whole number.", create("kind" to "phone", "storage_gb" to "big"))
        assertEquals("Memory is 2, 4 or 8 GB for Android 16.", create("kind" to "phone", "memory_gb" to 3))
        assertEquals("play_store must be true or false.", create("kind" to "phone", "play_store" to "maybe"))
        assertEquals("You already have an emulator with this name.", create("kind" to "phone", "name" to " mine "))
        for (tool in listOf("start_emulator", "stop_emulator", "delete_emulator")) {
            assertEquals("Pass emulator: an id or name from list_emulators.", c.unasked(tool).error())
            assertEquals("No emulator \"a b\". Emulators: \"Mine\".", c.unasked(tool, "emulator" to "a\nb").error())
        }
        assertEquals(listOf("Pixel.avd"), avds)
    }

    @Test
    fun `what would be refused anyway is not asked`(): Unit = runBlocking {
        rig.sdk()
        rig.lists = Result.success(listOf(rig.remote("35")))
        rig.avd("Pixel", "Mine")
        val c = client()
        assertEquals(
            "Google's license for Android 15 isn't accepted yet. The user has to create an emulator with it in Scrcpy Vwr once.",
            c.unasked("create_emulator", "kind" to "phone").error(),
        )
        assertEquals("Mine isn't running.", c.unasked("stop_emulator", "emulator" to "Pixel").error())
        c.allowed("start_emulator", "emulator" to "Pixel").ok()
        assertEquals("Couldn't delete Mine: it's running.", c.unasked("delete_emulator", "emulator" to "Pixel").error())
        rig.launcher.stop("Pixel")
        rig.sdkRoot.resolve("emulator").toFile().deleteRecursively()
        assertEquals(
            "The user has to create an emulator in Scrcpy Vwr once, so that it can install the Android Emulator.",
            c.unasked("start_emulator", "emulator" to "Pixel").error(),
        )
    }

    @Test
    fun `create asks, and answers without waiting for the download`(): Unit = runBlocking {
        rig.sdk()
        rig.acceptLicense()
        rig.lists = Result.success(listOf(rig.remote("35")))
        val c = client()
        val r = c.allowed("create_emulator", "kind" to "phone", "name" to "My\n\u202Etest  phone") { q ->
            assertEquals("Let Claude Code create an emulator?", q.title)
            assertEquals("My test phone\nDownloads 1.0 GB from Google: Android 15.", q.text)
            assertEquals(emptyList(), rig.downloads.pending.value, "nothing before the answer")
        }.ok()
        assertEquals(GB, r.obj["downloadBytes"]!!.jsonPrimitive.long)
        assertEquals(
            "My test phone is being created. Android 15 is downloaded first (1.0 GB). Follow it with list_emulators, then call start_emulator.",
            r.message,
        )
        assertEquals("My test phone", r.emulator.text("name"))
        assertTrue(r.emulator.text("state") in setOf("waiting", "downloading"), r.text)
        assertEquals("create_emulator" to "My test phone · downloads 1.0 GB", h.activity.events.value.first().let { it.call to it.summary })

        h.until { rig.downloads.pending.value.single().state.toString().startsWith("Downloading") }
        val on = c.only()
        assertNull(on["id"])
        assertEquals(listOf("downloading", "25", "phone", "Android 15", "35"), listOf("state", "percent", "kind", "androidVersion", "api").map { on.text(it) })
        assertEquals(
            "My test phone isn't created yet: list_emulators says how far it is. Only the user can cancel it, in Scrcpy Vwr.",
            c.unasked("delete_emulator", "emulator" to "My test phone").error(),
        )
        rig.installGate.complete(Unit)
        h.until { avds.isNotEmpty() && rig.downloads.pending.value.all { it.avdId != null } }
        assertEquals(listOf("My_test_phone", "stopped"), c.only().let { listOf(it.text("id"), it.text("state")) })
        // Each one is asked about.
        assertTrue(c.answered(AgentAnswer.Dismissed, "create_emulator", "kind" to "phone").error().startsWith(PermissionGate.DISMISSED))
    }

    @Test
    fun `create without a download waits, and a failure is told`(): Unit = runBlocking {
        rig.sdk()
        val image = rig.installImage("34")
        val c = client()
        val r = c.allowed("create_emulator", "kind" to "phone") { assertTrue(it.text.endsWith("Nothing to download.")) }.ok()
        assertEquals("Pixel 9 Android 14 was created. Call start_emulator to start it.", r.message)
        assertEquals(listOf("Pixel_9_Android_14", "stopped"), listOf(r.emulator.text("id"), r.emulator.text("state")))
        assertNull(r.obj["downloadBytes"])

        rig.avd("Old")
        rig.deleteGate = CompletableDeferred()
        val delete = h.bg().async { control.delete("Old") }
        h.until { "Old" in rig.launcher.deleting.value }
        val call = c.calling("create_emulator", "kind" to "phone")
        questions.answer(question().id, AgentAnswer.Allowed)
        withTimeout(10_000) { while (control.emulators().emulators.none { it.install != null }) delay(5) }
        Files.delete(image.resolve("source.properties"))
        rig.deleteGate!!.complete(Unit)
        assertEquals("Couldn't create Pixel 9 Android 14 (2): Android 14 is no longer on this computer.", call.await().error())
        delete.await()
    }

    @Test
    fun `create is checked again after Allow`(): Unit = runBlocking {
        rig.sdk()
        rig.installImage("34")
        val c = client()
        val taken = c.allowed("create_emulator", "kind" to "phone", "name" to "Mine") { rig.avd("Other", "Mine") }
        assertEquals("You already have an emulator with this name.", taken.error())
        val full = c.allowed("create_emulator", "kind" to "phone") { rig.freeBytes = GB }
        assertEquals("Needs about 4 GB free. This computer has 1.0 GB.", full.error())
        assertEquals(listOf("Other.avd"), avds)
    }

    @Test
    fun `nothing is done without an Allow, nor after a switch or access went off`(): Unit = runBlocking {
        rig.sdk()
        rig.installImage("34")
        rig.avd("Pixel")
        val c = client()
        val before = h.settings
        val calls = listOf(
            Triple("create_emulator", "kind" to "phone", AgentSwitch.EmulatorsCreate),
            Triple("start_emulator", "emulator" to "Pixel", AgentSwitch.EmulatorsRun),
            Triple("delete_emulator", "emulator" to "Pixel", AgentSwitch.EmulatorsDelete),
        )
        for ((tool, arg, switch) in calls) {
            // Without telling the gate, so that only the checks after the answer are left.
            c.allowed(tool, arg) { h.settings = before.withSwitch(switch, false) }.error()
            h.settings = before
            c.allowed(tool, arg) { h.settings = before.copy(enabled = false) }.error()
            h.settings = before
            assertEquals(PermissionGate.DISMISSED, c.answered(AgentAnswer.Dismissed, tool, arg).error())
            val denied = PermissionGate.appDeniedCopy("claude-code", switch)
            assertEquals(denied, c.answered(AgentAnswer.Denied, tool, arg).error())
            assertEquals(denied, c.unasked(tool, arg).error(), "for a minute")
        }
        assertEquals(listOf("Pixel.avd"), avds)
        assertEquals(emptyList(), rig.commands.toList())
        assertTrue(h.activity.events.value.any { it.call == "delete_emulator" && it.refused })
    }

    @Test
    fun `one Allow covers start and stop, and a start is quiet`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("Pixel", "Mine")
        val c = client()
        val r = c.allowed("start_emulator", "emulator" to "mine") { q ->
            assertEquals("Let Claude Code start Mine?", q.title)
            assertEquals(emptyList(), rig.commands.toList())
        }.ok()
        assertEquals("Mine is starting. Call list_emulators until it is running, then use its serial.", r.message)
        assertEquals(listOf("Pixel", "starting", "emulator-5554"), listOf("id", "state", "serial").map { r.emulator.text(it) })
        assertTrue("-no-window" in rig.commands.single())
        assertEquals("Mine is starting already. Call list_emulators until it is running, then use its serial.", c.unasked("start_emulator", "emulator" to "Pixel").ok().message)
        up("Pixel", "emulator-5554")
        assertEquals(listOf("running", "emulator-5554"), c.only().let { listOf(it.text("state"), it.text("serial")) })
        val again = c.unasked("start_emulator", "emulator" to "Pixel").ok()
        assertEquals("Mine is running already. Use its serial with the phone tools and start_session.", again.message)
        assertEquals("emulator-5554", again.emulator.text("serial"))

        val stopped = c.unasked("stop_emulator", "emulator" to "Pixel").ok()
        assertTrue(stopped.emulator.text("state") in setOf("stopping", "stopped"), stopped.text)
        assertEquals(1, rig.commands.size)
    }

    @Test
    fun `one that someone else started has its serial, and can be stopped`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("Pixel")
        rig.startedElsewhere["emulator-5560"] = "Pixel"
        val c = client()
        up("Pixel", "emulator-5560")
        assertEquals("emulator-5560", c.only().text("serial"))
        c.allowed("stop_emulator", "emulator" to "Pixel") { assertEquals("Let Claude Code stop Pixel?", it.title) }.ok()
        h.until { rig.launcher.stateOf("Pixel") == AvdState.Stopped }
    }

    @Test
    fun `one the user started while they were asked is a success`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("Pixel")
        val c = client()
        val r = c.allowed("start_emulator", "emulator" to "Pixel") { control.start("Pixel", quiet = false) }.ok()
        assertEquals("starting", r.emulator.text("state"))
        assertEquals(1, rig.commands.size)
    }

    @Test
    fun `delete asks every time, and keeps the Android version`(): Unit = runBlocking {
        rig.sdk()
        val image = rig.installImage("34")
        rig.avd("Pixel", "Mine")
        rig.avd("Second")
        val c = client { it.withLevel(AgentSwitch.EmulatorsDelete, ChangeLevel.Allow) }
        val r = c.allowed("delete_emulator", "emulator" to "Pixel") { q ->
            assertEquals("Let Claude Code delete Mine?" to "Delete", q.title to q.allow)
            assertTrue(q.destructive)
            assertEquals(2, avds.size)
        }.ok()
        assertEquals("Mine was deleted. Its Android version stays on this computer.", r.message)
        assertEquals(listOf("Second.avd"), avds)
        c.allowed("delete_emulator", "emulator" to "Second").ok()
        assertEquals(emptyList(), avds)
        assertTrue(Files.exists(image.resolve("system.img")))
    }

    @Test
    fun `only the emulator the user was asked about is touched`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("Pixel", "Mine")
        val c = client()
        for (tool in listOf("start_emulator", "delete_emulator")) {
            rig.avd("Pixel", "Mine")
            val r = c.allowed(tool, "emulator" to "Mine") { rig.avd("Pixel", "Other") }
            assertEquals("Mine isn't the same emulator any more.", r.error())
        }
        assertEquals(listOf("Pixel.avd"), avds)
        assertEquals(emptyList(), rig.commands.toList())
        val gone = c.allowed("delete_emulator", "emulator" to "Pixel") { control.delete("Pixel") }
        assertEquals("There is no emulator with the id Pixel.", gone.error())
    }

    @Test
    fun `a name that two share needs an id, and the question says which`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("a", "Twin")
        rig.avd("b", "twin")
        rig.avd("c", "Twin")
        val c = client()
        assertEquals("2 emulators are named like \"Twin\": pass one id (a, c).", c.unasked("delete_emulator", "emulator" to "Twin").error())
        assertEquals("3 emulators are named like \"TWIN\": pass one id (a, b, c).", c.unasked("delete_emulator", "emulator" to "TWIN").error())
        c.allowed("delete_emulator", "emulator" to "c") { assertEquals("Let Claude Code delete Twin (c)?", it.title) }.ok()
        assertEquals(setOf("a.avd", "b.avd"), avds.toSet())
    }

    @Test
    fun `a long name is cut wherever it shows`(): Unit = runBlocking {
        rig.sdk()
        rig.installImage("34")
        val c = client()
        val r = c.allowed("create_emulator", "kind" to "phone", "name" to "x".repeat(500)).ok()
        val cut = "x".repeat(59) + "…"
        assertEquals(cut, r.emulator.text("name"))
        assertFalse("x".repeat(60) in r.text)
        c.allowed("start_emulator", "emulator" to cut).ok()
        rig.avd("Long", "y".repeat(500))
        assertEquals("Long", c.emulators().last().text("id"))
        val busy = c.unasked("stop_emulator", "emulator" to "y".repeat(500)).error()
        assertEquals("y".repeat(59) + "… isn't running.", busy)
        assertTrue(h.activity.events.value.all { it.summary.length <= 100 && '\n' !in it.summary })
    }

    @Test
    fun `an unreadable folder is said, without where it is`(): Unit = runBlocking {
        rig.sdk()
        Files.delete(rig.avdHome)
        Files.writeString(rig.avdHome, "a file")
        val c = client()
        val problem = "Couldn't read the emulators in their folder."
        assertEquals(problem, c.unasked("list_emulators").error())
        assertEquals(problem, c.unasked("create_emulator", "kind" to "phone").error())
        assertEquals(problem, c.unasked("start_emulator", "emulator" to "Pixel").error())
        assertTrue(h.activity.events.value.none { rig.tmp.toString() in it.summary })
    }

    @Test
    fun `a failed start says why, without folders`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("Pixel", "Mine")
        val c = client()
        c.allowed("start_emulator", "emulator" to "Pixel").ok()
        val log = Files.createDirectories(rig.tmp.resolve("logs")).resolve("Pixel.log")
        Files.writeString(log, "ERROR | Can't open ${rig.avdHome.resolve("Pixel.avd")}/userdata.img\n")
        rig.processes.single().exit.complete(1)
        h.until { rig.launcher.stateOf("Pixel") is AvdState.Failed }
        val failed = c.only()
        assertEquals("failed", failed.text("state"))
        assertNull(failed["serial"])
        assertTrue(failed.text("reason")!!.startsWith("Emulator exited (code 1). Can't open"), failed.toString())
        assertFalse(rig.tmp.toString() in failed.toString(), failed.toString())
    }

    @Test
    fun `versions say what is installed, what it downloads, and what the user has to do`(): Unit = runBlocking {
        rig.sdk()
        rig.installImage("34")
        rig.lists = Result.success(listOf(rig.remote("36.1"), rig.remote("33", tag = "android-wear", size = 5)))
        val c = client()
        val r = c.unasked("list_android_versions").ok().obj
        assertTrue(r["googleListLoaded"]!!.jsonPrimitive.boolean)
        val all = r["versions"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("36.1", "34", "33"), all.map { it.text("api") })
        assertEquals(listOf("Android 16", "true", "false", "$GB", "true"), listOf("name", "playStore", "installed", "downloadBytes", "licenseNeeded").map { all[0].text(it) })
        assertEquals(listOf("phone", "tablet"), all[0]["kinds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("true", null, "false"), listOf("installed", "downloadBytes", "licenseNeeded").map { all[1].text(it) })
        assertTrue("Google's license" in r["notices"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(1, c.unasked("list_android_versions", "kind" to AvdKind.Watch.name).ok().obj["versions"]!!.jsonArray.size)

        rig.lists = Result.failure(IOException("offline"))
        val offline = c.unasked("list_android_versions").ok().obj
        assertFalse(offline["googleListLoaded"]!!.jsonPrimitive.boolean)
        assertEquals(1, offline["versions"]!!.jsonArray.size)
        assertTrue("only installed versions" in offline["notices"]!!.jsonArray.single().jsonPrimitive.content)
    }

    @Test
    fun `a canceled call takes its question away, and changes nothing`(): Unit = runBlocking {
        rig.sdk()
        rig.avd("Pixel")
        val c = client()
        c.calling("delete_emulator", "emulator" to "Pixel")
        val q = question()
        h.transports.getValue(c).terminateSession()
        h.until { questions.current.value == null }
        questions.answer(q.id, AgentAnswer.Allowed)
        assertEquals(listOf("Pixel.avd"), avds)
    }

    @Test
    fun `none takes a serial, and the lists only read`(): Unit = runBlocking {
        val tools = client().listTools().tools.filter { "emulator" in it.name || it.name == "list_android_versions" }
        assertEquals(6, tools.size)
        assertTrue(tools.none { "serial" in it.inputSchema.properties.orEmpty() })
        assertEquals(setOf("list_emulators", "list_android_versions"), tools.filter { it.annotations?.readOnlyHint == true }.map { it.name }.toSet())
        assertEquals(setOf("phone", "tablet", "watch", "tv"), tools.first { it.name == "create_emulator" }.inputSchema.properties!!["kind"]!!
            .jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet())
    }
}
