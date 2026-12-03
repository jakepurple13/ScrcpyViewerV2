package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream
import java.io.OutputStream

/** ALPN of adb links: stream 0 is control, every other stream is one adb TCP connection. */
const val ALPN_REMOTE = "scrcpyvwr/remote/1"

/** ALPN of the temporary endpoint a device binds while it shows a 6-digit code. */
const val ALPN_PAIR = "scrcpyvwr/pair/1"

/** End-to-end encrypted links between peers identified by public keys. [IrohTransport] is the real one. */
interface RemoteTransport {
    /** Binds an endpoint with [identity] that accepts links for [alpn] only. */
    suspend fun bind(identity: SecretIdentity, relay: RelayConfig, alpn: String): RemoteEndpoint

    /** The public id an endpoint bound with [identity] would have, without binding one. */
    fun peerIdOf(identity: SecretIdentity): PeerId
}

interface RemoteEndpoint : AutoCloseable {
    val id: PeerId

    /** Direct `ip:port` addresses of this endpoint (for tests and the local network). */
    fun addressHints(): List<String>

    /**
     * Opens a link to [peer] for [alpn] (null: the ALPN this endpoint was bound with). Throws
     * [java.io.IOException] if it can't be reached.
     */
    suspend fun connect(peer: PeerId, hints: List<String> = emptyList(), alpn: String? = null): RemoteLink

    /** Incoming links, as they arrive. Cold; collect it once. */
    fun incoming(): Flow<RemoteLink>

    override fun close()
}

enum class LinkPath { Direct, Relay, Unknown }

interface RemoteLink : AutoCloseable {
    val peer: PeerId

    /** How the bytes currently travel. */
    val path: StateFlow<LinkPath>

    suspend fun openStream(): RemoteStream

    /** The next stream the peer opened; null once the link is closed. */
    suspend fun acceptStream(): RemoteStream?

    /** Suspends until the link closes; returns why ("closed by peer: <reason>" when the peer closed it). */
    suspend fun awaitClosed(): String

    /** Closes the link and every stream on it, telling the peer [reason]. */
    fun close(reason: String)

    override fun close() = close("closed")
}

/** One bidirectional byte stream. Blocking I/O: use it from [kotlinx.coroutines.Dispatchers.IO]. */
interface RemoteStream : AutoCloseable {
    val input: InputStream

    /** Closing it finishes the send side; the peer reads EOF. */
    val output: OutputStream

    /** Closes both directions. */
    override fun close()
}
