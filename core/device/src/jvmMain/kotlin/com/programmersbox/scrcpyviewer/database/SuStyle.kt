package com.programmersbox.scrcpyviewer.database

/**
 * How this device's `su` takes a command: `su -c '<cmd>'` (Magisk, KernelSU) or `su 0 sh -c '<cmd>'` (AOSP). In
 * `:core:device` because the Database tab and the companion's root CA setup (PhoneSetup) both use it.
 */
enum class SuStyle { DashC, Zero }
