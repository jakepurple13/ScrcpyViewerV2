package com.programmersbox.scrcpyviewer.actions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RunPrepTest {
    private fun action(command: String, confirm: Boolean = false, source: ActionSource = ActionSource.User) =
        RunOnceAction("a", "A", command = command, confirm = confirm, source = source)

    @Test
    fun valuesUseRememberedThenDefault() {
        val a = RunOnceAction(
            "start", "Start", command = "am start {pkg} {flag} {extra}",
            variables = mapOf("pkg" to Variable("App", default = "com.x"), "flag" to Variable("Flag")),
        )
        val p = prepareRun(a) { if (it == "flag") "-W" else null }
        assertEquals(mapOf("pkg" to "com.x", "flag" to "-W", "extra" to ""), p.values)
        assertTrue(p.needsValues)
    }

    @Test
    fun rememberedBeatsDefault() {
        val a = RunOnceAction("s", "S", command = "echo {pkg}", variables = mapOf("pkg" to Variable("App", default = "com.x")))
        assertEquals(mapOf("pkg" to "com.y"), prepareRun(a) { "com.y" }.values)
    }

    @Test
    fun aiActionsAlwaysConfirm() {
        assertTrue(prepareRun(action("ls", source = ActionSource.Ai)) { null }.needsConfirm)
    }

    @Test
    fun confirmFlagConfirms() {
        assertTrue(prepareRun(action("reboot", confirm = true)) { null }.needsConfirm)
        assertFalse(prepareRun(action("ls")) { null }.needsConfirm)
    }

    @Test
    fun noVariablesNoPrompt() {
        val p = prepareRun(action("ls")) { null }
        assertFalse(p.needsValues)
        assertEquals(emptyMap<String, String>(), p.values)
    }
}
