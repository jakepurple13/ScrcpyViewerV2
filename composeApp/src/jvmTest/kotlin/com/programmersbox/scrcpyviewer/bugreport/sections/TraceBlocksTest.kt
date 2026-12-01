package com.programmersbox.scrcpyviewer.bugreport.sections

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TraceBlocksTest {
    private fun ev(type: CrashType, trace: List<String>, message: String = "boom", pkg: String = "com.example.notes") =
        CrashEvent(type, LocalDateTime.of(2026, 11, 30, 11, 0), pkg, message, trace, CrashSource.MainText(0))

    private val own = "at com.example.notes.Foo.bar(Foo.kt:1)"
    private val other = "at android.os.Handler.dispatch(Handler.java:1)"

    @Test
    fun crashSplitsAtCausedBy() {
        val e = ev(
            CrashType.Crash,
            listOf(
                "java.lang.RuntimeException: Unable to start activity",
                "at android.app.ActivityThread.performLaunchActivity(ActivityThread.java:4164)",
                "Caused by: java.lang.NullPointerException: Attempt to invoke virtual method",
                "at com.example.notes.share.ShareIntentParser.parse(ShareIntentParser.kt:41)",
            ),
        )
        val b = traceBlocks(e)
        assertEquals(listOf("Exception", "Caused by"), b.map { it.label })
        assertEquals(listOf("java.lang.RuntimeException", "java.lang.NullPointerException"), b.map { it.header })
        assertEquals("Unable to start activity", b[0].message)
        assertEquals("Attempt to invoke virtual method", b[1].message)
        assertEquals(1, b[0].frames.size)
        assertEquals(listOf("at com.example.notes.share.ShareIntentParser.parse(ShareIntentParser.kt:41)"), b[1].frames)
    }

    // Real main-text traces: a Process line first, tab-indented frames, "... N more" lines.
    @Test
    fun crashDropsProcessLineAndTrimsTabs() {
        val e = ev(
            CrashType.Crash,
            listOf("Process: com.example.notes, PID: 8812", "java.lang.IllegalStateException: no", "\t$own", "\t... 12 more"),
        )
        val b = traceBlocks(e).single()
        assertEquals("java.lang.IllegalStateException", b.header)
        assertEquals(listOf(own, "... 12 more"), b.frames)
    }

    @Test
    fun crashWithoutMessageHasNullMessage() {
        val b = traceBlocks(ev(CrashType.Crash, listOf("java.lang.OutOfMemoryError", own))).single()
        assertEquals("java.lang.OutOfMemoryError", b.header)
        assertNull(b.message)
    }

    @Test
    fun crashWithoutExceptionLineUsesEventMessage() {
        val b = traceBlocks(ev(CrashType.Crash, listOf(own), message = "IllegalStateException: x")).single()
        assertEquals("IllegalStateException", b.header)
        assertEquals("x", b.message)
        assertEquals(listOf(own), b.frames)
    }

    @Test
    fun anrUsesThreadLine() {
        val line = "\"main\" prio=5 tid=1 Blocked"
        val b = traceBlocks(ev(CrashType.Anr, listOf(line, "  $own"))).single()
        assertEquals(line, b.label)
        assertEquals("", b.header)
        assertEquals("boom", b.message)
        assertEquals(listOf(own), b.frames)
        val c = traceBlocks(ev(CrashType.Anr, listOf("  $own"), message = "Input timed out")).single()
        assertEquals("Main thread", c.label)
        assertEquals(listOf(own), c.frames)
    }

    // ANR thread dumps put "| group=… sysTid=…" detail lines under the thread line; they aren't frames.
    @Test
    fun anrDropsThreadDetailLines() {
        val trace = listOf(
            "\"main\" prio=5 tid=1 Blocked",
            "  | group=\"main\" sCount=1 ucsCount=0 flags=1 obj=0x72c4f000 self=0xb400",
            "  | sysTid=18244 nice=-10 cgrp=top-app sched=0/0 handle=0x7c1f",
            "  | state=S schedstat=( 0 0 0 ) utm=812 stm=144 core=4 HZ=100",
            "  $own",
        )
        assertEquals(listOf(own), traceBlocks(ev(CrashType.Anr, trace)).single().frames)
    }

    @Test
    fun nativeUsesSignalLine() {
        val sig = "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x10"
        val b = traceBlocks(ev(CrashType.Native, listOf(sig, "#00 pc 0001 /lib/libfoo.so (crash+4)"))).single()
        assertEquals("Signal", b.label)
        assertEquals(sig, b.header)
        assertNull(b.message)
        assertEquals(listOf("#00 pc 0001 /lib/libfoo.so (crash+4)"), b.frames)
    }

    // Real tombstones: the signal line is only in the event message, the trace holds just the frames.
    @Test
    fun nativeTraceWithoutSignalLineUsesEventMessage() {
        val sig = "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0"
        val b = traceBlocks(ev(CrashType.Native, listOf("    #00 pc 0001 /lib/libfoo.so (crash+4)"), message = sig)).single()
        assertEquals(sig, b.header)
        assertEquals(listOf("#00 pc 0001 /lib/libfoo.so (crash+4)"), b.frames)
    }

    @Test
    fun foldsRunsOfThree() {
        val e = ev(CrashType.Crash, emptyList())
        val o = "at com.example.notes.A.a(A.kt:1)"
        val x = "at android.B.b(B.java:1)"
        val p = foldFrames(listOf(o, x, x, x, o, x, x), e)
        assertEquals(
            listOf(
                FramePiece.Line(o, FrameKind.Own),
                FramePiece.Fold(0, listOf(x, x, x)),
                FramePiece.Line(o, FrameKind.Own),
                FramePiece.Line(x, FrameKind.Other),
                FramePiece.Line(x, FrameKind.Other),
            ),
            p,
        )
    }

    @Test
    fun foldIdsCountUp() {
        val e = ev(CrashType.Crash, emptyList())
        val x = "at android.B.b(B.java:1)"
        val p = foldFrames(listOf(x, x, x, own, x, x, x), e)
        assertEquals(listOf(0, 1), p.filterIsInstance<FramePiece.Fold>().map { it.id })
    }

    @Test
    fun lockLinesAreLock() {
        val e = ev(CrashType.Anr, emptyList())
        assertEquals(FrameKind.Lock, frameKind("  - waiting to lock <0x0a1b2c3d> held by thread 14", e))
        assertEquals(FrameKind.Lock, frameKind("  - locked <0x0a1b2c3d> (a java.lang.Object)", e))
        assertEquals(FrameKind.Own, frameKind(own, e))
        assertEquals(FrameKind.Other, frameKind(other, e))
    }

    @Test
    fun nativeOwnFrameByPackagePath() {
        val e = ev(CrashType.Native, emptyList())
        assertEquals(FrameKind.Own, frameKind("#01 pc 0002 /data/app/~~x/com.example.notes-1/lib/arm64/libn.so", e))
        assertEquals(FrameKind.Other, frameKind("#00 pc 0001 /system/lib64/libc.so (abort+4)", e))
    }

    @Test
    fun emptyTraceGivesOneBlock() {
        val b = traceBlocks(ev(CrashType.Crash, emptyList(), message = "boom")).single()
        assertEquals("boom", b.header)
        assertNull(b.message)
        assertEquals(emptyList(), b.frames)
    }
}
