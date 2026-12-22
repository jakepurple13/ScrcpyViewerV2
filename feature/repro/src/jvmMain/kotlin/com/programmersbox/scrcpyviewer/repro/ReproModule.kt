package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Singleton

@Module
@ComponentScan("com.programmersbox.scrcpyviewer.repro")
class ReproModule {
    @Singleton
    fun keepers(appSettings: AppSettings, scope: AppScope): ReproKeepers =
        ReproKeepers(appSettings.settings.map { it.repro }.stateIn(scope, SharingStarted.Eagerly, appSettings.settings.value.repro), scope)
}
