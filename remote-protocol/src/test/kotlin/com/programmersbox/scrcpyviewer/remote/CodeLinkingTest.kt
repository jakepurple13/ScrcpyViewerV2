package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Real time throughout: the KDF is real work (about 0.5 s per derivation). */
class CodeLinkingTest {
    private val transport = InMemoryTransport()
    private val deviceHello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 9", "SERIAL1")
    private val desktopHello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Computer, Edition.Desktop, "Studio MacBook")
    private val deviceId = transport.peerIdOf(SecretIdentity.generate())

    private suspend fun desktopEndpoint() = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)

    @Test fun rightCodeLinksBothSides(): Unit = runBlocking {
        val code = PairingCode.parse("482913")!!
        val keys = code.deriveKeys() // before the offer starts, so it binds at once; the desktop derives after
        val desktop = desktopEndpoint()
        val offer = async(Dispatchers.Default) {
            offerCode(transport, RelayConfig.Public, keys, deviceHello, deviceId, approve = { _, _ -> true })
        }
        delay(100)
        val result = withTimeout(30.seconds) { linkByCode(transport, desktop, code, desktopHello) }
        assertEquals(LinkResult.Linked(deviceHello, deviceId), result)
        assertEquals(OfferResult.Linked(desktopHello, desktop.id), withTimeout(30.seconds) { offer.await() })
    }

    @Test fun bothSidesShowTheSameMatchCode(): Unit = runBlocking {
        val code = PairingCode.parse("482913")!!
        val keys = code.deriveKeys()
        val desktop = desktopEndpoint()
        val onDevice = java.util.concurrent.atomic.AtomicReference<String>()
        val onDesktop = java.util.concurrent.atomic.AtomicReference<String>()
        val offer = async(Dispatchers.Default) {
            offerCode(transport, RelayConfig.Public, keys, deviceHello, deviceId, approve = { _, match ->
                onDevice.set(match)
                withTimeout(5.seconds) { while (onDesktop.get() == null) delay(10) }
                onDesktop.get() == match // the owner compares the two screens
            })
        }
        delay(100)
        val result = withTimeout(30.seconds) {
            linkByCode(transport, desktop, code, desktopHello, onMatchCode = { onDesktop.set(it) })
        }
        assertIs<LinkResult.Linked>(result)
        assertEquals(onDesktop.get(), onDevice.get())
        assertTrue(onDevice.get().matches(Regex("\\d{4}")))
        assertIs<OfferResult.Linked>(withTimeout(30.seconds) { offer.await() })
    }

    @Test fun desktopGivingUpEndsTheAskWithoutLinking(): Unit = runBlocking {
        // The desktop stops waiting (its dialog closed, or its timer ran out) while the owner is still asked.
        val code = PairingCode.parse("482913")!!
        val keys = code.deriveKeys()
        val desktop = desktopEndpoint()
        val askCancelled = CompletableDeferred<Unit>()
        val offer = async(Dispatchers.Default) {
            offerCode(transport, RelayConfig.Public, keys, deviceHello, deviceId, approve = { _, _ ->
                try { awaitCancellation() } finally { askCancelled.complete(Unit) }
            })
        }
        delay(100)
        val result = withTimeout(30.seconds) { linkByCode(transport, desktop, code, desktopHello, approvalTimeout = 300.milliseconds) }
        assertIs<LinkResult.Failed>(result)
        assertEquals(OfferResult.Abandoned, withTimeout(10.seconds) { offer.await() })
        withTimeout(1.seconds) { askCancelled.await() }
    }

    @Test fun wrongCodeFindsNothing(): Unit = runBlocking {
        val keys = PairingCode.parse("482913")!!.deriveKeys()
        val desktop = desktopEndpoint()
        val offer = async(Dispatchers.Default) {
            offerCode(transport, RelayConfig.Public, keys, deviceHello, deviceId, approve = { _, _ -> true })
        }
        delay(100)
        assertEquals(LinkResult.WrongCodeOrGone, linkByCode(transport, desktop, PairingCode.parse("482914")!!, desktopHello))
        assertTrue(offer.isActive, "nothing reached the device, so its code is still up")
        offer.cancel()
    }

    @Test fun badProofBurnsTheCode(): Unit = runBlocking {
        val code = PairingCode.parse("482913")!!
        val keys = code.deriveKeys()
        val offer = async(Dispatchers.Default) {
            offerCode(transport, RelayConfig.Public, keys, deviceHello, deviceId, approve = { _, _ -> true })
        }
        delay(500)
        val attacker = desktopEndpoint()
        val codeId = transport.peerIdOf(keys.endpoint)
        val link = attacker.connect(codeId, alpn = ALPN_PAIR)
        val stream = link.openStream()
        val forged = proof(ByteArray(32), "desktop", codeId, attacker.id)
        val reply = withContext(Dispatchers.IO) {
            writePairMessage(stream.output, PairMessage.Request(desktopHello, attacker.id, Base64.getEncoder().encodeToString(forged)))
            readPairMessage(stream.input)
        }
        assertEquals(PairMessage.Rejected("wrong code"), reply)
        link.close()
        assertEquals(OfferResult.WrongCode, withTimeout(30.seconds) { offer.await() })
        assertEquals(LinkResult.WrongCodeOrGone, linkByCode(transport, desktopEndpoint(), code, desktopHello))
    }

    @Test fun ownerDeclines(): Unit = runBlocking {
        val code = PairingCode.parse("120934")!!
        val keys = code.deriveKeys()
        val desktop = desktopEndpoint()
        val offer = async(Dispatchers.Default) {
            offerCode(transport, RelayConfig.Public, keys, deviceHello, deviceId, approve = { _, _ -> false })
        }
        delay(100)
        assertEquals(LinkResult.Declined, withTimeout(30.seconds) { linkByCode(transport, desktop, code, desktopHello) })
        assertEquals(OfferResult.Declined, withTimeout(30.seconds) { offer.await() })
    }

    @Test fun expires(): Unit = runBlocking {
        val keys = PairingCode.parse("555555")!!.deriveKeys()
        val result = offerCode(transport, RelayConfig.Public, keys, deviceHello, deviceId, approve = { _, _ -> true }, lifetime = 300.milliseconds)
        assertIs<OfferResult.Expired>(result)
        // The endpoint is gone: the same identity can be bound again.
        transport.bind(keys.endpoint, RelayConfig.Public, ALPN_PAIR).close()
    }
}
