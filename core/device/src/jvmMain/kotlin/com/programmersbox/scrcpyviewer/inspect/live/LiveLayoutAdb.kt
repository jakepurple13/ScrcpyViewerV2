package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.adb.AdbClient

/** What [LiveLayout] needs from adb. */
interface LiveLayoutAdb {
    suspend fun shell(serial: String, cmd: String): String

    /** `adb forward tcp:0 localabstract:<socket>`: the computer's port, or null when adb refused. */
    suspend fun forward(serial: String, socket: String): Int?

    suspend fun removeForward(serial: String, port: Int)
}

class AdbClientLiveAdb(private val adb: AdbClient) : LiveLayoutAdb {
    override suspend fun shell(serial: String, cmd: String): String = adb.shell(serial, cmd)

    override suspend fun forward(serial: String, socket: String): Int? {
        val r = adb.exec("-s", serial, "forward", "tcp:0", "localabstract:$socket")
        if (r.exitCode != 0) return null
        return r.stdout.trim().lines().firstOrNull()?.trim()?.toIntOrNull()
    }

    override suspend fun removeForward(serial: String, port: Int) {
        runCatching { adb.exec("-s", serial, "forward", "--remove", "tcp:$port") }
    }
}
