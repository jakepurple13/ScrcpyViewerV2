package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.parseApiFolder
import com.programmersbox.scrcpyviewer.emulator.tagRows
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.io.ByteArrayInputStream
import java.io.StringWriter
import java.net.URI
import java.nio.file.Path
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Element
import org.xml.sax.helpers.DefaultHandler

data class Revision(val major: Int, val minor: Int = 0, val micro: Int = 0) : Comparable<Revision> {
    /** "36.5" or "36.5.11". */
    val label: String get() = "$major.$minor" + if (micro == 0) "" else ".$micro"

    override fun compareTo(other: Revision): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.micro })
}

data class License(val id: String, val text: String)

/** The paths of Google's tools that emulators need. */
const val EMULATOR = "emulator"
const val PLATFORM_TOOLS = "platform-tools"

private val tools = setOf(EMULATOR, PLATFORM_TOOLS)

/**
 * A system image or tool Google offers. [details] is the package's own XML, for package.xml. [tagDisplay] is the name
 * an image's tag will have once installed, such as "Wear OS 6", or null when the list doesn't say.
 */
data class RemotePackage(
    val path: String,
    val revision: Revision,
    val displayName: String,
    val license: License,
    val url: String,
    val size: Long,
    val sha1: String,
    val minEmulator: Revision?,
    val details: String,
    val tagDisplay: String? = null,
)

/** Whether it is one of Google's tools, not an image. */
internal val RemotePackage.isTool: Boolean get() = path in tools

/** The oldest Android that scrcpy mirrors. */
private const val MIN_API = 21

private const val DOWNLOAD_HOST = "dl.google.com"

/** These become folder and file names, so nothing that could leave the SDK. */
private val safeName = Regex("""[A-Za-z0-9_][A-Za-z0-9_.-]*""")
private val sha1Regex = Regex("""[0-9a-f]{40}""")

/**
 * The stable packages of one of Google's lists that this [os] and [arch] can download, one for each path: the images of
 * an image list, or the [tools] of the SDK's own list. Throws when [xml] is neither. A package that can't be read is
 * left out, so that one odd entry does not hide the rest.
 */
internal fun parsePackageList(
    xml: ByteArray,
    baseUrl: String,
    os: OpenPlatform,
    arch: String = System.getProperty("os.arch"),
): List<RemotePackage> {
    val root = documentBuilder().parse(ByteArrayInputStream(xml)).documentElement
    val wanted: (String) -> Boolean = when (root.localName) {
        "sdk-sys-img" -> { path -> imagePath(path) != null }
        "sdk-repository" -> tools::contains
        else -> throw IllegalArgumentException("Not a list of packages: ${root.tagName}")
    }
    val licenses = root.children("license")
        .map { License(it.getAttribute("id"), it.textContent) }
        .filter { safeName.matches(it.id) }
        .associateBy { it.id }
    return root.children("remotePackage")
        .filter { wanted(it.getAttribute("path")) }
        .mapNotNull { runCatching { readPackage(it, licenses, baseUrl, os, hostArch(arch)) }.getOrNull() }
        .groupBy { it.path }.values
        .map { samePath -> samePath.maxBy { it.revision } }
}

private fun readPackage(
    element: Element,
    licenses: Map<String, License>,
    baseUrl: String,
    os: OpenPlatform,
    arch: String,
): RemotePackage? {
    if (element.getAttribute("obsolete") == "true" || element.child("obsolete") != null) return null
    // channel-0 is the stable one.
    if (element.child("channelRef")?.getAttribute("ref") != "channel-0") return null
    val archive = element.child("archives")?.children("archive")
        ?.firstOrNull { archive ->
            archive.text("host-os").let { it == null || it == os.hostOs } &&
                archive.text("host-arch").let { it == null || hostArch(it) == arch }
        }
        ?.child("complete") ?: return null
    val url = URI(baseUrl).resolve(archive.text("url") ?: return null)
    if (url.scheme != "https" || url.host != DOWNLOAD_HOST) return null
    val size = archive.text("size")?.toLong() ?: return null
    val checksum = archive.child("checksum") ?: return null
    val sha1 = checksum.textContent.trim().lowercase()
    if (size <= 0 || checksum.getAttribute("type") !in setOf("", "sha1") || !sha1Regex.matches(sha1)) return null
    val emulator = element.child("dependencies")?.children("dependency")
        ?.firstOrNull { it.getAttribute("path") == "emulator" }
    return RemotePackage(
        path = element.getAttribute("path"),
        revision = readRevision(element.child("revision") ?: return null),
        displayName = element.text("display-name") ?: return null,
        license = licenses[element.child("uses-license")?.getAttribute("ref")] ?: return null,
        url = url.toString(),
        size = size,
        sha1 = sha1,
        minEmulator = emulator?.child("min-revision")?.let(::readRevision),
        details = standaloneXml(element),
        tagDisplay = element.child("type-details")?.child("tag")?.text("display"),
    )
}

private val OpenPlatform.hostOs: String
    get() = when (this) {
        OpenPlatform.Mac -> "macosx"
        OpenPlatform.Windows -> "windows"
        OpenPlatform.Linux -> "linux"
    }

/** A processor as Google's lists name it. Java says `amd64` or `x86_64`, and `aarch64` or `arm64`. */
private fun hostArch(arch: String): String = when (val name = arch.lowercase()) {
    "arm64" -> "aarch64"
    "x86_64", "amd64" -> "x64"
    else -> name
}

/** Whether Google has an Android Emulator for this computer: none for Windows or Linux on ARM. */
fun hasEmulator(os: OpenPlatform, arch: String): Boolean =
    os == OpenPlatform.Mac || hostArch(arch).let { it != "aarch64" && !it.startsWith("arm") }

private fun readRevision(element: Element): Revision = Revision(
    major = element.text("major")!!.toInt(),
    minor = element.text("minor")?.toInt() ?: 0,
    micro = element.text("micro")?.toInt() ?: 0,
)

/** The API folder, tag and ABI of `system-images;<api>;<tag>;<abi>`, or null for what is not offered. */
internal fun imagePath(path: String): Triple<String, String, String>? {
    val parts = path.split(';')
    if (parts.size != 4 || parts[0] != "system-images") return null
    val (_, api, tag, abi) = parts
    if (parseApiFolder(api) == null || tagRows.none { tag in it } || !safeName.matches(abi)) return null
    return Triple(api, tag, abi)
}

/**
 * The versions to download: for each Android version and row of tags, the newest release, leaving out what [installed]
 * already has. Newest first. A plain release beats an extension one, and the first of [abis] a package has wins.
 */
internal fun offeredImages(
    remote: List<RemotePackage>,
    installed: List<SystemImage>,
    sdkRoot: Path,
    abis: List<String>,
): List<SystemImage> {
    val have = installed.map { it.api to rowOf(it.tag) }.toSet()
    val best = compareBy<SystemImage> { it.api.extension != null }
        .thenByDescending { it.api }
        .thenBy { image -> rowOf(image.tag).indexOf(image.tag) }
        .thenBy { abis.indexOf(it.abi) }
    return remote.mapNotNull { toImage(it, sdkRoot) }
        .filter { it.abi in abis && it.api.major >= MIN_API }
        .groupBy { it.api.major to rowOf(it.tag) }.values
        .map { sameVersion -> sameVersion.minWith(best) }
        .filter { (it.api to rowOf(it.tag)) !in have }
        .sortedWith(compareByDescending<SystemImage> { it.api }.thenBy { it.sysdir })
}

private fun rowOf(tag: String): List<String> = tagRows.firstOrNull { tag in it } ?: listOf(tag)

private fun toImage(remote: RemotePackage, sdkRoot: Path): SystemImage? {
    val (api, tag, abi) = imagePath(remote.path) ?: return null
    val dir = sdkRoot.resolve("system-images").resolve(api).resolve(tag).resolve(abi)
    return SystemImage(parseApiFolder(api)!!, tag, remote.tagDisplay ?: tag, abi, dir, remote)
}

/** DTDs are refused, so a list can't make the parser read files or open addresses. */
internal fun documentBuilder(): DocumentBuilder = DocumentBuilderFactory.newInstance().apply {
    isNamespaceAware = true
    setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    setFeature("http://xml.org/sax/features/external-general-entities", false)
    setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    isXIncludeAware = false
    isExpandEntityReferences = false
}.newDocumentBuilder().apply {
    // The default handler prints to stderr before it throws.
    setErrorHandler(DefaultHandler())
}

/** [element] as a document of its own, with the root's namespaces: an `xsi:type` value uses a prefix by name. */
private fun standaloneXml(element: Element): String {
    val copy = element.cloneNode(true) as Element
    val declared = element.ownerDocument.documentElement.attributes
    for (i in 0 until declared.length) {
        val attribute = declared.item(i)
        if (attribute.nodeName.startsWith("xmlns:")) {
            copy.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attribute.nodeName, attribute.nodeValue)
        }
    }
    val out = StringWriter()
    TransformerFactory.newInstance().newTransformer()
        .apply { setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes") }
        .transform(DOMSource(copy), StreamResult(out))
    return out.toString()
}

internal fun Element.children(name: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.localName == name }

private fun Element.child(name: String): Element? = children(name).firstOrNull()

private fun Element.text(name: String): String? = child(name)?.textContent?.trim()
