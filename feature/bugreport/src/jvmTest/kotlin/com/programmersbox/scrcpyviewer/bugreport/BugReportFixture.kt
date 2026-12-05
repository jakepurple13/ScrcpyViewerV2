package com.programmersbox.scrcpyviewer.bugreport

/**
 * Reads a bundled fixture from this module's `resources/bugreport`. Public for the agent's tests, which get it and the
 * fixtures through this module's testOutput.
 */
fun bugReportFixture(name: String): String =
    checkNotNull(object {}.javaClass.getResourceAsStream("/bugreport/$name")) { "No fixture bugreport/$name" }
        .use { it.readBytes().decodeToString() }
