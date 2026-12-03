package com.programmersbox.scrcpyviewer.agent.tools

import kotlinx.coroutines.flow.Flow

/** Answers adb commands by prefix: the first reply whose key the command starts with. Unknown commands throw. */
class FakeAgentAdb(private vararg val replies: Pair<String, String>) : AgentAdb {
    val commands = mutableListOf<String>()
    val streams = mutableMapOf<String, Flow<String>>()

    override suspend fun shell(serial: String, cmd: String): String {
        commands += cmd
        return replies.firstOrNull { cmd.startsWith(it.first) }?.second ?: throw IllegalStateException("unexpected adb: $cmd")
    }

    override fun stream(serial: String, cmd: String): Flow<String> {
        commands += cmd
        return streams.entries.firstOrNull { cmd.startsWith(it.key) }?.value ?: throw IllegalStateException("unexpected adb: $cmd")
    }
}
