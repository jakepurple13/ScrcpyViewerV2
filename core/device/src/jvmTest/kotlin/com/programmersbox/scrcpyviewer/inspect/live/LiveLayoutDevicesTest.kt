package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LiveLayoutDevicesTest {
    private val phone = FakeLayoutPhone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val live = LiveLayout(phone, scope, { "Mac" }, { true }, "1.35.0")
    private val devices = MutableStateFlow<List<Device>>(emptyList())

    private fun device(serial: String, state: DeviceState = DeviceState.Device, transportId: Long? = 1) =
        Device(serial, state, state.name.lowercase(), null, null, transportId, isTcp = false)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        phone.close()
    }

    private suspend fun until(what: String, check: () -> Boolean) = withTimeout(3_000) {
        while (!check()) delay(20)
    }

    @Test
    fun aDeviceThatLeavesIsClosedAndProbedWhenBack(): Unit = runBlocking {
        scope.followDevices(live, devices)
        devices.value = listOf(device("S"))
        until("probed") { live.state("S") is LiveState.On }
        assertEquals(1, phone.hellos.size)
        devices.value = emptyList()
        until("closed") { live.state("S") == LiveState.Off }
        until("forward removed") { phone.removed.isNotEmpty() }
        devices.value = listOf(device("S"))
        until("probed again") { live.state("S") is LiveState.On }
        assertEquals(2, phone.hellos.size)
    }

    @Test
    fun anOfflineDeviceIsNotProbed(): Unit = runBlocking {
        scope.followDevices(live, devices)
        devices.value = listOf(device("U", DeviceState.Unauthorized), device("O", DeviceState.Offline))
        delay(300)
        assertEquals(0, phone.hellos.size)
        devices.value = listOf(device("U"))
        until("probed once authorized") { live.state("U") is LiveState.On }
        assertIs<LiveState.On>(live.state("U"))
    }

    @Test
    fun aReplugTheTrackerMissedIsCaughtByItsNewTransport(): Unit = runBlocking {
        scope.followDevices(live, devices)
        devices.value = listOf(device("S", transportId = 1))
        until("probed") { live.state("S") is LiveState.On }
        // Unplug and replug inside one poll: the StateFlow only shows the new transport id.
        devices.value = listOf(device("S", transportId = 2))
        until("old connection closed") { phone.removed.isNotEmpty() }
        until("probed again") { phone.hellos.size == 2 && live.state("S") is LiveState.On }
    }
}
