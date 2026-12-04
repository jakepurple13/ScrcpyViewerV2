package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.selects.select
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Messages on the single stream of a code link. */
@Serializable
sealed interface PairMessage {
    /** Desktop to device. [proof] is base64 of `proof(confirmKey, "desktop", codeEndpoint, desktopId)`. */
    @Serializable @SerialName("Request")
    data class Request(val desktopHello: RemoteControl.Hello, val desktopId: PeerId, val proof: String) : PairMessage

    /**
     * Device to desktop, once the desktop's proof checks out and before the owner is asked: [nonce] (base64, 16
     * bytes) feeds [matchCode], which both screens show.
     */
    @Serializable @SerialName("Challenge")
    data class Challenge(val nonce: String) : PairMessage

    /** Device to desktop, after the owner tapped Allow. [deviceId] is the device's real, lasting id. */
    @Serializable @SerialName("Accepted")
    data class Accepted(val deviceHello: RemoteControl.Hello, val deviceId: PeerId, val proof: String) : PairMessage

    @Serializable @SerialName("Rejected")
    data class Rejected(val reason: String) : PairMessage
}

sealed interface OfferResult {
    data class Linked(val desktop: RemoteControl.Hello, val desktopId: PeerId) : OfferResult
    data object WrongCode : OfferResult
    data object Declined : OfferResult
    data object Expired : OfferResult

    /** The computer went away (closed its side, or the answer couldn't reach it) while the owner was asked. */
    data object Abandoned : OfferResult
}

sealed interface LinkResult {
    data class Linked(val device: RemoteControl.Hello, val deviceId: PeerId) : LinkResult

    /** No device shows this code, or the device said the code was wrong. The desktop can't tell which, by design. */
    data object WrongCodeOrGone : LinkResult
    data object Declined : LinkResult
    data class Failed(val reason: String) : LinkResult
}

private const val WRONG_CODE = "wrong code"
private const val DECLINED = "declined"
private val pairJson = Json { ignoreUnknownKeys = true }

internal fun writePairMessage(out: OutputStream, m: PairMessage) =
    writeJsonLine(out, pairJson.encodeToString(PairMessage.serializer(), m))

/** Null at EOF; [IOException] for an overlong line or a message that doesn't parse. */
internal fun readPairMessage(input: InputStream): PairMessage? {
    val line = readJsonLine(input) ?: return null
    return try {
        pairJson.decodeFromString(PairMessage.serializer(), line)
    } catch (e: SerializationException) {
        throw IOException("bad pair message: ${e.message}", e)
    }
}

private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

private fun matches(expected: ByteArray, got: String): Boolean =
    runCatching { MessageDigest.isEqual(expected, Base64.getDecoder().decode(got)) }.getOrDefault(false)

/**
 * Device side. Binds the code endpoint for [lifetime] and answers the **first** desktop that reaches it, then closes
 * the endpoint whatever happened: one attempt per code. A desktop that proves the code is shown to the owner through
 * [approve] (the "Allow *Studio MacBook* to connect?" prompt) with the [matchCode] its screen should be showing too;
 * the owner's time to decide doesn't count against [lifetime].
 */
suspend fun offerCode(
    transport: RemoteTransport,
    relay: RelayConfig,
    keys: PairingKeys,
    device: RemoteControl.Hello,
    deviceId: PeerId,
    approve: suspend (desktop: RemoteControl.Hello, matchCode: String) -> Boolean,
    lifetime: Duration = 2.minutes,
    /** Called once the code endpoint is bound: from then on the code works, so the device can show it. */
    onBound: () -> Unit = {},
): OfferResult {
    val endpoint = transport.bind(keys.endpoint, relay, ALPN_PAIR)
    onBound()
    try {
        val link = withTimeoutOrNull(lifetime) { endpoint.incoming().first() } ?: return OfferResult.Expired
        try {
            return answer(link, endpoint.id, keys, device, deviceId, approve)
        } finally {
            // Let the desktop read the answer before the link goes; it closes its side once it has.
            withTimeoutOrNull(5.seconds) { link.awaitClosed() }
            link.close("done")
        }
    } finally {
        endpoint.close()
    }
}

private suspend fun answer(
    link: RemoteLink,
    codeEndpoint: PeerId,
    keys: PairingKeys,
    device: RemoteControl.Hello,
    deviceId: PeerId,
    approve: suspend (desktop: RemoteControl.Hello, matchCode: String) -> Boolean,
): OfferResult {
    val stream = withTimeoutOrNull(15.seconds) { link.acceptStream() } ?: return OfferResult.WrongCode
    val request = readWithTimeout(link, stream, 15.seconds) as? PairMessage.Request
    val provenBy = request?.takeIf {
        it.desktopId == link.peer && matches(proof(keys.confirmKey, "desktop", codeEndpoint, it.desktopId), it.proof)
    }
    if (provenBy == null) {
        runCatching { reply(stream, PairMessage.Rejected(WRONG_CODE)) }
        return OfferResult.WrongCode
    }
    val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
    withContext(Dispatchers.IO) { writePairMessage(stream.output, PairMessage.Challenge(b64(nonce))) }
    val match = matchCode(keys.confirmKey, codeEndpoint, provenBy.desktopId, nonce)
    // The owner's answer, unless the computer goes first: then the prompt ends and nothing is linked.
    val allowed = coroutineScope {
        val gone = async { link.awaitClosed() }
        val asked = async { approve(provenBy.desktopHello, match) }
        select<Boolean?> {
            asked.onAwait { it }
            gone.onAwait { null }
        }.also { gone.cancel(); asked.cancel() }
    } ?: return OfferResult.Abandoned
    if (!allowed) {
        runCatching { reply(stream, PairMessage.Rejected(DECLINED)) }
        return OfferResult.Declined
    }
    val deviceProof = proof(keys.confirmKey, "device", codeEndpoint, provenBy.desktopId)
    // An answer that can't reach the computer links nothing: it would only be stored on this side.
    try {
        reply(stream, PairMessage.Accepted(device, deviceId, b64(deviceProof)))
    } catch (e: IOException) {
        return OfferResult.Abandoned
    }
    return OfferResult.Linked(provenBy.desktopHello, provenBy.desktopId)
}

private suspend fun reply(stream: RemoteStream, m: PairMessage) = withContext(Dispatchers.IO) {
    writePairMessage(stream.output, m)
    stream.output.close()
}

/** Reads one message, or null after [timeout]; closing the link is what unblocks a read that hangs. */
private suspend fun readWithTimeout(link: RemoteLink, stream: RemoteStream, timeout: Duration): PairMessage? =
    coroutineScope {
        val read = async(Dispatchers.IO) { runCatching { readPairMessage(stream.input) }.getOrNull() }
        withTimeoutOrNull(timeout) { read.await() } ?: run {
            link.close("timed out")
            read.await()
        }
    }

/**
 * Desktop side. Derives the code's keys, finds the device's code endpoint, proves the code, shows the device's
 * [matchCode] through [onMatchCode], and waits up to [approvalTimeout] for the owner to answer. [endpoint] is the desktop's own lasting endpoint: its id is what the
 * device will trust from now on.
 */
suspend fun linkByCode(
    transport: RemoteTransport,
    endpoint: RemoteEndpoint,
    code: PairingCode,
    desktop: RemoteControl.Hello,
    timeout: Duration = 15.seconds,
    approvalTimeout: Duration = 2.minutes,
    onMatchCode: (String) -> Unit = {},
): LinkResult {
    val keys = withContext(Dispatchers.Default) { code.deriveKeys() }
    val codeEndpoint = transport.peerIdOf(keys.endpoint)
    val link = withTimeoutOrNull(timeout) {
        runCatching { endpoint.connect(codeEndpoint, alpn = ALPN_PAIR) }.getOrNull()
    } ?: return LinkResult.WrongCodeOrGone
    try {
        val stream = link.openStream()
        val myProof = proof(keys.confirmKey, "desktop", codeEndpoint, endpoint.id)
        withContext(Dispatchers.IO) {
            writePairMessage(stream.output, PairMessage.Request(desktop, endpoint.id, b64(myProof)))
        }
        var answer = readWithTimeout(link, stream, timeout)
        if (answer is PairMessage.Challenge) {
            val nonce = runCatching { Base64.getDecoder().decode(answer.nonce) }.getOrNull()
                ?: return LinkResult.Failed("bad challenge from the device")
            onMatchCode(matchCode(keys.confirmKey, codeEndpoint, endpoint.id, nonce))
            answer = readWithTimeout(link, stream, approvalTimeout)
        }
        return when (answer) {
            is PairMessage.Accepted -> {
                val expected = proof(keys.confirmKey, "device", codeEndpoint, endpoint.id)
                if (matches(expected, answer.proof)) LinkResult.Linked(answer.deviceHello, answer.deviceId)
                else LinkResult.Failed("device could not prove the code")
            }
            is PairMessage.Rejected -> if (answer.reason == DECLINED) LinkResult.Declined else LinkResult.WrongCodeOrGone
            is PairMessage.Request, is PairMessage.Challenge -> LinkResult.Failed("unexpected message from device")
            null -> LinkResult.Failed("no answer from the device")
        }
    } catch (e: IOException) {
        return LinkResult.Failed(e.message ?: "link failed")
    } finally {
        link.close("done")
    }
}
