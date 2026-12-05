package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.PACKAGE
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.bool
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.serialOr
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.files.shellQuote

private const val MAX_URL = 2000
private const val CHIP_URL = 60
/** Link schemes that run code or reach into the phone's files rather than open a page or an app. */
private val BLOCKED_SCHEMES = listOf("javascript:", "intent:", "file:", "content:")

/** Permissions `pm grant` would give an app that declares them, letting it read or change the whole phone. */
private val DEVELOPMENT_PERMISSIONS = listOf(
    "android.permission.WRITE_SECURE_SETTINGS",
    "android.permission.READ_LOGS",
    "android.permission.DUMP",
    "android.permission.PACKAGE_USAGE_STATS",
    "android.permission.INTERACT_ACROSS_USERS",
)
private val PERMISSION = Regex("""^[A-Za-z0-9_.]+$""")

private const val PACKAGE_HELP = "The app's package name, like com.example.shop (see list_apps)."

/** `launch_app`, `stop_app`, `clear_app_data`, `set_permission` and `open_link`: change what apps do on the phone. */
internal fun AgentToolsImpl.appControlTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "launch_app",
        "Opens an app on the phone by its launcher screen, as tapping its icon would.",
        schema(AgentToolsImpl.SERIAL to serialProp, "package" to str(PACKAGE_HELP), required = listOf("package")),
        readOnly = false, switch = AgentSwitch.AppControl,
    ) {
        val pkg = appPackage()
        val serial = change(AgentSwitch.AppControl, "open $pkg").serialOr { return@tool it }
        val (out, exit) = runWithExit(serial, "monkey -p ${shellQuote(pkg)} -c android.intent.category.LAUNCHER 1")
        when {
            "No activities found" in out -> Reply.Error("$pkg has no launcher screen.", "$serial · no launcher screen")
            exit != 0 -> failed("Couldn't open $pkg", out, exit, serial)
            else -> Reply.Ok("Opened $pkg.", "$serial · opened $pkg")
        }
    }

    reg.tool(
        "stop_app",
        "Force-stops an app on the phone: it stops running and its background work and alarms are cancelled. Its data stays.",
        schema(AgentToolsImpl.SERIAL to serialProp, "package" to str(PACKAGE_HELP), required = listOf("package")),
        readOnly = false, switch = AgentSwitch.AppControl,
    ) {
        val pkg = appPackage()
        companionRefused(pkg)?.let { return@tool it }
        val serial = change(AgentSwitch.AppControl, "stop $pkg").serialOr { return@tool it }
        val (out, exit) = runWithExit(serial, "am force-stop ${shellQuote(pkg)}")
        if (exit != 0) failed("Couldn't stop $pkg", out, exit, serial) else Reply.Ok("Stopped $pkg.", "$serial · stopped $pkg")
    }

    reg.tool(
        "clear_app_data",
        "Deletes all of an app's data on the phone (accounts, settings, databases, files, cache), as Clear storage does. " +
            "It can't be undone.",
        schema(AgentToolsImpl.SERIAL to serialProp, "package" to str(PACKAGE_HELP), required = listOf("package")),
        readOnly = false, switch = AgentSwitch.AppControl,
    ) {
        val pkg = appPackage()
        companionRefused(pkg)?.let { return@tool it }
        val serial = change(AgentSwitch.AppControl, "delete the data of $pkg").serialOr { return@tool it }
        val (out, exit) = runWithExit(serial, "pm clear ${shellQuote(pkg)}")
        if (exit == 0 && out.trim().endsWith("Success")) {
            Reply.Ok("$pkg's data was deleted.", "$serial · cleared $pkg")
        } else {
            failed("$pkg's data wasn't deleted", out, exit, serial)
        }
    }

    reg.tool(
        "set_permission",
        "Grants or revokes a runtime permission of an app on the phone, like android.permission.CAMERA. Only runtime " +
            "(dangerous) permissions can be changed; others (INTERNET and similar) are refused. pm grant can also grant " +
            "development permissions an app declares (like WRITE_SECURE_SETTINGS); the strongest of those " +
            "(${DEVELOPMENT_PERMISSIONS.joinToString { it.substringAfterLast('.') }}) are refused here.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "package" to str(PACKAGE_HELP),
            "permission" to str("The permission's full name, like android.permission.CAMERA."),
            "granted" to bool("true to grant it, false to revoke it."),
            required = listOf("package", "permission", "granted"),
        ),
        readOnly = false, switch = AgentSwitch.AppControl,
    ) {
        val pkg = appPackage()
        val permission = string("permission")?.takeIf { PERMISSION.matches(it) }
            ?: throw BadArgs("Pass permission: a name like android.permission.CAMERA (letters, digits, dots and underscores).")
        val granted = bool("granted") ?: throw BadArgs("Pass granted: true to grant the permission, false to revoke it.")
        companionRefused(pkg)?.let { return@tool it }
        if (permission in DEVELOPMENT_PERMISSIONS) {
            return@tool Reply.Refused("$permission is a development permission; grant it from a computer shell yourself if you mean to.")
        }
        val verb = if (granted) "grant" else "revoke"
        val serial = change(AgentSwitch.AppControl, "$verb $permission for $pkg").serialOr { return@tool it }
        val (out, exit) = runWithExit(serial, "pm $verb ${shellQuote(pkg)} ${shellQuote(permission)}")
        when {
            exit == 0 -> Reply.Ok(
                "${if (granted) "Granted" else "Revoked"} $permission ${if (granted) "to" else "for"} $pkg.",
                "$serial · ${verb}ed $permission",
            )
            "changeable permission type" in out || "not a changeable" in out || "not a runtime permission" in out ->
                Reply.Error(
                    "Couldn't $verb $permission: only runtime permissions can be changed, and this one isn't ($pkg may not " +
                        "declare it, or it is granted at install).",
                    "$serial · not a runtime permission",
                )
            else -> failed("Couldn't $verb $permission", out, exit, serial)
        }
    }

    reg.tool(
        "open_link",
        "Opens a link on the phone with whatever app handles it: a web page, a deep link (myapp://item/3) or a " +
            "tel:/mailto: address. At most $MAX_URL characters, no spaces. javascript:, intent:, file: and content: " +
            "links are refused.",
        schema(AgentToolsImpl.SERIAL to serialProp, "url" to str("The link to open."), required = listOf("url")),
        readOnly = false, switch = AgentSwitch.AppControl,
    ) {
        val url = string("url")?.takeIf { it.isNotEmpty() } ?: throw BadArgs("Pass url: the link to open.")
        if (url.length > MAX_URL) throw BadArgs("url is at most $MAX_URL characters.")
        if (url.any { it.isWhitespace() || it.isISOControl() }) {
            throw BadArgs("url can't hold spaces or control characters: encode them (a space is %20).")
        }
        if (BLOCKED_SCHEMES.any { url.startsWith(it, ignoreCase = true) }) {
            throw BadArgs("open_link doesn't open javascript:, intent:, file: and content: links.")
        }
        val serial = change(AgentSwitch.AppControl, "open ${url.take(CHIP_URL)}").serialOr { return@tool it }
        val (out, exit) = runWithExit(serial, "am start -a android.intent.action.VIEW -d ${shellQuote(url)}")
        when {
            "unable to resolve Intent" in out || "No Activity found" in out ->
                Reply.Error("Nothing on the phone opens that link.", "$serial · no app opens it")
            exit != 0 || out.lineSequence().any { it.startsWith("Error") } -> failed("Couldn't open the link", out, exit, serial)
            else -> Reply.Ok("Opened the link.", "$serial · opened a link")
        }
    }
}

/** Refuses [pkg] when it is Scrcpy Vwr's own companion app; null for any other app. */
private fun companionRefused(pkg: String): Reply? =
    if (pkg == COMPANION_PACKAGE) Reply.Refused("Scrcpy Vwr Capture is part of Scrcpy Vwr; change it from the app instead.") else null

/** The `package` argument, checked as an Android package name. */
private fun AgentToolsImpl.Call.appPackage(): String =
    string("package")?.takeIf { PACKAGE.matches(it) }
        ?: throw BadArgs("Pass package: an Android package name like com.example.shop. See list_apps.")
