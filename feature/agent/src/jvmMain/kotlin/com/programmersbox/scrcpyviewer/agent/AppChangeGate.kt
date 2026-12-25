package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [PermissionGate]'s side for changes with no phone ([PermissionGate.allowAppChange]). Grants, refusals and calls under
 * way change together under [lock], so what the user takes back is never given by an answer that crossed it.
 */
internal class AppChangeGate(
    private val settings: () -> AgentSettings,
    private val clock: () -> Long,
    private val questions: AppQuestions,
) {
    private data class Key(val tool: String, val switch: AgentSwitch)

    /** A call that needs the user; [ended] answers it before they do (its tool left, access went off, Don't allow). */
    private class Call(val key: Key) {
        val ended = CompletableDeferred<Gate.Refused>()
    }

    private val lock = Any()
    private val calls = LinkedHashSet<Call>()
    private val grants = HashSet<Key>()

    /** Until when (by [clock]) a tool is refused a switch without asking. */
    private val denied = HashMap<Key, Long>()

    /** One per tool with [calls]: a tool has one question at a time, so it can't fill the queue. */
    private val turns = HashMap<String, Mutex>()

    suspend fun allow(tool: String, switch: AgentSwitch, question: AppQuestion, remember: Boolean, always: Boolean): Gate {
        val call = Call(Key(tool, switch))
        val turn = synchronized(lock) {
            decided(call.key, remember, always)?.let { return it }
            calls += call
            turns.getOrPut(tool) { Mutex() }
        }
        try {
            return coroutineScope {
                val asked = async { turn.withLock { ask(call, question, remember, always) } }
                // The first clause wins when both are ready: an ended call is refused, whatever was answered.
                select {
                    call.ended.onAwait { refused -> asked.cancel(); refused }
                    asked.onAwait { it }
                }
            }
        } finally {
            synchronized(lock) {
                calls -= call
                if (calls.none { it.key.tool == tool }) turns -= tool
            }
        }
    }

    private suspend fun ask(call: Call, question: AppQuestion, remember: Boolean, always: Boolean): Gate {
        // The tool's question before this one may have settled it.
        synchronized(lock) { decided(call.key, remember, always) }?.let { return it }
        val answer = questions.ask(question) { synchronized(lock) { live(call) } }
        return synchronized(lock) { settle(call, answer, grant = remember && !always) }
    }

    /** What needs no question, or null to ask. Under the lock. */
    private fun decided(key: Key, remember: Boolean, always: Boolean): Gate? {
        val now = settings()
        val level = now.level(key.switch)
        return when {
            !now.enabled -> Gate.Refused(PermissionGate.RELEASED)
            level == ChangeLevel.Off -> {
                grants.removeIf { it.switch == key.switch }
                Gate.Refused(AgentToolsImpl.switchOff(key.switch))
            }
            !always && level == ChangeLevel.Allow -> Gate.Allowed
            clock() < (denied[key] ?: 0L) -> Gate.Refused(PermissionGate.appDeniedCopy(key.tool, key.switch))
            remember && !always && key in grants -> Gate.Allowed
            else -> null
        }
    }

    /** Whether an Allow still counts for [call]. Under the lock. */
    private fun live(call: Call): Boolean = !call.ended.isCompleted && settings().let { it.enabled && it.isOn(call.key.switch) }

    private fun settle(call: Call, answer: AgentAnswer, grant: Boolean): Gate = when (answer) {
        AgentAnswer.Denied -> {
            denied[call.key] = clock() + PermissionGate.DENY_MS
            val refused = Gate.Refused(PermissionGate.appDeniedCopy(call.key.tool, call.key.switch))
            // Now, not at their turn: behind the tool's other questions they could outlast the minute and ask again.
            end(refused) { it !== call && it.key == call.key }
            refused
        }
        AgentAnswer.Dismissed -> Gate.Refused(PermissionGate.DISMISSED)
        AgentAnswer.Closed -> Gate.Refused(if (live(call)) PermissionGate.NO_ANSWER else PermissionGate.RELEASED)
        // These questions offer no Always allow: it is an Allow for this once.
        AgentAnswer.Allowed, AgentAnswer.AlwaysAllowed -> if (live(call)) {
            // Set to Allow while the question was open, it needs no grant.
            if (grant && answer == AgentAnswer.Allowed && settings().level(call.key.switch) == ChangeLevel.Ask) grants += call.key
            Gate.Allowed
        } else {
            Gate.Refused(PermissionGate.RELEASED)
        }
    }

    private fun end(why: Gate.Refused, which: (Call) -> Boolean) = calls.filter(which).forEach { it.ended.complete(why) }

    /** The grants and open calls of the keys in [which] end; Don't allow's minutes stay, so reconnecting skips none. */
    private fun release(which: (Key) -> Boolean) = synchronized(lock) {
        grants.removeIf(which)
        end(Gate.Refused(PermissionGate.RELEASED)) { which(it.key) }
    }

    fun toolLeft(tool: String) = release { it.tool == tool }

    fun accessOff() = release { true }

    /** A switch on Allow needs no grants, so they end too: back on Ask, the user wants to be asked. */
    fun settingsChanged(now: AgentSettings) = synchronized(lock) {
        release { !now.enabled || !now.isOn(it.switch) }
        grants.removeIf { now.level(it.switch) == ChangeLevel.Allow }
        Unit
    }
}

/**
 * Tells [gate] about every change of [settings], in the thread that made it: a switch turned Off and on again at once
 * still ends its grants, where a collector on another thread could see only the last value.
 */
fun CoroutineScope.followAgentSettings(settings: Flow<AgentSettings>, gate: PermissionGate): Job =
    launch(Dispatchers.Unconfined) { settings.collect(gate::settingsChanged) }
