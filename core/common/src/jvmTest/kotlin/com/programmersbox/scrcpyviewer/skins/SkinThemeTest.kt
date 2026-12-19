package com.programmersbox.scrcpyviewer.skins

import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SkinThemeTest {
    private val scope = CoroutineScope(Job())
    private val repo = SkinRepository(Files.createTempDirectory("skins"), scope) { emptySet() }.apply { start() }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `withSkin fills Custom only`() {
        assertNull(AppTheme(style = ThemeStyle.Material).withSkin(repo, "builtin:candy").skin)
        val custom = AppTheme(style = ThemeStyle.Custom).withSkin(repo, "builtin:candy")
        assertEquals(0xFFFF8AB8, custom.skin!!.dark.colors["primary"])
        assertEquals(0xFFC81D63, custom.skin!!.light.colors["primary"])
        assertNull(AppTheme(style = ThemeStyle.Custom).withSkin(repo, "nope.json").skin)
        assertNull(AppTheme(style = ThemeStyle.Custom).withSkin(repo, null).skin)
    }
}
