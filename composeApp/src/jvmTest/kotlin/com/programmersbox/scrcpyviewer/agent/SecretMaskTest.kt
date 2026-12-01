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
    fun `masks secret params inside url-valued headers and fragments`() {
        assertEquals("https://h/a?token=•••&x=1", on.header("Referer", "https://h/a?token=t&x=1"))
        assertEquals("https://h/cb#access_token=•••&state=s", on.header("LOCATION", "https://h/cb#access_token=t&state=s"))
        assertEquals("https://h/a?q=1", on.header("Content-Location", "https://h/a?q=1"))
        assertEquals("https://h", on.header("Origin", "https://h"))
        assertEquals("https://h/a?token=t", SecretMask(false, emptyList()).header("Referer", "https://h/a?token=t"))
        // A '?' after the '#' belongs to the fragment, not a query.
        assertEquals("https://h/#token=•••&b?c=1", on.url("https://h/#token=t&b?c=1"))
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

    @Test
    fun `masks percent-encoded query names, keeping original bytes`() {
        assertEquals("https://h/?to%6Ben=•••&a=1", on.url("https://h/?to%6Ben=x&a=1"))
        assertEquals("https://h/?api%5Fkey=•••", on.url("https://h/?api%5Fkey=y"))
        assertEquals("https://h/?API_KEY=•••", on.url("https://h/?API_KEY=z"))
        assertEquals("https://h/?bad%zz=1", on.url("https://h/?bad%zz=1"))
    }
}
