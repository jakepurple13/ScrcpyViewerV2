package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InspectToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val findings = InspectFindings()

    private fun node(cls: String, bounds: String, text: String = "", desc: String = "", id: String = "", clickable: Boolean = false, children: String = "") =
        """<node index="0" text="$text" resource-id="$id" class="$cls" package="com.example.app" content-desc="$desc" """ +
            """checkable="false" checked="false" clickable="$clickable" enabled="true" focusable="$clickable" focused="false" """ +
            """scrollable="false" long-clickable="false" password="false" selected="false" bounds="$bounds">$children</node>"""

    /** One unlabeled clickable ImageButton and one line of text. */
    private val dump = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">" +
        node(
            "android.widget.FrameLayout", "[0,0][1080,2340]",
            children = node("android.widget.ImageButton", "[0,300][200,500]", id = "com.example.app:id/search", clickable = true) +
                node("android.widget.TextView", "[0,600][1080,660]", text = "Free shipping"),
        ) + "</hierarchy>"

    private val whitePng: ByteArray = Bitmap().run {
        allocN32Pixels(1080, 2340)
        erase(0xFFFFFFFF.toInt())
        Image.makeFromBitmap(this).encodeToData(EncodedImageFormat.PNG)!!.bytes
    }

    private fun a11yAdb(png: ByteArray = whitePng, dumpText: String = dump) = FakeAgentAdb(
        "uiautomator dump" to dumpText,
        "wm density" to "Physical density: 440\n",
        "wm size" to "Physical size: 1080x2340\n",
    ).also { it.binary["screencap -p"] = png }

    private val meminfo = "** MEMINFO in pid 5512 [com.android.settings] **\n TOTAL PSS:    43008 TOTAL RSS: 1\n"
    private val framestats = "Total frames rendered: 30\n---PROFILEDATA---\n" +
        "Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,InputEventId,HandleInputStart,AnimationStart,PerformTraversalsStart,DrawStart,FrameDeadline,FrameInterval,FrameStartTime,SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,FrameCompleted,\n" +
        (1..30).joinToString("\n") { v -> "0,1,$v,$v,0,${v * 16_666_666L},0,0,0,0,8072517101932,16666666,0,0,0,0,${v * 16_666_666L + 8_000_000},"} +
        "\n---PROFILEDATA---\n"

    private fun perfAdb(pkg: String = "com.android.settings") = FakeAgentAdb(
        "cmd package resolve-activity" to "priority=0\ncom.google.android.apps.nexuslauncher/.NexusLauncherActivity\n",
        "dumpsys activity activities" to "    ResumedActivity: ActivityRecord{ce64417 u0 $pkg/.Main t34}\n@@SVWR@@\n  PID NAME\n 5512 $pkg\n",
        "dumpsys gfxinfo" to "$framestats\n@@SVWR@@\ncpu  1000 0 0\n5512 (x) S 0 0 0 0 0 0 0 0 0 0 100 0 0 0",
        "dumpsys meminfo" to meminfo,
    )

    private suspend fun client(
        adb: FakeAgentAdb,
        devices: List<Device> = listOf(device),
        settings: AgentSettings? = null,
        dumper: com.programmersbox.scrcpyviewer.inspect.ScreenDumper? = null,
    ) = AgentHarness(
        PhoneDeps(
            adb, { devices }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null },
            inspectFindings = findings, dumper = dumper,
        ),
        settings,
    ).also { harness = it }.let { it.connect(it.start(), "claude-code") }

    @Test
    fun accessibilityCheckReadsThroughTheDumper(): Unit = runBlocking {
        val adb = a11yAdb()
        val asked = mutableListOf<String>()
        val r = client(adb, dumper = { asked += it; dump }).call("check_accessibility", "serial" to "serial").ok().obj
        assertEquals("com.example.app", r["app"]!!.jsonPrimitive.content)
        assertEquals(listOf("serial"), asked)
        assertTrue(adb.commands.none { "uiautomator" in it }, adb.commands.toString())
    }

    @Test
    fun checkAccessibilityListsIssues(): Unit = runBlocking {
        val adb = a11yAdb()
        val r = client(adb).call("check_accessibility", "serial" to "serial").ok().obj
        assertEquals("com.example.app", r["app"]!!.jsonPrimitive.content)
        val issues = r["issues"]!!.jsonArray.map { it.jsonObject }
        assertEquals(issues.size, r["count"]!!.jsonPrimitive.int)
        val label = issues.single { it["kind"]!!.jsonPrimitive.content == "labels" }
        assertEquals("error", label["severity"]!!.jsonPrimitive.content)
        assertEquals("com.example.app:id/search", label["id"]!!.jsonPrimitive.content)
        assertEquals(listOf(0, 300, 200, 500), label["bounds"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertTrue(label["fix"]!!.jsonPrimitive.content.isNotBlank())
        assertNull(r["skipped"]!!.jsonObject["contrast"], "contrast ran on the screencap")
        assertTrue("screencap -p" in adb.commands)
        // The user's Inspect tab sees it as the agent's.
        val seen = assertNotNull(findings.of("serial").value)
        assertEquals("Claude Code", seen.agent, "the card names the agent the way the rest of the app does")
        assertEquals(issues.size, seen.run.issues.size)
    }

    @Test
    fun contrastSkippedIsNamed(): Unit = runBlocking {
        val r = client(a11yAdb(png = ByteArray(0))).call("check_accessibility", "serial" to "serial").ok().obj
        assertEquals(
            "no frame (no mirror window, and screencap returned nothing)",
            r["skipped"]!!.jsonObject["contrast"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun packageFilters(): Unit = runBlocking {
        val r = client(a11yAdb()).call("check_accessibility", "serial" to "serial", "package" to "com.example.none").ok().obj
        assertEquals(0, r["count"]!!.jsonPrimitive.int)
        // The user's card shows what the agent saw, not issues outside its package.
        assertEquals(0, findings.of("serial").value!!.run.issues.size)
    }

    @Test
    fun secureScreenSkipsContrast(): Unit = runBlocking {
        val black = Bitmap().run {
            allocN32Pixels(1080, 2340)
            erase(0xFF000000.toInt())
            Image.makeFromBitmap(this).encodeToData(EncodedImageFormat.PNG)!!.bytes
        }
        val r = client(a11yAdb(png = black)).call("check_accessibility", "serial" to "serial").ok().obj
        val why = r["skipped"]!!.jsonObject["contrast"]?.jsonPrimitive?.content
        assertNotNull(why, "an all-black capture is a secure screen, not a pass")
        assertTrue("secure" in why, why)
    }

    @Test
    fun unreadableScreenIsAnError(): Unit = runBlocking {
        val adb = a11yAdb(dumpText = "ERROR: null root node returned by UiTestAutomationBridge.\n")
        assertTrue("null root node" in client(adb).call("check_accessibility", "serial" to "serial").error())
        assertNull(findings.of("serial").value)
    }

    @Test
    fun performanceStatsAnswers(): Unit = runBlocking {
        val r = client(perfAdb()).call("performance_stats", "serial" to "serial", "seconds" to 1).ok().obj
        assertEquals("com.android.settings", r["app"]!!.jsonPrimitive.content)
        assertEquals(1, r["seconds"]!!.jsonPrimitive.int)
        assertEquals(0.0, r["fps"]!!.jsonPrimitive.content.toDouble())
        assertEquals(JsonNull, r["worst_frame_ms"])
        assertEquals(42, r["pss_mb"]!!.jsonPrimitive.int)
        assertEquals(16.7, r["frame_interval_ms"]!!.jsonPrimitive.content.toDouble())
        assertEquals(false, r["no_frame_data"]!!.jsonPrimitive.content.toBooleanStrict())
    }

    @Test
    fun nothingInFrontIsAnError(): Unit = runBlocking {
        val msg = client(perfAdb(pkg = "com.google.android.apps.nexuslauncher")).call("performance_stats", "serial" to "serial", "seconds" to 1).error()
        assertEquals("Nothing to measure: no app is in front (the home screen or a locked phone)", msg)
    }

    @Test
    fun secondsClamped() {
        assertEquals(5, perfSeconds(null))
        assertEquals(1, perfSeconds(0))
        assertEquals(30, perfSeconds(99))
        assertEquals(12, perfSeconds(12))
    }

    @Test
    fun toolsNeedASession(): Unit = runBlocking {
        val c = client(FakeAgentAdb(), devices = emptyList())
        val expected = c.call("ui_tree").error()
        assertEquals(expected, c.call("check_accessibility").error())
        assertEquals(expected, c.call("performance_stats").error())
    }

    @Test
    fun switchesOffRefuse(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val c = client(FakeAgentAdb(), settings = base.withSwitch(AgentSwitch.CheckAccessibility, false).withSwitch(AgentSwitch.ReadPerformance, false))
        assertEquals(
            "\"Check accessibility\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on.",
            c.call("check_accessibility", "serial" to "serial").error(),
        )
        assertEquals(
            "\"Read performance\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on.",
            c.call("performance_stats", "serial" to "serial").error(),
        )
    }
}
