package com.programmersbox.scrcpyviewer.capture.layout

import kotlin.test.Test
import kotlin.test.assertEquals

class LayoutStatusTest {
    @Test
    fun off() = assertEquals(
        "Off" to "Scrcpy Vwr can read layouts faster with this on. Turn it on from Inspect in Scrcpy Vwr, or here.",
        layoutCardText(LayoutStatus.Off),
    )

    @Test
    fun onWithComputerAndFlag() = assertEquals(
        "On" to "Reading the screen for Scrcpy Vwr on Studio Mac when it asks · turns off when the phone disconnects",
        layoutCardText(LayoutStatus.On("Studio Mac", offOnDisconnect = true)),
    )

    @Test
    fun onWithoutFlag() = assertEquals(
        "On" to "Reading the screen for Scrcpy Vwr on Studio Mac when it asks",
        layoutCardText(LayoutStatus.On("Studio Mac", offOnDisconnect = false)),
    )

    @Test
    fun blankComputer() = assertEquals(
        "On" to "Reading the screen for Scrcpy Vwr on your computer when it asks",
        layoutCardText(LayoutStatus.On(" ", offOnDisconnect = false)),
    )
}
