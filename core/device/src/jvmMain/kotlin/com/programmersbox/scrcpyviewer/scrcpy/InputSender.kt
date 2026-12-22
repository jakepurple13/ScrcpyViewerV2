package com.programmersbox.scrcpyviewer.scrcpy

/** Who sent a control message: the person at the window, a playing macro, or an AI agent. */
sealed interface InputSender {
    data object You : InputSender
    data object Macro : InputSender
    /** [name] is the agent's tool name, as Settings › AI shows it. */
    data class Agent(val name: String) : InputSender
}

/** "you", "a macro", or the agent's name: how a repro's steps say who sent them. */
fun InputSender.label(): String = when (this) {
    InputSender.You -> "you"
    InputSender.Macro -> "a macro"
    is InputSender.Agent -> name
}

/** A control message the session sent, and who sent it. */
data class SentInput(val message: ControlMessage, val by: InputSender)
