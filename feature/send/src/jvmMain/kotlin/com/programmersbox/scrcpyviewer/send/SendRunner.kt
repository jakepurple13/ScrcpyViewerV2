package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.adb.ShellTimeoutException
import com.programmersbox.scrcpyviewer.links.parseAmStart
import com.programmersbox.scrcpyviewer.links.shellArg
import com.programmersbox.scrcpyviewer.links.summary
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

    /** Runs [r]; [label] names an activity's app (by package) in the success line. */
    suspend fun send(r: SendRequest, label: (packageName: String) -> String = { it }): SendOutcome {
        val result = try {
            runner.run(r.deviceCommand())
        } catch (e: CancellationException) {
            throw e
        } catch (_: ShellTimeoutException) {
            return SendOutcome(false, "The phone didn't answer in 30 s", null)
        } catch (e: Exception) {
            return SendOutcome(false, e.message ?: "Couldn't reach the phone", null)
        }
        return sendOutcome(r, result, label)
    }

    /** [pkg]'s activities and receivers with intent filters; null when the phone can't be read. */
    suspend fun components(pkg: String): Components? = try {
        parseComponents(pkg, runner.run("dumpsys package ${shellArg(pkg)}").output)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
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
}

/**
 * How a send went, from the phone's [result] to [r]'s command: shared by the Send tab and the agent tools. [label]
 * names an activity's app (by package) in the success line.
 */
fun sendOutcome(r: SendRequest, result: ShellResult, label: (packageName: String) -> String = { it }): SendOutcome {
    val out = result.output.trim()
    // No exit code: the stream ended before the command did (a cable pulled, adb restarted).
    if (result.exitCode == null) return SendOutcome(false, "Lost the phone before it answered", out.ifBlank { null })
    val failed = result.exitCode != 0 || ERROR_LINE.containsMatchIn(out)
    if (r is ActivityRequest) {
        val launch = parseAmStart(out)
        if (!launch.ok || failed) {
            val line = launch.errorLine ?: errorLine(out)
            return SendOutcome(false, line ?: out.lineSequence().firstOrNull { it.isNotBlank() } ?: "Not started (exit ${result.exitCode})", out)
        }
        return SendOutcome(true, launch.summary(label(launch.packageName ?: r.packageName)), null)
    }
    if (failed) {
        val line = errorLine(out)
        return SendOutcome(false, line ?: out.lineSequence().firstOrNull { it.isNotBlank() } ?: "Failed (exit ${result.exitCode})", out)
    }
    return SendOutcome(true, okHeadline(r, out), null)
}

/** The phone's first error line, if it printed one. */
private fun errorLine(out: String): String? = out.lineSequence().map { it.trim() }.firstOrNull { ERROR_LINE.matchesAt(it, 0) }

private fun okHeadline(r: SendRequest, out: String): String = when (r) {
    is NotificationRequest -> "Notification posted"
    is BroadcastRequest -> out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("Broadcast completed") } ?: "Broadcast sent"
    is ActivityRequest -> "Started"
}

/** `cmd` and `am` print these and still exit 0 on some versions. */
private val ERROR_LINE = Regex("""^(Error|Exception|Security exception|java\.)""", RegexOption.MULTILINE)
