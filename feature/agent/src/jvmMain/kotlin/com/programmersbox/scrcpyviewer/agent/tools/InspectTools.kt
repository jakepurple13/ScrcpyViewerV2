package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentLabels
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.int
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.inspect.TreeReadException
import com.programmersbox.scrcpyviewer.inspect.UiAutomatorSource
import com.programmersbox.scrcpyviewer.inspect.parseWmDensity
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.A11yRun
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.IssueKind
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.PerfException
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.PerfProbe
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.PerfWindow
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.checkScreen
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.measurePerformance
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.pixelsFromPng
import com.programmersbox.scrcpyviewer.ui.mirror.inspect.toPixels
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import kotlin.math.roundToLong

/** Most issues one `check_accessibility` answer holds. */
private const val MAX_ISSUES = 200

private const val DEFAULT_SECONDS = 5
private const val MIN_SECONDS = 1
private const val MAX_SECONDS = 30

private const val NO_FRAME = "no frame (no mirror window, and screencap returned nothing)"
private const val SECURE_SCREEN = "the screen is secure or black (the capture came back solid black)"
private const val SECURE_BLACK = 0xFF000000.toInt()

/** `performance_stats`'s window: [DEFAULT_SECONDS] when not given, clamped to 1–30. */
internal fun perfSeconds(arg: Int?): Int = (arg ?: DEFAULT_SECONDS).coerceIn(MIN_SECONDS, MAX_SECONDS)

/**
 * `check_accessibility` and `performance_stats`: the Inspect tab's Accessibility check and a timed Performance
 * measurement, each under its own Reads switch. Neither changes the phone.
 */
internal fun AgentToolsImpl.inspectTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "check_accessibility",
        "Checks the phone's current screen for accessibility problems: elements with no label, touch targets under " +
            "48×48 dp, and text with too little contrast (WCAG). Returns each issue with its element, bounds (left, top, " +
            "right, bottom, in pixels) and a fix; a check that couldn't run is named in skipped. package keeps one " +
            "app's issues. The issues also show in the user's Inspect tab.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "package" to str("Only issues of this app package, e.g. com.example.app."),
        ),
        readOnly = true, switch = AgentSwitch.CheckAccessibility,
    ) {
        val serial = phoneSerial()
        val tree = try {
            UiAutomatorSource({ s, cmd -> phone.adb.shell(s, cmd) }).read(serial)
        } catch (e: TreeReadException) {
            return@tool AgentToolsImpl.Reply.Error(e.reason, "$serial · no layout")
        }
        val density = readOrNull { parseWmDensity(phone.adb.shell(serial, "wm density")) }
        val size = readOrNull { phone.adb.shell(serial, "wm size").let(::parseWmSize)?.let { it.width to it.height } }
        val pixels = phone.mirror.latestFrame(serial)?.toPixels()
            ?: readOrNull { pixelsFromPng(phone.adb.execOut(serial, "screencap -p")) }
        val checked = checkScreen(tree, density, size, pixels, System.currentTimeMillis())
        // checkScreen names a missing frame for the tab's mirror; here there was no mirror and no screencap either.
        val noContrast = when {
            pixels == null -> NO_FRAME
            // A FLAG_SECURE screen captures as solid black: every contrast check would pass without looking.
            pixels.argb.all { it == SECURE_BLACK } -> SECURE_SCREEN
            else -> null
        }
        val pkg = string("package")
        val done = checked.copy(
            issues = checked.issues.filter { pkg == null || it.node.pkg == pkg },
            skipped = if (noContrast == null) checked.skipped else checked.skipped + (IssueKind.Contrast to noContrast),
        )
        phone.inspectFindings.put(serial, AgentLabels.label(tool), done)
        val json = a11yJson(done, pkg)
        ok(json, "$serial · ${json["count"]} issues")
    }

    reg.tool(
        "performance_stats",
        "Measures the app in front for seconds ($MIN_SECONDS–$MAX_SECONDS, default $DEFAULT_SECONDS): frames per second, " +
            "janky frames %, the worst frame in ms, CPU % of the whole phone and memory (PSS, MB). fps and janky_pct are " +
            "null when the app never reports frames to Android (games, Flutter, Unity). Fails if no app is in front or " +
            "the app changes while measuring.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "seconds" to int("How long to measure, $MIN_SECONDS to $MAX_SECONDS. Default $DEFAULT_SECONDS.", min = MIN_SECONDS, max = MAX_SECONDS),
        ),
        readOnly = true, switch = AgentSwitch.ReadPerformance,
    ) {
        val serial = phoneSerial()
        val seconds = perfSeconds(int("seconds"))
        val window = try {
            measurePerformance(PerfProbe { phone.adb.shell(serial, it) }, seconds, clock = { System.nanoTime() / 1_000_000 })
        } catch (e: PerfException) {
            return@tool AgentToolsImpl.Reply.Error(e.message.orEmpty(), "$serial · not measured")
        }
        ok(perfJson(window), "$serial · ${window.app} · ${window.fps?.let { "${round1(it)} fps" } ?: "no frames"}")
    }
}

private suspend fun <T> readOrNull(block: suspend () -> T?): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

private fun round1(v: Double): Double = (v * 10).roundToLong() / 10.0

private fun num(v: Double?): JsonPrimitive = v?.let { JsonPrimitive(round1(it)) } ?: kotlinx.serialization.json.JsonNull

/** The issue list as `check_accessibility` answers it, [pkg]'s issues only when given, at most [MAX_ISSUES]. */
internal fun a11yJson(done: A11yRun.Done, pkg: String?): JsonObject {
    val issues = done.issues.filter { pkg == null || it.node.pkg == pkg }
    return buildJsonObject {
        put("app", done.app)
        put("checked_at", Instant.ofEpochMilli(done.at).toString())
        put(
            "issues",
            JsonArray(
                issues.take(MAX_ISSUES).map { issue ->
                    val b = issue.node.bounds
                    buildJsonObject {
                        put("kind", issue.kind.name.lowercase())
                        put("severity", issue.severity.name.lowercase())
                        issue.node.resourceId?.let { put("id", it) }
                        (issue.node.text?.takeIf { it.isNotBlank() } ?: issue.node.desc?.takeIf { it.isNotBlank() })?.let { put("text", it) }
                        put("class", issue.node.cls)
                        put("bounds", JsonArray(listOf(b.left, b.top, b.right, b.bottom).map(::JsonPrimitive)))
                        put("detail", issue.detail)
                        put("fix", issue.fix)
                    }
                },
            ),
        )
        put("skipped", buildJsonObject { done.skipped.forEach { (kind, why) -> put(kind.name.lowercase(), why) } })
        put("count", issues.size)
        if (issues.size > MAX_ISSUES) put("truncated", true)
    }
}

private fun perfJson(w: PerfWindow): JsonObject = buildJsonObject {
    put("app", w.app)
    put("seconds", w.seconds)
    put("frames", w.frames)
    put("fps", num(w.fps))
    put("janky_pct", num(w.jankPct))
    put("worst_frame_ms", num(w.worstFrameMs))
    put("frame_interval_ms", num(w.intervalMs))
    put("cpu_pct", num(w.cpuPct))
    put("pss_mb", w.pssMb?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
    put("no_frame_data", w.noFrameData)
}

