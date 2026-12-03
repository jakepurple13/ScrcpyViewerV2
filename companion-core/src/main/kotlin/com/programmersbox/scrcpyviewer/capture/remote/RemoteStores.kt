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
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private val storeJson = Json { ignoreUnknownKeys = true }

/** Writes [text] to a temporary file, then renames it over [file]: a crash mid-write leaves the old file whole. */
internal fun writeAtomically(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(text)
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

/** This device's lasting iroh identity: its id is what linked computers trust. */
class IdentityStore(private val dir: File) {
    @Synchronized
    fun loadOrCreate(): SecretIdentity {
        val file = File(dir, "identity.key")
        if (file.isFile && file.length() == 32L) return SecretIdentity(file.readBytes())
        val fresh = SecretIdentity.generate()
        dir.mkdirs()
        val tmp = File(dir, "identity.key.tmp")
        tmp.writeBytes(fresh.bytes)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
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

    private fun load(): List<LinkedComputer> =
        runCatching { storeJson.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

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
class RemotePrefs(dir: File) {
    @Serializable
    private data class Prefs(val enabled: Boolean = false)

    private val file = File(dir, "remote.json")

    var enabled: Boolean
        @Synchronized get() = runCatching { storeJson.decodeFromString(Prefs.serializer(), file.readText()).enabled }
            .getOrDefault(false)
        @Synchronized set(value) = writeAtomically(file, storeJson.encodeToString(Prefs.serializer(), Prefs(value)))
}
