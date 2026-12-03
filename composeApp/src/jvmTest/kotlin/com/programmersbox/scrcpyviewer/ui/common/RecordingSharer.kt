package com.programmersbox.scrcpyviewer.ui.common

import dev.nucleusframework.share.ShareAnchor
import dev.nucleusframework.share.ShareRequest
import kotlinx.coroutines.CompletableDeferred

/** Records what would be shared. [gate], when given, holds [share] open until completed. */
class RecordingSharer(
    override val supported: Boolean = true,
    private val gate: CompletableDeferred<Unit>? = null,
) : Sharer {
    val requests = mutableListOf<ShareRequest>()
    val anchors = mutableListOf<ShareAnchor?>()

    override suspend fun share(request: ShareRequest, anchor: ShareAnchor?) {
        requests += request
        anchors += anchor
        gate?.await()
    }
}
