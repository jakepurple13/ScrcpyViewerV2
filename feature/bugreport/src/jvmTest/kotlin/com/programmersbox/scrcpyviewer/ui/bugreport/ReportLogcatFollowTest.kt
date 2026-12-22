package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The logcat view in a repro window: it follows the playhead's time, and a row click asks for that row's time. */
class ReportLogcatFollowTest {
    private val scope = CoroutineScope(SupervisorJob())
    private val log: ReportLog = runBlocking {
        val f = createTempDirectory("follow").resolve("logcat.txt")
        f.writeText(
            """
            12-21 12:30:00.100  100  100 I Boot: first line
            12-21 12:30:01.200  200  200 W Net: second line
            12-21 12:30:02.300  300  300 E Pay: third line
            """.trimIndent(),
        )
        ReportLog.openPlain(f, takenAtMillis = 0)
    }
    private val state = ReportLogcatState(log, scope, initialQuery = null, initialMine = null)

    @AfterTest
    fun tearDown() {
        state.close()
        scope.cancel()
        log.close()
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())

    /** The row holding [text]: the nearest node above it marked as a row (it carries Selected). */
    private fun SceneDriver.rowOf(text: String): SemanticsNode {
        val all = nodes()
        val label = all.first { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } }
        var p: SemanticsNode? = label
        while (p != null && p.config.getOrNull(SemanticsProperties.Selected) == null) p = p.parent
        return checkNotNull(p) { "no row around $text" }
    }

    @Test
    fun followsAndSeeks() {
        var asked: Long? = null
        var playhead by androidx.compose.runtime.mutableLongStateOf(log.timeMillis(1) + 500)
        onEdt {
            val d = SceneDriver(ImageComposeScene(360, 600, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, com.programmersbox.scrcpyviewer.ui.mirror.logcat.LocalLogcatWrap provides com.programmersbox.scrcpyviewer.ui.mirror.logcat.MemoryLogcatWrap()) {
                        Surface {
                            Box(Modifier.width(360.dp).height(600.dp)) {
                                ReportLogcatScreen(
                                    state, toast = {}, motion = false,
                                    followTimeMs = { playhead }, onEntryTime = { asked = it },
                                )
                            }
                        }
                    }
                }
            })
            try {
                d.frames(60)
                assertEquals(true, d.rowOf("second line").config.getOrNull(SemanticsProperties.Selected))
                assertEquals(false, d.rowOf("first line").config.getOrNull(SemanticsProperties.Selected))
                // The playhead moves on: the highlight moves with it, without the screen being given a new value.
                playhead = log.timeMillis(2) + 1
                d.frames(20)
                assertEquals(true, d.rowOf("third line").config.getOrNull(SemanticsProperties.Selected))
                assertEquals(false, d.rowOf("second line").config.getOrNull(SemanticsProperties.Selected))
                playhead = log.timeMillis(1) + 500
                d.frames(20)
                assertEquals(true, d.rowOf("second line").config.getOrNull(SemanticsProperties.Selected))
                val c = d.rowOf("third line").bounds().center
                d.scene.sendPointerEvent(PointerEventType.Move, c, type = PointerType.Mouse)
                d.scene.sendPointerEvent(PointerEventType.Press, c, type = PointerType.Mouse, button = PointerButton.Primary)
                d.scene.sendPointerEvent(PointerEventType.Release, c, type = PointerType.Mouse, button = PointerButton.Primary)
                d.frames(10)
            } finally {
                d.scene.close()
            }
        }
        assertEquals(log.timeMillis(2), asked)
        assertTrue(asked!! > log.timeMillis(1))
    }
}
