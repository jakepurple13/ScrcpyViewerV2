package com.programmersbox.scrcpyviewer.agent

import dev.nucleusframework.notification.AuthorizationOption
import dev.nucleusframework.notification.NotificationCenter
import dev.nucleusframework.notification.common.NotificationManager
import dev.nucleusframework.notification.common.NotificationResult
import dev.nucleusframework.notification.common.notification
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [Notifier] through Nucleus notifications. On macOS they reach only a packaged app (a `.app` bundle) the user allowed,
 * so a Gradle `run` shows none: test with `runDistributable`. A notice that can't show is logged and dropped.
 */
class NucleusNotifier : Notifier {
    private val prepared = AtomicBoolean()

    override fun prepare() {
        if (!prepared.compareAndSet(false, true)) return
        runCatching {
            // isAvailable is false off macOS and outside a bundle; elsewhere sending needs no permission.
            if (NotificationCenter.isAvailable) {
                NotificationCenter.requestAuthorization(setOf(AuthorizationOption.ALERT, AuthorizationOption.SOUND)) { granted, error ->
                    if (!granted) log.log(System.Logger.Level.INFO, "Notifications not allowed: ${error ?: "the user said no"}")
                }
            }
        }.onFailure { log.log(System.Logger.Level.WARNING, "Couldn't ask to notify", it) }
    }

    // Keep every notice's buttons one set and pass no onDismissed: on macOS, Nucleus re-registers earlier button
    // categories without their actions when a new set (or a dismiss-only category) is added, which would strip the
    // Show window / Take back buttons from notices already shown. [Notifier.ask]'s Don't allow / Allow (a background
    // session's question) is such a second set, so on macOS it still strips them.
    override fun show(notice: Notice): (() -> Unit)? = runCatching {
        if (!NotificationManager.isAvailable()) return null
        val n = notification(notice.title, notice.message, onActivated = notice.onClick) {
            notice.buttons.forEach { b -> button(b.label, b.onClick) }
        }
        when (val result = n.send()) {
            is NotificationResult.Success -> result.handle::dismiss
            is NotificationResult.Failure -> {
                log.log(System.Logger.Level.INFO, "Notification not shown: ${result.reason}")
                null
            }
        }
    }.onFailure { log.log(System.Logger.Level.WARNING, "Notification failed", it) }.getOrNull()

    private companion object {
        val log: System.Logger = System.getLogger("scrcpyviewer.NucleusNotifier")
    }
}
