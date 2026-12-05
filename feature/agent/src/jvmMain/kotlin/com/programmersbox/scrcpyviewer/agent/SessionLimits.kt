package com.programmersbox.scrcpyviewer.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One session's call slots: at most [calls] calls run at once, [waits] of them `wait_for_request`. A call past the cap
 * waits for a slot, first come first served, up to [queueMs]; then it gets [run]'s `refused`. A waiting call ends at
 * once when its coroutine is cancelled (the client went away) and never takes a slot.
 */
internal class CallSlots(calls: Int, waits: Int, private val queueMs: Long) {
    private val callSlots = Semaphore(calls)
    private val waitSlots = Semaphore(waits)

    /**
     * [block] in a slot ([wait]: also a wait slot), or [refused] when none freed within [queueMs]. A wait takes its wait
     * slot first, so a queued wait never holds a call slot other calls could use.
     */
    suspend fun <T> run(wait: Boolean, refused: () -> T, block: suspend () -> T): T {
        // The timeout can land after an acquire returned, even after the block's last line: what was taken is
        // tracked here and given back whenever the slots aren't used.
        var gotWait = false
        var gotCall = false
        fun giveBack() {
            if (gotCall) callSlots.release()
            if (gotWait) waitSlots.release()
        }
        val got = try {
            withTimeoutOrNull(queueMs) {
                if (wait) {
                    waitSlots.acquire()
                    gotWait = true
                }
                callSlots.acquire()
                gotCall = true
                true
            }
        } catch (e: CancellationException) {
            giveBack()
            throw e
        }
        if (got == null) {
            giveBack()
            return refused()
        }
        try {
            return block()
        } finally {
            callSlots.release()
            if (wait) waitSlots.release()
        }
    }
}

/**
 * The distinct tool names (MCP client names) one server run serves: at most [max]. A name counts while it has a live
 * session here or, by [elsewhere], a watch list or an Ask me grant in a mirror window; a session of a name that
 * counts always gets in, and a new name gets in only while fewer than [max] count.
 */
internal class ToolNames(private val max: Int, private val elsewhere: () -> Set<String>) {
    private val sessions = HashMap<Any, String>()

    /** Lets [owner] (a session) use [name]; false when [max] other names are in use. */
    @Synchronized
    fun claim(owner: Any, name: String): Boolean {
        val inUse = sessions.values.toSet() + elsewhere()
        if (name !in inUse && inUse.size >= max) return false
        sessions[owner] = name
        return true
    }

    @Synchronized
    fun release(owner: Any) {
        sessions.remove(owner)
    }

    @Synchronized
    fun clear() = sessions.clear()
}
