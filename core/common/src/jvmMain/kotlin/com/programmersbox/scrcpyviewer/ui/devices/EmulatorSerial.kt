package com.programmersbox.scrcpyviewer.ui.devices

/** An emulator's adb serial: `emulator-<port>`. */
fun isEmulatorSerial(serial: String): Boolean = serial.startsWith("emulator-")
