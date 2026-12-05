package com.programmersbox.scrcpyviewer.agent

/** The grants agents hold on mirror windows, as the mirror sees them (`PermissionGate` in :feature:agent). */
fun interface AgentGrants {
    /** The banner's Take back: [tool] loses its grant on [serial] (its next control call asks again). */
    fun takeBack(serial: String, tool: String)
}
