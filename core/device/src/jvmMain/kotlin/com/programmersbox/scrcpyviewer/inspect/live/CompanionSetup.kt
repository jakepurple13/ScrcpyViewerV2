package com.programmersbox.scrcpyviewer.inspect.live

/** Whether a phone's companion (Scrcpy Vwr Capture) can run live layout. */
enum class CompanionLayoutStatus { Missing, Outdated, Ready }

/** The companion installer, as live layout sees it; `:feature:network` implements it. */
interface CompanionSetup {
    suspend fun status(serial: String): CompanionLayoutStatus

    /** Installs or updates the companion; true when it worked. */
    suspend fun install(serial: String): Boolean
}
