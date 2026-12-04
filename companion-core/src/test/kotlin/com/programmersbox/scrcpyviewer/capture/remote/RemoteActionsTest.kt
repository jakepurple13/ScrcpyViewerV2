package com.programmersbox.scrcpyviewer.capture.remote

import android.app.Application
import android.content.Intent
import com.programmersbox.scrcpyviewer.remote.PeerId
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The screens' buttons reach the service as the right intents. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteActionsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun next(): Intent? = shadowOf(app).nextStartedService

    private fun assertService(intent: Intent?, action: String) {
        assertNotNull(intent)
        assertEquals(RemoteAccessService::class.java.name, intent.component?.className)
        assertEquals(action, intent.action)
    }

    @Test fun turnOffSendsStop() {
        RemoteActions.turnOff(app)
        assertService(next(), ACTION_STOP)
    }

    @Test fun endSessionSendsEndSession() {
        RemoteActions.endSession(app)
        assertService(next(), ACTION_END_SESSION)
    }

    @Test fun removeSendsIdExtra() {
        val id = PeerId("b".repeat(64))
        RemoteActions.remove(app, id)
        val intent = next()
        assertService(intent, ACTION_REMOVE)
        assertEquals(id.hex, intent!!.getStringExtra(EXTRA_REMOVE_ID))
    }

    @Test fun turnOnSendsStart() {
        RemoteActions.turnOn(app)
        // The prefs write runs on IO first; wait for the intent.
        var intent: Intent? = null
        val end = System.currentTimeMillis() + 5_000
        while (intent == null && System.currentTimeMillis() < end) {
            intent = next()
            if (intent == null) Thread.sleep(20)
        }
        assertService(intent, ACTION_START)
        assertNull(next())
    }
}
