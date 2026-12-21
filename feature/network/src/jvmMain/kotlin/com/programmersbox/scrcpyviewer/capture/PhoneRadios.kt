package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.state.JsonFile
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Which of a phone's radios: on in a snapshot, or the ones to switch. */
@Serializable
data class Radios(val wifi: Boolean, val data: Boolean)

/** A phone's Wi-Fi and mobile data, for Offline on the whole phone. */
interface PhoneRadios {
    /** Which radios are on now. */
    suspend fun snapshot(): Radios

    /** Turns off the radios marked in [r]. */
    suspend fun off(r: Radios)

    /** Turns on the radios marked in [r]; never turns one off. */
    suspend fun on(r: Radios)
}

/** [PhoneRadios] through adb shell: `settings get global` to read, `svc` to switch. */
class AdbPhoneRadios(private val shell: suspend (String) -> String) : PhoneRadios {
    override suspend fun snapshot(): Radios = Radios(
        // 1 on, 2 on with airplane mode; 0 off, 3 off by airplane mode (turning it on would undo airplane mode).
        wifi = shell("settings get global wifi_on").trim() in setOf("1", "2"),
        data = shell("settings get global mobile_data").trim() == "1",
    )

    override suspend fun off(r: Radios) {
        if (r.wifi) shell("svc wifi disable")
        if (r.data) shell("svc data disable")
    }

    override suspend fun on(r: Radios) {
        if (r.wifi) shell("svc wifi enable")
        if (r.data) shell("svc data enable")
    }
}

/**
 * The radios Offline turned off, by serial, in a small file in the data dir: kept until they are back on, so a crash
 * or kill can't leave a phone without Wi-Fi. The next launch turns them back on when it sees the phone ([repair]).
 */
class RadioRepair(file: Path) {
    private val store = JsonFile(file, MapSerializer(String.serializer(), Radios.serializer())) { emptyMap() }

    @Synchronized fun remember(serial: String, off: Radios) {
        store.save(store.load() + (serial to off))
    }

    @Synchronized fun forget(serial: String) {
        val now = store.load()
        if (serial in now) store.save(now - serial)
    }

    @Synchronized fun pending(serial: String): Radios? = store.load()[serial]

    /** Turns [serial]'s remembered radios back on through [radios], then forgets them. */
    suspend fun repair(serial: String, radios: PhoneRadios) {
        val off = pending(serial) ?: return
        radios.on(off)
        forget(serial)
    }
}

/**
 * Radios turned off right now, restored at JVM exit when a window couldn't (the app quit with a phone Offline).
 * Best effort, a few seconds at most; [RadioRepair] covers a kill.
 */
object RadiosAtExit {
    private val off = ConcurrentHashMap<String, Pair<PhoneRadios, Radios>>()

    init {
        Runtime.getRuntime().addShutdownHook(
            Thread({
                val left = off.values.toList()
                if (left.isEmpty()) return@Thread
                runBlocking {
                    withTimeoutOrNull(EXIT_MS) { left.forEach { (radios, r) -> runCatching { radios.on(r) } } }
                }
            }, "network-radios-at-exit"),
        )
    }

    fun add(serial: String, radios: PhoneRadios, r: Radios) {
        off[serial] = radios to r
    }

    fun remove(serial: String) {
        off.remove(serial)
    }

    /** A window in this run holds [serial]'s radios off on purpose (Whole phone Offline is on). */
    fun holds(serial: String): Boolean = off.containsKey(serial)

    private const val EXIT_MS = 3_000L
}
