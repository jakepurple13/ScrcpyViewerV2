package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.capture.protocol.readLayout
import com.programmersbox.scrcpyviewer.capture.protocol.writeLayout
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The companion's layout service on a loopback port. [answer] decides each Dump's reply (null: none). Without
 * [sayHello] the connection closes at once, as adb's forward does when the service isn't running; with [silent] too
 * it stays open and says nothing. [forwards] and [removed] record what the desktop asked adb for.
 */
class FakeLayoutPhone(
    var sayHello: Boolean = true,
    var silent: Boolean = false,
    var answer: (LayoutMessage.Dump) -> LayoutMessage? = { LayoutMessage.DumpResult(it.id, XML) },
) : LiveLayoutAdb, AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val hellos = CopyOnWriteArrayList<LayoutMessage.Hello>()
    val dumps = CopyOnWriteArrayList<LayoutMessage.Dump>()
    val shells = CopyOnWriteArrayList<String>()
    val forwards = CopyOnWriteArrayList<String>()
    val removed = CopyOnWriteArrayList<Int>()
    val sockets = CopyOnWriteArrayList<Socket>()
    /** By default the phone lists our service as enabled, as a phone with live layout on does. */
    var shellAnswer: (String) -> String = { if (it.startsWith("settings get secure enabled_accessibility_services")) LAYOUT_SERVICE else "" }
    /** When set, Dumps are held until [release] and answered in reverse order. */
    var holdDumps = 0
    /** The phone waits this long before answering Hello. */
    @Volatile var helloDelayMs = 0L
    private val held = CopyOnWriteArrayList<Pair<OutputStream, LayoutMessage.Dump>>()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                sockets += s
                thread(isDaemon = true) { serve(s) }
            }
        }
    }

    private fun serve(s: Socket) {
        val out = s.getOutputStream()
        runCatching {
            while (true) {
                when (val m = readLayout(s.getInputStream()) ?: break) {
                    is LayoutMessage.Hello -> {
                        hellos += m
                        if (helloDelayMs > 0) Thread.sleep(helloDelayMs)
                        if (sayHello) synchronized(out) { writeLayout(out, LayoutMessage.Hello("1.35.0")) }
                        else if (!silent) break
                    }
                    is LayoutMessage.Dump -> {
                        dumps += m
                        if (held.size < holdDumps) {
                            held += out to m
                            if (held.size == holdDumps) held.reversed().forEach { (o, d) -> reply(o, d) }
                        } else reply(out, m)
                    }
                    else -> Unit
                }
            }
        }
        runCatching { s.close() }
    }

    private fun reply(out: OutputStream, d: LayoutMessage.Dump) {
        answer(d)?.let { synchronized(out) { writeLayout(out, it) } }
    }

    /** Writes [line] as-is, as a newer (or broken) companion might. */
    fun sendRaw(line: String) = sockets.last().getOutputStream().let { synchronized(it) { it.write((line + "\n").toByteArray()); it.flush() } }

    fun sendChanged(at: Long) = sockets.last().getOutputStream().let { synchronized(it) { writeLayout(it, LayoutMessage.Changed(at)) } }

    /** Unplugs: every connection drops. */
    fun drop() = sockets.forEach { runCatching { it.close() } }

    override suspend fun shell(serial: String, cmd: String): String = shellAnswer(cmd).also { shells += cmd }
    override suspend fun forward(serial: String, socket: String): Int? = server.localPort.also { forwards += serial }
    override suspend fun removeForward(serial: String, port: Int) {
        removed += port
    }

    override fun close() {
        drop()
        server.close()
    }

    companion object {
        const val XML = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\"></hierarchy>"
    }
}
