package com.programmersbox.scrcpyviewer.agent

/**
 * Hides secret header values and query parameters from agent output when [hide] is on. Headers whose value is a URL
 * (Referer, Location, Origin, Content-Location) keep it, with its secret parameters masked ([url]).
 */
class SecretMask(private val hide: Boolean, extraNames: List<String>) {
    private val extras = extraNames.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    private val headerNames = DEFAULT_HEADERS.map { it.lowercase() }.toSet() + extras
    private val queryNames = DEFAULT_QUERY.toSet() + extras

    fun header(name: String, value: String): String {
        if (!hide) return value
        return when (name.trim().lowercase()) {
            in headerNames -> MASK
            in URL_HEADERS -> url(value)
            else -> value
        }
    }

    fun headers(h: List<Pair<String, String>>): List<Pair<String, String>> =
        h.map { (n, v) -> n to header(n, v) }

    /**
     * Replaces secret query values with [MASK], and secret `name=value` pairs of the fragment too (an OAuth redirect's
     * `#access_token=…`); every other byte of [url] stays as it was.
     */
    fun url(url: String): String {
        if (!hide) return url
        val hash = url.indexOf('#').let { if (it < 0) url.length else it }
        val q = url.indexOf('?').takeIf { it in 0 until hash }
        val head = if (q == null) url.substring(0, hash) else url.substring(0, q + 1) + params(url.substring(q + 1, hash))
        val fragment = if (hash < url.length) "#" + params(url.substring(hash + 1)) else ""
        return head + fragment
    }

    private fun params(s: String): String = s.split('&').joinToString("&") { part ->
        val eq = part.indexOf('=')
        if (eq >= 0 && decodeName(part.substring(0, eq)).lowercase() in queryNames) part.substring(0, eq + 1) + MASK else part
    }

    /** Percent-decodes (and `+` to space) a query name for matching only; undecodable names match as written. */
    private fun decodeName(name: String): String =
        try { java.net.URLDecoder.decode(name, Charsets.UTF_8) } catch (_: IllegalArgumentException) { name }

    companion object {
        const val MASK = "•••"
        /** Header names always masked while hiding is on (shown in Settings). */
        val DEFAULT_HEADERS = listOf("Authorization", "Proxy-Authorization", "Cookie", "Set-Cookie")
        /** Query parameter names always masked while hiding is on (shown in Settings). */
        val DEFAULT_QUERY = listOf("token", "access_token", "api_key", "key", "password")

        /** Headers whose value is a URL: masked like one. */
        private val URL_HEADERS = setOf("referer", "location", "origin", "content-location")
    }
}
