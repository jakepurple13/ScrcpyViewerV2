package com.programmersbox.scrcpyviewer.capture.tunnel

/** The debug flag file (in the app's external files dir) that makes [DebugHangingHev]'s stop hang. */
const val DEBUG_HANG_HEV_STOP_FILE = "debug-hang-hev-stop"

/**
 * Debuggable builds only: [inner], except that stop never returns while [hang] is true, like a native hev stop stuck
 * in its join. Lets a device check that the companion gives the phone its network back within the watchdog.
 */
class DebugHangingHev(private val inner: HevControl, private val hang: () -> Boolean) : HevControl {
    override val running: Boolean get() = inner.running

    override fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String) = inner.start(tunFd, socksPort, mtu, password)

    override fun stop() {
        if (inner.running && hang()) {
            while (true) Thread.sleep(Long.MAX_VALUE)
        }
        inner.stop()
    }
}
