package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.adb.ShellTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How a send went: [headline] for the result strip, [raw] the phone's own output when it failed. */
data class SendOutcome(val ok: Boolean, val headline: String, val raw: String?)

/** Runs [SendRequest]s on one phone. */
class SendRunner(private val runner: ShellRunner) {
    private val sdkLock = Mutex()
    private var sdk: Int? = null
    private var sdkRead = false

    suspend fun send(r: SendRequest): SendOutcome {
        val result = try {
            runner.run(r.deviceCommand())
        } catch (e: CancellationException) {
            throw e
        } catch (_: ShellTimeoutException) {
            return SendOutcome(false, "The phone didn't answer in 30 s", null)
        } catch (e: Exception) {
            return SendOutcome(false, e.message ?: "Couldn't reach the phone", null)
        }
        val out = result.output.trim()
        // No exit code: the stream ended before the command did (a cable pulled, adb restarted).
        if (result.exitCode == null) return SendOutcome(false, "Lost the phone before it answered", out.ifBlank { null })
        val failed = result.exitCode != 0 || ERROR_LINE.containsMatchIn(out)
        if (failed) return SendOutcome(false, out.lineSequence().firstOrNull { it.isNotBlank() } ?: "Failed (exit ${result.exitCode})", out)
        return SendOutcome(true, okHeadline(r), null)
    }

    /** The phone's SDK level, read once; null when it can't be read. */
    suspend fun sdk(): Int? = sdkLock.withLock {
        if (!sdkRead) {
            sdk = runCatching { runner.run("getprop ro.build.version.sdk").output.trim().toIntOrNull() }
                .getOrElse { if (it is CancellationException) throw it else null }
            sdkRead = true
        }
        sdk
    }

    private fun okHeadline(r: SendRequest): String = when (r) {
        is NotificationRequest -> "Notification posted"
    }

    private companion object {
        /** `cmd` and `am` print these and still exit 0 on some versions. */
        val ERROR_LINE = Regex("""^(Error|Exception|Security exception|java\.)""", RegexOption.MULTILINE)
    }
}
