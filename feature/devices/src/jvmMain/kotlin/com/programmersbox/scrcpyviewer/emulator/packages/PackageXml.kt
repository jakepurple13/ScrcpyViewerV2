package com.programmersbox.scrcpyviewer.emulator.packages

import java.io.StringReader
import java.io.StringWriter
import javax.xml.XMLConstants
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.xml.sax.InputSource

private const val REPOSITORY_NAMESPACE = "http://schemas.android.com/repository/android/common/02"

/** What an installed package says about itself, in the order Google's tools write it. */
private val localElements = listOf("type-details", "revision", "display-name", "uses-license", "dependencies")

/** The `package.xml` that `sdkmanager` would write for [pkg]. Without it, Android Studio takes the package for missing. */
internal fun packageXml(pkg: RemotePackage): String {
    val remote = documentBuilder().parse(InputSource(StringReader(pkg.details))).documentElement
    val document = documentBuilder().newDocument().apply { xmlStandalone = true }
    val root = document.createElementNS(REPOSITORY_NAMESPACE, "ns2:repository")
    root.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:ns2", REPOSITORY_NAMESPACE)
    document.appendChild(root)
    val license = document.createElement("license")
    license.setAttribute("id", pkg.license.id)
    license.setAttribute("type", "text")
    license.textContent = pkg.license.text
    root.appendChild(license)
    val local = document.createElement("localPackage")
    root.appendChild(local)
    // The prefixes of the list, which an xsi:type value uses by name.
    for (i in 0 until remote.attributes.length) {
        val attribute = remote.attributes.item(i)
        if (attribute.nodeName.startsWith("xmlns:")) {
            local.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attribute.nodeName, attribute.nodeValue)
        }
    }
    local.setAttribute("path", pkg.path)
    local.setAttribute("obsolete", "false")
    for (element in localElements.flatMap(remote::children)) local.appendChild(document.importNode(element, true))
    val out = StringWriter()
    TransformerFactory.newInstance().newTransformer().transform(DOMSource(document), StreamResult(out))
    return out.toString()
}
