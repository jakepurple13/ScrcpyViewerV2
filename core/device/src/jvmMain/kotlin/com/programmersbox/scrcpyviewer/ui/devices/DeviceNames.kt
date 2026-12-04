package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device

/** Model from the device's properties, else the model from the adb line (`_` as space), else the serial. */
fun deviceTitle(device: Device): String =
    device.info?.model?.takeIf { it.isNotBlank() }
        ?: device.model?.takeIf { it.isNotBlank() }?.replace('_', ' ')
        ?: device.serial
