package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.di.DataDir
import com.programmersbox.scrcpyviewer.ui.mirror.DeviceQuickActions
import com.programmersbox.scrcpyviewer.ui.runmany.PhonePackages
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Singleton

/** Run on many's store and `@KoinViewModel`s; the app's `AppModule` includes it. */
@Module
@ComponentScan("com.programmersbox.scrcpyviewer.runmany", "com.programmersbox.scrcpyviewer.ui.runmany")
class RunManyModule {
    // DataDir is given at Koin start (startAppKoin); the class-level @Provided isn't seen across modules.
    @Singleton
    fun runManyStore(@Provided dataDir: DataDir): RunManyStore = RunManyStore(dataDir.path.resolve("run-many.json"))

    /** Runs each phone's part of a run through adb; the app's `RunManyEngine` uses it. */
    @Singleton
    fun phoneJobs(adb: AdbClient, macros: com.programmersbox.scrcpyviewer.actions.macros.MacroRunner): PhoneJobs = AdbPhoneJobs(adb, macros)

    /** The App variable's package list, read as the mirror's quick actions read it. */
    @Singleton
    fun phonePackages(adb: AdbClient): PhonePackages = object : PhonePackages {
        override suspend fun list(serial: String, includeSystem: Boolean): List<String> =
            DeviceQuickActions(adb, serial).packages(includeSystem)
    }
}
