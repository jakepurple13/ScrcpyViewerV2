package com.programmersbox.scrcpyviewer.scrcpy

import java.net.Socket

/** Device ends of the local socket pairs a [LocalPairLauncher] hands to the session. */
class DeviceEnds(val video: Socket?, val audio: Socket?, val control: Socket?)
