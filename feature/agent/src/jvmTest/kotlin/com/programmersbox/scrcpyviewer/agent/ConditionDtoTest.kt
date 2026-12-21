package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.capture.ConditionPreset
import com.programmersbox.scrcpyviewer.capture.ConditionState
import com.programmersbox.scrcpyviewer.capture.NetworkCondition
import com.programmersbox.scrcpyviewer.capture.OfflineScope
import com.programmersbox.scrcpyviewer.capture.SetBy
import kotlin.test.Test
import kotlin.test.assertEquals

class ConditionDtoTest {
    @Test
    fun mapsPresetNumbersScopeAndWhoSetIt() {
        val user = ConditionDto.of(ConditionState(NetworkCondition.of(ConditionPreset.Slow3G)))
        assertEquals(ConditionDto("slow_3g", 400, 400, 400, 0, "captured_apps", "user"), user)
        val agent = ConditionDto.of(
            ConditionState(NetworkCondition.of(ConditionPreset.Offline).copy(scope = OfflineScope.WholePhone), SetBy.Agent("s1", "claude-code")),
        )
        assertEquals("offline", agent.preset)
        assertEquals("whole_phone", agent.scope)
        assertEquals("agent:claude-code", agent.setBy)
        assertEquals("normal", ConditionDto.of(ConditionState(NetworkCondition.Normal)).preset)
        assertEquals(ConditionPreset.LossyWifi, presetOf("lossy_wifi"))
    }
}
