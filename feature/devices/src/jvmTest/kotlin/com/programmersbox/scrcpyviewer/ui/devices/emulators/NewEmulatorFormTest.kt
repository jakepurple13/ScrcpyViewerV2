package com.programmersbox.scrcpyviewer.ui.devices.emulators

import com.programmersbox.scrcpyviewer.emulator.ApiLevel
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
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

    private fun SystemImage.download(size: Long = 2 * GB, minEmulator: Revision? = null) = copy(
        download = RemotePackage(
            "system-images;${api.folder};$tag;$abi", Revision(1), "An image", License("android-sdk-license", "Terms"),
            "https://dl.google.com/image.zip", size, "", minEmulator, "",
        ),
    )

    private val installed = Revision(36, 1)

    @Test
    fun `it opens on the newest version, on this computer or not`() {
        val offers = listOf(play(37).download(), play(34))
        assertEquals(offers[0], newEmulatorForm(offers, emptySet()).image)
    }

    @Test
    fun `a newer emulator is needed only for a download that asks for one`() {
        fun needs(min: Revision?, have: Revision?) = needsNewerEmulator(play(37).download(minEmulator = min), have)
        assertEquals(Revision(36, 5), needs(Revision(36, 5), installed))
        assertNull(needs(Revision(36, 1), installed))
        assertNull(needs(Revision(35, 9), installed))
        assertNull(needs(null, installed))
        assertNull(needs(Revision(99), null), "a version that can't be read blocks nothing")
        assertNull(needsNewerEmulator(play(37), installed))
    }

    @Test
    fun `a version this emulator is too old for can't be picked`() {
        val tooNew = play(37).download(minEmulator = Revision(36, 5))
        val offers = listOf(tooNew, play(36).download(), play(34))
        val form = newEmulatorForm(offers, emptySet(), installed)
        assertEquals(offers[1], form.image, "the newest one that can is picked")
        assertEquals(offers, form.choices(offers), "it stays in the list")
        assertEquals(form, form.withImage(tooNew, emptySet()))
        val apis = offers + apis(34)
        val back = form.withPlayStore(false, apis, emptySet()).withPlayStore(true, apis, emptySet())
        assertEquals(offers[2], back.image)
    }

    @Test
    fun `with only versions this emulator is too old for there is no image`() {
        val offers = listOf(play(37).download(minEmulator = Revision(36, 5)))
        val form = newEmulatorForm(offers, emptySet(), installed)
        assertNull(form.image)
        assertTrue(form.playStore)
        assertNull(form.withKind(AvdKind.Tablet, offers, emptySet()).image)
    }

    @Test
    fun `too little space`() {
        fun problem(image: SystemImage, free: Long) = createProblem(newEmulatorForm(listOf(image), emptySet()), free)
        // 3 times 1.5 GB and 4 GB is 8.5 GB.
        val download = play(37).download(size = 3 * GB / 2)
        assertEquals("Needs about 9 GB free. This computer has 4.1 GB.", problem(download, (4.15 * GB).toLong()))
        assertNull(problem(download, 17 * GB / 2))
        assertEquals("Needs about 4 GB free. This computer has 3.0 GB.", problem(play(37), 3 * GB), "installed ones too")
        assertNull(problem(play(37), 4 * GB))
        // Rounded down, or it would say that it has what it needs.
        assertEquals("Needs about 4 GB free. This computer has 3.9 GB.", problem(play(37), 4 * GB - 1))
        assertEquals("Needs about 4 GB free. This computer has 1023.9 MB.", problem(play(37), GB - 1))
    }

    @Test
    fun `a version that is downloading for another one only needs the emulator's own space`() {
        val form = newEmulatorForm(listOf(play(37).download()), emptySet())
        assertNull(createProblem(form, 4 * GB, downloading = true))
        assertEquals("Needs about 4 GB free. This computer has 3.0 GB.", createProblem(form, 3 * GB, downloading = true))
    }

    private fun tool(path: String, size: Long) = RemotePackage(
        path, Revision(37), path, License("android-sdk-license", "Terms"), "https://dl.google.com/$path.zip", size, "", null, "",
    )

    private val bothTools = listOf(tool("platform-tools", GB / 4), tool("emulator", GB / 2))

    private fun formWith(image: SystemImage, tools: EmulatorTools) = newEmulatorForm(listOf(image), emptySet(), tools = tools)

    @Test
    fun `missing tools take four times their zips`() {
        val form = formWith(play(37).download(size = 2 * GB), EmulatorTools(bothTools, emulatorInstalled = false))
        // 6 GB for the image, 3 GB for the tools and 4 GB.
        assertNull(createProblem(form, 13 * GB))
        assertEquals("Needs about 13 GB free. This computer has 12.0 GB.", createProblem(form, 12 * GB))
    }

    @Test
    fun `the footer says what is downloaded with the version`() {
        fun note(image: SystemImage, tools: EmulatorTools) = footerNote(formWith(image, tools), 100 * GB)?.text
        val offer = play(37).download(size = 2 * GB)
        val missing = EmulatorTools(bothTools, emulatorInstalled = false)
        assertEquals("Downloads 2.8 GB from Google first: Android Emulator and Android 17.", note(offer, missing))
        assertEquals("Downloads 768.0 MB from Google first: Android Emulator.", note(play(34), missing))
        assertEquals(
            "Downloads 2.5 GB from Google first, with an update of Android Emulator.",
            note(offer, EmulatorTools(bothTools.drop(1))),
        )
        assertEquals("Downloads 2.0 GB from Google first.", note(offer, EmulatorTools()))
        assertEquals("Ready in a few seconds. Nothing to download.", note(play(34), EmulatorTools()))
    }

    @Test
    fun `without the list of downloads a missing tool keeps Create off`() {
        val form = formWith(play(34), EmulatorTools(needed = null, emulatorInstalled = false))
        val note = footerNote(form, 100 * GB)
        assertEquals(FooterNote("Couldn't load the list of downloads. Check your connection.", problem = true), note)
        assertNull(footerNote(form, 100 * GB, loading = true), "not while it loads")
    }

    @Test
    fun `a version Google's emulator covers can be picked`() {
        val wanted = Revision(36, 5)
        val offer = play(37).download(minEmulator = wanted)
        val tools = EmulatorTools(byMinimum = mapOf(wanted to bothTools.drop(1)))
        assertNull(needsNewerEmulator(offer, installed, tools))
        assertEquals(offer, newEmulatorForm(listOf(offer, play(34)), emptySet(), installed, tools).image)
    }

    @Test
    fun `space that can't be read doesn't block`() {
        assertNull(createProblem(newEmulatorForm(listOf(play(37).download()), emptySet()), null))
        assertNull(createProblem(newEmulatorForm(emptyList(), emptySet()), 0))
    }

    @Test
    fun `an untouched form moves to the newest version when the lists arrive`() {
        val here = listOf(apis(34))
        val form = newEmulatorForm(here, emptySet())
        val all = listOf(play(37).download(), apis(37).download(), apis(34))
        val loaded = form.refreshed(all, emptySet(), installed)
        assertEquals(all[0], loaded.image)
        assertTrue(loaded.playStore)
        assertEquals("Pixel 9 Android 17", loaded.name)
        assertEquals(4096, loaded.memoryMb)

        val named = form.withName("Work").copy(storageGb = 16).refreshed(all, emptySet(), installed)
        assertEquals("Work", named.name)
        assertEquals(16, named.storageGb)
        assertEquals(here[0], named.image, "typing a name keeps the version")
        assertEquals("", form.withName("").refreshed(all, emptySet(), installed).name, "a cleared name stays")
    }

    @Test
    fun `versions that load while the dialog is open keep the user's choice`() {
        val here = listOf(play(34), apis(34), wear(34))
        val form = newEmulatorForm(here, emptySet())
        val all = listOf(play(37).download(), apis(37).download(), wear(36).download()) + here
        fun loaded(touched: NewEmulatorForm) = touched.refreshed(all, emptySet(), installed)

        assertEquals(play(34), loaded(form.withImage(play(34), emptySet())).image)
        assertEquals(play(34), loaded(form.withDevice(device("pixel_8a"), emptySet())).image)
        assertEquals(wear(34), loaded(form.withKind(AvdKind.Watch, here, emptySet())).image)
        assertEquals(apis(34), loaded(form.withPlayStore(false, here, emptySet())).image)
    }

    @Test
    fun `a chosen download that gets installed stays chosen`() {
        val offers = listOf(play(37).download(), play(36).download())
        val form = newEmulatorForm(offers, emptySet()).withImage(offers[1], emptySet())
        assertEquals(play(36), form.refreshed(listOf(offers[0], play(36)), emptySet(), installed).image)
    }
}

private const val GB = 1024L * 1024 * 1024
