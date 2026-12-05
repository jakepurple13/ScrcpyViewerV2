package com.programmersbox.scrcpyviewer.remotespike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val TAG = "RemoteAdbSpike"
private const val ADBD_PORT = 5555

/**
 * Keeps one WebSocket open to the relay. Each WebSocket carries one adb session: when the relay says "open" (a
 * desktop adb client was paired with this socket), it connects to the phone's own adbd on loopback and pipes bytes
 * both ways. adbd runs in legacy `adb tcpip 5555` mode, which listens on every interface, so loopback works on Wi-Fi
 * or cellular. When either side closes, both close and a fresh WebSocket is opened after a short wait.
 */
class TunnelService : Service() {
    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    @Volatile private var running = false
    @Volatile private var url: String = ""
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var current: WebSocket? = null
    @Volatile private var sessions = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf(); return START_NOT_STICKY
        }
        val target = intent?.getStringExtra("url")
            ?: getSharedPreferences("spike", MODE_PRIVATE).getString("url", null)
        if (target == null) {
            stopSelf(); return START_NOT_STICKY
        }
        url = target
        startForeground(1, notification("Connecting to relay..."))
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:tunnel").apply { acquire() }
        }
        if (!running) {
            running = true; connect()
        }
        return START_STICKY
    }

    private fun connect() {
        if (!running) return
        Log.i(TAG, "connecting $url")
        current = client.newWebSocket(Request.Builder().url(url).build(), Session())
    }

    private fun reconnectLater() {
        if (!running) return
        thread { Thread.sleep(2000); connect() }
    }

    private inner class Session : WebSocketListener() {
        @Volatile private var adbd: Socket? = null
        @Volatile private var closed = false
        private val adbdReady = CountDownLatch(1)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            Log.i(TAG, "relay open, waiting for desktop adb")
            update("Online, waiting for desktop (sessions so far: $sessions)")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text != "open" || adbd != null) return
            sessions++
            Log.i(TAG, "desktop paired, session $sessions")
            update("Desktop connected (session $sessions)")
            try {
                adbd = Socket("127.0.0.1", ADBD_PORT).apply { tcpNoDelay = true }
            } catch (e: Exception) {
                Log.w(TAG, "adbd connect failed (is adb tcpip 5555 on?): $e")
                update("adbd not listening on 5555: run adb tcpip 5555 over USB")
                finish(webSocket); return
            } finally {
                adbdReady.countDown()
            }
            val socket = adbd!!
            thread(name = "adbd-reader") {
                try {
                    val input = socket.getInputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (!webSocket.send(buf.toByteString(0, n))) break
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "adbd side ended: $e")
                }
                finish(webSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            adbdReady.await(5, TimeUnit.SECONDS)
            try {
                adbd?.getOutputStream()?.write(bytes.toByteArray())
            } catch (e: Exception) {
                Log.w(TAG, "write to adbd failed: $e"); finish(webSocket)
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(webSocket)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.w(TAG, "relay failure: $t")
            update("Relay unreachable, retrying...")
            finish(webSocket)
        }

        @Synchronized
        private fun finish(webSocket: WebSocket) {
            if (closed) return
            closed = true
            adbdReady.countDown()
            runCatching { adbd?.close() }
            webSocket.cancel()
            reconnectLater()
        }
    }

    private fun update(text: String) =
        getSystemService(NotificationManager::class.java).notify(1, notification(text))

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("tunnel", "Remote ADB", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, "tunnel")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Remote ADB spike active")
            .setContentText(text)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        current?.cancel()
        wakeLock?.release()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "stop"
        fun start(context: Context, url: String) =
            context.startForegroundService(Intent(context, TunnelService::class.java).putExtra("url", url))

        fun stop(context: Context) =
            context.startService(Intent(context, TunnelService::class.java).setAction(ACTION_STOP))
    }
}
