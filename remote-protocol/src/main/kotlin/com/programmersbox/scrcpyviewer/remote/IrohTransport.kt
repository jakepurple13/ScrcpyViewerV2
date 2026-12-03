package com.programmersbox.scrcpyviewer.remote

import computer.iroh.BiStream
import computer.iroh.Connection
import computer.iroh.Endpoint
import computer.iroh.EndpointAddr
import computer.iroh.EndpointId
import computer.iroh.EndpointOptions
import computer.iroh.IrohException
import computer.iroh.RelayMode
import computer.iroh.SecretKey
import computer.iroh.presetMinimal
import computer.iroh.presetN0
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import java.io.InputStream
import java.io.OutputStream

/**
 * [RemoteTransport] over iroh (QUIC, TLS keyed to each side's NodeId; relays only forward encrypted bytes).
 *
 * On Android, call `computer.iroh.IrohAndroid.installAndroidContext(context)` once before the first [bind]; the
 * companion does that, this module can't.
 *
 * QUIC shows a stream to the peer only once the opener sends data on it, so whoever calls [RemoteLink.openStream]
 * writes first (adb clients do; [ControlChannel] pings at once; code linking sends its request at once).
 *
 * @param offline the minimal preset: no relays, no discovery. Only for tests on loopback, with address hints.
 */
class IrohTransport(private val offline: Boolean = false) : RemoteTransport {
    override fun peerIdOf(identity: SecretIdentity): PeerId = irohCall {
        SecretKey.fromBytes(identity.bytes).public().toPeerId()
    }

    override suspend fun bind(identity: SecretIdentity, relay: RelayConfig, alpn: String): RemoteEndpoint {
        val options = EndpointOptions(
            preset = if (offline) presetMinimal() else presetN0(),
            secretKey = identity.bytes,
            alpns = listOf(alpn.toByteArray()),
            relayMode = (relay as? RelayConfig.Custom)?.takeUnless { offline }?.let { irohCall { RelayMode.customFromUrls(it.urls) } },
        )
        return IrohEndpoint(irohCall { Endpoint.bind(options) }, alpn)
    }
}

private fun EndpointId.toPeerId(): PeerId = PeerId.parse(toString()) ?: throw IOException("bad endpoint id $this")

/** Runs [block], turning iroh's errors into [IOException] so callers handle one kind of failure. */
private inline fun <T> irohCall(block: () -> T): T = try {
    block()
} catch (e: IrohException) {
    throw IOException(e.message, e)
}

private class IrohEndpoint(private val endpoint: Endpoint, private val alpn: String) : RemoteEndpoint {
    override val id: PeerId = endpoint.id().toPeerId()

    override fun addressHints(): List<String> {
        val direct = runCatching { endpoint.addr().directAddresses() }.getOrDefault(emptyList())
        if (direct.isNotEmpty()) return direct
        // Right after binding, before any address discovery: fall back to the bound sockets on loopback.
        return endpoint.boundSockets().map { it.replace("0.0.0.0", "127.0.0.1").replace("[::]", "[::1]") }
    }

    override suspend fun connect(peer: PeerId, hints: List<String>, alpn: String?): RemoteLink {
        val addr = irohCall { EndpointAddr(EndpointId.fromString(peer.hex), null, hints) }
        val conn = irohCall { endpoint.connect(addr, (alpn ?: this.alpn).toByteArray()) }
        return IrohLink(conn, peer)
    }

    override fun incoming(): Flow<RemoteLink> = flow {
        while (true) {
            val next = irohCall { endpoint.acceptNext() } ?: break
            // A failed handshake (wrong ALPN, a peer that went away) drops that one attempt, not the endpoint.
            val conn = runCatching { next.accept().connect() }.getOrNull() ?: continue
            if (!conn.alpn().contentEquals(alpn.toByteArray())) {
                conn.close(1, "wrong alpn".toByteArray())
                continue
            }
            emit(IrohLink(conn, conn.remoteId().toPeerId()))
        }
    }

    override fun close() {
        runBlocking { runCatching { endpoint.shutdown() } }
    }
}

private class IrohLink(private val conn: Connection, override val peer: PeerId) : RemoteLink {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ownReason = CompletableDeferred<String>()
    private val _path = MutableStateFlow(LinkPath.Unknown)
    override val path: StateFlow<LinkPath> = _path.asStateFlow()

    init {
        scope.launch {
            while (isActive && conn.closeReason() == null) {
                val selected = runCatching { conn.paths().firstOrNull { it.isSelected } }.getOrNull()
                _path.value = when {
                    selected == null -> LinkPath.Unknown
                    selected.isRelay -> LinkPath.Relay
                    else -> LinkPath.Direct
                }
                delay(2_000)
            }
        }
    }

    override suspend fun openStream(): RemoteStream = IrohStream(irohCall { conn.openBi() })

    override suspend fun acceptStream(): RemoteStream? =
        try {
            IrohStream(conn.acceptBi())
        } catch (_: IrohException) {
            null
        }

    override suspend fun awaitClosed(): String {
        val peerReason = runCatching { conn.closed() }.getOrDefault("closed")
        return if (ownReason.isCompleted) ownReason.await() else peerReason
    }

    override fun close(reason: String) {
        if (!ownReason.complete(reason)) return
        runCatching { conn.close(0, reason.toByteArray()) }
        scope.cancel()
    }
}

/**
 * Blocking adapters over iroh's suspend streams. Use from an I/O thread. iroh holds a stream object while a read or
 * write is pending, so [close] first cancels whatever is in flight (which drops the Rust future), then finishes.
 */
private class IrohStream(bi: BiStream) : RemoteStream {
    private val recv = bi.recv()
    private val send = bi.send()
    private val inFlight = ConcurrentHashMap.newKeySet<Job>()
    @Volatile private var closed = false
    @Volatile private var finished = false

    private fun <T> blocking(block: suspend () -> T): T {
        if (closed) throw IOException("stream closed")
        return try {
            runBlocking {
                val job = coroutineContext.job
                inFlight += job
                try {
                    if (closed) throw IOException("stream closed")
                    irohCall { block() }
                } finally {
                    inFlight -= job
                }
            }
        } catch (_: CancellationException) {
            throw IOException("stream closed")
        }
    }

    override val input: InputStream = object : InputStream() {
        private var eof = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (eof) return -1
            val chunk = blocking { recv.read(len.toUInt()) }
            if (chunk.isEmpty()) {
                eof = true
                return -1
            }
            chunk.copyInto(b, off)
            return chunk.size
        }

        override fun close() = this@IrohStream.close()
    }

    override val output: OutputStream = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len == 0) return
            if (finished) throw IOException("stream finished")
            blocking { send.writeAll(b.copyOfRange(off, off + len)) }
        }

        /** Finishes the send side: the peer reads EOF once it has everything. */
        override fun close() {
            if (finished || closed) return
            finished = true
            runCatching { blocking { send.finish() } }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        inFlight.forEach { it.cancel() }
        runBlocking {
            withTimeoutOrNull(2_000) {
                if (!finished) runCatching { send.finish() }
                runCatching { recv.stop(0u) }
            }
        }
    }
}
