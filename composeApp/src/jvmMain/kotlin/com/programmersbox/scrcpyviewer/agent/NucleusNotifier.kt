package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.Os
import dev.nucleusframework.notification.ActionOption
import dev.nucleusframework.notification.AuthorizationOption
import dev.nucleusframework.notification.CategoryOption
import dev.nucleusframework.notification.NotificationAction
import dev.nucleusframework.notification.NotificationCategory
import dev.nucleusframework.notification.NotificationCenter
import dev.nucleusframework.notification.common.NotificationManager
import dev.nucleusframework.notification.common.NotificationResult
import dev.nucleusframework.notification.common.notification
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The macOS categories Nucleus's dispatcher makes, one per button set in the order the run first sent it: id
 * `ncm_<index>` (`"ncm_${categoryCache.size}"`), actions `btn_<i>` titled by the set, FOREGROUND, and
 * CUSTOM_DISMISS_ACTION. No notice passes `onDismissed`, so the dispatcher's `ncm_dismiss` category never exists.
 */
internal fun macCategories(order: List<List<String>>): Set<NotificationCategory> = order.mapIndexed { i, titles ->
    NotificationCategory(
        identifier = "ncm_$i",
        actions = titles.mapIndexed { j, title -> NotificationAction("btn_$j", title, setOf(ActionOption.FOREGROUND)) },
        options = setOf(CategoryOption.CUSTOM_DISMISS_ACTION),
    )
}.toCollection(LinkedHashSet())

/**
 * The button sets (by titles) in the order the dispatcher first saw them, which is its category numbering. [send] holds
 * one lock across the send and the restore, so two threads can't be recorded in a different order than the dispatcher
 * numbered them. A set counts only once its send returned: a send that throws may never have reached the dispatcher's
 * cache. The dispatcher's cache key is the titles joined with `|` and truncated to 30 chars, so two sets with the same
 * first 30 chars would collide there.
 */
internal class ButtonSetLedger(private val restore: (List<List<String>>) -> Unit) {
    private val sets = mutableListOf<List<String>>()

    fun <T> send(titles: List<String>, send: () -> T): T = synchronized(sets) {
        val result = send()
        if (titles.isNotEmpty() && titles !in sets) {
            sets.add(titles)
            restore(sets.toList())
        }
        result
    }
}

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

    private val ledger = ButtonSetLedger { order ->
        if (Os.isMac) {
            runCatching { NotificationCenter.setNotificationCategories(macCategories(order)) }
                .onFailure { log.log(System.Logger.Level.WARNING, "Couldn't restore notification buttons", it) }
        }
    }

    // Pass no onDismissed: that adds a dismiss-only category. On macOS, Nucleus re-registers earlier button categories
    // without their actions whenever a new set is added, so after a send with a new set we put every set's actions
    // back (see docs/nucleus-notification-categories-issue.md). [Notifier.ask] goes through here too.
    override fun show(notice: Notice): (() -> Unit)? = runCatching {
        if (!NotificationManager.isAvailable()) return null
        val n = notification(notice.title, notice.message, onActivated = notice.onClick) {
            notice.buttons.forEach { b -> button(b.label, b.onClick) }
        }
        val result = ledger.send(notice.buttons.map { it.label }) { n.send() }
        when (result) {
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
