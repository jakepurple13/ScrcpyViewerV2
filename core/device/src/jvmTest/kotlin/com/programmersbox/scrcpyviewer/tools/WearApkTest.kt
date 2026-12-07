package com.programmersbox.scrcpyviewer.tools

import com.programmersbox.scrcpyviewer.BuildInfo
import net.dongliu.apk.parser.ApkFile
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bundled Wear OS companion: the same package and version code as the phone edition, told apart by its name. */
class WearApkTest {
    private val apk = BundledTools(dataDir = Files.createTempDirectory("wear-apk-test")).companionWearApkOrNull

    @Test
    fun wearApkSharesPackageAndCode() {
        assumeTrue("the Wear APK isn't bundled in this build", apk != null)
        ApkFile(apk!!.toFile()).use { f ->
            val meta = f.apkMeta
            assertEquals(BuildInfo.COMPANION_PACKAGE, meta.packageName)
            assertEquals(BuildInfo.COMPANION_VERSION_CODE.toLong(), meta.versionCode)
            assertTrue(meta.versionName.endsWith("-wear"), meta.versionName)
        }
    }

    @Test
    fun wearApkHasOptionalWatchFeature() {
        assumeTrue("the Wear APK isn't bundled in this build", apk != null)
        val xml = ApkFile(apk!!.toFile()).use { it.manifestXml }
        val feature = Regex("""<uses-feature[^>]*android\.hardware\.type\.watch[^>]*>""").find(xml)?.value
        assertTrue(feature != null && "android:required=\"false\"" in feature, "watch feature: $feature")
        assertTrue(Regex("""com\.programmersbox\.scrcpyviewer\.EDITION"\s+android:value="Wear"""").containsMatchIn(xml), xml)
    }
}
