package com.programmersbox.scrcpyviewer.ui.mirror.network

/** The user's answer to an agent's question ([NetworkController.askAgent]). */
enum class AgentAnswer {
    Allowed,

    /** Always allow: [Allowed], and the tool's level in Settings › AI becomes Allow so it never asks again. */
    AlwaysAllowed,

    /** Don't allow: the tool is refused for a minute. */
    Denied,

    /** Esc or a click outside: refused this once. */
    Dismissed,

    /** The mirror window closed first. */
    Closed,
}
