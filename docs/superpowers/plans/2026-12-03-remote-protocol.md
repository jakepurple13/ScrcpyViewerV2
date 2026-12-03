# Remote protocol (sub-PR 1) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A shared Kotlin module, `remote-protocol`, that both the companion and the desktop use to link over iroh:
the transport interface and its iroh implementation, the control messages with a heartbeat, byte piping, and linking
by a 6-digit code.

**Architecture:** A plain JVM library (like `capture-protocol`) with no UI. `RemoteTransport` hides iroh behind an
interface. `InMemoryTransport` (test fixtures) lets this module and later sub-PRs test without a network.
`IrohTransport` is the only class that imports `computer.iroh`. Nothing in the desktop app or companion uses the
module yet; sub-PRs 2 and 3 wire it in.

**Tech Stack:** Kotlin/JVM 17 target, kotlinx-coroutines 1.11.0, kotlinx-serialization-json, `computer.iroh:iroh:1.2.0`,
Bouncy Castle `bcprov-jdk18on:1.86` (Argon2id, HMAC), JUnit via `kotlin.test`.

**Spec:** `docs/superpowers/specs/2026-12-03-remote-access-design.md` (section 5.1 "Shared", 5.4, 6, 8), with the
changes in `docs/superpowers/specs/2026-12-03-remote-access-spike-report.md` ("What changes in the spec").

**Branch:** `remote/protocol`, cut from `feat/remote-access`; the PR targets `feat/remote-access`.

## Decisions this plan makes beyond the spec (user to confirm)

1. **Code proof without SPAKE2.** The spec says "a PAKE (SPAKE2) keyed by the code". The code already picks the
   endpoint (Argon2id → secret key), so whoever reaches it knows the code or paid to brute-force it. A PAKE adds no
   protection on top. Instead, Argon2id gives 64 bytes: the first 32 are the code endpoint's secret key, the last 32
   an HMAC key. Each side proves it knows the code with HMAC-SHA256 over both NodeIds, inside the TLS-encrypted
   link. Guessing offline costs one Argon2id per guess, the same as with SPAKE2. This avoids a SPAKE2 dependency,
   whose only Java version is on JitPack.
2. **New ALPNs and salt** (`scrcpyvwr/remote/1`, `scrcpyvwr/pair/1`, salt `scrcpyvwr-pair-v1`), so spike apps
   (`/0`, `-v0`) can't talk to real ones.
3. **Unknown control messages are ignored**, not fatal, so a newer companion can add messages without breaking an
   older desktop. `Hello.version` gates real incompatibilities.

## Global Constraints

- Module `remote-protocol`, package `com.programmersbox.scrcpyviewer.remote`; Java/Kotlin target 17 (shared by
  Android and the JVM 21 desktop, as `capture-protocol`).
- Only `IrohTransport.kt` imports `computer.iroh.*`.
- ALPN for adb links: `scrcpyvwr/remote/1`. ALPN for code linking: `scrcpyvwr/pair/1`.
- Code: 6 digits (`000000`-`999999`), valid 2 minutes, one attempt per code (spec 5.4, 6).
- KDF: Argon2id, memory 64 MiB, 3 passes, parallelism 1, salt `scrcpyvwr-pair-v1`, 64-byte output.
- `RelayConfig`: `Public` (n0) or `Custom(urls)`. Debug builds always use `Public` (spec 3).
- Heartbeat: `Ping` every 5 s on the control stream. A link is dead after 2 intervals with nothing received (spike
  report change 2).
- Control protocol: one JSON object per line, as `capture-protocol`'s `Control.kt`, at most 64 KiB per line.
- Tests never touch the internet: the iroh tests use `presetMinimal()` and loopback addresses.
- Build and test one Gradle run at a time:
  `./gradlew -Dorg.gradle.jvmargs=-Xmx6g -Pkotlin.compiler.execution.strategy=in-process :remote-protocol:test`.

## Review Focus

1. A newer peer sends a control message this version doesn't know: it is skipped and the link stays up (Task 2).
2. A peer stops answering without closing (process killed, phone loses signal): the link is declared dead within
   2 heartbeat intervals, not after QUIC's ~30 s idle timeout (Task 4).
3. Either side closes in the middle of a transfer: the other side's socket and stream close, nothing hangs, and no
   coroutine leaks (Task 3).
4. A code typed as `123 456`, `123-456`, 5 or 7 digits, or with letters: spaces and dashes are removed, and
   anything else is rejected before the slow KDF runs (Task 5).
5. After a wrong code, the same code is tried again (a second desktop, or an attacker): refused, one attempt per
   code (Task 6).

---

### Task 1: Module, identities and relay config

**Files:**
- Create: `remote-protocol/build.gradle.kts`
- Modify: `settings.gradle.kts` (`include(":remote-protocol")`), `gradle/libs.versions.toml`
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/PeerId.kt`, `RelayConfig.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/PeerIdTest.kt`, `RelayConfigTest.kt`

**Interfaces:**
- Produces:
  - `@JvmInline @Serializable value class PeerId(val hex: String)`: 64 lowercase hex chars (an iroh `NodeId`), with
    `companion fun parse(s: String): PeerId?` (trims and lowercases; null if not 64 hex chars) and
    `fun short(): String` (first 8 chars).
  - `class SecretIdentity(bytes: ByteArray)`: 32 bytes, `bytes` returns a copy, `toString()` never prints the bytes;
    `companion fun generate(): SecretIdentity` (SecureRandom).
  - `@Serializable sealed interface RelayConfig { data object Public; data class Custom(val urls: List<String>) }`,
    and `fun RelayConfig.effective(debugBuild: Boolean): RelayConfig` (debug → `Public`; `Custom` with no valid
    `https://` URL → `Public`).

- [ ] **Step 1: Module and catalog.** `remote-protocol/build.gradle.kts` copies `capture-protocol/build.gradle.kts`
  (kotlinJvm, kotlinSerialization, Java 17) and adds the `java-test-fixtures` plugin and dependencies:
  `api(libs.iroh)`, `api(libs.kotlinx.coroutines.core)`, `implementation(libs.kotlinx.serialization.json)`,
  `implementation(libs.bouncycastle.prov)`, `testImplementation(libs.kotlin.test)`,
  `testImplementation(libs.kotlinx.coroutines.test)`. Catalog: `iroh = "1.2.0"`,
  `iroh = { module = "computer.iroh:iroh", version.ref = "iroh" }`, `bouncycastle = "1.86"`,
  `bouncycastle-prov = { module = "org.bouncycastle:bcprov-jdk18on", version.ref = "bouncycastle" }`.

- [ ] **Step 2: Write the failing tests**

```kotlin
@Test fun parsesAndNormalizes() {
    val hex = "1EA541B5162E7D734D9F3E66C52BDC4346D9245AE0B76E1D5404B7A659F4A893"
    assertEquals(hex.lowercase(), PeerId.parse("  $hex ")!!.hex)
    assertNull(PeerId.parse("abc"))
    assertNull(PeerId.parse("z".repeat(64)))
    assertEquals("1ea541b5", PeerId.parse(hex)!!.short())
}
@Test fun secretNeverPrinted() {
    val s = SecretIdentity.generate()
    assertEquals(32, s.bytes.size)
    assertFalse(s.toString().contains(s.bytes.joinToString("") { "%02x".format(it) }))
    assertFailsWith<IllegalArgumentException> { SecretIdentity(ByteArray(31)) }
}
@Test fun debugForcesPublic() {
    assertEquals(RelayConfig.Public, RelayConfig.Custom(listOf("https://relay.example.com")).effective(debugBuild = true))
    assertEquals(RelayConfig.Custom(listOf("https://relay.example.com")),
        RelayConfig.Custom(listOf("https://relay.example.com")).effective(debugBuild = false))
    assertEquals(RelayConfig.Public, RelayConfig.Custom(listOf("http://plain", "nope")).effective(debugBuild = false))
}
```

- [ ] **Step 3: Run** `:remote-protocol:test`. Expected: FAIL, unresolved `PeerId`, `SecretIdentity`, `RelayConfig`.
- [ ] **Step 4: Implement** `PeerId.kt` and `RelayConfig.kt` as in Interfaces.
- [ ] **Step 5: Run** `:remote-protocol:test`. Expected: PASS.
- [ ] **Step 6: Commit** `feat(remote): remote-protocol module, peer ids and relay config`.

### Task 2: Control messages

**Files:**
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteControl.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteControlTest.kt`

**Interfaces:**
- Produces:
  - `const val REMOTE_PROTOCOL_VERSION = 1`
  - `enum class DeviceKind { Phone, Tablet, Watch, Computer }`, `enum class Edition { Phone, Wear, Desktop }`
  - `@Serializable sealed interface RemoteControl` with `@SerialName` = class name:
    `Hello(version: Int, kind: DeviceKind, edition: Edition, name: String, serial: String? = null)`,
    `Ping(at: Long)`, `EndSession(reason: String)`, `SessionInfo(network: String, since: Long)`,
    `Busy(computerName: String)`, `Disable`, `Forget`, and `Unknown(type: String)` (never sent; what the reader
    returns for a type it doesn't know).
  - `fun writeRemoteControl(out: OutputStream, m: RemoteControl)` and
    `fun readRemoteControl(input: InputStream): RemoteControl?` (null at EOF; `IOException` for a line over
    `MAX_REMOTE_CONTROL_LINE = 64 * 1024` bytes or for malformed JSON). Same byte-wise, no-read-ahead reading as
    `capture-protocol`'s `readControl`. Both sit on `internal fun readJsonLine(input: InputStream): String?` and
    `internal fun writeJsonLine(out: OutputStream, line: String)`, which Task 6 reuses for `PairMessage`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun roundTripsEveryMessage() {
    val all = listOf(
        RemoteControl.Hello(1, DeviceKind.Watch, Edition.Wear, "Pixel Watch 3", "R5CX12GDWPZ"),
        RemoteControl.Ping(1796304762109), RemoteControl.EndSession("owner"),
        RemoteControl.SessionInfo("LTE", 1796304762109), RemoteControl.Busy("Studio MacBook"),
        RemoteControl.Disable, RemoteControl.Forget,
    )
    val buf = ByteArrayOutputStream().also { out -> all.forEach { writeRemoteControl(out, it) } }
    val input = ByteArrayInputStream(buf.toByteArray())
    assertEquals(all, List(all.size) { readRemoteControl(input) })
    assertNull(readRemoteControl(input))
}
@Test fun unknownTypeIsSkippedNotFatal() {          // Review Focus 1
    val input = ByteArrayInputStream("{\"type\":\"Teleport\",\"to\":\"mars\"}\n{\"type\":\"Ping\",\"at\":5}\n".toByteArray())
    assertEquals(RemoteControl.Unknown("Teleport"), readRemoteControl(input))
    assertEquals(RemoteControl.Ping(5), readRemoteControl(input))
}
@Test fun unknownFieldsIgnored() {
    val input = ByteArrayInputStream("{\"type\":\"Ping\",\"at\":5,\"extra\":true}\n".toByteArray())
    assertEquals(RemoteControl.Ping(5), readRemoteControl(input))
}
@Test fun overlongLineFails() {
    val input = ByteArrayInputStream(("{\"type\":\"EndSession\",\"reason\":\"" + "x".repeat(70_000) + "\"}\n").toByteArray())
    assertFailsWith<IOException> { readRemoteControl(input) }
}
```

- [ ] **Step 2: Run** `:remote-protocol:test`. Expected: FAIL, unresolved `RemoteControl`.
- [ ] **Step 3: Implement** `RemoteControl.kt`. For unknown types: parse the line as a `JsonObject` first and map an
  unrecognized `type` to `Unknown(type)` before decoding. Keep `ignoreUnknownKeys = true`.
- [ ] **Step 4: Run** `:remote-protocol:test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): control messages`.

### Task 3: Transport interface, in-memory transport, piping

**Files:**
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/RemoteTransport.kt`, `Pipe.kt`
- Create: `remote-protocol/src/testFixtures/kotlin/com/programmersbox/scrcpyviewer/remote/InMemoryTransport.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/PipeTest.kt`

**Interfaces:**
- Produces:
  - `interface RemoteTransport` with
    `suspend fun bind(identity: SecretIdentity, relay: RelayConfig, alpn: String): RemoteEndpoint` and
    `fun peerIdOf(identity: SecretIdentity): PeerId` (the public id, without binding).
  - `interface RemoteEndpoint : AutoCloseable` with `val id: PeerId`, `fun addressHints(): List<String>` (direct
    `ip:port` addresses, for tests and LAN), `suspend fun connect(peer: PeerId, hints: List<String> = emptyList()): RemoteLink`,
    `fun incoming(): Flow<RemoteLink>` (cold; one collector), `override fun close()`.
  - `interface RemoteLink : AutoCloseable` with `val peer: PeerId`, `suspend fun openStream(): RemoteStream`,
    `suspend fun acceptStream(): RemoteStream?` (null once the link is closed), `val path: StateFlow<LinkPath>`,
    `suspend fun awaitClosed(): String` (the close reason), `override fun close()`.
  - `enum class LinkPath { Direct, Relay, Unknown }`
  - `interface RemoteStream : AutoCloseable` with `val input: InputStream`, `val output: OutputStream`
    (blocking; closing `output` finishes the send side), `override fun close()` (both directions).
  - `ALPN_REMOTE = "scrcpyvwr/remote/1"`, `ALPN_PAIR = "scrcpyvwr/pair/1"`.
  - `suspend fun pipe(stream: RemoteStream, socket: Socket)`: copies both ways on `Dispatchers.IO` and returns when
    both directions end. EOF on one side half-closes the other (`socket.shutdownOutput()` / `stream.output.close()`).
    An error or cancellation closes both.
  - Test fixture `class InMemoryTransport : RemoteTransport`: endpoints in one shared registry; `peerIdOf` = SHA-256
    of the secret, as hex; streams are piped `PipedInputStream` pairs with 64 KiB buffers. Also
    `fun InMemoryTransport.cut(a: PeerId, b: PeerId)` silently stops delivering between two peers without closing
    anything (for Task 4).

- [ ] **Step 1: Write the failing tests** (`PipeTest`, each with `runTest` and a 10 s timeout)
  - `bytesFlowBothWays`: bind A and B, A connects, B accepts; B pipes its stream to one end of a loopback
    `ServerSocket` pair; 10 MB of random bytes written on each side arrive unchanged on the other (`contentEquals`).
  - `closingSocketClosesStream`: the socket side closes mid-transfer → A's `stream.input.read()` returns -1 and
    `pipe` returns. (Review Focus 3)
  - `closingLinkClosesSocket`: `link.close()` mid-transfer → the socket's peer reads -1; `pipe` returns; the test
    scope has no active children afterwards.
  - `connectToUnknownPeerFails`: `connect(PeerId("0".repeat(64)))` throws `IOException`.
- [ ] **Step 2: Run** `:remote-protocol:test`. Expected: FAIL, unresolved `RemoteTransport`.
- [ ] **Step 3: Implement** `RemoteTransport.kt` (interfaces and constants), `Pipe.kt`, and `InMemoryTransport.kt`.
- [ ] **Step 4: Run** `:remote-protocol:test`. Expected: PASS, no `LeakedCoroutineReporter` warning.
- [ ] **Step 5: Commit** `feat(remote): transport interface, in-memory transport and piping`.

### Task 4: Control channel with heartbeat

**Files:**
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/ControlChannel.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/ControlChannelTest.kt`

**Interfaces:**
- Consumes: `RemoteLink`, `RemoteStream`, `RemoteControl`, `writeRemoteControl`, `readRemoteControl` (Tasks 2-3).
- Produces: `class ControlChannel(link: RemoteLink, stream: RemoteStream, scope: CoroutineScope, pingEvery: Duration = 5.seconds, clock: () -> Long = System::currentTimeMillis)`
  with `val messages: Flow<RemoteControl>` (everything except `Ping` and `Unknown`), `suspend fun send(m: RemoteControl)`,
  `val alive: StateFlow<Boolean>`, `fun close()`. The opener of a link opens stream 0 for control, so stream 0
  is always control; the other side's first `acceptStream()` is control. Helpers
  `suspend fun RemoteLink.openControl(scope): ControlChannel` and `suspend fun RemoteLink.acceptControl(scope): ControlChannel?`.
  It sends `Ping(clock())` every `pingEvery`. If nothing at all arrives for `2 * pingEvery`, it sets `alive = false`,
  closes the link with reason `"heartbeat timeout"`, and completes `messages`.

- [ ] **Step 1: Write the failing tests** (virtual time via `runTest`, `InMemoryTransport`)
  - `pingsKeepLinkAlive`: two channels on one link; advance 60 s; both `alive.value == true`; neither `messages`
    received a `Ping`.
  - `silentPeerIsDeadWithinTwoIntervals`: `cut(a, b)`; advance `10.seconds + 1.milliseconds`; A's `alive` is
    `false` and `link.awaitClosed() == "heartbeat timeout"`. Advance only 9 s in a second instance: still `true`.
    (Review Focus 2)
  - `messagesArriveInOrder`: A sends `Busy("A")`, `SessionInfo("LTE", 1)`, `EndSession("owner")`; B's `messages`
    yields those three in order.
  - `unknownMessageDoesNotKillLink`: write a raw `{"type":"Teleport"}` line to the control stream; B stays alive and
    still receives the next `Busy`. (Review Focus 1)
- [ ] **Step 2: Run** `:remote-protocol:test`. Expected: FAIL, unresolved `ControlChannel`.
- [ ] **Step 3: Implement** `ControlChannel.kt`. Read on `Dispatchers.IO` (blocking stream); the ping and the
  watchdog run on `scope` so virtual time drives them.
- [ ] **Step 4: Run** `:remote-protocol:test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): control channel with heartbeat`.

### Task 5: Pairing code and key derivation

**Files:**
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/PairingCode.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/PairingCodeTest.kt`

**Interfaces:**
- Produces:
  - `@JvmInline value class PairingCode private constructor(val digits: String)` with
    `companion fun parse(input: String): PairingCode?` (removes spaces and `-`; null unless exactly 6 ASCII digits)
    and `companion fun random(): PairingCode` (SecureRandom, zero-padded). `toString()` = `"123 456"` (as shown on
    devices).
  - `class PairingKeys(val endpoint: SecretIdentity, val confirmKey: ByteArray)`
  - `fun PairingCode.deriveKeys(): PairingKeys`: Argon2id over `digits` (UTF-8), salt `scrcpyvwr-pair-v1`, 64 MiB,
    3 passes, parallelism 1, 64 bytes; bytes 0-31 → `endpoint`, 32-63 → `confirmKey`. Slow (about 0.5 s desktop,
    3 s phone): call it off the main thread.
  - `fun proof(confirmKey: ByteArray, role: String, codeEndpoint: PeerId, desktop: PeerId): ByteArray`: HMAC-SHA256
    over `"$role|${codeEndpoint.hex}|${desktop.hex}"`, `role` is `"desktop"` or `"device"`. Compare with
    `MessageDigest.isEqual`.

- [ ] **Step 1: Write the failing tests**

```kotlin
@Test fun parseNormalizesAndRejects() {               // Review Focus 4
    assertEquals("123456", PairingCode.parse(" 123 456 ")!!.digits)
    assertEquals("012345", PairingCode.parse("012-345")!!.digits)
    listOf("12345", "1234567", "12345a", "", "１２３４５６").forEach { assertNull(PairingCode.parse(it), it) }
    assertEquals("012 345", PairingCode.parse("012345").toString())
}
@Test fun sameCodeSameKeysDifferentCodeDiffers() {
    val a = PairingCode.parse("482913")!!.deriveKeys()
    val b = PairingCode.parse("482913")!!.deriveKeys()
    val c = PairingCode.parse("482914")!!.deriveKeys()
    assertContentEquals(a.endpoint.bytes, b.endpoint.bytes)
    assertContentEquals(a.confirmKey, b.confirmKey)
    assertFalse(a.endpoint.bytes.contentEquals(c.endpoint.bytes))
    assertFalse(a.endpoint.bytes.contentEquals(a.confirmKey))
}
@Test fun knownAnswer() {
    // Pins the KDF so the companion and desktop can never drift apart. Fill in from the first run (Step 4).
    assertEquals(KNOWN_ENDPOINT_HEX_FOR_000000, PairingCode.parse("000000")!!.deriveKeys().endpoint.bytes.toHex())
}
@Test fun proofsDependOnRoleAndPeers() {
    val k = PairingCode.parse("482913")!!.deriveKeys().confirmKey
    val code = PeerId("a".repeat(64)); val desk = PeerId("b".repeat(64)); val other = PeerId("c".repeat(64))
    val base = proof(k, "desktop", code, desk)
    assertContentEquals(base, proof(k, "desktop", code, desk))
    assertFalse(base.contentEquals(proof(k, "device", code, desk)))
    assertFalse(base.contentEquals(proof(k, "desktop", other, desk)))
    assertFalse(base.contentEquals(proof(k, "desktop", code, other)))
}
@Test fun randomCodesAreSixDigits() { repeat(1000) { assertTrue(PairingCode.random().digits.matches(Regex("\\d{6}"))) } }
```

- [ ] **Step 2: Run** `:remote-protocol:test`. Expected: FAIL, unresolved `PairingCode`.
- [ ] **Step 3: Implement** `PairingCode.kt` with Bouncy Castle `Argon2BytesGenerator` (`ARGON2_id`,
  `withMemoryAsKB(65536)`, `withIterations(3)`, `withParallelism(1)`) and `HMac(SHA256Digest())`.
- [ ] **Step 4: Fill in the known answer.** Run once, print the hex for `000000`, and check it against an
  independent Argon2id (`python3 -c "from argon2.low_level import hash_secret_raw, Type; print(hash_secret_raw(b'000000', b'scrcpyvwr-pair-v1', 3, 65536, 1, 64, Type.ID)[:32].hex())"`,
  with `argon2-cffi` in a throwaway venv). Paste it as `KNOWN_ENDPOINT_HEX_FOR_000000`. Expected: both values match.
- [ ] **Step 5: Run** `:remote-protocol:test`. Expected: PASS.
- [ ] **Step 6: Commit** `feat(remote): pairing codes and key derivation`.

### Task 6: Linking by code

**Files:**
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/CodeLinking.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/CodeLinkingTest.kt`

**Interfaces:**
- Consumes: `RemoteTransport`, `RemoteEndpoint`, `ALPN_PAIR`, `PairingCode`, `PairingKeys`, `proof`, `RemoteControl.Hello`.
- Produces:
  - Messages on the single pair stream (`readJsonLine`/`writeJsonLine` from Task 2, own sealed type `PairMessage`):
    `Request(desktopHello: RemoteControl.Hello, desktopId: PeerId, proof: String /* base64 */)`,
    `Accepted(deviceHello: RemoteControl.Hello, deviceId: PeerId, proof: String)`, `Rejected(reason: String)`.
  - Device: `suspend fun offerCode(transport: RemoteTransport, relay: RelayConfig, keys: PairingKeys, device: RemoteControl.Hello, deviceId: PeerId, approve: suspend (RemoteControl.Hello) -> Boolean, lifetime: Duration = 2.minutes): OfferResult`.
    It binds the code endpoint (identity `keys.endpoint`, ALPN `ALPN_PAIR`) and takes the **first** link only. Bad
    proof, or `Request.desktopId` differing from `link.peer` → `Rejected("wrong code")`. Good proof → calls `approve`; no → `Rejected("declined")`; yes → `Accepted`.
    It always closes the endpoint before returning (one attempt per code, Review Focus 5).
    `sealed interface OfferResult { Linked(desktop: RemoteControl.Hello, desktopId: PeerId); WrongCode; Declined; Expired }`.
  - Desktop: `suspend fun linkByCode(transport: RemoteTransport, endpoint: RemoteEndpoint, code: PairingCode, desktop: RemoteControl.Hello, timeout: Duration = 15.seconds): LinkResult`.
    It derives keys (on `Dispatchers.Default`), connects to `transport.peerIdOf(keys.endpoint)` with `ALPN_PAIR`,
    sends `Request`, and checks the device's proof. Bad device proof → `LinkResult.Failed("device could not prove the code")`.
    `sealed interface LinkResult { Linked(device: RemoteControl.Hello, deviceId: PeerId); WrongCodeOrGone; Declined; Failed(reason: String) }`.
    `WrongCodeOrGone` covers both "no such endpoint" and `Rejected("wrong code")`; the desktop can't tell them apart,
    and shouldn't.
  - The proof binds both ids: the desktop's proof uses its own `endpoint.id`, so a copied proof is useless from
    another desktop.

- [ ] **Step 1: Write the failing tests** (`InMemoryTransport`; `deriveKeys` takes real time, so use `runTest` with
  `timeout = 60.seconds` and keep the KDF on `Dispatchers.Default`)
  - `rightCodeLinksBothSides`: device offers `482913` with `approve = { true }`; desktop `linkByCode(482913)` →
    `Linked(device hello, deviceId)`; device → `Linked(desktop hello, desktop endpoint id)`.
  - `wrongCodeFindsNothing`: desktop tries `482914` → `WrongCodeOrGone`; device still waiting (not burned, since
    nothing reached it).
  - `badProofBurnsTheCode`: a hand-written client connects to the right code endpoint but sends a proof made with a
    different `confirmKey` → `Rejected("wrong code")`; `offerCode` returns `WrongCode`; a following correct
    `linkByCode` → `WrongCodeOrGone`. (Review Focus 5)
  - `ownerDeclines`: `approve = { false }` → desktop `Declined`, device `Declined`.
  - `expires`: no desktop; advance past `lifetime` → `Expired`, endpoint closed.
- [ ] **Step 2: Run** `:remote-protocol:test`. Expected: FAIL, unresolved `offerCode`.
- [ ] **Step 3: Implement** `CodeLinking.kt`.
- [ ] **Step 4: Run** `:remote-protocol:test`. Expected: PASS.
- [ ] **Step 5: Commit** `feat(remote): link a device by 6-digit code`.

### Task 7: iroh transport

**Files:**
- Create: `remote-protocol/src/main/kotlin/com/programmersbox/scrcpyviewer/remote/IrohTransport.kt`
- Test: `remote-protocol/src/test/kotlin/com/programmersbox/scrcpyviewer/remote/IrohTransportTest.kt`

**Interfaces:**
- Consumes: every interface from Task 3; `RelayConfig`.
- Produces: `class IrohTransport(private val offline: Boolean = false) : RemoteTransport`.
  - `bind`: `Endpoint.bind(EndpointOptions(preset = if (offline) presetMinimal() else presetN0(), secretKey = identity.bytes, alpns = listOf(alpn.toByteArray()), relayMode = (relay as? RelayConfig.Custom)?.let { RelayMode.customFromUrls(it.urls) }))`.
  - `peerIdOf` = `SecretKey.fromBytes(identity.bytes).public().toString()`.
  - `connect(peer, hints)` = `ep.connect(EndpointAddr(EndpointId.fromString(peer.hex), null, hints), alpn)`.
  - `incoming()`: `acceptNext()` → `accept().connect()`; drop links whose ALPN differs.
  - Streams: `RemoteStream.input`/`output` wrap `RecvStream.read(65536u)` (an empty array is EOF) and
    `SendStream.writeAll` / `finish()`, through `runBlocking` adapters on the caller's IO thread.
  - `path`: polls `conn.paths()` every 2 s; the selected path's `isRelay` → `Relay`, else `Direct`.
  - Android needs `IrohAndroid.installAndroidContext(context)` before the first `bind`. That is the companion's job
    (sub-PR 2), not this module's: say so in the KDoc.

- [ ] **Step 1: Write the failing tests** (`IrohTransport(offline = true)`; loopback only; no internet)
  - `peerIdMatchesBoundId`: `peerIdOf(identity) == bind(identity, …).id`.
  - `streamsBytesOverLoopback`: two endpoints in one JVM; B's `incoming()` collects one link; A connects with
    `hints = b.addressHints()`; 1 MB each way over one stream arrives unchanged; then `pipe` against a loopback
    socket works as in Task 3.
  - `wrongAlpnIsRefused`: B bound with `ALPN_PAIR`; A's `connect` with `ALPN_REMOTE` fails with `IOException`.
  - `closeEndsAcceptStream`: A closes the link → B's `acceptStream()` returns null within 5 s.
- [ ] **Step 2: Run** `:remote-protocol:test`. Expected: FAIL, unresolved `IrohTransport`.
- [ ] **Step 3: Implement** `IrohTransport.kt`. Map every `IrohException` to `IOException(message, cause)` at the
  boundary.
- [ ] **Step 4: Run** `:remote-protocol:test` on this Mac. Expected: PASS. Then push the branch and check the
  `ubuntu-latest` and `windows-latest` CI jobs run these tests (natives exist for linux-x86-64 and win32-x86-64).
  Expected: green on all three.
- [ ] **Step 5: Commit** `feat(remote): iroh transport`.
- [ ] **Step 6: Open the PR** from `remote/protocol` into `feat/remote-access`: title
  `feat(remote): remote-protocol module`, body listing the three decisions above and the notes for later sub-PRs.

## Notes for later sub-PRs (not this one)

- **APK size (found while planning):** the `computer.iroh:iroh` jar carries `darwin-aarch64/`, `linux-*/` and
  `win32-x86-64/` natives as Java resources, and the spike APK packaged them (28+ MB wasted). The companion must
  exclude them (`packaging.resources.excludes += listOf("darwin-*/**", "linux-*/**", "win32-*/**")`), depend on
  `computer.iroh:iroh-android:1.2.0`, and exclude the JVM `net.java.dev.jna:jna` jar that comes through
  `:remote-protocol`, keeping `jna@aar`.
- Sub-PR 2 calls `IrohAndroid.installAndroidContext` and runs `IrohTransport` on a device (smoke test).
- The desktop's packaging can drop the natives for the other two OSes per installer.
