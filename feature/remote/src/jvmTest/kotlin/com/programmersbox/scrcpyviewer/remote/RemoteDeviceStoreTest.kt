package com.programmersbox.scrcpyviewer.remote

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteDeviceStoreTest {
    private val dir = Files.createTempDirectory("remote-store")
    private val file = dir.resolve("remote-devices.json")
    private var now = 1_000L
    private val refused = HashSet<Int>()

    private fun store() = RemoteDeviceStore(file, clock = { now }, portFree = { it !in refused })
    private fun peer(c: Char) = PeerId(c.toString().repeat(64))
    private fun hello(name: String = "Pixel 8", kind: DeviceKind = DeviceKind.Phone) =
        RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, kind, Edition.Phone, name)

    @Test
    fun addAssignsLowestFreePort() {
        val s = store()
        assertEquals(41000, s.add(peer('a'), hello(), "AAA").port)
        assertEquals(41001, s.add(peer('b'), hello(), "BBB").port)
        refused += 41002
        assertEquals(41003, s.add(peer('c'), hello(), "CCC").port)
        assertEquals("127.0.0.1:41000", s.devices.value.first().adbSerial)
    }

    @Test
    fun persistsAcrossInstances() {
        val s = store()
        val r = s.add(peer('a'), hello("Tab", DeviceKind.Tablet), "AAA")
        assertEquals(listOf(r), store().devices.value)
        assertEquals(DeviceKind.Tablet, store().devices.value.single().kind)
        assertEquals(1_000L, r.linkedAt)
    }

    @Test
    fun relinkKeepsPort() {
        val s = store()
        s.add(peer('a'), hello(), "AAA")
        val first = s.add(peer('b'), hello(), "BBB")
        now = 5_000
        val relinked = s.add(peer('c'), hello("Pixel 8 Pro"), "BBB")
        assertEquals(first.port, relinked.port)
        assertEquals(peer('c'), relinked.id)
        assertEquals("Pixel 8 Pro", relinked.name)
        assertEquals(first.linkedAt, relinked.linkedAt)
        assertEquals(2, s.devices.value.size)
    }

    @Test
    fun addKnownIdRenames() {
        val s = store()
        s.add(peer('a'), hello(), "AAA")
        s.add(peer('a'), hello("Renamed"), "AAA")
        assertEquals("Renamed", s.devices.value.single().name)
    }

    @Test
    fun renamePersists() {
        val s = store()
        s.add(peer('a'), hello("Pixel 8"), "AAA")
        s.rename(peer('a'), "  Desk phone ")
        assertEquals("Desk phone", s.devices.value.single().name)
        assertEquals("Desk phone", store().devices.value.single().name, "saved to the file")
    }

    @Test
    fun blankRenameKeepsName() {
        val s = store()
        s.add(peer('a'), hello("Pixel 8"), "AAA")
        s.rename(peer('a'), "   ")
        s.rename(peer('a'), "")
        assertEquals("Pixel 8", s.devices.value.single().name)
        assertEquals("Pixel 8", store().devices.value.single().name)
    }

    @Test
    fun removeFreesPort() {
        val s = store()
        s.add(peer('a'), hello(), "AAA")
        s.remove(peer('a'))
        assertEquals(41000, s.add(peer('b'), hello(), "BBB").port)
    }

    @Test
    fun touchUpdatesLastSeenAndEnabledToggles() {
        val s = store()
        s.add(peer('a'), hello(), "AAA")
        assertNull(s.devices.value.single().lastSeen)
        s.touch(peer('a'), 9_000)
        s.setEnabled(peer('a'), false)
        val r = store().devices.value.single()
        assertEquals(9_000L, r.lastSeen)
        assertEquals(false, r.enabled)
    }

    @Test
    fun byAdbSerialFindsRecord() {
        val s = store()
        val r = s.add(peer('a'), hello(), "AAA")
        assertEquals(r, s.byAdbSerial("127.0.0.1:41000"))
        assertNull(s.byAdbSerial("127.0.0.1:41001"))
    }

    @Test
    fun identityIsStableAndOwnerOnly() {
        val idFile = dir.resolve("remote-identity.json")
        val first = DesktopIdentityStore(idFile).loadOrCreate()
        val second = DesktopIdentityStore(idFile).loadOrCreate()
        assertContentEquals(first.bytes, second.bytes)
        if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(idFile)))
        }
    }

    @Test
    fun relinkTurnsRemoteAccessBackOn() {
        val s = store()
        val r = s.add(peer('a'), hello(), "AAA")
        s.setEnabled(r.id, false)
        assertEquals(true, s.add(peer('b'), hello(), "AAA").enabled)
        assertEquals(true, s.devices.value.single().enabled)
    }

    @Test
    fun identityIsStableWhenItCannotBeSaved() {
        // The parent "directory" is a file: every save fails.
        val blocker = Files.createFile(dir.resolve("not-a-dir"))
        val ids = DesktopIdentityStore(blocker.resolve("remote-identity.json"))
        assertEquals(ids.loadOrCreate().bytes.toList(), ids.loadOrCreate().bytes.toList())
    }

    @Test
    fun learnedSerialReplacesPlaceholder() {
        val s = store()
        val r = s.add(peer('a'), hello(), codeSerial(peer('a')))
        s.learnSerial(peer('a'), "3A28HW")
        assertEquals("3A28HW", s.devices.value.single().hardwareSerial)
        assertEquals(r.port, s.devices.value.single().port)
        s.learnSerial(peer('a'), "3A28HW") // unchanged: no write
        assertEquals(1, s.devices.value.size)
    }

    @Test
    fun linkingAgainByCodeKeepsTheLearnedSerial() {
        // Set up over USB (real serial), then linked by code with the same id: the placeholder must not replace it.
        val s = store()
        s.add(peer('a'), hello(), "3A28HW")
        s.add(peer('a'), hello(), codeSerial(peer('a')))
        assertEquals("3A28HW", s.devices.value.single().hardwareSerial)
    }

    @Test
    fun learnedSerialMergesOlderRecord() {
        // Linked over USB once (b), then by code (a): the same phone, one row.
        val s = store()
        s.add(peer('b'), hello(), "3A28HW")
        val code = s.add(peer('a'), hello(), codeSerial(peer('a')))
        s.learnSerial(peer('a'), "3A28HW")
        val only = s.devices.value.single()
        assertEquals(peer('a'), only.id)
        assertEquals("3A28HW", only.hardwareSerial)
        assertEquals(code.port, only.port, "the live link's port stays")
    }

    @Test
    fun setParkedPersists() {
        val s = store()
        s.add(peer('a'), hello(), "AAA")
        s.setParked(peer('a'), Parked(ParkReason.EndedOnPhone, 5))
        assertEquals(Parked(ParkReason.EndedOnPhone, 5), store().devices.value.single().parked)
        s.setParked(peer('a'), null)
        assertNull(store().devices.value.single().parked)
    }

    @Test
    fun connectAgainClearsParkAndEnables() {
        val s = store()
        s.add(peer('a'), hello(), "AAA")
        s.setEnabled(peer('a'), false)
        s.setParked(peer('a'), Parked(ParkReason.Disconnected, 7, failed = true))
        s.connectAgain(peer('a'))
        val r = store().devices.value.single()
        assertEquals(true, r.enabled)
        assertNull(r.parked)
    }

    @Test
    fun addClearsPark() {
        // Setting the phone up again on its cable brings it back, wherever it was parked.
        val s = store()
        s.add(peer('a'), hello(), "AAA")
        s.setEnabled(peer('a'), false)
        s.setParked(peer('a'), Parked(ParkReason.Disconnected, 7))
        s.add(peer('a'), hello(), "AAA")
        val r = store().devices.value.single()
        assertEquals(true, r.enabled)
        assertNull(r.parked)
    }

    @Test
    fun oldFileWithoutParkedLoads() {
        store().add(peer('a'), hello(), "AAA")
        // An older app wrote no "parked" key at all.
        file.toFile().writeText(file.toFile().readText().replace(Regex(""","parked":\{[^}]*\}"""), ""))
        assertNull(store().devices.value.single().parked)
    }
}
