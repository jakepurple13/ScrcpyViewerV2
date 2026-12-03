package com.programmersbox.scrcpyviewer.capture.remote

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.programmersbox.scrcpyviewer.capture.isTrustedControlPeer
import com.programmersbox.scrcpyviewer.remote.LocalSetup
import com.programmersbox.scrcpyviewer.remote.REMOTE_SETUP_SOCKET
import com.programmersbox.scrcpyviewer.remote.readLocalSetup
import com.programmersbox.scrcpyviewer.remote.writeLocalSetup
import java.io.IOException

private const val TAG = "RemoteSetup"

/**
 * The setup socket (`localabstract:scrcpyvwr_remote_setup`): one request, one answer per connection. Any app can
 * reach an abstract socket, so only adb (shell) and root are answered; the cable is what proves ownership.
 */
class LocalSetupServer(private val handle: (LocalSetup) -> LocalSetup) {
    private val server = LocalServerSocket(REMOTE_SETUP_SOCKET)
    @Volatile private var closed = false

    fun start() {
        Thread(::acceptLoop, "remote-setup-accept").apply { isDaemon = true }.start()
    }

    fun close() {
        closed = true
        // A blocked LocalServerSocket.accept() does not wake on close(); shutting the fd down does.
        runCatching { Os.shutdown(server.fileDescriptor, OsConstants.SHUT_RDWR) }
        runCatching { server.close() }
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                if (!closed) Log.w(TAG, "setup accept failed", e)
                return
            }
            val uid = runCatching { socket.peerCredentials.uid }.getOrDefault(-1)
            if (!isTrustedControlPeer(uid)) {
                Log.w(TAG, "rejected setup peer uid=$uid")
                runCatching { socket.close() }
                continue
            }
            Thread({ serve(socket) }, "remote-setup").apply { isDaemon = true }.start()
        }
    }

    private fun serve(socket: LocalSocket) {
        try {
            socket.use {
                val request = readLocalSetup(it.inputStream) ?: return
                val answer = runCatching { handle(request) }
                    .getOrElse { e -> LocalSetup.Done(false, e.message ?: e.javaClass.simpleName) }
                writeLocalSetup(it.outputStream, answer)
            }
        } catch (e: IOException) {
            Log.i(TAG, "setup request failed: $e")
        }
    }
}
