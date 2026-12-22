package com.programmersbox.scrcpyviewer.capture.layout

import kotlin.test.Test
import kotlin.test.assertEquals

class LayoutStatusTest {
    private val owners = mutableListOf<Any>()

    @kotlin.test.AfterTest
    fun reset() = owners.forEach(LayoutStatusHolder::clear)

    private fun owner() = Any().also(owners::add)

    @Test
    fun aStaleInstanceCannotTurnTheCardOff() {
        val old = owner()
        val new = owner()
        LayoutStatusHolder.set(old, LayoutStatus.On("", false))
        LayoutStatusHolder.set(new, LayoutStatus.On("Studio Mac", true))
        LayoutStatusHolder.clear(old)
        assertEquals(LayoutStatus.On("Studio Mac", true), LayoutStatusHolder.status.value)
        LayoutStatusHolder.clear(new)
        assertEquals(LayoutStatus.Off, LayoutStatusHolder.status.value)
    }

    @Test
    fun theCardSaysOnOnlyWhenTheSocketOpened() {
        assertEquals(LayoutStatus.On("", true), statusAfterOpen(opened = true, offOnDisconnect = true))
        assertEquals(LayoutStatus.NoSocket, statusAfterOpen(opened = false, offOnDisconnect = true))
    }

    @Test
    fun noSocket() = assertEquals(
        "Error" to "Turned on, but it couldn't open its connection. Turn it off and on again in Accessibility settings.",
        layoutCardText(LayoutStatus.NoSocket),
    )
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
