package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.emulator.ApiLevel
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.hostAbis
import com.programmersbox.scrcpyviewer.emulator.parseApiFolder
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.w3c.dom.Element
import org.xml.sax.InputSource

class PackageListTest {
    private val sdk: Path = Files.createTempDirectory("sdk-lists")
    private val arm = listOf("arm64-v8a")
    private val intel = hostAbis("amd64")

    private fun parsed(name: String, os: OpenPlatform = OpenPlatform.Mac) =
        parsePackageList(sdkList(name), sdkListUrl(name), os)

    private fun parsed(xml: ByteArray, os: OpenPlatform = OpenPlatform.Mac) =
        parsePackageList(xml, sdkListUrl("google_apis"), os)

    private val all = sdkListNames.flatMap { parsed(it) }

    private fun offered(abis: List<String> = arm, installed: List<SystemImage> = emptyList()) =
        offeredImages(all, installed, sdk, abis)

    private fun List<SystemImage>.versions(vararg tags: String) = filter { it.tag in tags }.map { it.api.label }

    private fun installed(folder: String, tag: String, abi: String = "arm64-v8a") =
        SystemImage(parseApiFolder(folder)!!, tag, tag, abi, sdk)

    private fun named(path: String) = all.single { it.path == "system-images;$path" }

    @Test
    fun `a list is read`() {
        val play = named("android-37.2;google_apis_playstore;arm64-v8a")
        assertEquals(Revision(8), play.revision)
        assertEquals("Google Play ARM 64 v8a System Image", play.displayName)
        assertEquals(2326003186, play.size)
        assertEquals("b8a193f175c25f0bd2041380a23999ca66c182b5", play.sha1)
        assertEquals(Revision(36, 5, 11), play.minEmulator)
        assertEquals("android-sdk-arm-dbt-license", play.license.id)
        assertTrue(play.license.text.startsWith("Terms and Conditions"))
        assertEquals(
            "https://dl.google.com/android/repository/sys-img/google_apis_playstore/arm64-v8a-37.2_r08.zip",
            play.url,
        )
        assertNull(named("android-34;android-wear;arm64-v8a").minEmulator)
    }

    @Test
    fun `details hold the package's own XML`() {
        val details = named("android-37.2;google_apis_playstore;arm64-v8a").details
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val root = factory.newDocumentBuilder().parse(InputSource(StringReader(details))).documentElement
        assertEquals("remotePackage", root.localName)
        assertEquals("system-images;android-37.2;google_apis_playstore;arm64-v8a", root.getAttribute("path"))
        val type = root.getElementsByTagName("type-details").item(0) as Element
        assertEquals("sys-img:sysImgDetailsType", type.getAttributeNS("http://www.w3.org/2001/XMLSchema-instance", "type"))
        assertEquals("http://schemas.android.com/sdk/android/repo/sys-img2/04", type.lookupNamespaceURI("sys-img"))
        for (name in listOf("api-level", "abi", "revision", "display-name", "uses-license", "dependencies")) {
            assertEquals(1, root.getElementsByTagName(name).length, name)
        }
    }

    @Test
    fun `only stable releases`() {
        val paths = all.map { it.path }
        for (left in listOf("37.2-beta1", "38.0-beta2", "canary", "ps16k")) {
            assertTrue(paths.none { left in it }, left)
        }
        // The beta channel once held a plain "android-35".
        assertTrue("system-images;android-35;android-wear;arm64-v8a" !in paths)
        val own = parsed(
            packageList(
                remotePackage("system-images;android-36;google_apis;arm64-v8a"),
                remotePackage("system-images;android-35;google_apis;arm64-v8a", channel = "channel-1"),
                remotePackage("system-images;android-34;google_apis;arm64-v8a", attributes = """obsolete="true""""),
                remotePackage("system-images;android-33;google_apis;arm64-v8a", extra = "<obsolete/>"),
                remotePackage("system-images;android-Baklava;google_apis;arm64-v8a"),
                remotePackage("system-images;android-32;google_apis_ps16k;arm64-v8a"),
            ),
        )
        assertEquals(listOf("system-images;android-36;google_apis;arm64-v8a"), own.map { it.path })
    }

    @Test
    fun `a package that can't be read is skipped`() {
        fun path(api: Int) = "system-images;android-$api;google_apis;arm64-v8a"
        val own = parsed(
            packageList(
                remotePackage(path(36)),
                remotePackage(path(35), url = "http://dl.google.com/image.zip"),
                remotePackage(path(34), url = "https://example.com/image.zip"),
                remotePackage(path(33), url = "//example.com/image.zip"),
                remotePackage(path(32), size = "0"),
                remotePackage(path(31), size = "big"),
                remotePackage(path(30), sha1 = "nope"),
                remotePackage(path(29), license = "missing"),
                remotePackage("system-images;android-28;google_apis;.."),
                remotePackage("system-images;android-27;google_apis"),
                remotePackage("platforms;android-26"),
            ),
        )
        assertEquals(listOf(path(36)), own.map { it.path })
    }

    @Test
    fun `a path listed twice keeps the highest revision`() {
        assertEquals(Revision(9), named("android-28;google_apis_playstore;x86").revision)
        val own = parsed(packageList(remotePackage(revision = 2), remotePackage(revision = 10), remotePackage(revision = 3)))
        assertEquals(listOf(Revision(10)), own.map { it.revision })
    }

    @Test
    fun `an archive for another system is not used`() {
        val arm30 = "system-images;android-30;google_apis_playstore;arm64-v8a"
        fun url(os: OpenPlatform, path: String) = parsed("google_apis_playstore", os).firstOrNull { it.path == path }?.url
        assertTrue(url(OpenPlatform.Mac, arm30)!!.endsWith("-darwin.zip"))
        assertTrue(url(OpenPlatform.Linux, arm30)!!.endsWith("-linux.zip"))
        assertNull(url(OpenPlatform.Windows, arm30))
        val intel30 = "system-images;android-30;google_apis_playstore;x86_64"
        assertTrue(url(OpenPlatform.Windows, intel30)!!.endsWith("-windows.zip"))
        // The newer revision is for every system, so it beats the Mac one.
        val intel29 = "system-images;android-29;google_apis_playstore;x86_64"
        assertTrue(url(OpenPlatform.Mac, intel29)!!.endsWith("x86_64-29_r09.zip"))
        val windowsOnly = packageList(remotePackage(hostOs = "windows"))
        assertEquals(emptyList(), parsed(windowsOnly, OpenPlatform.Mac))
        assertEquals(1, parsed(windowsOnly, OpenPlatform.Windows).size)
    }

    @Test
    fun `revisions compare and read as numbers`() {
        assertEquals("36.5", Revision(36, 5).label)
        assertEquals("36.5.11", Revision(36, 5, 11).label)
        assertEquals("36.0", Revision(36).label)
        assertTrue(Revision(36, 10) > Revision(36, 9, 1))
        assertTrue(Revision(36, 5, 11) > Revision(36, 5))
    }

    @Test
    fun `an image to download says where it will be installed`() {
        val image = offered().single { it.tag == "google_apis_playstore" && it.api == ApiLevel(37, 2) }
        assertEquals("system-images/android-37.2/google_apis_playstore/arm64-v8a/", image.sysdir)
        assertEquals(sdk.resolve("system-images/android-37.2/google_apis_playstore/arm64-v8a"), image.dir)
        assertEquals("Google Play", image.tagDisplay)
        assertEquals("arm64-v8a", image.abi)
        assertEquals("Android 17", image.title)
        assertNotNull(image.download)
        val wear = offered().first { it.tag == "android-wear-signed" }
        assertTrue(wear.title.startsWith("Wear OS"), wear.title)
    }

    @Test
    fun `the offers are made without reading any XML again`() {
        val unreadable = all.map { it.copy(details = "not XML") }
        assertEquals(
            offered().map { it.sysdir to it.tagDisplay },
            offeredImages(unreadable, emptyList(), sdk, listOf("arm64-v8a")).map { it.sysdir to it.tagDisplay },
        )
    }

    @Test
    fun `one row per Android version`() {
        assertEquals(listOf("37.2", "36.1", "35", "30"), offered().versions("google_apis_playstore"))
        // Version 35 is only a plain release from the "default" list, which shares the Google APIs row.
        assertEquals(listOf("37.2", "36.1", "35", "21"), offered().versions("google_apis", "default"))
        assertEquals(listOf("google_apis"), offered().filter { it.api == ApiLevel(37, 2) }.map { it.tag }
            .filter { it in setOf("google_apis", "default") })
        assertEquals(listOf("37.2", "35 ext 15", "34", "30"), offered().versions("android-wear", "android-wear-signed"))
        assertEquals(listOf("36", "34"), offered().versions("android-tv"))
    }

    @Test
    fun `an installed version is not offered again`() {
        val rows = offered(installed = listOf(installed("android-36.1", "default"), installed("android-37.2", "android-wear")))
        // Neither falls back to an older release of the same version.
        assertEquals(listOf("37.2", "35", "21"), rows.versions("google_apis", "default"))
        assertEquals(listOf("35 ext 15", "34", "30"), rows.versions("android-wear", "android-wear-signed"))
        assertEquals(listOf("37.2", "36.1", "35", "30"), rows.versions("google_apis_playstore"))
    }

    @Test
    fun `an installed 37_0 keeps its row beside 37_2`() {
        val rows = offered(installed = listOf(installed("android-37.0", "google_apis")))
        assertEquals("37.2", rows.versions("google_apis").first())
    }

    @Test
    fun `x86_64 wins over x86, and x86 is offered when it is all there is`() {
        val rows = offered(intel)
        assertEquals(
            listOf("36" to "x86_64", "34" to "x86", "30" to "x86", "21" to "x86"),
            rows.filter { it.tag == "android-tv" }.map { it.api.label to it.abi },
        )
        assertEquals("x86_64", rows.single { it.tag == "google_apis" && it.api == ApiLevel(30) }.abi)
    }

    private fun tools(os: OpenPlatform = OpenPlatform.Mac, arch: String = "aarch64") =
        parsePackageList(sdkList(TOOLS_LIST), TOOLS_LIST_URL, os, arch).associateBy { it.path }

    private fun toolUrl(path: String, os: OpenPlatform, arch: String) =
        tools(os, arch)[path]?.url?.removePrefix(TOOLS_LIST_URL)

    @Test
    fun `only the stable emulator and platform-tools are read from the tools list`() {
        val tools = tools()
        assertEquals(setOf(EMULATOR, PLATFORM_TOOLS), tools.keys)
        assertEquals(Revision(37, 3, 10), tools.getValue(EMULATOR).revision)
        assertEquals(Revision(37, 0, 3), tools.getValue(PLATFORM_TOOLS).revision)
        assertTrue(tools.values.all { it.license.id == "android-sdk-license" })
    }

    @Test
    fun `a tool's archive is the one for this system and processor`() {
        for (arch in listOf("aarch64", "arm64")) {
            assertTrue(toolUrl(EMULATOR, OpenPlatform.Mac, arch)!!.startsWith("emulator-darwin_aarch64-"), arch)
        }
        for (arch in listOf("x86_64", "amd64")) {
            assertTrue(toolUrl(EMULATOR, OpenPlatform.Mac, arch)!!.startsWith("emulator-darwin_x64-"), arch)
            assertTrue(toolUrl(EMULATOR, OpenPlatform.Linux, arch)!!.startsWith("emulator-linux_x64-"), arch)
            assertTrue(toolUrl(EMULATOR, OpenPlatform.Windows, arch)!!.startsWith("emulator-windows_x64-"), arch)
        }
        // Platform-tools name no processor, so theirs fits every one.
        for (arch in listOf("aarch64", "amd64")) {
            assertEquals("platform-tools_r37.0.3-darwin.zip", toolUrl(PLATFORM_TOOLS, OpenPlatform.Mac, arch))
            assertEquals("platform-tools_r37.0.3-win.zip", toolUrl(PLATFORM_TOOLS, OpenPlatform.Windows, arch))
        }
    }

    @Test
    fun `Windows and Linux on ARM have no emulator, but keep platform-tools`() {
        for (os in listOf(OpenPlatform.Windows, OpenPlatform.Linux)) {
            for (arch in listOf("aarch64", "arm64")) {
                assertEquals(setOf(PLATFORM_TOOLS), tools(os, arch).keys, "$os $arch")
                assertFalse(hasEmulator(os, arch), "$os $arch")
            }
            assertFalse(hasEmulator(os, "arm"), "$os arm")
            assertTrue(hasEmulator(os, "amd64"), "$os")
        }
        assertTrue(hasEmulator(OpenPlatform.Mac, "aarch64"))
        assertTrue(hasEmulator(OpenPlatform.Mac, "x86_64"))
    }

    @Test
    fun `the tools are not offered as Android versions`() {
        val withTools = all + tools().values
        assertEquals(
            offered().map { it.sysdir },
            offeredImages(withTools, emptyList(), sdk, arm).map { it.sysdir },
        )
    }

    @Test
    fun `nothing older than API 21`() {
        assertTrue(all.any { "android-19;" in it.path })
        assertEquals(21, (offered() + offered(intel)).minOf { it.api.major })
    }
}
