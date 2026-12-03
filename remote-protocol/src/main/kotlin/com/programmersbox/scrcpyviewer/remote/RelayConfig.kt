package com.programmersbox.scrcpyviewer.remote

import kotlinx.serialization.Serializable

/** Which relays carry a link when no direct path exists. The relay only ever sees encrypted bytes. */
@Serializable
sealed interface RelayConfig {
    /** n0's free public iroh relays. */
    @Serializable
    data object Public : RelayConfig

    /** Self-hosted or paid relays, as `https://` URLs. */
    @Serializable
    data class Custom(val urls: List<String>) : RelayConfig
}

/** Debug builds always use [RelayConfig.Public]; a [RelayConfig.Custom] with no usable `https://` URL falls back too. */
fun RelayConfig.effective(debugBuild: Boolean): RelayConfig = when {
    debugBuild -> RelayConfig.Public
    this is RelayConfig.Custom && urls.none { it.startsWith("https://") && it.length > "https://".length } ->
        RelayConfig.Public
    else -> this
}
