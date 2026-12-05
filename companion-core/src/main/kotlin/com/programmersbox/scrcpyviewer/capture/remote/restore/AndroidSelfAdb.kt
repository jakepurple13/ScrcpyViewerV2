package com.programmersbox.scrcpyviewer.capture.remote.restore

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.flyfishxu.kadb.Kadb
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.KadbPrivateKeyStore
import com.flyfishxu.kadb.exception.AdbAuthException
import com.flyfishxu.kadb.exception.AdbPairAuthException
import com.programmersbox.scrcpyviewer.capture.remote.RemotePrefs
import com.programmersbox.scrcpyviewer.capture.remote.RemoteStatus
import com.programmersbox.scrcpyviewer.capture.remote.adbListening as probeAdbListening
import com.programmersbox.scrcpyviewer.capture.remote.remoteDir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import kotlin.time.Duration.Companion.seconds

/** Wireless debugging's pairing service, shown only while Settings shows a pairing code. */
internal const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"

/** Wireless debugging's TLS connect service, advertised while Wireless debugging is on. */
internal const val CONNECT_SERVICE = "_adb-tls-connect._tcp"

/** How the companion names itself in Wireless debugging's paired devices list. */
private const val PAIRED_NAME = "Scrcpy Vwr Companion"

private const val LOOPBACK = "127.0.0.1"

/** How long one look for a service lasts; [AdbTurnOn] polls again after it. */
private const val DISCOVER_MS = 3_000L

/**
 * Whether a resolved service is the [wanted] Wireless debugging service of this device: its type matches (NsdManager
 * may add a dot at either end) and one of its [hosts] is one of this device's [own] addresses. Another device's
 * Wireless debugging on the same Wi-Fi is never used.
 */
internal fun isOwnService(wanted: String, serviceType: String, hosts: List<InetAddress>, own: Set<InetAddress>): Boolean =
    serviceType.trim('.') == wanted && hosts.any { host -> own.any { it.sameHost(host) } }

/** Same address; IPv6 link-local addresses compare without their scope (NSD may report them with or without one). */
private fun InetAddress.sameHost(other: InetAddress): Boolean =
    if (this is Inet6Address && other is Inet6Address) address.contentEquals(other.address) else this == other

/**
 * [SelfAdb] on Android: finds this device's own Wireless debugging services with [NsdManager] (only on its own
 * addresses), and talks to its own adbd over loopback with Kadb, using a key kept in `remoteDir/adbkey.pem`.
 *
 * Every call blocks on the network and must run off the main thread ([AdbTurnOn] runs them on its IO scope). Blocking
 * Kadb calls run under [runInterruptible] and are closed when the run is cancelled, so a cancelled run frees its
 * thread. Kadb's pair can't be stopped: [OnePairAtATime] runs it apart and gives up on it after 15 s or on cancel, and
 * NSD discovery and resolves are stopped when a look ends.
 */
class AndroidSelfAdb(context: Context) : SelfAdb {
    private val app = context.applicationContext

    override suspend fun pairingPort(): Int? = discoverOwnPort(PAIRING_SERVICE)

    override suspend fun connectPort(): Int? = discoverOwnPort(CONNECT_SERVICE)

    override suspend fun pair(port: Int, code: String): Boolean {
        ensureKey()
        return try {
            // Kadb's pair can't be cancelled; it runs apart and is given up on after the timeout (or on cancel).
            pairs.run(PAIR_TIMEOUT) {
                Kadb.pair(LOOPBACK, port, code, PAIRED_NAME)
                true
            } ?: false
        } catch (_: AdbPairAuthException) {
            false
        } catch (_: IOException) {
            false
        }
    }

    override suspend fun tcpip(port: Int) {
        val connect = connectPort() ?: throw IOException("Wireless debugging isn't on")
        ensureKey()
        val kadb = Kadb.create(LOOPBACK, connect, CONNECT_TIMEOUT_MS, SOCKET_TIMEOUT_MS)
        try {
            closingOnCancel(kadb) {
                // adbd answers "restarting in TCP mode", then restarts; the reply means nothing (5555 decides).
                kadb.open("tcpip:$port").use { stream -> runCatching { stream.source.readUtf8() } }
            }
        } catch (e: AdbAuthException) {
            throw AdbNotPaired()
        } catch (e: AdbPairAuthException) {
            // Kadb reports a TLS handshake adbd refused (an unknown key) as a pairing failure.
            throw AdbNotPaired()
        } finally {
            runCatching { kadb.close() }
        }
    }

    /**
     * Over the Wireless debugging connect port when it's on (the pairing made the key trusted there), else over 5555
     * itself, on loopback. adbd answers, then restarts in USB mode; the caller checks 5555.
     */
    override suspend fun usb() {
        ensureKey()
        val port = connectPort() ?: ADB_PORT
        val kadb = Kadb.create(LOOPBACK, port, CONNECT_TIMEOUT_MS, SOCKET_TIMEOUT_MS)
        try {
            closingOnCancel(kadb) {
                kadb.open("usb:").use { stream -> runCatching { stream.source.readUtf8() } }
            }
        } catch (e: AdbAuthException) {
            throw AdbNotPaired()
        } catch (e: AdbPairAuthException) {
            throw AdbNotPaired()
        } finally {
            runCatching { kadb.close() }
        }
    }

    override suspend fun adbListening(): Boolean = runInterruptible(Dispatchers.IO) { probeAdbListening() }

    /** This device's own port for [type], or null when none shows within [DISCOVER_MS]. */
    private suspend fun discoverOwnPort(type: String): Int? {
        val own = ownAddresses()
        if (own.isEmpty()) return null
        return withTimeoutOrNull(DISCOVER_MS) {
            resolved(type).firstOrNull { info -> isOwnService(type, info.serviceType.orEmpty(), info.hosts(), own) }?.port
        }
    }

    /** Every address of every network this device is on, from ConnectivityManager's link addresses. */
    private fun ownAddresses(): Set<InetAddress> {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return emptySet()
        @Suppress("DEPRECATION")
        return cm.allNetworks.flatMap { network ->
            cm.getLinkProperties(network)?.linkAddresses.orEmpty().map { it.address }
        }.toSet()
    }

    /** Services of [type] as NSD finds and resolves them, one resolve at a time (NSD refuses parallel ones). */
    private fun resolved(type: String): Flow<NsdServiceInfo> = callbackFlow {
        val nsd = app.getSystemService(NsdManager::class.java) ?: throw IOException("No NSD")
        val found = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                found.trySend(info)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                close(IOException("NSD discovery failed: $errorCode"))
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        launch {
            for (info in found) resolve(nsd, info)?.let { send(it) }
        }
        awaitClose {
            found.close()
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }.flowOn(Dispatchers.IO)

    /** Resolves [info]; a cancelled look stops the resolve (API 34+; older NSD has no way to stop one). */
    private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): NsdServiceInfo? =
        awaitCallback<NsdServiceInfo?, NsdManager.ResolveListener>(
            make = { answer ->
                object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) = answer(resolved)
                    override fun onResolveFailed(failed: NsdServiceInfo, errorCode: Int) = answer(null)
                    override fun onResolutionStopped(stopped: NsdServiceInfo) = answer(null)
                }
            },
            start = { listener ->
                @Suppress("DEPRECATION")
                nsd.resolveService(info, listener)
            },
            stop = { listener -> if (Build.VERSION.SDK_INT >= 34) nsd.stopServiceResolution(listener) },
        )

    private fun NsdServiceInfo.hosts(): List<InetAddress> =
        if (Build.VERSION.SDK_INT >= 34) hostAddresses else listOfNotNull(@Suppress("DEPRECATION") host)

    /** Points Kadb at the companion's own key (made on first use), once per process. */
    private fun ensureKey() {
        synchronized(keyLock) {
            if (keyReady) return
            KadbCert.configure(FileKeyStore(File(remoteDir(app), "adbkey.pem")))
            KadbCert.ensureReady()
            keyReady = true
        }
    }

    private companion object {
        val PAIR_TIMEOUT = 15.seconds
        val pairs = OnePairAtATime()
        const val CONNECT_TIMEOUT_MS = 5_000
        const val SOCKET_TIMEOUT_MS = 10_000
        const val ADB_PORT = 5555
        val keyLock = Any()
        var keyReady = false
    }
}

/** Runs the blocking [block] on IO; cancelling the caller interrupts it and closes [resource], so it can't linger. */
private suspend fun <R> closingOnCancel(resource: AutoCloseable, block: () -> R): R = coroutineScope {
    val closer = launch {
        try {
            awaitCancellation()
        } finally {
            runCatching { resource.close() }
        }
    }
    try {
        runInterruptible(Dispatchers.IO) { block() }
    } finally {
        closer.cancel()
    }
}

/** Kadb's private key as a PEM file the companion owns. */
private class FileKeyStore(private val file: File) : KadbPrivateKeyStore {
    override fun readPrivateKeyPem(): ByteArray? = file.takeIf { it.isFile }?.readBytes()

    override fun writePrivateKeyPemAtomic(pem: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(pem)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("Couldn't save the adb key")
        }
    }

    override fun clear() {
        file.delete()
    }
}

private val turnOnLock = Any()
private var turnOn: AdbTurnOn? = null

/**
 * The process-wide [AdbTurnOn]: Kadb and NSD on an IO scope, and the pairing notification shown while it waits for a
 * code. Cheap to call on the main thread: nothing is read until a run starts.
 */
fun adbTurnOn(context: Context): AdbTurnOn = synchronized(turnOnLock) {
    turnOn ?: run {
        val app = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        AdbTurnOn(AndroidSelfAdb(app), RemotePrefs(remoteDir(app)), Build.VERSION.SDK_INT, scope).also { t ->
            turnOn = t
            scope.launch {
                t.state.collect { state ->
                    when (state) {
                        is TurnOnState.WaitingForCode -> showPairNotification(app, state.problem)
                        else -> cancelPairNotification(app)
                    }
                    // The screens' adbReady and adbPaired follow the run at once, not on the next 5 s probe.
                    RemoteStatus.refreshNow()
                }
            }
        }
    }
}
