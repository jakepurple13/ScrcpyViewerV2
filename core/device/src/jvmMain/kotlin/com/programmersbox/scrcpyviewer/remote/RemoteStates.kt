package com.programmersbox.scrcpyviewer.remote

import kotlinx.serialization.Serializable

/**
 * The raw state of the tracker's placeholder for a linked device adb doesn't list. In `:core:device` because the
 * DeviceTracker makes the placeholder and `:feature:remote`'s RemoteConnector reads it.
 */
const val NOT_REACHABLE = "not reachable"

/** Why a linked device is parked: the app stops dialing it until the user connects again. */
@Serializable
enum class ParkReason { TurnedOffOnPhone, EndedOnPhone, Disconnected }

/** A device the app does not dial. [since] is when it was parked; [failed] is set when the last Connect did not reach it. */
@Serializable
data class Parked(val reason: ParkReason, val since: Long, val failed: Boolean = false)
