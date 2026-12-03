package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.bool
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.BadArgs
import kotlinx.serialization.Serializable

@Serializable
data class AppListDto(val packages: List<String>, val note: String? = null)

private const val MAX_PACKAGES = 500

/** `list_apps` and `app_info`: what is installed on a phone, and one app's version and permissions. */
internal fun AgentToolsImpl.appTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "list_apps",
        "Lists the package names installed on a phone, sorted. By default only apps the user installed " +
            "(third_party_only); pass false to include system apps. filter keeps names containing it " +
            "(case-insensitive). At most $MAX_PACKAGES come back.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "filter" to str("Only package names containing this (case-insensitive)."),
            "third_party_only" to bool("Only apps the user installed (default true); false adds system apps."),
        ),
        readOnly = true, switch = AgentSwitch.AppsList,
    ) {
        val serial = phoneSerial()
        val thirdParty = bool("third_party_only") ?: true
        val filter = string("filter")
        val raw = phone.adb.shell(serial, if (thirdParty) "cmd package list packages -3" else "cmd package list packages")
        val all = raw.lineSequence().map { it.trim().removePrefix("package:") }
            .filter { it.isNotEmpty() && !it.contains(' ') }
            .filter { filter == null || it.contains(filter, ignoreCase = true) }
            .sorted().toList()
        val note = if (all.size > MAX_PACKAGES) "Showing $MAX_PACKAGES of ${all.size} packages. Use filter to narrow the list." else null
        ok(AppListDto(all.take(MAX_PACKAGES), note), "$serial · ${minOf(all.size, MAX_PACKAGES)} apps")
    }
    reg.tool(
        "app_info",
        "Reads one installed app: version name and code, first install and last update times, whether it is " +
            "debuggable or a system app, and each permission it asks for with whether it is granted.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "package" to str("The app's package name, e.g. com.example.app."),
            required = listOf("package"),
        ),
        readOnly = true, switch = AgentSwitch.AppsList,
    ) {
        val pkg = string("package")?.takeIf { AgentToolsImpl.PACKAGE.matches(it) }
            ?: throw BadArgs("package must be an Android package name like com.example.app.")
        val serial = phoneSerial()
        val info = parseAppInfo(phone.adb.shell(serial, "dumpsys package $pkg"), pkg)
            ?: throw BadArgs("$pkg isn't installed on $serial.")
        ok(info, "$serial · $pkg")
    }
}
