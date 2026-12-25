package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element
import org.w3c.dom.Text

class PackageXmlTest {
    private val path = "system-images;android-36.1;google_apis;arm64-v8a"

    private fun parse(xml: ByteArray): Element = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(ByteArrayInputStream(xml)).documentElement

    /**
     * [element] as text that two files share when they mean the same: names with their namespace instead of the prefix,
     * children in order, and no line breaks between elements.
     */
    private fun meaning(element: Element): String {
        val attributes = (0 until element.attributes.length).map { element.attributes.item(it) }
            .filter { it.namespaceURI != XMLConstants.XMLNS_ATTRIBUTE_NS_URI }
            .map {
                val value = if (it.localName == "type" && ':' in it.nodeValue) {
                    "{${element.lookupNamespaceURI(it.nodeValue.substringBefore(':'))}}${it.nodeValue.substringAfter(':')}"
                } else {
                    it.nodeValue
                }
                "{${it.namespaceURI}}${it.localName}=$value"
            }.sorted()
        val children = (0 until element.childNodes.length).map { element.childNodes.item(it) }.mapNotNull {
            when (it) {
                is Element -> meaning(it)
                is Text -> it.data.takeIf(String::isNotBlank)
                else -> null
            }
        }
        return "<{${element.namespaceURI}}${element.localName} $attributes>\n${children.joinToString("\n")}\n</>"
    }

    @Test
    fun `package xml is what Google's tools write`() {
        val googles = checkNotNull(javaClass.getResourceAsStream("/sdk-packages/android-36.1-google_apis-arm64-v8a.xml"))
            .use { parse(it.readBytes()) }
        val listed = parsePackageList(sdkList("google_apis"), sdkListUrl("google_apis"), OpenPlatform.Mac)
            .single { it.path == path }
        // The saved file has a shortened license.
        val text = googles.getElementsByTagName("license").item(0).textContent
        val ours = packageXml(listed.copy(license = listed.license.copy(text = text)))
        assertEquals(meaning(googles), meaning(parse(ours.encodeToByteArray())))
        assertTrue(ours.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\""), ours.take(80))
    }

    @Test
    fun `every image of Google's lists gets a package xml`() {
        val all = sdkListNames.flatMap { parsePackageList(sdkList(it), sdkListUrl(it), OpenPlatform.Mac) }
        for (pkg in all) {
            val root = parse(packageXml(pkg).encodeToByteArray())
            val local = root.getElementsByTagName("localPackage").item(0) as Element
            assertEquals(pkg.path, local.getAttribute("path"))
            assertEquals(pkg.license.text, root.getElementsByTagName("license").item(0).textContent)
            for (name in listOf("channelRef", "archives")) assertEquals(0, local.getElementsByTagName(name).length, name)
        }
    }

    @Test
    fun `text that looks like XML stays text`() {
        val pkg = parsePackageList(packageList(remotePackage(path)), sdkListUrl("google_apis"), OpenPlatform.Mac).single()
        val text = "a < b & \"c\" ]]> é\n\n  d"
        val root = parse(packageXml(pkg.copy(license = License("id", text))).encodeToByteArray())
        assertEquals(text, root.getElementsByTagName("license").item(0).textContent)
    }
}
