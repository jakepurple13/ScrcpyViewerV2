package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.DnsInfo
import com.programmersbox.scrcpyviewer.capture.DnsQuestion
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.settings.type
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * All apps mode in the Network tab (full tunnel task 11, mockup https://claude.ai/artifact/Nku3MfMmuKsjhFyeunWsQd):
 * the Picked apps | All apps switch and its question, the Whole phone chip, the App column, the app filter's checklist
 * and chips, and the kind chips. Motion is passed explicitly: CI runners report reduce motion on.
 */
class NetworkAllAppsTest {
    private val chromeUid = 10_002

    private fun SceneDriver.settle(rig: NetRig) = repeat(3) {
        rig.advance()
        frames(20)
    }

    /** The last clickable node holding [text] (a popup's or a dialog's over the tab's own). */
    private fun SceneDriver.clickLast(text: String) {
        fun SemanticsNode.has(): Boolean =
            config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true || children.any { it.has() }
        click(assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no $text to click").boundsInRoot.center)
    }

    /** The kind chip [text] (chips are checkboxes; a row's badge may say the same). */
    private fun SceneDriver.clickChip(text: String) = click(assertNotNull(chip(text), "no $text chip").boundsInRoot.center)

    private fun SceneDriver.chip(text: String): SemanticsNode? =
        nodes().lastOrNull { n ->
            n.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox &&
                (n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true ||
                    n.children.any { c -> c.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true })
        }

    /**
     * The checklist's rows by app label, with their state: checkboxes holding a dot, a label and a count (a kind chip
     * holds only its label and count).
     */
    private fun checkboxes(d: SceneDriver): Map<String, ToggleableState?> = d.nodes()
        .filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox }
        .mapNotNull { n ->
            val texts = n.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
            if (texts.size < 3) null else texts[1] to n.config.getOrNull(SemanticsProperties.ToggleableState)
        }.toMap()

    private fun SceneDriver.described(label: String): SemanticsNode? =
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    private fun withRig(rig: NetRig, block: (NetRig) -> Unit) = try {
        block(rig)
    } finally {
        rig.close()
    }

    /** Watching Notes, then All apps with Chrome's traffic, one flow of no known app and a failed DNS lookup. */
    private fun allAppsRig(): NetRig = NetRig().watching().also { r ->
        r.controller.requestMode(CaptureMode.All)
        r.controller.confirmWholePhone()
        r.advance()
        r.capture.onExchange(exchange(20, chromeUid, url = "https://news.example.com/item?id=1"))
        r.capture.onExchange(exchange(21, chromeUid, url = "https://news.example.com/favicon.ico", status = 500))
        r.capture.onExchange(exchange(22, -1, url = "udp://224.0.0.251:5353", kind = Kind.Udp, status = null, uidReason = UidReason.UnconnectedUdp))
        r.capture.onExchange(
            exchange(23, chromeUid, url = "dns://10.0.2.3:53/gone.example", kind = Kind.Dns, status = null)
                .copy(dns = DnsInfo(DnsQuestion("gone.example", 1), emptyList(), 3, "10.0.2.3:53")),
        )
        r.advance()
    }

    @Test
    fun `All apps asks first, with the mockup's copy, and the switch is off while it asks`() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNull(d.node("Whole phone"))
            d.clickLast("All apps")
            d.settle(r)
            assertNotNull(d.node("Watch every app?"))
            assertNotNull(d.node("Every app on serial sends its traffic through this computer while watching."))
            assertNotNull(d.node("Nothing leaves this computer."))
            assertEquals(CaptureMode.Picked, r.controller.mode)
            val segment = assertNotNull(d.nodes().firstOrNull { n ->
                n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Picked apps" } == true && SemanticsActions.OnClick in n.config
            } ?: d.nodes().firstOrNull { n -> n.children.any { c -> c.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Picked apps" } == true } })
            assertTrue(SemanticsProperties.Disabled in segment.config, "the switch is off while the question is open")
            d.clickLast("Watch all apps")
            d.settle(r)
            assertEquals(CaptureMode.All, r.controller.mode)
            assertNotNull(d.node("Whole phone"))
            assertNotNull(d.node("Apps"), "the app filter's button")
            assertNotNull(d.node("APP"), "the App column")
            assertNull(d.node("Choose the app to watch"), "no app picker in All apps")
            d.scene.close()
        }
    }

    @Test
    fun `each row names its app, and the checklist narrows the list by app`() = onEdt {
        withRig(allAppsRig()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNotNull(d.node("Chrome"), "a Chrome row names its app")
            assertNotNull(d.node("Notes"))
            assertNotNull(d.node("Unknown app"), "a flow of no known app")
            d.clickLast("Apps")
            d.settle(r)
            assertNotNull(d.node("Select all"))
            assertNotNull(d.node("APPS"))
            assertNotNull(d.node("SYSTEM AND BACKGROUND"), "system apps are listed")
            assertNotNull(d.node("UNATTRIBUTED"))
            assertNotNull(d.node("All apps"))
            assertNull(d.node("None"), "no None: the empty filter is every app")
            assertTrue(checkboxes(d).isNotEmpty() && checkboxes(d).values.all { it == ToggleableState.On }, "every app shows, so every box is checked")
            // Unchecking Chrome while every app shows keeps every other app.
            d.clickLast("Chrome")
            d.settle(r)
            assertEquals(setOf(NOTES.packageName, UNKNOWN_ANY), r.controller.sheet.appFilter)
            assertNotNull(d.node("Select all"), "the menu stays open")
            assertNotNull(d.node("2 picked"))
            assertEquals(ToggleableState.Off, checkboxes(d)["Chrome"])
            assertTrue(r.controller.sheet.rows.map { it.id }.none { it in setOf(20L, 21L, 23L) }, "Chrome's rows are gone")
            d.clickLast("Chrome")
            d.settle(r)
            assertEquals(setOf(NOTES.packageName, UNKNOWN_ANY, CHROME.packageName), r.controller.sheet.appFilter)
            d.click(assertNotNull(d.node("Search apps or packages")).boundsInRoot.center)
            d.type("note")
            d.settle(r)
            assertNull(d.node("SYSTEM AND BACKGROUND"), "the search leaves Chrome out")
            d.clickLast("Select all")
            d.settle(r)
            assertEquals(emptySet(), r.controller.sheet.appFilter, "no chip shows every app")
            // A click outside closes the menu.
            d.click(androidx.compose.ui.geometry.Offset(990f, 690f))
            d.settle(r)
            assertNull(d.node("Select all"), "the menu closed")
            r.controller.sheet.appFilter = setOf(CHROME.packageName, NOTES.packageName)
            d.settle(r)
            val remove = assertNotNull(d.described("Remove Chrome"))
            d.click(remove.boundsInRoot.center)
            d.settle(r)
            assertEquals(setOf(NOTES.packageName), r.controller.sheet.appFilter)
            d.scene.close()
        }
    }

    @Test
    fun `kind chips combine, and DNS failures count as errors`() = onEdt {
        withRig(allAppsRig()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            val view = r.controller.sheet
            assertEquals(ToggleableState.On, d.chip("All")?.config?.getOrNull(SemanticsProperties.ToggleableState), "chips are checkboxes")
            d.clickChip("DNS")
            d.settle(r)
            assertEquals(setOf(KindChip.Dns), view.kinds)
            assertEquals(ToggleableState.On, d.chip("DNS")?.config?.getOrNull(SemanticsProperties.ToggleableState))
            assertEquals(ToggleableState.Off, d.chip("All")?.config?.getOrNull(SemanticsProperties.ToggleableState))
            assertEquals(listOf(23L), view.rows.map { it.id })
            d.clickChip("Errors")
            d.settle(r)
            assertEquals(setOf(KindChip.Dns, KindChip.Errors), view.kinds)
            assertTrue(23L in view.rows.map { it.id } && 21L in view.rows.map { it.id })
            d.clickChip("All")
            d.settle(r)
            assertEquals(setOf(KindChip.All), view.kinds)
            d.scene.close()
        }
    }

    @Test
    fun `Select all is every app, including apps whose traffic shows up later`() = onEdt {
        withRig(allAppsRig()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            d.clickLast("Apps")
            d.settle(r)
            d.clickLast("Chrome")
            d.settle(r)
            assertEquals(setOf(NOTES.packageName, UNKNOWN_ANY), r.controller.sheet.appFilter)
            d.clickLast("Select all")
            d.settle(r)
            assertEquals(emptySet(), r.controller.sheet.appFilter, "Select all is the empty filter, not today's apps")
            assertTrue(checkboxes(d).values.all { it == ToggleableState.On }, "after Select all every box is checked: ${checkboxes(d)}")
            r.capture.onExchange(exchange(40, 20_000, url = "https://late.example.com/hello"))
            d.settle(r)
            assertTrue(40L in r.controller.sheet.rows.map { it.id }, "an app seen after Select all shows too")
            d.scene.close()
        }
    }

    @Test
    fun `the last checked box can't be unchecked, so the filter never flips back to every app`() = onEdt {
        withRig(allAppsRig()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            r.controller.sheet.appFilter = setOf(NOTES.packageName)
            d.settle(r)
            d.clickLast("Apps")
            d.settle(r)
            assertEquals(ToggleableState.On, checkboxes(d)["Notes"])
            val notes = d.nodes().first {
                it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox &&
                    it.config.getOrNull(SemanticsProperties.Text)?.getOrNull(1)?.text == "Notes"
            }
            assertTrue(notes.config.contains(SemanticsProperties.Disabled), "the last checked box is disabled")
            d.clickLast("Notes")
            d.settle(r)
            assertEquals(setOf(NOTES.packageName), r.controller.sheet.appFilter, "unchecking the last box does nothing")
            assertEquals(ToggleableState.On, checkboxes(d)["Notes"])
            // A second box checked: both can be unchecked again, one at a time.
            d.clickLast("Chrome")
            d.settle(r)
            assertEquals(setOf(NOTES.packageName, CHROME.packageName), r.controller.sheet.appFilter)
            d.clickLast("Notes")
            d.settle(r)
            assertEquals(setOf(CHROME.packageName), r.controller.sheet.appFilter)
            d.scene.close()
        }
        // The rule itself, including the empty filter with a single app seen.
        val one = listOf(AppSeen("a", "A", 1, system = false))
        assertTrue(appCheckLocked(emptySet(), one, "a"))
        assertEquals(emptySet(), checklistToggled(emptySet(), one, "a"))
        assertEquals(setOf("a"), checklistToggled(setOf("a"), one + AppSeen("b", "B", 1, system = false), "a"))
        assertEquals(setOf("a"), checklistToggled(setOf("a", "b"), one, "b"))
    }

    @Test
    fun `the apps seen are worked out when the counts change, not on every recomposition`() = onEdt {
        withRig(allAppsRig()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            val runs = r.controller.appsSeenRuns
            // Selecting rows and switching kinds recompose the panel and the filter row; the counts stay.
            for (id in listOf(20L, 21L, 23L)) {
                r.controller.sheet.selected = id
                d.settle(r)
            }
            d.clickChip("DNS")
            d.settle(r)
            d.clickChip("All")
            d.settle(r)
            assertEquals(runs, r.controller.appsSeenRuns, "no recount without new traffic")
            r.capture.onExchange(exchange(41, 20_000, url = "https://late.example.com/hello"))
            d.settle(r)
            assertTrue(r.controller.appsSeenRuns > runs, "new traffic recounts")
            assertNotNull(d.node("Android uid 20000"), "the new app shows in its rows")
            d.scene.close()
        }
    }

    @Test
    fun `the App column's width steps glide when a request opens beside the list, and snap without motion`() = onEdt {
        for (motion in listOf(true, false)) withRig(allAppsRig()) { r ->
            // At 900 the list is 150 dp wide for apps alone, and 110 beside a request.
            val d = netScene(r, 900, motion = motion)
            d.settle(r)
            val before = assertNotNull(d.node("METHOD")).positionInRoot.x
            r.controller.sheet.selected = 20
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            // The list pane may glide to its new width first; the column's step comes when it passes the breakpoint.
            val xs = List(90) {
                d.frame()
                assertNotNull(d.node("METHOD")).positionInRoot.x
            }
            val settled = xs.last()
            assertEquals(40f, before - settled, 1f, "motion $motion: 150 to 110 dp, $before then $settled")
            val between = xs.filter { it < before - 0.5f && it > settled + 0.5f }
            if (motion) assertTrue(between.isNotEmpty(), "strictly between $before and $settled: $xs")
            else assertTrue(between.isEmpty(), "without motion the column snaps: $xs")
            d.scene.close()
        }
    }

    @Test
    fun `the App column follows a window drag across its breakpoint in the same frame, even with motion`() = onEdt {
        withRig(allAppsRig()) { r ->
            val width = androidx.compose.runtime.mutableIntStateOf(700)
            // A test WindowInfo whose width a drag changes (see SettingsNarrowTest).
            val info = object : androidx.compose.ui.platform.WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = androidx.compose.ui.unit.IntSize(width.intValue, 700)
            }
            val d = netScene(r, 1000, motion = true) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalWindowInfo provides info) {
                    NetworkSheetTab(r.controller, width.intValue.dp, motion = true)
                }
            }
            d.settle(r)
            val before = assertNotNull(d.node("METHOD")).positionInRoot.x
            // Dragged from 700 to 600 dp: the column steps from 150 to 110 dp.
            width.intValue = 600
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            d.frame()
            val next = assertNotNull(d.node("METHOD")).positionInRoot.x
            assertEquals(40f, before - next, 1f, "the column jumps in the drag's frame: $before then $next")
            d.frames(60)
            assertEquals(next, assertNotNull(d.node("METHOD")).positionInRoot.x, "and stays there")
            d.scene.close()
        }
    }

    @Test
    fun `the App column drops its labels under 460 dp but keeps the app's name for screen readers`() = onEdt {
        withRig(allAppsRig()) { r ->
            val d = netScene(r, 400)
            d.settle(r)
            assertNull(d.node("APP"))
            assertNull(d.node("Chrome"))
            assertNotNull(d.described("Chrome"))
            d.scene.close()
        }
    }

    @Test
    fun `the Whole phone chip and the App column glide in with motion and snap without`() = onEdt {
        for (motion in listOf(true, false)) {
            withRig(NetRig().watching()) { r ->
                val d = netScene(r, 1000, motion = motion)
                d.settle(r)
                r.controller.requestMode(CaptureMode.All)
                r.controller.confirmWholePhone()
                r.advance()
                val badgeBefore = assertNotNull(d.node("METHOD")).positionInRoot.x
                // The first frame the chip shows at all, and the column's start then.
                var chip = 0f
                var badge = badgeBefore
                repeat(6) {
                    d.frame()
                    val c = d.node("Whole phone")?.boundsInRoot?.width ?: 0f
                    if (chip == 0f && c > 0f) {
                        chip = c
                        badge = assertNotNull(d.node("METHOD")).positionInRoot.x
                    }
                }
                d.frames(80)
                val chipSettled = assertNotNull(d.node("Whole phone")).boundsInRoot.width
                val badgeSettled = assertNotNull(d.node("METHOD")).positionInRoot.x
                assertTrue(chipSettled > 0f && badgeSettled > 0f, "motion $motion: chip $chip then $chipSettled, path $badge then $badgeSettled")
                if (motion) {
                    assertTrue(chip > 0f && chip < chipSettled, "the chip opens: $chip of $chipSettled")
                    assertTrue(badge > badgeBefore && badge < badgeSettled, "the rows make room for the App column: $badgeBefore, $badge, $badgeSettled")
                } else {
                    assertEquals(chipSettled, chip, "without motion the chip snaps")
                    assertEquals(badgeSettled, badge, "without motion the column snaps")
                }
                d.scene.close()
            }
        }
    }

    @Test
    fun `the checklist groups every app seen, system and unknown too, and searches labels and packages`() {
        val seen = listOf(
            AppSeen("com.android.chrome", "Chrome", 9, system = true),
            AppSeen("com.example.notes", "Notes", 7, system = false),
            AppSeen(UNKNOWN_ANY, UNKNOWN_ANY_LABEL, 2, system = false),
            AppSeen("uid:20000", "Android uid 20000", 1, system = true),
        )
        assertEquals(
            listOf(
                FilterGroup.Apps to listOf("com.example.notes"),
                FilterGroup.System to listOf("com.android.chrome", "uid:20000"),
                FilterGroup.Unattributed to listOf(UNKNOWN_ANY),
            ),
            appFilterSections(seen, "").map { (g, a) -> g to a.map { it.pkg } },
        )
        assertEquals(listOf("com.android.chrome"), appFilterSections(seen, "ANDROID.CHR").flatMap { it.second }.map { it.pkg })
        assertEquals(emptyList(), appFilterSections(seen, "zzz"))
        assertEquals("All apps", appFilterSummary(emptySet()))
        assertEquals("2 picked", appFilterSummary(setOf("a", "b")))
        assertEquals(setOf("a", "b"), toggled(setOf("a"), "b"))
        assertEquals(setOf("a"), toggled(setOf("a", "b"), "b"))
        assertEquals("Android didn't say which app", appSubtitle(seen[2]))
    }

    @Test
    fun `the App column is 150 dp from 640, 110 from 460, else the dot alone`() {
        assertEquals(150.dp, appColumnWidth(640.dp))
        assertEquals(110.dp, appColumnWidth(639.dp))
        assertEquals(110.dp, appColumnWidth(460.dp))
        assertEquals(28.dp, appColumnWidth(459.dp))
        assertTrue(appColumnLabels(460.dp) && !appColumnLabels(459.dp))
        assertEquals("All", kindsSummary(setOf(KindChip.All)))
        assertEquals("DNS", kindsSummary(setOf(KindChip.Dns)))
        assertEquals("2 kinds", kindsSummary(setOf(KindChip.Dns, KindChip.Errors)))
    }

    @Test
    fun `a window's title says All apps, or how many apps its filter shows`() {
        val view = NetworkView(1)
        assertEquals("Network · All apps · A15", networkWindowTitle(view, "A15", allApps = true))
        view.appFilter = setOf("a", "b")
        assertEquals("Network · 2 apps · A15", networkWindowTitle(view, "A15", allApps = true))
        view.app = NOTES
        assertEquals("Network · Notes · A15", networkWindowTitle(view, "A15"))
    }

    @Test
    fun `with a request open beside the list, PATH keeps its width and no column is cut`() = onEdt {
        for (w in listOf(900, 1000)) withRig(allAppsRig()) { r ->
            r.controller.sheet.selected = 1
            val d = netScene(r, w)
            d.settle(r)
            assertNotNull(d.node("Copy as cURL"), "two panes at $w")
            val path = assertNotNull(d.node("PATH"))
            assertTrue(path.size.width >= PATH_MIN.value, "PATH at $w is ${path.size.width}")
            for (h in listOf("STATUS", "SIZE", "TIME", "METHOD")) {
                val n = d.node(h) ?: continue
                assertTrue(n.boundsInRoot.width >= n.size.width - 0.5f, "$h is cut at $w: ${n.boundsInRoot} of ${n.size}")
            }
            d.scene.close()
        }
    }

    @Test
    fun `list columns drop by priority while PATH would get less than its minimum`() {
        val wide = listLayout(1000.dp, 1000.dp, allApps = true)
        assertEquals(ListLayout(NetColumns(size = true, time = true), false, 150.dp, true), wide)
        // A 900 dp window with a request open: the list is 396 dp.
        val beside = listLayout(900.dp, 396.dp, allApps = true)
        assertEquals(ListLayout(NetColumns(size = false, time = false), false, 110.dp, true), beside)
        assertEquals(NetColumns(size = true, time = false), listLayout(900.dp, 396.dp, allApps = false).columns)
        assertEquals(listLayout(700.dp, 700.dp, allApps = false), ListLayout(netColumns(700.dp), false, 150.dp, true), "room enough: the panel's breakpoints")
    }

    private fun bigView(n: Int) = NetworkView(0).also { v ->
        val kinds = listOf(Kind.Http, Kind.WebSocket, Kind.Mqtt, Kind.Dns, Kind.Tcp, Kind.Udp)
        v.appRows = List(n * kinds.size) { i -> exchange(i.toLong(), 1, kind = kinds[i % kinds.size], status = if (i % 2 == 0) 500 else 200) }
    }

    private fun filterScene(view: NetworkView, w: Int): SceneDriver =
        com.programmersbox.scrcpyviewer.ui.settings.helpScene(w, 300) {
            androidx.compose.runtime.CompositionLocalProvider(com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion provides true) {
                FilterRow(view, w.dp, motion = false)
            }
        }.also { it.frames(10) }

    private fun SceneDriver.field(): SemanticsNode = assertNotNull(nodes().firstOrNull { SemanticsActions.SetText in it.config })

    @Test
    fun `kind chips sit beside the field only while it keeps 200 dp`() = onEdt {
        for (w in listOf(800, 1000)) {
            val d = filterScene(bigView(12_000), w)
            val field = d.field()
            // The first chip (All) starts where the field ends; padding 12 and the 6 dp gap before it.
            val first = assertNotNull(d.node("All")).boundsInRoot
            if (first.top < field.boundsInRoot.bottom) {
                assertTrue(first.left - 12f - 6f >= SEARCH_MIN.value, "field beside 5-digit chips at $w: ${first.left - 18f}")
            } else {
                assertTrue(field.size.width >= SEARCH_MIN.value - 40f, "the field takes the row at $w")
            }
            d.scene.close()
        }
        val big = filterScene(bigView(12_000), 800)
        assertTrue(assertNotNull(big.node("MQTT")).positionInRoot.y > big.field().boundsInRoot.bottom - 1f, "5-digit counts at 800 put the chips under the field")
        big.scene.close()
        val small = filterScene(bigView(1), 800)
        val f = small.field()
        val all = assertNotNull(small.node("All")).boundsInRoot
        assertTrue(all.top < f.boundsInRoot.bottom, "1-digit counts at 800 fit beside the field")
        assertTrue(all.left - 18f >= SEARCH_MIN.value)
        small.scene.close()
    }

    @Test
    fun `the filter row's height glides when the chips move under the field, and snaps without motion`() = onEdt {
        for (motion in listOf(true, false)) {
            val view = bigView(1)
            val d = com.programmersbox.scrcpyviewer.ui.settings.helpScene(800, 300) {
                androidx.compose.runtime.CompositionLocalProvider(com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion provides !motion) {
                    androidx.compose.foundation.layout.Column {
                        FilterRow(view, 800.dp, motion = motion)
                        androidx.compose.material3.Text("below the row")
                    }
                }
            }
            d.frames(10)
            val before = assertNotNull(d.node("below the row")).positionInRoot.y
            // 5-digit counts no longer fit beside the field: the chips flip under it.
            view.appRows = bigView(12_000).appRows
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            d.frames(4)
            val mid = assertNotNull(d.node("below the row")).positionInRoot.y
            d.frames(80)
            val settled = assertNotNull(d.node("below the row")).positionInRoot.y
            assertTrue(settled > before, "the row grows: $before then $settled")
            if (motion) {
                assertTrue(mid > before && mid < settled, "strictly between: $before, $mid, $settled")
            } else {
                assertEquals(settled, mid, "without motion the height snaps")
            }
            d.scene.close()
        }
    }
}
