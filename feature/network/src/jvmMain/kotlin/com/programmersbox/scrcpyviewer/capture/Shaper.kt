package com.programmersbox.scrcpyviewer.capture

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicLong

/** Which way data goes: to the app (down) or to the internet (up). */
enum class Direction { Down, Up }

/**
 * One phone's network condition, applied in the desktop relay. Blocking: relays call it on their own (virtual)
 * threads before they pass data on. At Normal every call returns at once and adds nothing.
 *
 * Bandwidth is one bucket per direction shared by all of the phone's flows. Every wait sleeps in slices of at most
 * [SLICE_MS] and stops when the condition changes, so a new condition reaches open flows from their next chunk.
 */
class Shaper(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val random: () -> Double = { ThreadLocalRandom.current().nextDouble() },
) {
    private val generation = AtomicLong()
    private val open = ConcurrentHashMap.newKeySet<AutoCloseable>()
    private val down = Bucket()
    private val up = Bucket()

    @Volatile private var current: NetworkCondition = NetworkCondition.Normal

    /** The condition; setting it resets the buckets, wakes every wait and, for Offline, closes the open flows. */
    var condition: NetworkCondition
        get() = current
        set(value) {
            current = value
            down.reset()
            up.reset()
            generation.incrementAndGet()
            if (value.isOffline) open.toList().forEach { runCatching { it.close() } }
        }

    /** Not Normal. */
    val active: Boolean get() = !current.isNormal

    /** Offline: new flows are refused at once. */
    fun refuseNew(): Boolean = current.isOffline

    /** A new flow's handle. */
    fun flow(): FlowShape = FlowShape()

    /**
     * Before passing one datagram of [bytes] the [dir] way: false to drop it (Offline, or lost), else after its
     * bucket wait and half the latency.
     */
    fun datagram(dir: Direction, bytes: Int): Boolean {
        val gen = generation.get()
        val delay = datagramDelay(dir, bytes)
        if (delay < 0) return false
        wait(delay, gen)
        return true
    }

    /**
     * How long one datagram of [bytes] the [dir] way must wait (its bucket time and half the latency), without
     * waiting: -1 to drop it (Offline, or lost). Relays schedule the send rather than sleep, so datagrams read one
     * after another wait at the same time.
     */
    fun datagramDelay(dir: Direction, bytes: Int): Long {
        val c = current
        if (c.isNormal) return 0
        if (c.isOffline || lost(c)) return -1
        return bucket(dir).reserve(bytes, rate(c, dir)) + c.latencyMs / 2L
    }

    /**
     * Lost: [NetworkCondition.lossPercent] of every [CHUNK] bytes, so many small reads or writes lose no more than
     * one big one. A datagram counts as a whole chunk.
     */
    private fun lost(c: NetworkCondition, bytes: Int = CHUNK) =
        c.lossPercent > 0 && random() < c.lossPercent / 100.0 * minOf(1.0, bytes.toDouble() / CHUNK)

    private fun bucket(dir: Direction) = if (dir == Direction.Down) down else up

    private fun rate(c: NetworkCondition, dir: Direction): Int? = if (dir == Direction.Down) c.downKbps else c.upKbps

    /** Sleeps [ms] in slices, stopping early when the condition changes from [gen]; answers the time slept. */
    private fun wait(ms: Long, gen: Long): Long {
        if (ms <= 0) return 0
        val start = clock()
        var left = ms
        while (left > 0 && generation.get() == gen) {
            sleep(minOf(left, SLICE_MS))
            left = ms - (clock() - start)
        }
        return clock() - start
    }

    /** A token bucket as a "free from" time: each send books its time at the rate, after the ones before it. */
    private inner class Bucket {
        private var freeAt = 0L

        @Synchronized fun reset() {
            freeAt = 0
        }

        /** Books [bytes] at [kbps] (null: no limit); answers how long until they may go. */
        @Synchronized fun reserve(bytes: Int, kbps: Int?): Long {
            if (kbps == null) return 0
            val now = clock()
            val bytesPerMs = kbps / 8.0
            freeAt = maxOf(now, freeAt) + (bytes / bytesPerMs).toLong()
            return freeAt - now
        }
    }

    /** One flow: its connect delay, its chunks' waits and loss stalls, and the time all of that added. */
    inner class FlowShape internal constructor() : AutoCloseable {
        private val added = AtomicLong()
        private val claimed = java.util.concurrent.atomic.AtomicBoolean()
        private val lastAt = LongArray(Direction.entries.size) { Long.MIN_VALUE }
        @Volatile private var stalls = 0
        private val tracked = mutableListOf<AutoCloseable>()

        /** Time this flow was held, in ms. */
        val addedMs: Long get() = added.get()

        /**
         * Where an exchange starts counting this flow's [addedMs]: 0 for the flow's first exchange, so its connect
         * delay counts; the time so far for an exchange that reuses the flow (a kept-alive connection).
         */
        fun claimBase(): Long = if (claimed.compareAndSet(false, true)) 0 else added.get()

        /** Before the upstream connect counts as done: the condition's latency. */
        fun connect() {
            val gen = generation.get()
            val c = current
            if (c.isNormal || c.isOffline) return
            val held = wait(c.latencyMs.toLong(), gen)
            added.addAndGet(held)
        }

        /** Before passing [bytes] to the app; false when the flow must reset (loss stalled it three times running). */
        fun down(bytes: Int): Boolean = chunk(Direction.Down, bytes)

        /** Before passing [bytes] to the internet; false when the flow must reset. */
        fun up(bytes: Int): Boolean = chunk(Direction.Up, bytes)

        private fun chunk(dir: Direction, bytes: Int): Boolean {
            var left = bytes
            while (left > 0) {
                val n = minOf(left, CHUNK)
                if (!piece(dir, n)) return false
                left -= n
            }
            return true
        }

        private fun piece(dir: Direction, bytes: Int): Boolean {
            // The generation before the condition: a change between the two reads cuts this piece's waits short.
            val gen = generation.get()
            val c = current
            if (c.isNormal) return true
            // Offline passes nothing, even on a flow that connected just before (closing it may still be on its way).
            if (c.isOffline) return false
            var held = 0L
            // Half the latency for the first data after a pause in this direction (a new request or answer).
            val now = clock()
            val last = lastAt[dir.ordinal]
            if (last == Long.MIN_VALUE || now - last > c.latencyMs) held += wait(c.latencyMs / 2L, gen)
            if (lost(c, bytes)) {
                held += wait(RETRANSMIT_MS + c.latencyMs, gen)
                stalls++
                if (c.lossPercent >= RESET_LOSS && stalls >= RESET_STALLS) {
                    added.addAndGet(held)
                    return false
                }
            } else {
                stalls = 0
            }
            held += wait(bucket(dir).reserve(bytes, rate(c, dir)), gen)
            lastAt[dir.ordinal] = clock()
            added.addAndGet(held)
            return true
        }

        /** Closes [c] when the phone goes Offline, until this flow closes. */
        fun track(c: AutoCloseable) {
            synchronized(tracked) { tracked += c }
            open += c
        }

        override fun close() {
            synchronized(tracked) {
                tracked.forEach { open -= it }
                tracked.clear()
            }
        }
    }

    companion object {
        const val SLICE_MS = 50L
        const val CHUNK = 16 * 1024
        const val RETRANSMIT_MS = 200L
        const val RESET_LOSS = 5
        const val RESET_STALLS = 3
    }
}
