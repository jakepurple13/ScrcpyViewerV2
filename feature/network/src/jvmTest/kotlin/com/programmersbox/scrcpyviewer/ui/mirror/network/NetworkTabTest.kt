package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalSharer
import com.programmersbox.scrcpyviewer.ui.common.RecordingSharer
import dev.nucleusframework.share.ShareItem
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.CompanionMismatch
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.settings.type
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.CompletableDeferred
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetworkTabTest {
    private fun SceneDriver.settle(rig: NetRig) {
        repeat(3) {
            rig.advance()
            frames(10)
        }
    }

    /** The last node whose text is [text]: a dialog's button over the tab's own. */
    private fun SceneDriver.clickLast(text: String) = click(
        assertNotNull(nodes().lastOrNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }, "no $text")
            .boundsInRoot.center,
    )

    private fun withRig(rig: NetRig, block: (NetRig) -> Unit) = try {
        block(rig)
    } finally {
        rig.close()
    }

    @Test
    fun `Share HAR in the detail menu shares one json file with every row`() = onEdt {
        val prop = "scrcpyviewer.cacheDir"
        val previous = System.getProperty(prop)
        val temp = java.nio.file.Files.createTempDirectory("share-har")
        System.setProperty(prop, temp.resolve("cache").toString())
        try {
            withRig(NetRig().watching()) { r ->
                val sharer = RecordingSharer()
                val d = netScene(r, 1000) {
                    CompositionLocalProvider(LocalSharer provides sharer) { NetworkSheetTab(r.controller, 1000.dp, false) }
                }
                d.settle(r)
                d.click("/v2/socket?device=a15")
                d.settle(r)
                d.click(
                    assertNotNull(
                        d.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("More copy options") == true },
                    ).boundsInRoot.center,
                )
                d.frames(10)
                d.click("Share HAR")
                repeat(300) { if (sharer.requests.isEmpty()) { d.frames(2); Thread.sleep(5) } }
                val item = sharer.requests.single().items.single() as ShareItem.File
                assertEquals("application/json", item.mimeType)
                val rows = r.controller.sheet.appRows
                assertEquals(harFileName(r.controller.sheet.app, LocalDate.now()), java.nio.file.Path.of(item.path).fileName.toString())
                val entries = kotlinx.serialization.json.Json.parseToJsonElement(java.nio.file.Files.readString(java.nio.file.Path.of(item.path)))
                    .jsonObject.getValue("log").jsonObject.getValue("entries").jsonArray
                assertEquals(rows.size, entries.size)
                d.scene.close()
            }
        } finally {
            if (previous == null) System.clearProperty(prop) else System.setProperty(prop, previous)
            temp.toFile().deleteRecursively()
        }
    }

    @Test
    fun `setup offers Install and installs nothing until it is clicked`() = onEdt {
        withRig(NetRig(CompanionStatus.Missing)) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            assertNotNull(d.node("Install the companion app"))
            assertNotNull(d.node("Nothing installs until you press Install. Uninstall removes the app and its certificate."))
            assertTrue(r.installer.installs.isEmpty(), "nothing installs on its own")
            assertFalse(r.controller.starting)
            d.click("Install")
            d.settle(r)
            assertEquals(listOf("install"), r.installer.installs)
            d.scene.close()
        }
    }

    @Test
    fun networkTabInstallOffersOtherEdition() = onEdt {
        withRig(NetRig(CompanionStatus.Missing)) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            d.click(
                assertNotNull(d.nodes().firstOrNull { "Choose which companion to install" in it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } }, "no arrow")
                    .boundsInRoot.center,
            )
            d.settle(r)
            assertNotNull(d.node("DETECTED: PHONE OR TABLET"))
            assertTrue(r.installer.installs.isEmpty(), "opening the menu installs nothing")
            d.click("Install the Wear OS version")
            d.settle(r)
            assertEquals(listOf("install wear"), r.installer.installs)
            d.scene.close()
        }
    }

    @Test
    fun outdatedWearCompanionUpdatesTheWearEdition() = onEdt {
        // A watch that reports itself as a phone, running the Wear edition: Update keeps it Wear.
        withRig(NetRig(CompanionStatus.Outdated).also { it.installer.installedAs = CompanionEdition.Wear }) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            d.click("Update")
            d.settle(r)
            assertEquals(listOf("install wear"), r.installer.installs)
            d.scene.close()
        }
    }

    @Test
    fun wearCompanionAsksForThePhoneEditionToCapture() = onEdt {
        withRig(NetRig().also { it.installer.installedAs = CompanionEdition.Wear }) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            assertNotNull(d.node("Network capture needs the phone & tablet edition"), "the step says why")
            d.click("Install phone & tablet edition")
            d.settle(r)
            assertEquals(listOf("install"), r.installer.installs)
            d.scene.close()
        }
    }

    @Test
    fun `once installed, Start watching starts capture and shows Starting while it checks`() = onEdt {
        withRig(NetRig()) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            assertNotNull(d.node("Companion app installed"))
            assertNotNull(d.node("Ready to watch an app"))
            val gate = CompletableDeferred<Unit>()
            r.setup.vpnGate = gate
            d.click("Start watching")
            d.settle(r)
            assertNotNull(d.node("Starting…"), "the button says Starting… while the checks run")
            gate.complete(Unit)
            d.settle(r)
            assertEquals(1, r.capture.starts.size)
            assertTrue(r.controller.session is SessionState.Watching)
            d.scene.close()
        }
    }

    @Test
    fun `watching with no app prompts to pick one`() = onEdt {
        withRig(NetRig().watching(emptyList())) { r ->
            r.controller.sheet.app = null
            val d = netScene(r, 700)
            d.settle(r)
            assertNotNull(d.node("Pick an app"), "the picker prompts for an app")
            assertNotNull(d.node("Pick an app to watch"))
            assertNull(d.node("Waiting for traffic"))
            d.scene.close()
        }
    }

    @Test
    fun `an update installs only from its button`() = onEdt {
        withRig(NetRig(CompanionStatus.Outdated)) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            assertNotNull(d.node("Companion update available"))
            assertTrue(r.installer.installs.isEmpty())
            d.click("Update")
            d.settle(r)
            assertEquals(listOf("install"), r.installer.installs)
            d.scene.close()
        }
    }

    @Test
    fun `another VPN asks first and names it`() = onEdt {
        withRig(NetRig(vpn = "ProtonVPN")) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            d.click("Start watching")
            d.settle(r)
            assertNotNull(d.nodeContaining("ProtonVPN is using the phone's VPN"))
            assertTrue(r.capture.starts.isEmpty())
            d.clickLast("Start watching")
            d.settle(r)
            assertEquals(1, r.capture.starts.size)
            d.scene.close()
        }
    }

    @Test
    fun `uninstall asks first and mentions the user certificate`() = onEdt {
        withRig(NetRig()) { r ->
            r.controller.refreshCompanion()
            val d = netScene(r, 700)
            d.settle(r)
            d.click("Uninstall")
            d.settle(r)
            assertNotNull(d.node("Uninstall the companion app?"))
            assertNotNull(d.nodeContaining("remove the user certificate by hand in Settings"))
            assertTrue(r.installer.uninstallRoots.isEmpty(), "nothing uninstalls before the confirm")
            d.clickLast("Uninstall")
            d.settle(r)
            assertEquals(1, r.installer.uninstallRoots.size)
            d.scene.close()
        }
    }

    @Test
    fun `watching lists requests, and a websocket opens on Messages, Headers and Timing`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNotNull(d.node("/v1/notes?folder=all&limit=50"))
            assertNotNull(d.node("HTTPS: decrypted"))
            d.click("/v2/socket?device=a15")
            d.settle(r)
            val tabs = r.controller.sheet.selected?.let { r.controller.exchange(it) }?.let(::tabsFor)
            assertEquals(listOf(DetailTab.Messages, DetailTab.Headers, DetailTab.Timing), tabs)
            assertNotNull(d.node("Messages 3"))
            assertNotNull(d.node("Headers"))
            assertNotNull(d.node("Timing"))
            assertNull(d.node("Preview"))
            d.click("Messages 3")
            d.settle(r)
            assertNotNull(d.node("""{"op":"welcome","session":"s_44a1"}"""), "the Messages view shows the frames")
            d.scene.close()
        }
    }

    @Test
    fun `an encrypted entry shows only its host, timing and size`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNotNull(d.node("Encrypted · host only"))
            d.click("firebaselogging-pa.googleapis.com")
            d.settle(r)
            assertNotNull(d.nodeContaining("Only the host, timing, and size are visible"))
            assertNull(d.node("Copy as cURL"), "nothing to replay")
            d.scene.close()
        }
    }

    @Test
    fun `Preview shows a JSON tree and Response the raw body`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            d.click("/v1/notes?folder=all&limit=50")
            d.settle(r)
            assertNotNull(d.node("Copy as cURL"))
            d.click("Preview")
            d.settle(r)
            assertNotNull(d.node("\"c_9f12\""), "the tree shows string values quoted")
            assertNotNull(d.node("next_cursor"))
            d.scene.close()
        }
    }

    @Test
    fun `bodies dropped to save memory say so`() = onEdt {
        // A 1-byte budget: every body is dropped as it arrives, the rows stay.
        withRig(NetRig(bodyBudget = 1).watching()) { r ->
            r.controller.sheet.selected = 1
            r.controller.sheet.detailTab = DetailTab.Preview
            val d = netScene(r, 1000)
            d.settle(r)
            assertNotNull(d.node("Body dropped to save memory"))
            d.scene.close()
        }
    }

    @Test
    fun `the picker lists every installed package in four groups, never the companion`() = onEdt {
        withRig(pickerRig().watching(emptyList())) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            d.click("Notes")
            d.settle(r)
            assertEquals(1, r.setup.installedFetches, "opening the picker reads the installed packages")
            assertNotNull(d.node("DEBUG BUILDS"))
            assertNotNull(d.node("APPS"))
            assertNotNull(d.node("SYSTEM APPS"))
            assertNotNull(d.node("BACKGROUND AND SYSTEM SERVICES"))
            assertNull(d.nodeContaining(com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE))
            d.click(assertNotNull(d.node("Search apps")).boundsInRoot.center)
            d.type("gms")
            d.settle(r)
            assertNotNull(d.node("com.google.android.gms"), "a background package is listed by its package name")
            assertNull(d.node("DEBUG BUILDS"), "search filters across the groups")
            d.scene.close()
        }
    }

    @Test
    fun `picking a package on a shared uid says whose traffic shows too`() = onEdt {
        withRig(pickerRig().watching(emptyList())) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNull(d.nodeContaining("Shares its network ID"))
            d.click("Notes")
            d.settle(r)
            d.click(assertNotNull(d.node("Search apps")).boundsInRoot.center)
            d.type("keychain")
            d.settle(r)
            d.click("com.android.keychain")
            d.settle(r)
            assertEquals("com.android.keychain", r.controller.sheet.app?.packageName)
            assertNotNull(d.node("Shares its network ID with 2 other apps; their traffic shows too."))
            r.capture.onExchange(sampleExchanges().first().copy(id = 50, uid = 1000))
            d.settle(r)
            assertNotNull(d.node("/v1/notes?folder=all&limit=50"), "the shared uid's request shows under the picked package")
            d.scene.close()
        }
    }

    @Test
    fun `requests from other apps are counted under the list`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNull(d.nodeContaining("from other apps refused"))
            r.capture.onExchange(sampleExchanges().first().copy(id = 99, uid = 10_002))
            r.capture.onExchange(sampleExchanges().first().copy(id = 98, uid = 10_002))
            d.settle(r)
            assertNotNull(d.node("2 connections from other apps refused"))
            r.capture.refused.value = 1
            d.settle(r)
            assertNotNull(d.node("3 connections from other apps refused"), "the relay's refusals count too")
            d.scene.close()
        }
    }

    @Test
    fun `an outdated companion asks for an update and Reinstall confirms first`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNull(d.node("Update the companion"))
            r.capture.companionMismatch.value = CompanionMismatch.Older
            d.settle(r)
            assertNotNull(d.node("Update the companion"))
            assertNotNull(d.node("/v1/notes?folder=all&limit=50"), "the requests stay")
            d.click("Reinstall")
            d.settle(r)
            assertNotNull(d.node("Reinstall the companion app?"), "the same confirm as the setup's Reinstall")
            assertTrue(r.installer.installs.isEmpty(), "nothing installs before the confirm")
            d.clickLast("Reinstall")
            d.settle(r)
            assertEquals(listOf("reinstall"), r.installer.installs, "confirmed: reinstalls")
            assertFalse(r.controller.companionOutdated, "the reinstalled companion is this release's")
            d.scene.close()
        }
    }

    @Test
    fun `a newer companion asks to update Scrcpy Vwr and still offers Reinstall`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            r.capture.companionMismatch.value = CompanionMismatch.Newer
            d.settle(r)
            assertNull(d.node("Update the companion"), "updating the companion wouldn't help")
            assertNotNull(d.node("Update Scrcpy Vwr"))
            assertNotNull(d.node(COMPANION_NEWER_TEXT))
            assertEquals(
                "The capture app on the phone is newer than Scrcpy Vwr. Update Scrcpy Vwr, or reinstall the capture app to match.",
                COMPANION_NEWER_TEXT,
            )
            d.click("Reinstall")
            d.settle(r)
            assertNotNull(d.node("Reinstall the companion app?"))
            assertNull(d.nodeContaining("signed with another key"), "the key-mismatch wording is for a key mismatch")
            d.clickLast("Reinstall")
            d.settle(r)
            assertEquals(listOf("reinstall"), r.installer.installs)
            assertFalse(r.controller.companionNewer, "the reinstalled companion is this release's")
            d.scene.close()
        }
    }

    @Test
    fun `a companion whose version can't be compared asks to reinstall it to match`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            r.capture.companionMismatch.value = CompanionMismatch.Unknown
            d.settle(r)
            assertNull(d.node("Update the companion"))
            assertNull(d.node("Update Scrcpy Vwr"))
            assertNotNull(d.node("Reinstall the capture app"))
            assertEquals("The capture app on the phone doesn't match this Scrcpy Vwr. Reinstall it to match.", COMPANION_UNMATCHED_TEXT)
            assertNotNull(d.node(COMPANION_UNMATCHED_TEXT))
            d.click("Reinstall")
            d.settle(r)
            assertEquals(NetConfirm.ReinstallToMatch, r.controller.confirm)
            assertFalse("signed with another key" in NetConfirm.ReinstallToMatch.message)
            d.scene.close()
        }
    }

    @Test
    fun `a capture stopped on the phone shows the banner`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            r.capture.state.value = SessionState.StoppedOnPhone
            d.settle(r)
            assertNotNull(d.node("Stopped on the phone"))
            assertNotNull(d.node("/v1/notes?folder=all&limit=50"), "the requests stay")
            d.scene.close()
        }
    }

    @Test
    fun `a new row slides down into place with motion and appears in place without`() = onEdt {
        for (motion in listOf(true, false)) {
            withRig(NetRig().watching()) { r ->
                val d = netScene(r, 1000, motion = motion)
                d.settle(r)
                r.capture.onExchange(sampleExchanges().first().copy(id = 40, url = "https://api.example.com/v1/fresh"))
                r.advance()
                d.frames(3)
                val mid = assertNotNull(d.node("/v1/fresh")).positionInRoot.y
                d.frames(60)
                val settled = assertNotNull(d.node("/v1/fresh")).positionInRoot.y
                if (motion) {
                    assertTrue(mid < settled && mid > settled - 8f, "strictly between where it starts and where it lands: $mid then $settled")
                } else {
                    assertEquals(settled, mid, "without motion the row is in place at once")
                }
                d.scene.close()
            }
        }
    }

    @Test
    fun `filtering glides the rows that stay and fades out the rest with motion, and snaps without`() = onEdt {
        for (motion in listOf(true, false)) {
            withRig(NetRig().watching()) { r ->
                val d = netScene(r, 1000, motion = motion)
                d.settle(r)
                val before = assertNotNull(d.node("/v1/notes/2")).positionInRoot.y
                // The oldest row, at the bottom: the filter hides it, and no staying row passes through its place.
                val band = assertNotNull(d.node("/v1/notes?folder=all&limit=50")).boundsInRoot
                r.controller.sheet.query = "notes/"
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                d.frames(2)
                val midPixels = d.snapshot()
                val mid = assertNotNull(d.node("/v1/notes/2")).positionInRoot.y
                d.frames(60)
                val settledPixels = d.snapshot()
                val settled = assertNotNull(d.node("/v1/notes/2")).positionInRoot.y
                assertTrue(settled < before, "the row moves up: $before then $settled")
                assertNull(d.node("/v1/notes?folder=all&limit=50"), "a row that stops matching is gone once settled")
                var changed = 0L
                for (y in band.top.toInt() until band.bottom.toInt()) for (x in band.left.toInt() until band.right.toInt()) {
                    if (midPixels[x, y] != settledPixels[x, y]) changed++
                }
                if (motion) {
                    assertTrue(mid < before && mid > settled, "strictly between old and new: $before, $mid, $settled")
                    assertTrue(changed > 0, "the hidden row is still fading out where it was")
                } else {
                    assertEquals(settled, mid, "without motion the row snaps")
                    assertEquals(0L, changed, "without motion the hidden row goes at once")
                }
                d.scene.close()
            }
        }
    }

    @Test
    fun `columns drop Time under 640 dp and Size under 460 dp`() {
        assertEquals(NetColumns(size = true, time = true), netColumns(640.dp))
        assertEquals(NetColumns(size = true, time = false), netColumns(639.dp))
        assertEquals(NetColumns(size = true, time = false), netColumns(460.dp))
        assertEquals(NetColumns(size = false, time = false), netColumns(459.dp))
    }

    @Test
    fun `the HAR file is named after the app and the day`() {
        assertEquals("Notes-2026-11-30.har", harFileName(NOTES, LocalDate.of(2026, 11, 30)))
        assertEquals("capture-2026-11-30.har", harFileName(null, LocalDate.of(2026, 11, 30)))
        assertEquals("My_App-2026-11-30.har", harFileName(NOTES.copy(label = "My/App"), LocalDate.of(2026, 11, 30)))
    }

    @Test
    fun `status texts and sizes read like the mockup`() {
        assertEquals("200 OK", statusLine(200))
        assertEquals("409 Conflict", statusLine(409))
        assertEquals("599", statusLine(599))
        assertEquals("612 B", sizeText(612))
        assertEquals("4.2 KB", sizeText(4_301))
        assertEquals("1.1 MB", sizeText(1_150_000))
    }
}
