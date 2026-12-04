package com.programmersbox.scrcpyviewer.ui.devices.info

/** The Devices screen's detail tabs; the choice is saved in `Settings.deviceDetailTab`. */
enum class DetailTab {
    Options, Info;

    companion object {
        fun fromName(name: String?): DetailTab = entries.firstOrNull { it.name == name } ?: Options
    }
}
