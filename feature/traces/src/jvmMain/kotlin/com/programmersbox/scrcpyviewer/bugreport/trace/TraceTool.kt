package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.flow.StateFlow

/** What a report window needs from the trace processor manager ([TraceProcessorTool]); a fake in tests. */
interface TraceTool {
    /** The pinned build for this computer, or null when Perfetto ships none for it. */
    val build: ToolBuild?

    val state: StateFlow<ToolState>

    /**
     * False until the first look at the disk has finished. Until then [state] reads [ToolState.NotDownloaded] even
     * when the tool is installed, so a window shows a neutral "Checking" instead of asking to download.
     */
    val scanned: StateFlow<Boolean>

    /** Downloads the pinned build, or joins the download already running; returns when it ends. */
    suspend fun download()

    /** Stops a running download, from whichever window started it. */
    fun cancel()

    /** Stops a running download, waits for it to clean up, then deletes every installed version. */
    suspend fun remove()
}

/** A running trace processor that answers SQL for one trace; [close] stops it (blocks up to 3 s). */
interface TraceQueries : AutoCloseable {
    /** The processor's version, such as "v59.1", once the trace has loaded. */
    val version: String?

    suspend fun query(sql: String): QueryRows
}
