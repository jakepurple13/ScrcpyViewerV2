package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.ShareLauncher
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import kotlinx.coroutines.launch

/** A [ShareLauncher] whose failures replace any snackbar showing with their message. */
@Composable
internal fun rememberSnackbarShareLauncher(): ShareLauncher {
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    return rememberShareLauncher(onFailed = { message ->
        scope.launch {
            snackbar?.currentSnackbarData?.dismiss()
            snackbar?.showSnackbar(message)
        }
    })
}
