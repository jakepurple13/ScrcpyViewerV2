package com.programmersbox.scrcpyviewer.skins.editor

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinJson
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SkinEditorImagesTest {
    private val dir: Path = Files.createTempDirectory("skin-editor-images")
    private val pics: Path = Files.createTempDirectory("skin-editor-pics")
    private val settingsFile: Path = Files.createTempDirectory("skin-editor-settings").resolve("settings.json")

    private class Rig(val skins: SkinRepository, val vm: SkinEditorViewModel, val settings: AppSettings)

    private fun png(name: String, w: Int = 40, h: Int = 20): Path {
        val file = pics.resolve(name)
        ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", file.toFile())
        return file
    }

    private val solid = SkinFill.Solid(SkinColor.Hex(0xFF112233))
    private val outline = SkinBorder(BorderKind.Outline, widthDp = 2f, color = SkinColor.Hex(0xFFFF0000))

    private suspend fun TestScope.rig(
        id: String = "mine.json",
        file: SkinFile = SkinFile(
            name = "Mine",
            components = mapOf(SkinSlot.Button to Recipe(fill = solid, border = outline)),
        ),
        customSkin: String? = id,
    ): Rig {
        Files.writeString(dir.resolve(id.removeSuffix("/")).let { if (id.endsWith("/")) it.resolve("skin.json").also { p -> Files.createDirectories(p.parent) } else it }, SkinJson.encode(file))
        val settings = AppSettings(settingsFile)
        settings.update { it.copy(customSkin = customSkin) }
        val skins = SkinRepository(dir, backgroundScope, installedFonts = { emptySet() })
        skins.rescan()
        val vm = SkinEditorViewModel(skins, settings, backgroundScope)
        vm.open(SkinId(id))
        runCurrent()
        vm.state.first { it.staging != null }
        return Rig(skins, vm, settings)
    }

    private fun Rig.state() = vm.state.value
    private fun Rig.button() = state().file!!.recipeAt(SkinSlot.Button, null)
    private fun Rig.image() = state().file!!.imageAt(SkinSlot.Button, null)

    @Test
    fun previewDrawsStagedImage() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        val fill = r.state().looks!!.light.recipes.getValue(SkinSlot.Button).fill as SkinFill.Image
        assertEquals(r.state().staging.toString(), fill.base)
        assertNotEquals(0L, fill.stamp)
        assertEquals("images/a.png", fill.path)
        assertEquals(listOf(5, 5, 5, 5), fill.slice)
    }

    @Test
    fun useImageSetsBorderNoneAndRecipeRestores() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        assertTrue(r.button().fill is SkinFill.Image)
        assertEquals(BorderKind.None, r.button().border?.kind)
        r.vm.useRecipe(SkinSlot.Button, null)
        assertEquals(solid, r.button().fill)
        assertEquals(outline, r.button().border)
        // use + recipe = two steps
        r.vm.undo()
        assertTrue(r.button().fill is SkinFill.Image)
        r.vm.undo()
        assertEquals(solid, r.button().fill)
        assertFalse(r.state().canUndo)
    }

    @Test
    fun undoAfterReplaceStillDraws() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        r.vm.useImage(SkinSlot.Button, null, png("b.png")).join()
        assertEquals("images/b.png", r.image()?.path)
        r.vm.undo()
        assertEquals("images/a.png", r.image()?.path)
        assertNotNull(r.vm.imageFile("images/a.png")?.takeIf { Files.isRegularFile(it) })
        assertTrue(r.state().looks!!.light.recipes.getValue(SkinSlot.Button).fill is SkinFill.Image)
    }

    @Test
    fun badFileChangesNothing() = runTest {
        val r = rig()
        val text = r.state().text
        val bad = pics.resolve("x.png").also { Files.writeString(it, "not an image") }
        r.vm.useImage(SkinSlot.Button, null, bad).join()
        assertEquals(text, r.state().text)
        assertEquals("Couldn't use that image: not a PNG or JPEG image", r.state().failure)
    }

    @Test
    fun sliceDragIsOneUndoStep() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        val before = r.image()!!.slice
        val drag = Any()
        r.vm.setSlice(SkinSlot.Button, null, listOf(1, 1, 1, 1), drag)
        r.vm.setSlice(SkinSlot.Button, null, listOf(2, 2, 2, 2), drag)
        r.vm.setSlice(SkinSlot.Button, null, listOf(3, 3, 3, 3), drag)
        r.vm.endGesture()
        assertEquals(listOf(3, 3, 3, 3), r.image()!!.slice)
        r.vm.undo()
        assertEquals(before, r.image()!!.slice)
    }

    @Test
    fun sliceClampsToImage() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png", 40, 20)).join()
        r.vm.setSlice(SkinSlot.Button, null, listOf(15, 30, 15, 30), null)
        val (top, right, bottom, left) = r.image()!!.slice
        assertTrue(top + bottom <= 20 && left + right <= 40)
        assertEquals(top, bottom)
        assertEquals(left, right)
        r.vm.setSlice(SkinSlot.Button, null, listOf(-4, 3, -1, 2), null)
        assertEquals(listOf(0, 3, 0, 2), r.image()!!.slice)
    }

    @Test
    fun repeatAndPixelatedStick() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        r.vm.setRepeat(SkinSlot.Button, null, com.programmersbox.scrcpyviewer.skins.SliceRepeat.Stretch)
        r.vm.setPixelated(SkinSlot.Button, null, true)
        assertEquals(com.programmersbox.scrcpyviewer.skins.SliceRepeat.Stretch, r.image()!!.repeat)
        assertTrue(r.image()!!.pixelated)
    }

    @Test
    fun darkImageSetsAndClears() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        r.vm.useDarkImage(SkinSlot.Button, null, png("night.png")).join()
        assertEquals("images/night.png", r.image()?.dark)
        r.vm.useDarkImage(SkinSlot.Button, null, null).join()
        assertEquals(null, r.image()?.dark)
    }

    @Test
    fun saveConvertsAndFollows() = runTest {
        val r = rig()
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        val undoable = r.state().canUndo
        assertTrue(r.vm.save())
        assertEquals(SkinId("mine/"), r.state().id)
        assertEquals("mine/", r.settings.settings.value.customSkin)
        assertEquals(undoable, r.state().canUndo)
        assertTrue(Files.isRegularFile(dir.resolve("mine/images/a.png")))
        assertFalse(Files.exists(dir.resolve("mine.json")))
        assertEquals(null, r.state().disk)
    }

    @Test
    fun saveLeavesOtherPickedSkinAlone() = runTest {
        val r = rig(customSkin = "other.json")
        r.vm.useImage(SkinSlot.Button, null, png("a.png")).join()
        assertTrue(r.vm.save())
        assertEquals("other.json", r.settings.settings.value.customSkin)
    }

    @Test
    fun saveWithMissingImageSurfacesFailure() = runTest {
        val r = rig()
        r.vm.edit(
            SkinJson.encode(
                SkinFile(name = "Mine", components = mapOf(SkinSlot.Button to Recipe(fill = SkinFill.Image("images/gone.png")))),
            ),
        )
        assertFalse(r.vm.save())
        assertTrue(r.state().failure!!.startsWith("Couldn't save: Missing image"))
    }

    @Test
    fun stagingRemovedOnClear() = runTest {
        val skins = SkinRepository(dir, backgroundScope, installedFonts = { emptySet() })
        Files.writeString(dir.resolve("mine.json"), SkinJson.encode(SkinFile(name = "Mine")))
        skins.rescan()
        val settings = AppSettings(settingsFile)
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(
            store,
            viewModelFactory { initializer { SkinEditorViewModel(skins, settings, backgroundScope) } },
        )[SkinEditorViewModel::class]
        vm.open(SkinId("mine.json"))
        val staging = vm.state.first { it.staging != null }.staging!!
        assertTrue(Files.isDirectory(staging))
        store.clear()
        assertFalse(Files.exists(staging))
    }
}
