package com.programmersbox.scrcpyviewer.capture.layout

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.isTrustedControlPeer
import com.programmersbox.scrcpyviewer.capture.protocol.LAYOUT_SOCKET
import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.capture.protocol.readLayout
import com.programmersbox.scrcpyviewer.capture.protocol.writeLayout
import kotlinx.serialization.SerializationException
import java.io.IOException

private const val TAG = "LiveLayout"

/** Only adb (shell) or root may read the screen through live layout; any app on the phone can reach the socket. */
fun servePeer(uid: Int): Boolean = isTrustedControlPeer(uid)

/**
 * The live layout channel: a `localabstract:scrcpyvwr_layout` socket the desktop reaches with `adb forward`. Like the
 * capture control channel, only adb (shell) or root is served, one client at a time, a newer one replacing the older.
 * [onMessage], [onConnect] and [onDisconnect] run on the client's reader thread.
 */
class LayoutLink(
    private val onMessage: (LayoutMessage) -> Unit,
    private val onConnect: () -> Unit,
    private val onDisconnect: () -> Unit,
) {
    private val server = LocalServerSocket(LAYOUT_SOCKET)
    @Volatile private var closed = false
    private var client: LocalSocket? = null

    val connected: Boolean get() = synchronized(this) { client != null }

    fun start() {
        Thread(::acceptLoop, "layout-accept").apply { isDaemon = true }.start()
    }

    /** Sends to the current client, if any; a failed write drops that client. */
    fun send(m: LayoutMessage) {
        synchronized(this) {
            val c = client ?: return
            try {
                writeLayout(c.outputStream, m)
            } catch (e: IOException) {
                Log.i(TAG, "layout write failed: $e")
                closeQuietly(c)
                if (client === c) client = null
            }
        }
    }

    fun close() {
        closed = true
        // A blocked LocalServerSocket.accept() does not wake on close(); shutting the fd down does.
        runCatching { Os.shutdown(server.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { server.close() }
        synchronized(this) {
            client?.let(::closeQuietly)
            client = null
        }
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                if (!closed) Log.w(TAG, "layout accept failed", e)
                return
            }
            val uid = runCatching { socket.peerCredentials.uid }.getOrDefault(-1)
            if (!servePeer(uid)) {
                Log.w(TAG, "rejected layout peer uid=$uid")
                closeQuietly(socket)
                continue
            }
            synchronized(this) {
                client?.let(::closeQuietly)
                client = socket
            }
            Thread({ readLoop(socket) }, "layout-read").apply { isDaemon = true }.start()
        }
    }

    private fun readLoop(socket: LocalSocket) {
        onConnect()
        val input = socket.inputStream
        while (!closed) {
            val m = try {
                readLayout(input) ?: break
            } catch (e: SerializationException) {
                Log.w(TAG, "ignoring malformed layout line: ${e.message}")
                continue
            } catch (e: IOException) {
                Log.i(TAG, "layout read ended: $e")
                break
            }
            try {
                onMessage(m)
            } catch (e: Exception) {
                Log.e(TAG, "layout message $m failed", e)
            }
        }
        val wasCurrent = synchronized(this) {
            closeQuietly(socket)
            (client === socket).also { if (it) client = null }
        }
        // A client replaced by a newer one isn't a disconnect.
        if (wasCurrent && !closed) onDisconnect()
    }

    private fun closeQuietly(s: LocalSocket) {
        runCatching { s.shutdownInput() }
        runCatching { s.close() }
    }
}
