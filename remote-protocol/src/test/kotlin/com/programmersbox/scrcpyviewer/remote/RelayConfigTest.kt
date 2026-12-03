package com.programmersbox.scrcpyviewer.remote

import kotlin.test.Test
import kotlin.test.assertEquals

class RelayConfigTest {
    private val custom = RelayConfig.Custom(listOf("https://relay.example.com"))

    @Test fun debugForcesPublic() {
        assertEquals(RelayConfig.Public, custom.effective(debugBuild = true))
    }

    @Test fun releaseKeepsCustom() {
        assertEquals(custom, custom.effective(debugBuild = false))
    }

    @Test fun customWithoutHttpsUrlFallsBackToPublic() {
        assertEquals(RelayConfig.Public, RelayConfig.Custom(listOf("http://plain", "nope")).effective(debugBuild = false))
        assertEquals(RelayConfig.Public, RelayConfig.Custom(emptyList()).effective(debugBuild = false))
    }
}
