package com.programmersbox.scrcpyviewer.repro.open

import com.programmersbox.scrcpyviewer.repro.ReproManifest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReproTimelineTest {
    private fun req(at: Long, failed: Boolean) = ReproRequest(at, "GET", "https://x", if (failed) 500 else 200, 10, failed, emptyList(), emptyList(), null)

    private fun repro(
        videos: List<ReproSegmentFile> = emptyList(),
        steps: List<ReproStep> = emptyList(),
        requests: List<ReproRequest> = emptyList(),
        start: Long = 0,
        end: Long = 60_000,
    ) = OpenedRepro(
        Path.of("r.vwrrepro"), ReproManifest(appVersion = "1", savedAtMs = end, startMs = start, endMs = end),
        videos, steps, null, requests, emptyMap(), null, emptyList(), emptyList(), emptyList(),
    )

    @Test
    fun marksEverySource() {
        val t = ReproTimeline(
            repro(steps = listOf(ReproStep(1_000, "Tap", "you")), requests = listOf(req(2_000, true), req(2_500, false))),
            crashTimes = listOf(4_000), errorTimes = listOf(3_000),
        )
        assertEquals(
            listOf(TimelineMark(1_000, MarkKind.Step), TimelineMark(2_000, MarkKind.FailedRequest), TimelineMark(3_000, MarkKind.LogError), TimelineMark(4_000, MarkKind.Crash)),
            t.marks,
        )
    }

    @Test
    fun twoSegmentsLeaveAGap() {
        val a = ReproSegmentFile(Path.of("a.mp4"), 1_000)
        val b = ReproSegmentFile(Path.of("b.mp4"), 40_000)
        val t = ReproTimeline(repro(videos = listOf(a, b)), emptyList(), emptyList(), durations = mapOf(a.path to 19_000L))
        assertEquals(a, t.segmentAt(5_000))
        assertNull(t.segmentAt(30_000))
        assertEquals(b, t.segmentAt(41_000))
        assertEquals(listOf(TimelineMark(40_000, MarkKind.Reconnected)), t.marks)
    }

    @Test
    fun pastACutShortVideoIsNotAReconnect() {
        val a = ReproSegmentFile(Path.of("a.mp4"), 0)
        val b = ReproSegmentFile(Path.of("b.mp4"), 300_000)
        val t = ReproTimeline(repro(videos = listOf(a, b), end = 400_000), emptyList(), emptyList())
        t.videoLength(a.path, 120_000, capped = true)
        assertNull(t.segmentAt(200_000))
        kotlin.test.assertTrue(t.cutShortAt(200_000))
        kotlin.test.assertFalse(t.cutShortAt(100_000)) // still inside the video
        kotlin.test.assertFalse(t.cutShortAt(310_000)) // the next video plays
        // A video that ended by itself leaves a real gap.
        val u = ReproTimeline(repro(videos = listOf(a, b), end = 400_000), emptyList(), emptyList())
        u.videoLength(a.path, 120_000)
        kotlin.test.assertFalse(u.cutShortAt(200_000))
    }

    @Test
    fun playheadStaysInside() {
        val t = ReproTimeline(repro(start = 100, end = 9_000), emptyList(), emptyList())
        t.seek(-5)
        assertEquals(100, t.playheadMs)
        t.step(10_000_000)
        assertEquals(9_000, t.playheadMs)
        t.step(-1_000)
        assertEquals(8_000, t.playheadMs)
    }

    @Test
    fun currentItems() {
        val t = ReproTimeline(
            repro(steps = listOf(ReproStep(1_000, "Tap", "you"), ReproStep(3_000, "Back", "you")), requests = listOf(req(2_000, false))),
            emptyList(), emptyList(),
        )
        assertNull(t.stepIndexAt(500))
        assertNull(t.requestIndexAt(1_999))
        assertEquals(0, t.stepIndexAt(1_000))
        assertEquals(0, t.stepIndexAt(2_999))
        assertEquals(1, t.stepIndexAt(3_000))
        assertEquals(0, t.requestIndexAt(2_000))
    }

    @Test
    fun scrubbingPausesAndResumes() {
        val t = ReproTimeline(repro(), emptyList(), emptyList())
        t.playing = true
        t.beginScrub()
        assertEquals(false, t.playing)
        t.seek(10_000)
        t.endScrub()
        assertEquals(true, t.playing)
        // A pause before the drag stays a pause after it.
        t.playing = false
        t.beginScrub(); t.endScrub()
        assertEquals(false, t.playing)
        // Dropped on the end: nothing left to play.
        t.playing = true
        t.beginScrub(); t.seek(t.endMs); t.endScrub()
        assertEquals(false, t.playing)
    }
}
