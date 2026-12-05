package com.programmersbox.scrcpyviewer

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The resources the app reads from the classpath stay on the app's classpath whichever module ships them (the window
 * icon, the tray icons, the AI skill, the licenses list). A module split that leaves one behind breaks only at run
 * time, so this checks them all.
 */
class ResourcesOnClasspathTest {
    private val resources = listOf(
        "icon.png",
        "tray/tray.ico",
        "tray/tray.png",
        "ai-skill/SKILL.md",
        "aboutlibraries.json",
    )

    @Test
    fun everyAppResourceIsOnTheClasspath() {
        val loader = Thread.currentThread().contextClassLoader
        val missing = resources.filter { loader.getResource(it) == null }
        assertTrue(missing.isEmpty(), "Not on the classpath: $missing")
    }
}
