package com.programmersbox.scrcpyviewer.bugreport.sections

import kotlin.test.Test
import kotlin.test.assertEquals

class PropertyGroupsTest {
    @Test
    fun smallPrefixesMergeIntoOtherWhichSortsLast() {
        val props = listOf(
            "sys.usb.config" to "mtp", "ro.build.id" to "1", "debug" to "x", "ro.build.type" to "user",
            "sys.usb.state" to "mtp", "ro.build.version.sdk" to "34",
        )
        val groups = groupProperties(props)
        assertEquals(listOf("ro.build", "Other"), groups.map { it.prefix })
        assertEquals(listOf("ro.build.id", "ro.build.type", "ro.build.version.sdk"), groups[0].rows.map { it.first })
        assertEquals(listOf("sys.usb.config", "debug", "sys.usb.state"), groups[1].rows.map { it.first })
    }

    @Test
    fun bigGroupsSortByPrefix() {
        val props = listOf("b.x.1", "b.x.2", "b.x.3", "a.y.1", "a.y.2", "a.y.3").map { it to "" }
        assertEquals(listOf("a.y", "b.x"), groupProperties(props).map { it.prefix })
    }

    @Test
    fun emptyAndDefaults() {
        assertEquals(emptyList(), groupProperties(emptyList()))
        assertEquals(setOf("ro.build", "ro.product"), DefaultOpenGroups)
    }
}
