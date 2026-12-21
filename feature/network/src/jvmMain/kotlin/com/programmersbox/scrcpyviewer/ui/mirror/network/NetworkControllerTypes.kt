package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.runtime.getValue
import com.programmersbox.scrcpyviewer.agent.AGENT_CAPTURE_PHRASE
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.CompanionMismatch
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import java.net.InetAddress

/**
 * The pseudo-package of full-tunnel flows the phone couldn't tie to an app (uid -1; the exchange keeps the reason in
 * [Exchange.uidReason]). Not a valid Android package name, so it never clashes with one.
 */
const val UNKNOWN_APP = ":unknown"

/** [UNKNOWN_APP]'s label in the app filter. */
const val UNKNOWN_APP_LABEL = "Unknown app (one of your watched apps)"

/**
 * All apps mode's pseudo-package for flows without an owner (uid -1): any app on the phone, so never shown in Picked
 * apps views. The exchange keeps its [Exchange.uidReason].
 */
const val UNKNOWN_ANY = ":unknown-any"

/** [UNKNOWN_ANY]'s label in the app filter. */
const val UNKNOWN_ANY_LABEL = "Unknown app"

/** Prefix of the pseudo-package of a uid with no known package: `uid:<n>`, labelled "Android uid <n>". */
const val UID_PREFIX = "uid:"

/** The pseudo-package of [uid] when no package is known for it. */
fun uidPackage(uid: Int): String = "$UID_PREFIX$uid"

/** One app with stored exchanges: its package, label, how many it has and whether it is a system app. */
data class AppSeen(val pkg: String, val label: String, val count: Int, val system: Boolean)

/**
 * One stored exchange as an AI agent reads it: a copy of the store entry, never the entry itself. [pkgs] are the
 * packages it is stored under, [seq] its place in the store (counts up for the controller's life), and [bodyDropped]
 * says its bodies were let go to save memory.
 */
data class StoredExchange(val exchange: Exchange, val pkgs: Set<String>, val seq: Long, val bodyDropped: Boolean)

/** The capture as an AI agent sees it, read in one step on the controller's dispatcher ([NetworkController.agentState]). */
data class AgentCaptureState(
    val session: SessionState,
    val starting: Boolean,
    val mode: CaptureMode,
    val watched: Set<String>,
    val agentApps: Map<String, Set<String>>,
    val companion: CompanionStatus?,
    val companionMismatch: CompanionMismatch?,
    val tunnelAvailable: Boolean,
    val privateDnsStrict: Boolean,
    val unattributed: Int,
    val userStarted: Boolean,
    val appsSeen: List<AppSeen>,
    val droppedBodies: Int,
    /** The other VPN's name while the start waits for the user to confirm turning it off ([NetConfirm.OtherVpn]). */
    val otherVpn: String? = null,
    /** The tools holding All apps ([NetworkController.setAgentMode]). */
    val holdingAll: Set<String> = emptySet(),
    /** The mode the user chose; [mode] differs from it while a tool holds All apps. */
    val userMode: CaptureMode = CaptureMode.Picked,
)

/**
 * What an agent's clear did ([NetworkController.clearAgentRows]): [removed] exchanges deleted; [kept] when some of the
 * agent's rows stayed because something else watches their app; [lastId] the newest stored id after it.
 */
data class AgentClear(val removed: Int, val kept: Boolean, val lastId: Long)

/**
 * A question the Network tab asks before going on: the dialog's [title], [message], optional [bullets] under it, and
 * the confirm button ([action]).
 */
sealed interface NetConfirm {
    val title: String
    val message: String
    val action: String
    val bullets: List<String> get() = emptyList()

    /** The dismiss button's label. */
    val dismiss: String get() = "Cancel"

    /**
     * Switching to All apps: every app's traffic goes through this computer. Asked on each switch. [tool] (its friendly
     * name) when an AI agent asks: the question names it, and dismissing is Don't allow (a minute's refusal).
     */
    data class WholePhone(val device: String, val tool: String? = null) : NetConfirm {
        override val title: String get() = if (tool != null) "Let $tool watch every app?" else "Watch every app?"
        override val message: String
            get() = "Every app on $device sends its traffic through this computer while watching."
        override val bullets: List<String>
            get() = listOf(
                "If Scrcpy Vwr closes or the cable comes out, apps reconnect within 5 seconds.",
                "Banking and other pinned apps show host names only.",
                "Nothing leaves this computer.",
            )
        override val action: String get() = "Watch all apps"
        override val dismiss: String get() = if (tool != null) "Don't allow" else "Cancel"
    }

    /** Another app's VPN is on; capture would turn it off for the whole phone. */
    data class OtherVpn(val name: String) : NetConfirm {
        override val title: String get() = "Turn off $name's VPN?"
        override val message: String
            get() = "$name is using the phone's VPN. Starting capture turns it off for the whole phone."
        override val action: String get() = "Start watching"
    }

    /**
     * An AI agent ([tool], its friendly name) asks to change something on [device] under "Ask me": to [verb] ("start
     * watching", "tap", "watch every app"), on [app] when it names one. [phrase] names the kind of change in the title
     * ("tap and type": "Let Claude Code tap and type on Pixel 8?"); capture's keeps "Let <tool> control capture?".
     * Allow lets it make every change switched on, in this mirror window until it closes; an [everyTime] question
     * (a quick action marked confirm) allows this one change only.
     */
    data class AgentControl(
        val tool: String,
        val verb: String,
        val app: String?,
        val device: String,
        val phrase: String = CAPTURE_PHRASE,
        val everyTime: Boolean = false,
    ) : NetConfirm {
        /** Asking for All apps ([WHOLE_PHONE_VERB]): the prompt names the whole phone and carries its warnings. */
        val wholePhone: Boolean get() = verb == WHOLE_PHONE_VERB

        /**
         * Offers "Always allow", which also sets the tool to Allow in Settings › AI. Not for the whole phone (its own
         * switch, asked on purpose) or an [everyTime] question (the user asked to be asked).
         */
        val alwaysAllow: Boolean get() = !everyTime && !wholePhone

        override val title: String
            get() = when {
                wholePhone -> "Let $tool watch the whole phone?"
                phrase == CAPTURE_PHRASE -> "Let $tool control capture?"
                else -> "Let $tool ${phraseOn(phrase, device)}?"
            }
        override val message: String
            get() = "$tool wants to $verb${app?.let { " $it" } ?: ""} on $device. " +
                (if (wholePhone) WholePhone(device).message + " " else "") +
                if (everyTime) EVERY_TIME else "Allow lets it make any change you've switched on in Settings › AI until this window closes."
        override val bullets: List<String> get() = if (wholePhone) WholePhone(device).bullets else emptyList()
        override val action: String get() = "Allow"
        override val dismiss: String get() = "Don't allow"

        companion object {
            /** The action of an agent asking for All apps: its one prompt covers control and the whole phone. */
            const val WHOLE_PHONE_VERB = "watch every app"

            /** The title phrase of capture's changes: "Let <tool> control capture?". */
            const val CAPTURE_PHRASE = AGENT_CAPTURE_PHRASE

            /** The body's last sentence when the question is asked for each change. */
            const val EVERY_TIME = "You're asked each time for this one, even after Allow."

            /**
             * [phrase] then [device]: "tap and type on Pixel 8". "copy files to" and "change settings on" carry their
             * own word before the device.
             */
            fun phraseOn(phrase: String, device: String): String =
                if (phrase.endsWith(" on") || phrase.endsWith(" to") || phrase == com.programmersbox.scrcpyviewer.agent.AGENT_THROTTLE_PHRASE) {
                    "$phrase $device"
                } else {
                    "$phrase on $device"
                }
        }
    }

    data object Uninstall : NetConfirm {
        override val title: String = "Uninstall the companion app?"
        override val message: String =
            "Capture stops, the certificate is removed, and Scrcpy Vwr Capture is uninstalled from this phone. On a " +
                "phone without root, remove the user certificate by hand in Settings (Encryption & credentials, User " +
                "credentials). You can install it again any time from this tab."
        override val action: String = "Uninstall"
    }

    /** The user asked to replace the installed companion with this app's (a release that doesn't match). */
    data object ReinstallToMatch : NetConfirm {
        override val title: String = "Reinstall the companion app?"
        override val message: String =
            "Scrcpy Vwr Capture is uninstalled from this phone and this Scrcpy Vwr's version installed in its place. " +
                "Its VPN permission and the HTTPS certificate are lost; you may need to install the certificate again."
        override val action: String = "Reinstall"
    }

    /** The installed companion was signed with another key, so it must be removed before the bundled one installs. */
    data object Reinstall : NetConfirm {
        override val title: String = "Reinstall the companion app?"
        override val message: String =
            "The companion on the phone was signed with another key, so it must be uninstalled and installed again. " +
                "Its VPN permission and the HTTPS certificate are lost; you may need to install the certificate again."
        override val action: String = "Reinstall"
    }
}

/**
 * Why a capture ended, for `network_capture_stopped` (sent snake_case). [Autostart]: the auto-start switch stopped it
 * because no tab or window was watching. [Agent]: the last AI agent let go of a capture agents started.
 */
enum class StopReason { User, WindowClosed, AppQuit, Disconnected, Phone, Error, Autostart, Agent }

/** This computer's name as the companion shows it ("Studio", not "Studio.local"). */
internal fun localComputerName(): String = try {
    InetAddress.getLocalHost().hostName.removeSuffix(".local")
} catch (_: Exception) {
    "this computer"
}

/**
 * True for a strict Private DNS label ("strict:<host>", the phone set to a specific provider): its lookups are DNS over
 * TLS to that provider, which no tunnel can turn back into port 53. "automatic" falls back to plain DNS while
 * capturing, so it is not strict; "off" and an unknown mode (null) aren't either.
 */
internal fun privateDnsStrict(label: String?): Boolean = label?.startsWith("strict:") == true
