package com.programmersbox.scrcpyviewer.agent.tools

import kotlinx.coroutines.flow.Flow
import java.nio.file.Files
import java.nio.file.Path

/** Answers adb commands by prefix: the first reply whose key the command starts with. Unknown commands throw. */
class FakeAgentAdb(private vararg val replies: Pair<String, String>) : AgentAdb {
    val commands = mutableListOf<String>()
    val streams = mutableMapOf<String, Flow<String>>()

    override suspend fun shell(serial: String, cmd: String): String {
        commands += cmd
        return replies.firstOrNull { cmd.startsWith(it.first) }?.second ?: throw IllegalStateException("unexpected adb: $cmd")
    }

    /** What [execOut] answers by command prefix. */
    val binary = mutableMapOf<String, ByteArray>()

    /** What [pull] answers by source path: null (success) when absent. */
    val pullErrors = mutableMapOf<String, String>()
    val pulls = mutableListOf<Triple<String, String, Path>>()

    /** What a successful [pull] writes to its target, by source path: nothing is written when absent. */
    val pullContents = mutableMapOf<String, ByteArray>()

    override suspend fun execOut(serial: String, cmd: String): ByteArray {
        commands += cmd
        return binary.entries.firstOrNull { cmd.startsWith(it.key) }?.value ?: throw IllegalStateException("unexpected adb: $cmd")
    }

    override suspend fun pull(serial: String, source: String, target: Path): String? {
        pulls += Triple(serial, source, target)
        val error = pullErrors[source]
        if (error == null) pullContents[source]?.let { Files.write(target, it) }
        return error
    }

    /** One [push]: the target and the local file's bytes at the time (a temp file may be gone afterwards). */
    class Push(val serial: String, val local: Path, val target: String, val bytes: ByteArray)

    val pushes = mutableListOf<Push>()

    /** What [push] answers by target prefix: null (success) when none matches. */
    val pushErrors = mutableMapOf<String, String>()

    override suspend fun push(serial: String, local: Path, target: String): String? {
        pushes += Push(serial, local, target, Files.readAllBytes(local))
        return pushErrors.entries.firstOrNull { target.startsWith(it.key) }?.value
    }

    override fun stream(serial: String, cmd: String): Flow<String> {
        commands += cmd
        return streams.entries.firstOrNull { cmd.startsWith(it.key) }?.value ?: throw IllegalStateException("unexpected adb: $cmd")
    }
}
