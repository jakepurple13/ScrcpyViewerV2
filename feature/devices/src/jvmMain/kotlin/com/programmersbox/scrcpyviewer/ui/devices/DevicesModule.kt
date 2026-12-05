package com.programmersbox.scrcpyviewer.ui.devices

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

/** The Devices and Presets screens' `@KoinViewModel`s; the app's `AppModule` includes it. */
@Module
@ComponentScan("com.programmersbox.scrcpyviewer.ui.devices", "com.programmersbox.scrcpyviewer.ui.presets")
class DevicesModule
