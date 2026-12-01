package com.programmersbox.scrcpyviewer.capture

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.protocol.CONTROL_SOCKET
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import com.programmersbox.scrcpyviewer.capture.protocol.readControl
import com.programmersbox.scrcpyviewer.capture.protocol.writeControl
import kotlinx.serialization.SerializationException
import java.io.IOException

private const val TAG = "CaptureControl"
private const val SHELL_UID = 2000
private const val ROOT_UID = 0

/** Only adb (shell, via `adb forward`) or root may drive capture; any app on the phone can reach the socket. */
fun isTrustedControlPeer(uid: Int): Boolean = uid == SHELL_UID || uid == ROOT_UID

/**
 * The control channel: a `localabstract:scrcpyvwr_capture_control` socket the desktop reaches with `adb forward`.
 * One client at a time; a newer trusted client replaces the older one. [onMessage] runs on the client's reader thread.
 */
class ControlLink(private val onMessage: (ControlMessage) -> Unit) {
    private val server = LocalServerSocket(CONTROL_SOCKET)
    @Volatile private var closed = false
    private var client: LocalSocket? = null

    fun start() {
        Thread(::acceptLoop, "capture-control-accept").apply { isDaemon = true }.start()
    }

    /** Sends to the current client, if any; a failed write drops that client. */
    fun send(m: ControlMessage) {
        synchronized(this) {
            val c = client ?: return
            try {
                writeControl(c.outputStream, m)
            } catch (e: IOException) {
                Log.i(TAG, "control write failed: $e")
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
                if (!closed) Log.w(TAG, "control accept failed", e)
                return
            }
            val uid = runCatching { socket.peerCredentials.uid }.getOrDefault(-1)
            if (!isTrustedControlPeer(uid)) {
                Log.w(TAG, "rejected control peer uid=$uid")
                closeQuietly(socket)
                continue
            }
            synchronized(this) {
                client?.let(::closeQuietly)
                client = socket
            }
            Thread({ readLoop(socket) }, "capture-control-read").apply { isDaemon = true }.start()
        }
    }

    private fun readLoop(socket: LocalSocket) {
        val input = socket.inputStream
        while (!closed) {
            val m = try {
                readControl(input) ?: break
            } catch (e: SerializationException) {
                Log.w(TAG, "ignoring malformed control line: ${e.message}")
                continue
            } catch (e: IOException) {
                Log.i(TAG, "control read ended: $e")
                break
            }
            try {
                onMessage(m)
            } catch (e: Exception) {
                Log.e(TAG, "control message $m failed", e)
            }
        }
        synchronized(this) {
            closeQuietly(socket)
            if (client === socket) client = null
        }
    }

    private fun closeQuietly(s: LocalSocket) {
        runCatching { s.shutdownInput() }
        runCatching { s.close() }
    }
}
