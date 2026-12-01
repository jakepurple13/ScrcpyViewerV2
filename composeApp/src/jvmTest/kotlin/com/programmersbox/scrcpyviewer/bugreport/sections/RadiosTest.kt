package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadiosTest {
    private val dir: Path = createTempDirectory("radios-test")

    // Each read gets its own zip: the cache is keyed by path and modified time, which two quick writes can share.
    private var reads = 0

    /**
     * [services] in the plain DUMPSYS section, [critical] (when given) in a DUMPSYS CRITICAL section before it, under
     * a header whose `Network:` line is [network] (none when null).
     */
    private fun read(services: String, critical: String? = null, network: String? = null, extra: String = ""): RadiosData? {
        val text = "== dumpstate: 2026-12-01 04:06:31\n" +
            (network?.let { "Network: $it\n" } ?: "") + "\n" +
            (critical?.let {
                "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" + it +
                    "------ 0.1s was the duration of 'DUMPSYS CRITICAL' ------\n"
            } ?: "") +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n" + extra
        val zip = writeFixtureZip(dir.resolve("r${reads++}.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var data: RadiosData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readRadios(it, it.header) } }
        return data
    }

    private fun service(name: String, body: String) =
        "-------------------------------------------------------------------------------\n" +
            "DUMP OF SERVICE $name:\n" + body +
            "--------- 0.003s was the duration of dumpsys $name, ending at: 2026-12-01 04:08:15\n"

    // The NUU report's line: Android 12 writes the standard as a number and leaves the IP out.
    private val nuuWifi = service(
        "wifi",
        "Verbose logging is off\n" +
            "mWifiInfo SSID: \"NETGEAR70\", BSSID: 24:e5:0f:2a:6d:f4, MAC: ea:81:3c:27:6b:ad, Security type: 2, " +
            "Supplicant state: COMPLETED, Wi-Fi standard: 5, RSSI: -47, Link speed: 390Mbps, Tx Link speed: 390Mbps, " +
            "Max Supported Tx Link speed: 433Mbps, Rx Link speed: 6Mbps, Max Supported Rx Link speed: 433Mbps, " +
            "Frequency: 5745MHz, Net ID: 3\n",
    )

    // The Galaxy A15's line: the standard by name, with the IP.
    private val a15Wifi = service(
        "wifi",
        "Wi-Fi is enabled\n" +
            "mWifiInfo SSID: \"NETGEAR70\", BSSID: 24:e5:0f:2a:6d:f4, MAC: 42:96:96:99:65:ca, IP: /192.168.86.134, " +
            "Security type: 2, Supplicant state: COMPLETED, Wi-Fi standard: 11ac, RSSI: -50, Link speed: 390Mbps, " +
            "Tx Link speed: 390Mbps, Max Supported Tx Link speed: 433Mbps, Rx Link speed: 433Mbps, " +
            "Max Supported Rx Link speed: 433Mbps, Frequency: 5745MHz\n",
    )

    private fun registry(serviceState: String, signal: String) = service(
        "telephony.registry",
        "last known state:\n" +
            "  Phone Id=0\n" +
            "    mCallState=0\n" +
            "    mServiceState={$serviceState}\n" +
            "    mSignalStrength=SignalStrength:{$signal}\n" +
            "  2026-11-30T12:31:48.322 - notifyServiceStateForSubscriber: subId=1 phoneId=0 state={mVoiceRegState=0(IN_SERVICE), " +
            "mDataRegState=0(IN_SERVICE), mOperatorAlphaLong=Old Carrier}\n",
    )

    private val sentinels = "mCdma=CellSignalStrengthCdma: cdmaDbm=2147483647 cdmaEcio=2147483647 level=0," +
        "mGsm=CellSignalStrengthGsm: rssi=2147483647 ber=2147483647 mTa=2147483647 mLevel=0," +
        "mWcdma=CellSignalStrengthWcdma: ss=2147483647 ber=2147483647 rscp=2147483647 ecno=2147483647 level=0"

    private val noNr = "mNr=CellSignalStrengthNr:{ csiRsrp = 2147483647 csiRsrq = 2147483647 csiCqiReport = [] " +
        "ssRsrp = 2147483647 ssRsrq = 2147483647 ssSinr = 2147483647 level = 0 parametersUseForLevel = 0 }"

    private val nuuState = "mVoiceRegState=0(IN_SERVICE), mDataRegState=0(IN_SERVICE), mChannelNumber=66536, " +
        "mOperatorAlphaLong=Verizon Wireless, mOperatorAlphaShort=VzW, getRilVoiceRadioTechnology=0(Unknown), " +
        "getRilDataRadioTechnology=14(LTE), mIsEmergencyOnly=false"

    private val outOfService = "mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=1(OUT_OF_SERVICE), " +
        "mOperatorAlphaLong=null, mOperatorAlphaShort=null, getRilDataRadioTechnology=14(LTE)"

    private val nuuBluetooth = service(
        "bluetooth_manager",
        "Bluetooth Status\n" +
            "  enabled: false\n" +
            "  state: OFF\n" +
            "  address: 00:11:22:33:44:55\n" +
            "  name: Gabb Phone 4\n\n" +
            "Bluetooth never enabled!\n",
    )

    private val a15Bluetooth = service(
        "bluetooth_manager",
        "Service host process PID: 1886\n" +
            "Bluetooth Status\n" +
            "  enabled: true\n" +
            "  state: ON\n" +
            "  address: XX:XX:XX:XX:8E:97\n" +
            "  name: Galaxy A15 5G\n\n" +
            "BluetoothRemoteDevices\n" +
            "  Bonded devices: 2\n" +
            "    00:11:22:33:44:55(Public ) => XX:XX:XX:XX:XX:XX(Unknown) [ DUAL ] [0x240404] [ACL BR/EDR:N LE:N] Pixel Buds\n" +
            "    66:77:88:99:AA:BB [ CLASSIC ][ 0x200404 ] Car Kit\n\n" +
            "  Other devices: 1\n" +
            "    XX:XX:XX:XX:83:FB(Public ) => XX:XX:XX:XX:XX:XX(Unknown) [  LE  ] [0x001F00] CMF Clip Pro\n",
    )

    @Test
    fun nuuWifiLine() {
        val wifi = assertNotNull(read(nuuWifi)?.wifi)
        assertEquals("NETGEAR70", wifi.ssid)
        assertEquals(-47, wifi.rssi)
        assertEquals("Wi-Fi 5", wifi.standard)
        assertEquals(390, wifi.linkMbps)
        assertEquals(390, wifi.txMbps)
        assertEquals(6, wifi.rxMbps)
        assertEquals("COMPLETED", wifi.state)
        assertEquals("24:e5:0f:2a:6d:f4", wifi.bssid, "kept in the data; the screen hides it")
        assertEquals("ea:81:3c:27:6b:ad", wifi.mac)
        assertNull(wifi.ip, "Android 12 leaves the IP out")
    }

    @Test
    fun a15WifiLine() {
        val wifi = assertNotNull(read(a15Wifi)?.wifi)
        assertEquals("Wi-Fi 5", wifi.standard)
        assertEquals(-50, wifi.rssi)
        assertEquals("192.168.86.134", wifi.ip)
        assertEquals(433, wifi.rxMbps)
    }

    @Test
    fun wifiStandards() {
        assertEquals("Wi-Fi 4", wifiStandard("4"))
        assertEquals("Wi-Fi 4", wifiStandard("11n"))
        assertEquals("Wi-Fi 6", wifiStandard("6"))
        assertEquals("Wi-Fi 6", wifiStandard("11ax"))
        assertEquals("Wi-Fi 7", wifiStandard("11be"))
        assertEquals("Wi-Fi 7", wifiStandard("8"), "Android's WIFI_STANDARD_11BE is 8")
        assertEquals("802.11ad", wifiStandard("7"), "Android's 7 is 11ad (60 GHz)")
        assertEquals("Legacy", wifiStandard("1"))
        assertNull(wifiStandard("0"))
        assertNull(wifiStandard("unknown"))
    }

    @Test
    fun disconnectedWifi() {
        val wifi = assertNotNull(
            read(
                service(
                    "wifi",
                    "mWifiInfo SSID: <unknown ssid>, BSSID: <none>, MAC: 02:00:00:00:00:00, Supplicant state: DISCONNECTED, " +
                        "Wi-Fi standard: 0, RSSI: -127, Link speed: -1Mbps, Tx Link speed: -1Mbps, Rx Link speed: -1Mbps\n",
                ),
            )?.wifi,
        )
        assertEquals("DISCONNECTED", wifi.state)
        assertNull(wifi.ssid)
        assertNull(wifi.bssid)
        assertNull(wifi.mac)
        assertNull(wifi.rssi, "-127 is no reading")
        assertNull(wifi.linkMbps)
        assertNull(wifi.standard)
    }

    @Test
    fun ssidWithCommaAndQuotes() {
        val wifi = read(service("wifi", "mWifiInfo SSID: \"Cafe, upstairs\", BSSID: <none>, RSSI: -70\n"))?.wifi
        assertEquals("Cafe, upstairs", wifi?.ssid)
        assertEquals(-70, wifi?.rssi)
    }

    @Test
    fun wifiOff() {
        val wifi = read(service("wifi", "Wi-Fi is disabled\n"))?.wifi
        assertEquals("Off", wifi?.state)
    }

    @Test
    fun lteSignal() {
        val lte = "mLte=CellSignalStrengthLte: rssi=-93 rsrp=-109 rsrq=-9 rssnr=4 cqiTableIndex=2147483647 cqi=0 ta=0 " +
            "level=1 parametersUseForLevel=0"
        val cell = assertNotNull(read(registry(nuuState, "$sentinels,$lte,$noNr,primary=CellSignalStrengthLte"))?.cell)
        assertEquals(-109, cell.rsrp)
        assertEquals(-93, cell.rssi)
        assertEquals(1, cell.level)
        assertEquals("LTE", cell.type)
        assertEquals("Verizon Wireless", cell.carrier, "the current state, not the history line")
        assertEquals("IN_SERVICE", cell.voiceState)
        assertEquals("IN_SERVICE", cell.dataState)
    }

    @Test
    fun nrSignal() {
        val nr = "mNr=CellSignalStrengthNr:{ csiRsrp = 2147483647 ssRsrp = -98 ssRsrq = -11 level = 3 }"
        val lteNone = "mLte=CellSignalStrengthLte: rssi=2147483647 rsrp=2147483647 level=0"
        val cell = assertNotNull(read(registry(nuuState, "$sentinels,$lteNone,$nr,primary=CellSignalStrengthNr"))?.cell)
        assertEquals(-98, cell.rsrp)
        assertNull(cell.rssi)
        assertEquals(3, cell.level)
        assertEquals("5G", cell.type)
    }

    @Test
    fun sentinelsAreNotReported() {
        val lteNone = "mLte=CellSignalStrengthLte: rssi=2147483647 rsrp=2147483647 rsrq=2147483647 level=0"
        val cell = assertNotNull(read(registry(outOfService, "$sentinels,$lteNone,$noNr,primary=CellSignalStrengthLte"))?.cell)
        assertNull(cell.rsrp)
        assertNull(cell.rssi)
        assertNull(cell.level, "a level without a reading is not reported")
        assertEquals("OUT_OF_SERVICE", cell.voiceState)
        assertEquals("OUT_OF_SERVICE", cell.dataState)
        assertNull(cell.carrier, "mOperatorAlphaLong=null")
        assertEquals("LTE", cell.type, "the data radio's technology without a signal")
    }

    @Test
    fun carrierFallsBackToHeader() {
        val lteNone = "mLte=CellSignalStrengthLte: rssi=2147483647 rsrp=2147483647 level=0"
        val cell = read(registry(outOfService, "$sentinels,$lteNone"), network = "Verizon Wireless")?.cell
        assertEquals("Verizon Wireless", cell?.carrier)
        // No telephony dump at all: the header's carrier alone.
        assertEquals("T-Mobile", read(nuuWifi, network = "T-Mobile")?.cell?.carrier)
        // The Galaxy A15 header's empty line: no carrier, no cellular card.
        assertNull(read(nuuWifi, network = ",")?.cell)
    }

    // The Galaxy A15's phone process dump (shortened): no telephony.registry; two phones, each a GsmCdmaPhone part.
    private val a15Platform =
        "------ APP SERVICES PLATFORM (/system/bin/dumpsys -T 60000 activity service all-platform-non-critical) ------\n" +
            "SERVICE com.android.phone/.TelephonyDebugService 93c910 pid=2526 user=0\n" +
            "      GsmCdmaPhone extends:\n" +
            "       mPhoneId=0\n" +
            "      ServiceStateTracker:\n" +
            "       mSS={mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=1(OUT_OF_SERVICE), mChannelNumber=66986, " +
            "mOperatorAlphaLong=, mOperatorAlphaShort=, getRilDataRadioTechnology=14(LTE)}\n" +
            "       mNewSS={mVoiceRegState=0(IN_SERVICE), mDataRegState=0(IN_SERVICE), mOperatorAlphaLong=Not Current}\n" +
            "       mLastSignalStrength=SignalStrength:{mCdma=Invalid,mGsm=Invalid,mWcdma=Invalid,mTdscdma=Invalid," +
            "mLte=CellSignalStrengthLte: rssi=-80 rsrp=-70 level=4,mNr=Invalid,primary=CellSignalStrengthLte}\n" +
            "       mSignalStrength=SignalStrength:{mCdma=Invalid,mGsm=Invalid,mWcdma=Invalid,mTdscdma=Invalid," +
            "mLte=CellSignalStrengthLte: rssi=-97 rsrp=-96 rsrq=-13 rssnr=0 cqiTableIndex=1 cqi=2147483647 ta=2147483647 " +
            "level=2 parametersUseForLevel=1,mNr=Invalid,SignalBarInfo{ lteLevel=2 },rat=14,primary=CellSignalStrengthLte}\n" +
            "      SemGsmCdmaPhone extends:\n" +
            "        GsmCdmaPhone extends:\n" +
            "         mPhoneId=1\n" +
            "          mSS={mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=1(OUT_OF_SERVICE), mChannelNumber=-1}\n" +
            "          mSignalStrength=SignalStrength:{mCdma=Invalid,mGsm=Invalid,mWcdma=Invalid,mTdscdma=Invalid," +
            "mLte=Invalid,mNr=Invalid,SignalBarInfo{ no level },rat=14,primary=CellSignalStrengthLte}\n" +
            "------ 0.923s was the duration of 'APP SERVICES PLATFORM' ------\n"

    // DUMPSYS CRITICAL activity's copy: state only.
    private val activityStates = service(
        "activity",
        "      Current active data subId=1\n" +
            "      Service states:\n" +
            "        1={mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=1(OUT_OF_SERVICE), mChannelNumber=66986, " +
            "mOperatorAlphaLong=null, getRilDataRadioTechnology=14(LTE)}\n" +
            "      Current user id=0\n",
    )

    // Wi-Fi's own history lines are never read as the cellular state.
    private val wifiHistory = service(
        "wifi",
        "rec[0]: time=11-30 17:00:00.000 processed=DefaultState what=CMD_TELEPHONY_SERVICE_STATE_CHANGED " +
            "{mVoiceRegState=0(IN_SERVICE), mDataRegState=0(IN_SERVICE)}\n",
    )

    @Test
    fun samsungPhoneProcessFallback() {
        val cell = assertNotNull(read(wifiHistory + activityStates, network = ",", extra = a15Platform)?.cell)
        assertEquals("OUT_OF_SERVICE", cell.voiceState, "mSS, not mNewSS")
        assertEquals("OUT_OF_SERVICE", cell.dataState)
        assertEquals(-96, cell.rsrp, "mSignalStrength, not mLastSignalStrength")
        assertEquals(-97, cell.rssi)
        assertEquals(2, cell.level)
        assertEquals("LTE", cell.type)
        assertNull(cell.carrier, "mOperatorAlphaLong= is empty")
    }

    @Test
    fun activityServiceStatesFallback() {
        val cell = assertNotNull(read(wifiHistory, critical = activityStates)?.cell)
        assertEquals("OUT_OF_SERVICE", cell.voiceState)
        assertEquals("OUT_OF_SERVICE", cell.dataState)
        assertEquals("LTE", cell.type)
        assertNull(cell.rsrp, "no signal in that list")
        assertNull(cell.carrier)
    }

    @Test
    fun registryBeatsFallbacks() {
        val lte = "mLte=CellSignalStrengthLte: rssi=-93 rsrp=-102 level=2"
        val cell = read(registry(nuuState, "$sentinels,$lte") + activityStates, extra = a15Platform)?.cell
        assertEquals("IN_SERVICE", cell?.voiceState)
        assertEquals(-102, cell?.rsrp)
    }

    @Test
    fun lastBlockWins() {
        // A short CRITICAL snapshot first, then the full one: the later block's value is read.
        val early = service("wifi", "mWifiInfo SSID: \"Old\", RSSI: -80\n")
        val wifi = read(a15Wifi, critical = early)?.wifi
        assertEquals("NETGEAR70", wifi?.ssid)
        assertEquals(-50, wifi?.rssi)
    }

    @Test
    fun bluetoothOffAndOn() {
        val off = assertNotNull(read(nuuBluetooth)?.bluetooth)
        assertEquals(false, off.on)
        assertEquals("Gabb Phone 4", off.name)
        assertEquals(emptyList(), off.bonded)

        val on = assertNotNull(read(a15Bluetooth)?.bluetooth)
        assertEquals(true, on.on)
        assertEquals("Galaxy A15 5G", on.name)
        assertEquals(listOf("Pixel Buds", "Car Kit"), on.bonded, "names only, other devices left out")
        assertTrue(on.bonded.none { ':' in it }, "no addresses")
    }

    @Test
    fun bondedNamesKeepTheirBracketsAndRepeatsAreDropped() {
        val bt = read(
            service(
                "bluetooth_manager",
                "Bluetooth Status\n  enabled: true\n  name: Phone\n" +
                    "  Bonded devices: 3\n" +
                    "    00:11:22:33:44:55(Public ) => XX:XX:XX:XX:XX:XX(Unknown) [ DUAL ] [0x240404] Bob's [Work] Buds\n" +
                    "    66:77:88:99:AA:BB [ CLASSIC ][ 0x200404 ] Car Kit\n" +
                    "    66:77:88:99:AA:CC [ CLASSIC ][ 0x200404 ] Car Kit\n" +
                    "    11:22:33:44:55:66 Watch\n\n",
            ),
        )?.bluetooth
        assertEquals(listOf("Bob's [Work] Buds", "Car Kit", "Watch"), bt?.bonded)
    }

    @Test
    fun bluetoothStateWithoutEnabledLine() {
        val bt = read(service("bluetooth_manager", "Bluetooth Status\n  state: ON\n  name: Phone\n"))?.bluetooth
        assertEquals(true, bt?.on)
    }

    @Test
    fun signalLabels() {
        assertEquals("excellent", signalLabel(-47))
        assertEquals("excellent", signalLabel(-55))
        assertEquals("good", signalLabel(-56))
        assertEquals("good", signalLabel(-67))
        assertEquals("fair", signalLabel(-68))
        assertEquals("fair", signalLabel(-80))
        assertEquals("poor", signalLabel(-81))
    }

    @Test
    fun nothingIsNull() {
        assertNull(read(service("battery", "  level: 50\n")))
    }

    @Test
    fun allThree() {
        val lte = "mLte=CellSignalStrengthLte: rssi=-93 rsrp=-102 level=2"
        val data = assertNotNull(read(nuuWifi + registry(nuuState, "$sentinels,$lte") + nuuBluetooth))
        assertNotNull(data.wifi)
        assertNotNull(data.cell)
        assertNotNull(data.bluetooth)
    }
}
