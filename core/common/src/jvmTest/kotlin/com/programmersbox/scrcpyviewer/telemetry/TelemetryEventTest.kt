package com.programmersbox.scrcpyviewer.telemetry

import kotlin.test.Test
import kotlin.test.assertEquals

class TelemetryEventTest {
    @Test fun twentyFiveEvents() {
        assertEquals(28, TelemetryEvent::class.java.permittedSubclasses.size)
    }

    @Test fun durationsAndSizesAreBucketedInProps() {
        assertEquals("15-60", TelemetryEvent.MirrorEnded(30, "closed").props()["minutes"])
        assertEquals("100-500", TelemetryEvent.FirstFrameTime(250, "usb").props()["ms"])
        assertEquals("1048576-10485760",TelemetryEvent.FileTransfer("pull", 2_000_000, "done").props()["size"])
        assertEquals("app_opened", TelemetryEvent.AppOpened(true, "x").name)
        assertEquals("bugreport_taken", TelemetryEvent.BugReportTaken("saved", "tray").name)
        assertEquals("bugreport_opened", TelemetryEvent.BugReportOpened("imported").name)
        assertEquals("15-60", TelemetryEvent.NetworkCaptureStopped(30, "AppQuit").props()["minutes"])
        assertEquals("app_quit", TelemetryEvent.NetworkCaptureStopped(30, "AppQuit").props()["reason"])
        assertEquals("2-4", TelemetryEvent.NetworkCaptureStarted(false, 3).props()["apps_watched"])
        assertEquals("2-5", TelemetryEvent.RunMany("Shell", 4, "AllAtOnce", 3, 1, 0).props()["phones"])
        assertEquals("<1", TelemetryEvent.RunMany("Shell", 4, "AllAtOnce", 3, 1, 0).props()["non_zero"])
    }
}
