package com.programmersbox.scrcpyviewer.agent

/** Hides secret header values and query parameters from agent output when [hide] is on. */
class SecretMask(private val hide: Boolean, extraNames: List<String>) {
    private val extras = extraNames.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    private val headerNames = DEFAULT_HEADERS.map { it.lowercase() }.toSet() + extras
    private val queryNames = DEFAULT_QUERY.toSet() + extras

    fun header(name: String, value: String): String =
        if (hide && name.trim().lowercase() in headerNames) MASK else value

    fun headers(h: List<Pair<String, String>>): List<Pair<String, String>> =
        h.map { (n, v) -> n to header(n, v) }

    /** Replaces secret query values with [MASK]; every other byte of [url] stays as it was. */
    fun url(url: String): String {
        if (!hide) return url
        val q = url.indexOf('?')
        if (q < 0) return url
        val hash = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val masked = url.substring(q + 1, hash).split('&').joinToString("&") { part ->
            val eq = part.indexOf('=')
            if (eq >= 0 && decodeName(part.substring(0, eq)).lowercase() in queryNames) part.substring(0, eq + 1) + MASK else part
        }
        return url.substring(0, q + 1) + masked + url.substring(hash)
    }

    /** Percent-decodes (and `+` to space) a query name for matching only; undecodable names match as written. */
    private fun decodeName(name: String): String =
        try { java.net.URLDecoder.decode(name, Charsets.UTF_8) } catch (_: IllegalArgumentException) { name }

    companion object {
        const val MASK = "•••"
        private val DEFAULT_HEADERS = listOf("Authorization", "Proxy-Authorization", "Cookie", "Set-Cookie")
        private val DEFAULT_QUERY = listOf("token", "access_token", "api_key", "key", "password")
    }
}
