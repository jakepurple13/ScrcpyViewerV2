package com.programmersbox.scrcpyviewer.ui.bugreport

import com.programmersbox.scrcpyviewer.ui.window.ScreenArea
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportWindowPlacementTest {
    // The main screen with a 25-pt menu bar, a screen to its left and one to its right.
    private val main = ScreenArea(Rectangle(0, 0, 1728, 1117), Rectangle(0, 25, 1728, 1092))
    private val left = ScreenArea(Rectangle(-1920, 0, 1920, 1080), Rectangle(-1920, 0, 1920, 1080))
    private val right = ScreenArea(Rectangle(2560, -200, 2560, 1440), Rectangle(2560, -175, 2560, 1415))
    private val screens = listOf(main, left, right)

    private fun place(opener: Rectangle?, cascade: Int = 0, list: List<ScreenArea> = screens): Pair<Rectangle, Rectangle> {
        val screen = reportWindowScreen(opener, list)
        return screen to reportWindowBounds(screen, opener, 1000, 700, cascade)
    }

    private fun assertInside(screen: Rectangle, window: Rectangle) =
        assertTrue(screen.contains(window), "$window is not inside $screen")

    @Test
    fun opensOnTheOpenersScreenToTheLeft() {
        val opener = Rectangle(-1500, 200, 900, 600)
        val (screen, window) = place(opener)
        assertEquals(left.workArea, screen)
        assertInside(screen, window)
        // Centered on the opener.
        assertEquals(Rectangle(-1550, 150, 1000, 700), window)
    }

    @Test
    fun opensOnTheOpenersScreenToTheRight() {
        val opener = Rectangle(3000, 100, 800, 600)
        val (screen, window) = place(opener)
        assertEquals(right.workArea, screen)
        assertInside(screen, window)
    }

    @Test
    fun cascadeStepsMoveBy32AndWrapAfterTen() {
        val opener = Rectangle(-1500, 200, 900, 600)
        val (_, first) = place(opener, 0)
        val (_, second) = place(opener, 1)
        val (_, third) = place(opener, 2)
        assertEquals(first.x + 32, second.x)
        assertEquals(first.y + 32, second.y)
        assertEquals(first.x + 64, third.x)
        assertEquals(first, place(opener, 10).second)
    }

    @Test
    fun cascadeClampsAtTheScreensEdge() {
        // An opener in the bottom right corner of the left screen: the window stays inside it at every step.
        val opener = Rectangle(-500, 700, 480, 360)
        for (step in 0 until 10) {
            val (screen, window) = place(opener, step)
            assertEquals(left.workArea, screen)
            assertInside(screen, window)
        }
        val (screen, last) = place(opener, 9)
        assertEquals(screen.x + screen.width, last.x + last.width)
        assertEquals(screen.y + screen.height, last.y + last.height)
    }

    @Test
    fun smallScreenKeepsTheWindowInside() {
        val small = ScreenArea(Rectangle(0, 0, 1280, 720), Rectangle(0, 25, 1280, 695))
        for (step in 0 until 10) {
            val (screen, window) = place(Rectangle(100, 100, 600, 400), step, listOf(small))
            assertInside(screen, window)
            assertEquals(1000, window.width)
            assertEquals(695, window.height)
        }
    }

    @Test
    fun noOpenerOpensCenteredOnTheMainScreen() {
        val (screen, window) = place(null)
        assertEquals(main.workArea, screen)
        assertEquals(Rectangle(364, 221, 1000, 700), window)
    }

    @Test
    fun noScreensFallsBackToADefaultArea() {
        val (screen, window) = place(null, list = emptyList())
        assertInside(screen, window)
    }
}
