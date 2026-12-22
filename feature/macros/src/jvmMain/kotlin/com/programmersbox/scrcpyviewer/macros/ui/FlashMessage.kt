package com.programmersbox.scrcpyviewer.macros.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A short message that clears itself [ms] after the last [show], so showing the same words again (a second export,
 * say) starts the time over instead of leaving the first timer to clear it early.
 */
internal class FlashMessage(private val scope: CoroutineScope, private val ms: Long = 4_000) {
    var text by mutableStateOf<String?>(null)
        private set
    private var clearing: Job? = null

    fun show(message: String) {
        clearing?.cancel()
        text = message
        clearing = scope.launch {
            delay(ms)
            text = null
        }
    }
}
