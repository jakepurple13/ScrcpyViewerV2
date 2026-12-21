package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.TemplateGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SendSaveTest {
    @Test
    fun sendSaveOpensTheEditorWithBracesEscaped() {
        val t = sendTemplate("DEBUG_PUSH", "am broadcast -a a.B --es json '{x}'")
        assertEquals(TemplateGroup.Intents, t.group)
        assertEquals("DEBUG_PUSH", t.name)
        val a = t.action as RunOnceAction
        assertEquals("DEBUG_PUSH", a.name)
        assertEquals("am broadcast -a a.B --es json '{{x}}'", a.command)
        assertFalse(a.confirm)
    }
}
