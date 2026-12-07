package com.programmersbox.scrcpyviewer.adb

/**
 * Prefix of a remote link's options key: its options are kept apart from the phone's USB and Wi-Fi ones. In
 * `:core:common` because DeviceOptionsStore picks a remote link's default preset by it.
 */
const val REMOTE_OPTIONS_PREFIX = "remote:"
