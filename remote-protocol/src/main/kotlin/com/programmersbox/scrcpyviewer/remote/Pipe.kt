package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

/**
 * Copies bytes both ways between [stream] and [socket] until both directions end. EOF on one side half-closes the
 * other; an error or cancellation closes both. Returns once both are closed.
 */
suspend fun pipe(stream: RemoteStream, socket: Socket) {
    fun closeBoth() {
        runCatching { stream.close() }
        runCatching { socket.close() }
    }
    coroutineScope {
        val toSocket = launch(Dispatchers.IO) {
            if (copy(stream.input, socket.getOutputStream())) runCatching { socket.shutdownOutput() } else closeBoth()
        }
        val toStream = launch(Dispatchers.IO) {
            if (copy(socket.getInputStream(), stream.output)) runCatching { stream.output.close() } else closeBoth()
        }
        try {
            joinAll(toSocket, toStream)
        } catch (e: CancellationException) {
            // Blocking reads ignore cancellation; closing the ends unblocks them.
            closeBoth()
            throw e
        } finally {
            closeBoth()
        }
    }
}

/** Copies until EOF (true) or an I/O error (false). */
private fun copy(from: InputStream, to: OutputStream): Boolean = try {
    val buf = ByteArray(64 * 1024)
    while (true) {
        val n = from.read(buf)
        if (n < 0) break
        to.write(buf, 0, n)
        to.flush()
    }
    true
} catch (_: java.io.IOException) {
    false
}
