package com.programmersbox.scrcpyviewer.ui.devices.emulators

import com.programmersbox.scrcpyviewer.emulator.ApiLevel
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NewEmulatorFormTest {
    private fun image(api: ApiLevel, tag: String, tagDisplay: String = tag) =
        SystemImage(api, tag, tagDisplay, "x86_64", Path.of("sdk", "system-images", api.folder, tag, "x86_64"))

    private fun play(major: Int, minor: Int = 0) = image(ApiLevel(major, minor), "google_apis_playstore")
    private fun apis(major: Int, minor: Int = 0) = image(ApiLevel(major, minor), "google_apis")
    private fun plain(major: Int) = image(ApiLevel(major), "default")
    private fun wear(major: Int, tag: String = "android-wear") = image(ApiLevel(major), tag, "Wear OS 5")
    private fun tv(major: Int) = image(ApiLevel(major), "android-tv")

    private fun device(id: String) = deviceProfiles.first { it.id == id }

    @Test
    fun `opens filled in`() {
        val form = newEmulatorForm(listOf(play(33), play(34), apis(35)), emptySet())
        assertEquals(
            NewEmulatorForm(
                kind = AvdKind.Phone, device = device("pixel_9"), image = play(34), playStore = true,
                name = "Pixel 9 Android 14", nameEdited = false, storageGb = 6, memoryMb = 2048,
            ),
            form,
        )
    }

    @Test
    fun `API 37 and up offers 4 and 8 GB`() {
        val images = listOf(play(37, 2), play(34))
        assertEquals(4096, newEmulatorForm(images, emptySet()).memoryMb, "opens on API 37")

        val old = newEmulatorForm(listOf(play(34)), emptySet())
        assertEquals(listOf(2048, 4096, 8192), old.memoryChoices())
        val new = old.withImage(play(37, 2), emptySet())
        assertEquals(listOf(4096, 8192), new.memoryChoices())
        assertEquals(4096, new.memoryMb)
        assertEquals(4096, new.withImage(play(34), emptySet()).memoryMb)
        assertEquals(8192, old.copy(memoryMb = 8192).withImage(play(37), emptySet()).memoryMb)
    }

    @Test
    fun `with no Play image it opens with Play Store off`() {
        val form = newEmulatorForm(listOf(apis(34)), emptySet())
        assertFalse(form.playStore)
        assertEquals(apis(34), form.image)
    }

    @Test
    fun `with no image at all there is nothing to choose`() {
        val form = newEmulatorForm(emptyList(), emptySet())
        assertNull(form.image)
        assertEquals("Pixel 9", form.name)
        assertEquals(2048, form.memoryMb)
        assertEquals(emptyList(), form.choices(emptyList()))
    }

    @Test
    fun `it opens on the first kind that has a version`() {
        fun kind(vararg images: SystemImage) = newEmulatorForm(images.toList(), emptySet()).kind
        assertEquals(AvdKind.Phone, kind(tv(36), wear(34), plain(33)))
        assertEquals(AvdKind.Watch, kind(tv(36), wear(34)))
        assertEquals(AvdKind.Tv, kind(tv(36)))
        val watch = newEmulatorForm(listOf(wear(34)), emptySet())
        assertEquals(device("wearos_large_round"), watch.device)
        assertEquals(wear(34), watch.image)
        assertEquals("Large round watch Wear OS 5", watch.name)
    }

    @Test
    fun `there is something to create only when a kind has a version`() {
        val pages16k = image(ApiLevel(36), "google_apis_playstore_ps16k")
        assertFalse(canCreateFrom(emptyList()))
        assertFalse(canCreateFrom(listOf(pages16k)))
        for (image in listOf(play(36), apis(36), plain(36), wear(34), tv(34))) assertTrue(canCreateFrom(listOf(pages16k, image)), image.tag)
    }

    @Test
    fun `Play Store off offers google_apis, then default`() {
        val images = listOf(plain(33), plain(34), apis(34), apis(36, 1), play(35), apis(36))
        val form = newEmulatorForm(images, emptySet()).withPlayStore(false, images, emptySet())
        assertEquals(listOf(apis(36, 1), apis(36), apis(34), plain(33)), form.choices(images))
    }

    @Test
    fun `watch and TV use their own images and have no Play Store choice`() {
        val images = listOf(play(36), wear(34, "android-wear-signed"), wear(34), wear(33, "android-wear-signed"), tv(34), tv(36))
        val phone = newEmulatorForm(images, emptySet())
        val watch = phone.withKind(AvdKind.Watch, images, emptySet())
        val wearImages = listOf(wear(34), wear(33, "android-wear-signed"))
        assertEquals(wearImages, watch.choices(images))
        assertEquals(wearImages, watch.withPlayStore(false, images, emptySet()).choices(images))
        assertEquals("Large round watch Wear OS 5", watch.name)
        val tv = watch.withKind(AvdKind.Tv, images, emptySet())
        assertEquals(listOf(tv(36), tv(34)), tv.choices(images))
        assertEquals(device("tv_1080p"), tv.device)

        assertEquals(listOf(AvdKind.Phone, AvdKind.Tablet), AvdKind.entries.filter { it.hasPlayStoreChoice })
        assertTrue(tv.withKind(AvdKind.Phone, images, emptySet()).playStore, "the choice is still there on the way back")
    }

    @Test
    fun `changing kind or Play Store keeps the version when it still exists, else the newest`() {
        val images = listOf(play(36), play(34), apis(35), apis(34), wear(34), tv(33), tv(31))
        val form = newEmulatorForm(images, emptySet()).withImage(play(34), emptySet())
        assertEquals(apis(34), form.withPlayStore(false, images, emptySet()).image)
        assertEquals(wear(34), form.withKind(AvdKind.Watch, images, emptySet()).image)
        assertEquals(play(34), form.withKind(AvdKind.Tablet, images, emptySet()).image)
        assertEquals(tv(33), form.withKind(AvdKind.Tv, images, emptySet()).image)
        val newest = form.withImage(play(36), emptySet())
        assertEquals(apis(35), newest.withPlayStore(false, images, emptySet()).image)
        assertEquals("Pixel 9 Android 15", newest.withPlayStore(false, images, emptySet()).name)
        assertNull(form.withKind(AvdKind.Tv, listOf(play(34)), emptySet()).image)
    }

    @Test
    fun `choosing the same kind again keeps the device`() {
        val images = listOf(play(34))
        val form = newEmulatorForm(images, emptySet()).withDevice(device("pixel_8a"), emptySet())
        assertEquals(form, form.withKind(AvdKind.Phone, images, emptySet()))
    }

    @Test
    fun `the name follows until edited, and again after it is cleared`() {
        val form = newEmulatorForm(listOf(play(35), play(34)), emptySet())
        val followed = form.withDevice(device("pixel_8a"), emptySet()).withImage(play(34), emptySet())
        assertEquals("Pixel 8a Android 14", followed.name)
        val typed = followed.withName("Work phone")
        assertEquals("Work phone", typed.withImage(play(35), emptySet()).name)
        val cleared = typed.withName("")
        assertEquals("", cleared.name, "it doesn't come back while the field is being edited")
        assertEquals("Pixel 9 Android 14", cleared.withDevice(device("pixel_9"), emptySet()).name)
    }

    @Test
    fun `a taken name gets (2)`() {
        val images = listOf(play(34))
        assertEquals("Pixel 9 Android 14 (2)", newEmulatorForm(images, setOf("pixel 9 android 14 ")).name)
        assertEquals(
            "Pixel 9 Android 14 (3)",
            newEmulatorForm(images, setOf("Pixel 9 Android 14", "Pixel 9 Android 14 (2)")).name,
        )
    }

    @Test
    fun `name errors`() {
        val form = newEmulatorForm(listOf(play(34)), emptySet())
        val names = setOf("Work phone")
        assertNull(form.nameError(names))
        assertEquals("Give it a name.", form.withName("").nameError(names))
        assertEquals("Give it a name.", form.withName("  ").nameError(names))
        assertEquals("You already have an emulator with this name.", form.withName(" work PHONE ").nameError(names))
    }
}
