package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.emulator.ApiLevel
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// What the Emulators section's scene tests share: finding, clicking and typing, sample images, and the motion check.

/** Every placed merged node (a button or menu item holds its label), popups and dialogs included. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun SceneDriver.nodes(): List<SemanticsNode> {
    val out = mutableListOf<SemanticsNode>()
    fun walk(n: SemanticsNode) {
        out += n
        n.children.forEach(::walk)
    }
    scene.semanticsOwners.forEach { walk(it.rootSemanticsNode) }
    return out.filter { it.layoutInfo.isPlaced }
}

internal fun SemanticsNode.says(text: String): Boolean =
    config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true

internal val SemanticsNode.off: Boolean get() = SemanticsProperties.Disabled in config

internal fun SceneDriver.node(text: String): SemanticsNode? = nodes().firstOrNull { it.says(text) }

internal fun SceneDriver.need(text: String): SemanticsNode =
    assertNotNull(node(text), "no \"$text\" in ${nodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }}")

/** The node with keyboard focus, if any. */
internal fun SceneDriver.focused(): SemanticsNode? = nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }

@OptIn(ExperimentalComposeUiApi::class)
internal fun SceneDriver.click(at: Offset) {
    scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
    scene.sendPointerEvent(PointerEventType.Press, at, type = PointerType.Mouse, button = PointerButton.Primary)
    scene.sendPointerEvent(PointerEventType.Release, at, type = PointerType.Mouse, button = PointerButton.Primary)
    frames(3)
}

/** Clicks what [text] names: the control itself when a plain label says the same. */
internal fun SceneDriver.click(text: String) {
    val node = nodes().firstOrNull { it.says(text) && SemanticsActions.OnClick in it.config } ?: need(text)
    click(node.boundsInRoot.center)
}

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal fun SceneDriver.key(key: Key) {
    for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) {
        scene.sendKeyEvent(KeyEvent(key, type))
        frame()
    }
    frames(2)
}

internal fun testImage(major: Int, tag: String = "google_apis_playstore", tagDisplay: String = tag, minor: Int = 0): SystemImage {
    val api = ApiLevel(major, minor)
    return SystemImage(api, tag, tagDisplay, "x86_64", Path.of("sdk", "system-images", api.folder, tag, "x86_64"))
}

internal val sdkLicense = License("android-sdk-license", "Terms and Conditions\n\n1. Introduction")
internal val armLicense = License("android-sdk-arm-dbt-license", "Arm Terms and Conditions\n\n1. Introduction")

/** A version Google offers: 2.2 GB, like the real one of Android 17. */
internal fun testDownload(
    major: Int,
    license: License = sdkLicense,
    minEmulator: Revision? = null,
    size: Long = 2_326_003_186,
    tag: String = "google_apis_playstore",
): SystemImage = testImage(major, tag).let {
    it.copy(
        download = RemotePackage(
            it.sysdir, Revision(1), it.title, license, "https://dl.google.com/$major.zip", size, "", minEmulator, "<remotePackage/>",
        ),
    )
}

/** With motion [values] pass strictly between [from] and the last one for a few frames, and end settled. */
internal fun assertGlides(from: Float, values: List<Float>, what: String) {
    val to = values.last()
    assertTrue(from != to, "$what: did not change from $from")
    val between = values.count { it > minOf(from, to) + 0.5f && it < maxOf(from, to) - 0.5f }
    assertTrue(between >= 3, "$what: only $between frames between $from and $to: $values")
    assertTrue(values.takeLast(5).all { it == to }, "$what: not settled: $values")
}

/** Without motion a size is only ever the old one or the new one. */
internal fun assertSnaps(from: Float, values: List<Float>, what: String) {
    val to = values.last()
    assertTrue(from != to, "$what: did not change from $from")
    assertEquals(emptyList(), values.filter { it != from && it != to }, "$what: moved between $from and $to")
}

/** Google's emulator or platform-tools, as the list offers it. */
internal fun testTool(path: String = "emulator", license: License = sdkLicense, size: Long = 420L shl 20): RemotePackage =
    RemotePackage(path, Revision(37, 3, 10), path, license, "https://dl.google.com/$path.zip", size, "", null, "<remotePackage/>")

/** 3.1 GB and 3.7 GB, 6.8 GB together. */
internal const val ANDROID_14_SIZE = 3_328_599_654L
internal const val ANDROID_13_SIZE = 3_972_844_749L

internal fun testVersion(major: Int, users: List<String> = emptyList(), size: Long? = ANDROID_14_SIZE, tag: String = "google_apis_playstore") =
    InstalledVersion(testImage(major, tag), users, size)
