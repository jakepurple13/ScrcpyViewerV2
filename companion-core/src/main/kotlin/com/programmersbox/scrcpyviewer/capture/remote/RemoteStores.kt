package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.SecretIdentity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private val storeJson = Json { ignoreUnknownKeys = true }

/**
 * Writes [bytes] to a temporary file, syncs it to disk, then renames it over [file]: a crash or power cut mid-write
 * leaves the old file whole (without the sync, a power cut can land the rename before the data).
 */
internal fun writeAtomically(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    FileOutputStream(tmp).use {
        it.write(bytes)
        it.fd.sync()
    }
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

internal fun writeAtomically(file: File, text: String) = writeAtomically(file, text.toByteArray(Charsets.UTF_8))

/** Moves an unreadable [file] to `<name>.bad` (replacing an older one), so the next write can't destroy it. */
internal fun keepAside(file: File) {
    if (!file.exists()) return
    runCatching {
        Files.move(file.toPath(), File(file.parentFile, file.name + ".bad").toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** This device's lasting iroh identity: its id is what linked computers trust. */
class IdentityStore(private val dir: File) {
    @Synchronized
    fun loadOrCreate(): SecretIdentity {
        val file = File(dir, "identity.key")
        if (file.isFile && file.length() == 32L) return SecretIdentity(file.readBytes())
        keepAside(file) // a damaged key: linked computers know the old id, so keep it for recovery
        val fresh = SecretIdentity.generate()
        writeAtomically(file, fresh.bytes)
        return fresh
    }
}

enum class LinkVia { Usb, Code }

/** A computer allowed to reach this device's adb. */
@Serializable
data class LinkedComputer(val id: PeerId, val name: String, val linkedAt: Long, val via: LinkVia)

/** The computers this device accepts links from (spec 6), in `linked.json`. */
class LinkedComputers(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, "linked.json")
    private val serializer = ListSerializer(LinkedComputer.serializer())
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<LinkedComputer>> = _all.asStateFlow()

    /** Missing: empty. Unreadable: empty too, with the file kept aside as `linked.json.bad`, never overwritten. */
    private fun load(): List<LinkedComputer> {
        if (!file.exists()) return emptyList()
        return runCatching { storeJson.decodeFromString(serializer, file.readText()) }.getOrElse {
            keepAside(file)
            emptyList()
        }
    }

    /** Adds [id], or renames it if already linked (keeping when it was first linked). */
    @Synchronized
    fun add(id: PeerId, name: String, via: LinkVia) {
        val current = _all.value
        val known = current.firstOrNull { it.id == id }
        val next = if (known != null) current.map { if (it.id == id) it.copy(name = name) else it }
        else current + LinkedComputer(id, name, clock(), via)
        save(next)
    }

    @Synchronized
    fun remove(id: PeerId) = save(_all.value.filterNot { it.id == id })

    fun find(id: PeerId): LinkedComputer? = _all.value.firstOrNull { it.id == id }

    private fun save(list: List<LinkedComputer>) {
        writeAtomically(file, storeJson.encodeToString(serializer, list))
        _all.value = list
    }
}

/** Whether remote access is on, in `remote.json`; the service reads it when Android restarts it. */
private val sharedLinked = HashMap<String, LinkedComputers>()

/**
 * The one [LinkedComputers] for [dir] in this process: the service and the Link screen share it, so a computer linked
 * on screen is in the service's list at once.
 */
fun sharedLinkedComputers(dir: File): LinkedComputers = synchronized(sharedLinked) {
    sharedLinked.getOrPut(dir.canonicalPath) { LinkedComputers(dir) }
}

/**
 * Remote-access settings in `remote.json`: whether it is on, the relay the last computer set ([relayUrls] empty
 * means the public relay; [relaySetBy] names that computer), and whether the companion's adb key is paired
 * ([adbPaired]). Each write keeps the other fields.
 */
class RemotePrefs(dir: File) {
    @Serializable
    private data class Prefs(
        val enabled: Boolean = false,
        val relayUrls: List<String> = emptyList(),
        val relaySetBy: String? = null,
        val adbPaired: Boolean = false,
    )

    private val file = File(dir, "remote.json")

    private fun read(): Prefs = runCatching { storeJson.decodeFromString(Prefs.serializer(), file.readText()) }
        .getOrDefault(Prefs())

    private fun write(p: Prefs) = writeAtomically(file, storeJson.encodeToString(Prefs.serializer(), p))

    var enabled: Boolean
        @Synchronized get() = read().enabled
        @Synchronized set(value) = write(read().copy(enabled = value))

    val relayUrls: List<String>
        @Synchronized get() = read().relayUrls

    /** Whether this device trusts the companion's own adb key (set after a Wireless debugging pairing). */
    var adbPaired: Boolean
        @Synchronized get() = read().adbPaired
        @Synchronized set(value) = write(read().copy(adbPaired = value))

    val relaySetBy: String?
        @Synchronized get() = read().relaySetBy

    /** Saves the relay [setBy] (a computer's name) chose; returns whether the URLs changed. */
    @Synchronized
    fun setRelay(urls: List<String>, setBy: String?): Boolean {
        val current = read()
        write(current.copy(relayUrls = urls, relaySetBy = setBy))
        return current.relayUrls != urls
    }
}
