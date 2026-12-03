package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * A [RemoteTransport] inside one process, for tests: no network, ids are SHA-256 of the secret. [cut] makes two
 * peers silently stop hearing each other, like a phone losing signal, without closing anything.
 */
class InMemoryTransport : RemoteTransport {
    private val endpoints = ConcurrentHashMap<PeerId, Endpoint>()
    private val cuts = ConcurrentHashMap.newKeySet<Set<PeerId>>()

    override fun peerIdOf(identity: SecretIdentity): PeerId =
        PeerId(MessageDigest.getInstance("SHA-256").digest(identity.bytes).joinToString("") { "%02x".format(it) })

    override suspend fun bind(identity: SecretIdentity, relay: RelayConfig, alpn: String): RemoteEndpoint {
        val ep = Endpoint(peerIdOf(identity), alpn)
        check(endpoints.putIfAbsent(ep.id, ep) == null) { "${ep.id.short()} is already bound" }
        return ep
    }

    /** From now on, nothing written between [a] and [b] arrives, in either direction. */
    fun cut(a: PeerId, b: PeerId) {
        cuts += setOf(a, b)
    }

    private fun isCut(a: PeerId, b: PeerId) = setOf(a, b) in cuts

    private inner class Endpoint(override val id: PeerId, val alpn: String) : RemoteEndpoint {
        private val incomingLinks = Channel<RemoteLink>(Channel.UNLIMITED)
        private val links = ConcurrentHashMap.newKeySet<Link>()
        @Volatile private var closed = false

        override fun addressHints(): List<String> = emptyList()

        override suspend fun connect(peer: PeerId, hints: List<String>, alpn: String?): RemoteLink {
            if (closed) throw IOException("endpoint closed")
            val wanted = alpn ?: this.alpn
            val target = endpoints[peer] ?: throw IOException("no endpoint ${peer.short()}")
            if (target.alpn != wanted) throw IOException("${peer.short()} doesn't speak $wanted")
            val (mine, theirs) = linkPair(this, target)
            if (!target.deliver(theirs)) throw IOException("${peer.short()} closed")
            return mine
        }

        fun deliver(link: Link): Boolean {
            if (closed) return false
            links += link
            return incomingLinks.trySend(link).isSuccess
        }

        fun track(link: Link) {
            links += link
        }

        override fun incoming(): Flow<RemoteLink> = incomingLinks.receiveAsFlow()

        override fun close() {
            closed = true
            endpoints.remove(id, this)
            incomingLinks.close()
            links.forEach { it.close("endpoint closed") }
        }
    }

    private inner class Link(
        val local: Endpoint,
        override val peer: PeerId,
    ) : RemoteLink {
        lateinit var other: Link
        private val accepted = Channel<RemoteStream>(Channel.UNLIMITED)
        private val streams = ConcurrentHashMap.newKeySet<Stream>()
        private val closedReason = CompletableDeferred<String>()
        override val path: StateFlow<LinkPath> = MutableStateFlow(LinkPath.Direct)

        override suspend fun openStream(): RemoteStream {
            if (closedReason.isCompleted) throw IOException("link closed")
            val toPeer = BytePipe { isCut(local.id, peer) }
            val fromPeer = BytePipe { isCut(local.id, peer) }
            val mine = Stream(fromPeer, toPeer).also { streams += it }
            val theirs = Stream(toPeer, fromPeer).also { other.streams += it }
            if (!other.accepted.trySend(theirs).isSuccess) throw IOException("link closed")
            return mine
        }

        override suspend fun acceptStream(): RemoteStream? = accepted.receiveCatching().getOrNull()

        override suspend fun awaitClosed(): String = closedReason.await()

        override fun close(reason: String) {
            if (!closedReason.complete(reason)) return
            other.closedByPeer(reason)
            shutDown()
        }

        private fun closedByPeer(reason: String) {
            if (closedReason.complete("closed by peer: $reason")) shutDown()
        }

        private fun shutDown() {
            accepted.close()
            streams.forEach { it.reset() }
        }

        override fun toString() = "Link(${local.id.short()} -> ${peer.short()})"
    }

    private fun linkPair(a: Endpoint, b: Endpoint): Pair<Link, Link> {
        val ab = Link(a, b.id)
        val ba = Link(b, a.id)
        ab.other = ba
        ba.other = ab
        a.track(ab)
        return ab to ba
    }

    private class Stream(private val inPipe: BytePipe, private val outPipe: BytePipe) : RemoteStream {
        override val input: InputStream = inPipe.reader
        override val output: OutputStream = outPipe.writer
        override fun close() {
            inPipe.closeRead()
            outPipe.closeWrite()
        }

        /** The link went away: pending and future reads and writes fail, as a QUIC reset does. */
        fun reset() {
            inPipe.reset()
            outPipe.reset()
        }
    }

    /** A bounded one-way byte pipe (64 KiB) that works across any threads, unlike PipedInputStream. */
    private class BytePipe(private val dropping: () -> Boolean) {
        private val lock = ReentrantLock()
        private val changed = lock.newCondition()
        private val buf = ArrayDeque<Byte>()
        private var writeClosed = false
        private var readClosed = false
        private var resetByLink = false
        private val capacity = 64 * 1024

        fun closeWrite() = lock.withLock { writeClosed = true; changed.signalAll() }
        fun closeRead() = lock.withLock { readClosed = true; buf.clear(); changed.signalAll() }
        fun reset() = lock.withLock { resetByLink = true; buf.clear(); changed.signalAll() }

        val reader = object : InputStream() {
            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int = lock.withLock {
                if (len == 0) return 0
                while (buf.isEmpty() && !writeClosed && !readClosed && !resetByLink) changed.await()
                if (resetByLink) throw IOException("link closed")
                if (readClosed || buf.isEmpty()) return -1
                var n = 0
                while (n < len && buf.isNotEmpty()) b[off + n++] = buf.removeFirst()
                changed.signalAll()
                n
            }

            override fun close() = closeRead()
        }

        val writer = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) = lock.withLock {
                var i = 0
                while (i < len) {
                    if (resetByLink) throw IOException("link closed")
                    if (writeClosed) throw IOException("stream closed")
                    if (readClosed) throw IOException("peer closed the stream")
                    if (dropping()) return // the "network" is gone: bytes vanish, nobody is told
                    while (buf.size >= capacity && !readClosed && !writeClosed && !resetByLink) changed.await()
                    while (i < len && buf.size < capacity && !readClosed) buf.addLast(b[off + i++])
                    changed.signalAll()
                }
            }

            override fun close() = closeWrite()
        }
    }
}
