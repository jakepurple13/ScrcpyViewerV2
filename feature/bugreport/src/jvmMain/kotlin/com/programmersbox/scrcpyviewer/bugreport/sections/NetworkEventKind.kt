package com.programmersbox.scrcpyviewer.bugreport.sections

/** What a connectivity event says about the connection: it came up, went down, or is something else. */
enum class NetEventKind { Up, Down, Other }

private val DownWords = listOf("DISCONNECTED", "LOST", "LOSING", "UNVALIDATED")
private val UpWords = listOf("CONNECTED", "VALIDATED", "AVAILABLE")

/** The [NetEventKind] of an event's [text], case-insensitive. Down wins: "DISCONNECTED" contains "CONNECTED". */
fun netEventKind(text: String): NetEventKind {
    val t = text.uppercase()
    return when {
        DownWords.any { it in t } -> NetEventKind.Down
        UpWords.any { it in t } -> NetEventKind.Up
        else -> NetEventKind.Other
    }
}
