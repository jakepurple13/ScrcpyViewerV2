package com.programmersbox.scrcpyviewer.emulator

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the registry says of the processor. Nothing here runs reg.exe. */
class ProcessorTest {
    private fun answer(value: String) = "\r\nHKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Control\\Session Manager\\Environment\r\n" +
        "    PROCESSOR_ARCHITECTURE    REG_SZ    $value\r\n\r\n"

    @Test
    fun `the registry is asked, with the program in Windows' own folder`() = runTest {
        val commands = mutableListOf<List<String>>()
        assertEquals("ARM64", windowsProcessor("""D:\Windows""") { commands += it; answer("ARM64") })
        assertEquals("AMD64", windowsProcessor("""D:\Windows""") { answer("AMD64") })
        assertEquals(
            listOf(
                """D:\Windows\System32\reg.exe""", "query",
                """HKLM\SYSTEM\CurrentControlSet\Control\Session Manager\Environment""", "/v", "PROCESSOR_ARCHITECTURE",
            ),
            commands.single(),
        )
    }

    @Test
    fun `no answer, a wrong one or a late one is none`() = runTest {
        assertNull(windowsProcessor("""C:\Windows""") { throw IOException("no such program") })
        assertNull(windowsProcessor("""C:\Windows""") { "ERROR: The system was unable to find the specified registry key or value." })
        assertNull(windowsProcessor("""C:\Windows""") { awaitCancellation() })
        assertEquals(5_000, currentTime)
    }
}
