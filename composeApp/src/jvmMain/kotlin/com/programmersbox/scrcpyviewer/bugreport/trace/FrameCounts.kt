package com.programmersbox.scrcpyviewer.bugreport.trace

/**
 * One definition of the frames a trace counts, shared by the Overview's janky-frames card ([TraceFacts]) and the
 * Frames tab (its label and page), so both read the same numbers for one trace.
 */

/** A frame the frame timeline marked janky. */
internal const val JankyFrameWhere = "jank_type IS NOT NULL AND jank_type != 'None'"

/** The frames counted: finished ones (an unfinished frame at the trace's end has a dur of -1). */
internal const val FinishedFrames = "actual_frame_timeline_slice WHERE dur >= 0"

/** One row: how many frames are counted, and how many of them are janky. */
internal const val FrameCountSql = "SELECT count(*), sum(CASE WHEN $JankyFrameWhere THEN 1 ELSE 0 END) FROM $FinishedFrames"
