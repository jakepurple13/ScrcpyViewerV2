package com.programmersbox.scrcpyviewer.agent

import kotlin.test.Test
import kotlin.test.assertEquals

class SecretMaskTest {
    private val on = SecretMask(true, listOf("X-Api-Key"))

    @Test
    fun `masks header names in any case`() {
        assertEquals("•••", on.header("authorization", "Bearer a"))
        assertEquals("•••", on.header("COOKIE", "a=b"))
        assertEquals("•••", on.header("x-api-key", "k"))
        assertEquals("json", on.header("Accept", "json"))
    }

    @Test
    fun `masks query values and leaves the rest of the url alone`() {
        assertEquals(
            "https://h/p?token=•••&q=1&API_KEY=•••",
            on.url("https://h/p?token=abc&q=1&API_KEY=z"),
        )
        assertEquals("https://h/p?q=a%20b&token=•••#frag", on.url("https://h/p?q=a%20b&token=x%2By#frag"))
        assertEquals("https://h/p", on.url("https://h/p"))
    }

    @Test
    fun `headers maps every pair`() {
        assertEquals(listOf("A" to "1", "Cookie" to "•••"), on.headers(listOf("A" to "1", "Cookie" to "c")))
    }

    @Test
    fun `off returns inputs unchanged`() {
        val off = SecretMask(false, listOf("X-Api-Key"))
        assertEquals("Bearer a", off.header("Authorization", "Bearer a"))
        assertEquals("https://h/?token=abc", off.url("https://h/?token=abc"))
    }
}
