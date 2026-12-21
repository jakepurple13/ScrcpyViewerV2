package com.programmersbox.scrcpyviewer.capture

/** The network conditions a mirror window can put on its phone's captured traffic. */
enum class ConditionPreset(val title: String) {
    Normal("Normal"),
    Slow3G("Slow 3G"),
    Fast3G("Fast 3G"),
    LossyWifi("Lossy Wi-Fi"),
    Offline("Offline"),
    Custom("Custom"),
}

/** What Offline cuts: the captured apps' traffic, or the phone's Wi-Fi and mobile data too. */
enum class OfflineScope { CapturedApps, WholePhone }

/**
 * One phone's condition: [latencyMs] added to each connect and (halved) to each direction's first data after a pause,
 * [downKbps] and [upKbps] shared by all its flows (null is unlimited), and [lossPercent] of chunks or datagrams lost.
 * Offline uses only [scope].
 */
data class NetworkCondition(
    val preset: ConditionPreset,
    val latencyMs: Int = 0,
    val downKbps: Int? = null,
    val upKbps: Int? = null,
    val lossPercent: Int = 0,
    val scope: OfflineScope = OfflineScope.CapturedApps,
) {
    val isNormal: Boolean get() = preset == ConditionPreset.Normal
    val isOffline: Boolean get() = preset == ConditionPreset.Offline

    /** "400 ms · 400 kbps down · 400 kbps up", then "· 8% loss" when lossy; "No connection" for Offline. */
    fun summary(): String {
        if (isOffline) return "No connection"
        if (isNormal) return "No added delay"
        return buildList {
            add("$latencyMs ms")
            add("${rate(downKbps)} down")
            add("${rate(upKbps)} up")
            if (lossPercent > 0) add("$lossPercent% loss")
        }.joinToString(" · ")
    }

    companion object {
        val Normal = NetworkCondition(ConditionPreset.Normal)

        const val MAX_LATENCY_MS = 2000
        const val MIN_KBPS = 50
        const val MAX_KBPS = 20000
        const val MAX_LOSS = 50

        fun of(preset: ConditionPreset): NetworkCondition = when (preset) {
            ConditionPreset.Normal -> Normal
            ConditionPreset.Slow3G -> NetworkCondition(preset, 400, 400, 400, 0)
            ConditionPreset.Fast3G -> NetworkCondition(preset, 150, 1600, 750, 0)
            ConditionPreset.LossyWifi -> NetworkCondition(preset, 40, 20000, 10000, 8)
            ConditionPreset.Offline -> NetworkCondition(preset)
            ConditionPreset.Custom -> NetworkCondition(preset, 250, 1000, 500, 2)
        }

        /** A Custom condition, each number clamped to what the picker offers. */
        fun custom(latencyMs: Int, downKbps: Int, upKbps: Int, lossPercent: Int): NetworkCondition = NetworkCondition(
            ConditionPreset.Custom,
            latencyMs.coerceIn(0, MAX_LATENCY_MS),
            downKbps.coerceIn(MIN_KBPS, MAX_KBPS),
            upKbps.coerceIn(MIN_KBPS, MAX_KBPS),
            lossPercent.coerceIn(0, MAX_LOSS),
        )

        /** "400 kbps", "1.6 Mbps", "20 Mbps"; "unlimited" for null. */
        fun rate(kbps: Int?): String = when {
            kbps == null -> "unlimited"
            kbps < 1000 -> "$kbps kbps"
            kbps % 1000 == 0 -> "${kbps / 1000} Mbps"
            else -> "${"%.1f".format(java.util.Locale.ROOT, kbps / 1000.0)} Mbps"
        }
    }
}

/** Who set a phone's condition: the user, or an agent's session (PR 3 ends it with that session). */
sealed interface SetBy {
    data object User : SetBy
    data class Agent(val session: String, val tool: String) : SetBy
}

/** A phone's condition, who set it and when. */
data class ConditionState(val condition: NetworkCondition, val setBy: SetBy = SetBy.User, val at: Long = 0)
