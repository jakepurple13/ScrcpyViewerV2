package com.programmersbox.scrcpyviewer.ui.mirror.network

/** The user's answer to an agent's question ([NetworkController.askAgent]). */
enum class AgentAnswer {
    Allowed,

    /** Don't allow: the tool is refused for a minute. */
    Denied,

    /** Esc or a click outside: refused this once. */
    Dismissed,

    /** The mirror window closed first. */
    Closed,
}
