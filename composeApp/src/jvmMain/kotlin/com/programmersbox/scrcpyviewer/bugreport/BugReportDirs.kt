package com.programmersbox.scrcpyviewer.bugreport

import java.nio.file.Path

/** Where opened reports cache their extracted main text. */
@JvmInline
value class BugReportCacheDir(val path: Path)

/** Where taken bug reports are saved: `~/Downloads/Scrcpy Vwr/Bug reports`. */
@JvmInline
value class BugReportSaveDir(val path: Path)
