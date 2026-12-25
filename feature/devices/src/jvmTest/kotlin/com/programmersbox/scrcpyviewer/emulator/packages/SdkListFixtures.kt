package com.programmersbox.scrcpyviewer.emulator.packages

internal val sdkListNames = listOf("android", "google_apis", "google_apis_playstore", "android-wear", "android-tv")

/** A trimmed copy of one of Google's lists. */
internal fun sdkList(name: String): ByteArray =
    checkNotNull(PackageListTest::class.java.getResourceAsStream("/sdk-lists/$name.xml")) { name }.use { it.readBytes() }

internal fun sdkListUrl(name: String): String = "https://dl.google.com/android/repository/sys-img/$name/"

/** A trimmed copy of the list with Google's tools in it. */
internal const val TOOLS_LIST = "repository2-3"

internal const val TOOLS_LIST_URL = "https://dl.google.com/android/repository/"

/** A list of our own, for the cases Google's don't have today. */
internal fun packageList(vararg packages: String): ByteArray = """<?xml version="1.0" encoding="utf-8"?>
<sys-img:sdk-sys-img xmlns:sys-img="http://schemas.android.com/sdk/android/repo/sys-img2/04" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
<license id="android-sdk-license" type="text">Terms</license>
<channel id="channel-0">stable</channel>
${packages.joinToString("\n")}
</sys-img:sdk-sys-img>""".encodeToByteArray()

internal fun remotePackage(
    path: String = "system-images;android-36;google_apis;arm64-v8a",
    revision: Int = 1,
    attributes: String = "",
    extra: String = "",
    channel: String = "channel-0",
    license: String = "android-sdk-license",
    size: String = "10",
    sha1: String = "b8a193f175c25f0bd2041380a23999ca66c182b5",
    url: String = "image.zip",
    hostOs: String? = null,
): String = """<remotePackage path="$path" $attributes>
<type-details xsi:type="sys-img:sysImgDetailsType"><tag><id>x</id><display>X</display></tag></type-details>
<revision><major>$revision</major></revision>
<display-name>An image</display-name>
<uses-license ref="$license"/>
$extra
<channelRef ref="$channel"/>
<archives><archive>${hostOs?.let { "<host-os>$it</host-os>" }.orEmpty()}
<complete><size>$size</size><checksum type="sha1">$sha1</checksum><url>$url</url></complete>
</archive></archives>
</remotePackage>"""
