package com.programmersbox.scrcpyviewer.ui.actions

import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module

/** The Actions screen's `@KoinViewModel`; the app's `AppModule` includes it. Its store comes from the app's graph. */
@Module
@ComponentScan("com.programmersbox.scrcpyviewer.ui.actions")
class ActionsModule
