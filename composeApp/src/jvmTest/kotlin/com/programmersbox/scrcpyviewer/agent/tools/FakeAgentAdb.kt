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

    override fun stream(serial: String, cmd: String): Flow<String> {
        commands += cmd
        return streams.entries.firstOrNull { cmd.startsWith(it.key) }?.value ?: throw IllegalStateException("unexpected adb: $cmd")
    }
}
