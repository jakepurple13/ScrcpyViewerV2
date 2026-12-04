package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test

/** Proves the Robolectric + Compose test setup works; later tests build on it. */
@RunWith(RobolectricTestRunner::class)
class SmokeTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun sectionRenders() {
        rule.setContent { CaptureTheme { Section("Remote access") } }
        // Section upper-cases its title.
        rule.onNodeWithText("REMOTE ACCESS").assertIsDisplayed()
    }
}
