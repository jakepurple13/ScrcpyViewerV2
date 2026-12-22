package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket

/** A media packet as it arrived, at [atMs] on the computer's clock. */
class KeptPacket(val packet: MediaPacket, val atMs: Long)

/**
 * What a ring holds when asked: the stream's [config] packet (codec parameters, or null for a codec with none) and
 * the [packets] from [startMs] to [endMs]. A video stream always starts on a key frame.
 */
class KeptStream(val config: MediaPacket?, val packets: List<KeptPacket>, val startMs: Long, val endMs: Long)

/**
 * The last [windowMs] of one stream's packets, in memory. For [video], the ring reaches back to the newest key frame
 * at or before the window's start, so a saved file can decode from its first packet, and after a size change (or a
 * new config packet) it starts again at the next key frame, so a file has one size. Audio is trimmed by time alone.
 *
 * Called from the session's reader thread: [push] only adds and trims, under the ring's own lock.
 */
class PacketRing(windowMs: Long, private val video: Boolean) {
    private val lock = Any()
    private val packets = ArrayDeque<KeptPacket>()
    private var windowMs = windowMs

    /** The config the kept packets decode with. */
    private var config: MediaPacket? = null

    /** A config that arrived after a size change, used once the next key frame starts the stream again. */
    private var nextConfig: MediaPacket? = null

    /** Set by a size change or a new config: the next key frame drops everything before it. */
    private var restartAtKey = false

    private var packetBytes = 0L

    /** Bytes held: the packets' payloads and the configs. */
    val bytes: Long
        get() = synchronized(lock) { packetBytes + (config?.data?.size ?: 0) + (nextConfig?.data?.size ?: 0) }

    fun push(p: MediaPacket, atMs: Long) = synchronized(lock) {
        if (p.isConfig) {
            val current = config
            when {
                current == null -> config = p
                // Audio has no key frames to wait for: a changed config applies at once.
                !video -> if (!current.data.contentEquals(p.data)) config = p
                restartAtKey -> nextConfig = p
                !current.data.contentEquals(p.data) -> {
                    nextConfig = p
                    restartAtKey = true
                }
            }
            return@synchronized
        }
        if (video && restartAtKey) {
            // Until the new size's key frame, its delta frames can't decode after the old size's: leave them out.
            if (!p.isKeyFrame) return@synchronized
            packets.clear()
            packetBytes = 0
            nextConfig?.let { config = it }
            nextConfig = null
            restartAtKey = false
        }
        packets.addLast(KeptPacket(p, atMs))
        packetBytes += p.data.size
        trim()
    }

    /** The video size changed: the stream starts again at the next key frame. */
    fun sizeChanged() = synchronized(lock) {
        if (video) restartAtKey = true
    }

    fun setWindow(ms: Long) = synchronized(lock) {
        windowMs = ms
        trim()
    }

    fun clear() = synchronized(lock) {
        packets.clear()
        packetBytes = 0
        config = null
        nextConfig = null
        restartAtKey = false
    }

    /** The kept stream, or null when there is nothing a file could play (no packets, or no key frame yet). */
    fun snapshot(): KeptStream? = synchronized(lock) {
        val list = if (video) packets.dropWhile { !it.packet.isKeyFrame } else packets.toList()
        if (list.isEmpty()) return null
        KeptStream(config, list, list.first().atMs, list.last().atMs)
    }

    private fun trim() {
        val newest = packets.lastOrNull() ?: return
        val cut = newest.atMs - windowMs
        if (!video) {
            while (packets.isNotEmpty() && packets.first().atMs < cut) drop()
            return
        }
        // The newest key frame at or before the cut; everything before it can go. Leading delta frames can't decode.
        // Packets are in time order, so scan only the ones at or before the cut (about one key-frame interval kept).
        var keyAt = -1
        for (i in packets.indices) {
            val k = packets[i]
            if (k.atMs > cut) break
            if (k.packet.isKeyFrame) keyAt = i
        }
        repeat(keyAt.coerceAtLeast(0)) { drop() }
        while (packets.isNotEmpty() && !packets.first().packet.isKeyFrame) drop()
    }

    private fun drop() {
        packetBytes -= packets.removeFirst().packet.data.size
    }
}
