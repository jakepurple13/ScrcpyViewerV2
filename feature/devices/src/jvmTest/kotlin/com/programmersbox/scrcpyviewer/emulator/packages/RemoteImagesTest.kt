package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class RemoteImagesTest {
    private val asked = CopyOnWriteArrayList<HttpRequestData>()

    private var now = 0L

    private fun images(answer: suspend MockRequestHandleScope.(name: String) -> HttpResponseData): RemoteImages {
        val engine = MockEngine { request ->
            asked += request
            val url = request.url.toString()
            answer(if ("/sys-img/" in url) url.substringAfter("/sys-img/").substringBefore('/') else TOOLS_LIST)
        }
        return RemoteImages(HttpClient(engine), OpenPlatform.Mac) { now }
    }

    private fun MockRequestHandleScope.list(name: String) = respond(sdkList(name))

    @Test
    fun `the six lists are loaded and kept`() = runBlocking {
        val images = images { list(it) }
        val packages = images.load().getOrThrow()
        for (name in sdkListNames) assertTrue(packages.any { it.url.startsWith(sdkListUrl(name)) }, name)
        assertTrue(packages.map { it.path }.containsAll(listOf(EMULATOR, PLATFORM_TOOLS)))
        assertEquals(packages, images.load().getOrThrow())
        assertEquals(
            (sdkListNames.map { "${sdkListUrl(it)}sys-img2-4.xml" } + "$TOOLS_LIST_URL$TOOLS_LIST.xml").sorted(),
            asked.map { it.url.toString() }.sorted(),
        )
        assertTrue(asked.all { it.method == HttpMethod.Get })
    }

    @Test
    fun `the lists are loaded again after a day`() = runBlocking {
        val day = 24L * 60 * 60 * 1000
        val images = images { list(it) }
        now = 1000
        images.load()
        now += day - 1
        images.load()
        assertEquals(6, asked.size)
        now += 1
        assertTrue(images.load().isSuccess)
        assertEquals(12, asked.size)
        images.load()
        assertEquals(12, asked.size, "a day from then")
        now -= 1
        images.load()
        assertEquals(18, asked.size, "the clock was set back")
    }

    @Test
    fun `calls at once share one load, even when the first gives up`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val images = images {
            gate.await()
            list(it)
        }
        val first = launch { images.load() }
        val rest = List(3) { async { images.load() } }
        repeat(5) { yield() }
        first.cancelAndJoin()
        gate.complete(Unit)
        assertTrue(rest.awaitAll().all { it.isSuccess })
        assertEquals(6, asked.size)
    }

    @Test
    fun `one list that fails fails the load, and the next load tries again`() = runBlocking {
        val broken = AtomicBoolean(true)
        val images = images {
            if (it == "android-tv" && broken.get()) respond("", HttpStatusCode.ServiceUnavailable) else list(it)
        }
        assertTrue(images.load().isFailure)
        broken.set(false)
        assertTrue(images.load().isSuccess)
    }

    @Test
    fun `a list that is gone is an empty one, unless all are`() = runBlocking {
        for (gone in listOf(HttpStatusCode.NotFound, HttpStatusCode.Gone)) {
            val packages = images { if (it == "android-tv") respond("", gone) else list(it) }.load().getOrThrow()
            assertTrue(packages.isNotEmpty())
            assertTrue(packages.none { it.url.startsWith(sdkListUrl("android-tv")) })
            assertTrue(images { respond("", gone) }.load().isFailure)
        }
    }

    @Test
    fun `no tools list fails the load, even when Google says it is gone`() = runBlocking {
        for (status in listOf(HttpStatusCode.NotFound, HttpStatusCode.Gone, HttpStatusCode.ServiceUnavailable)) {
            val images = images { if (it == TOOLS_LIST) respond("", status) else list(it) }
            assertTrue(images.load().isFailure, "$status")
        }
    }

    @Test
    fun `a page that isn't a package list is a failure, not an empty list`() = runBlocking {
        for (page in listOf("<html><body>Sign in to the network</body></html>", "not XML", "")) {
            assertTrue(images { respond(page) }.load().isFailure, page)
        }
    }

    @Test
    fun `a list never loads outside entities`() = runBlocking {
        val server = ServerSocket(0)
        val reached = AtomicBoolean()
        val watcher = thread { runCatching { server.accept().use { reached.set(true) } } }
        val url = "http://127.0.0.1:${server.localPort}/x"
        val attack = """<?xml version="1.0"?>
<!DOCTYPE a [<!ENTITY e SYSTEM "$url">]>
<sys-img:sdk-sys-img xmlns:sys-img="http://schemas.android.com/sdk/android/repo/sys-img2/04">&e;</sys-img:sdk-sys-img>"""
        assertTrue(images { respond(attack) }.load().isFailure)
        server.close()
        watcher.join()
        assertTrue(!reached.get())
    }

    @Test
    fun `a list over 16 MB is refused`() = runBlocking {
        val padding = " ".repeat(16 * 1024 * 1024)
        val images = images { respond(String(sdkList(it)) + padding) }
        assertTrue(images.load().isFailure)
    }
}
