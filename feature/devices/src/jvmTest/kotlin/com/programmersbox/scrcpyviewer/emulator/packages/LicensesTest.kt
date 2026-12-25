package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LicensesTest {
    private val sdk: Path = Files.createTempDirectory("sdk-licenses")
    private val license = License("android-sdk-license", "Terms")
    private val file = sdk.resolve("licenses").resolve(license.id)

    private fun hashOf(id: String) = licenseHash(
        parsePackageList(sdkList("google_apis_playstore"), sdkListUrl("google_apis_playstore"), OpenPlatform.Mac)
            .first { it.license.id == id }.license.text,
    )

    @Test
    fun `hashes match Google's`() {
        assertEquals("24333f8a63b6825ea9c5514f83c2829b004d1fee", hashOf("android-sdk-license"))
        assertEquals("859f317696f67ef3d7f30a50a5560e7834b43903", hashOf("android-sdk-arm-dbt-license"))
    }

    @Test
    fun `accept adds a line and keeps the ones there`() {
        assertFalse(isAccepted(license, sdk))
        Files.createDirectories(file.parent)
        Files.writeString(file, "\nolder")
        accept(license, sdk)
        assertEquals(listOf("", "older", licenseHash("Terms")), Files.readAllLines(file))
        assertTrue(isAccepted(license, sdk))
        // No temporary file stays behind.
        assertEquals(listOf(file), Files.list(file.parent).use { it.toList() })
    }

    @Test
    fun `accepting twice writes once`() {
        accept(license, sdk)
        accept(license, sdk)
        assertEquals(listOf(licenseHash("Terms")), Files.readAllLines(file))
    }

    @Test
    fun `an older hash alone is not accepted`() {
        accept(license, sdk)
        assertFalse(isAccepted(license.copy(text = "New terms"), sdk))
    }

    @Test
    fun `a licenses folder that can't be written throws`() {
        // A file where the folder belongs fails on every system, where permissions would not.
        Files.writeString(sdk.resolve("licenses"), "")
        assertFails { accept(license, sdk) }
        assertFalse(isAccepted(license, sdk))
    }

    @Test
    fun `titles`() {
        assertEquals("Android SDK License", license.title)
        assertEquals("Android SDK Arm DBT License", License("android-sdk-arm-dbt-license", "").title)
        assertEquals("Android SDK Preview License", License("android-sdk-preview-license", "").title)
        assertEquals("Android license", License("something-new", "").title)
    }
}
