package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

/** The KERNEL LOG section, or null when the report has none. */
fun readKernelLog(file: BugReportFile): Section? = file.section("KERNEL LOG")
