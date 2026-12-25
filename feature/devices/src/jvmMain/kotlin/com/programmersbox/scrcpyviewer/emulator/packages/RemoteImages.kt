package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.io.readByteArray

private const val TOOLS_URL = "https://dl.google.com/android/repository/"
private const val IMAGES_URL = "${TOOLS_URL}sys-img/"
private val lists = listOf("android", "google_apis", "google_apis_playstore", "android-wear", "android-tv")

/** Today's lists are under 500 KB. */
private const val MAX_LIST_BYTES = 16L * 1024 * 1024

/** The app can stay open for weeks, and Google may replace what an old list names. */
private const val KEPT_MILLIS = 24L * 60 * 60 * 1000

/**
 * The versions Google offers for download, and the tools that run them, asked for once and kept for a day by [clock]
 * (wall time, ms).
 */
class RemoteImages(
    private val client: HttpClient,
    private val os: OpenPlatform = OpenPlatform.current(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Its own scope, so a caller that gives up does not stop the load others wait for. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var shared: Deferred<Result<List<RemotePackage>>>? = null

    /** When [shared] ended well. Null while it runs. */
    private var loadedAt: Long? = null

    /** All lists, or a failure, after which the next call asks again. */
    suspend fun load(): Result<List<RemotePackage>> {
        val load = synchronized(lock) {
            if (isOld()) shared = null
            shared ?: scope.async {
                val result = runCatching { fetchAll() }
                synchronized(lock) { if (result.isSuccess) loadedAt = clock() else shared = null }
                result
            }.also {
                shared = it
                loadedAt = null
            }
        }
        return load.await()
    }

    /** Also when the clock was set back. Callers hold [lock]. */
    private fun isOld(): Boolean = loadedAt?.let { clock() - it !in 0 until KEPT_MILLIS } ?: false

    private suspend fun fetchAll(): List<RemotePackage> = coroutineScope {
        // Nothing runs without the tools, so unlike an image list theirs may not be missing.
        val tools = async {
            checkNotNull(fetch(TOOLS_URL, "repository2-3.xml")) { "The list of tools is not there any more" }
        }
        val there = lists.map { async { fetch("$IMAGES_URL$it/", "sys-img2-4.xml") } }.awaitAll().filterNotNull()
        check(there.isNotEmpty()) { "None of the lists is there any more" }
        there.flatten() + tools.await()
    }

    /** Null when Google no longer has the list, which for an image list must not hide the versions of the others. */
    private suspend fun fetch(base: String, file: String): List<RemotePackage>? {
        val url = base + file
        val xml = client.prepareGet(url).execute { response ->
            if (response.status == HttpStatusCode.NotFound || response.status == HttpStatusCode.Gone) return@execute null
            check(response.status.isSuccess()) { "$url: ${response.status}" }
            response.bodyAsChannel().readRemaining(MAX_LIST_BYTES + 1).readByteArray()
        } ?: return null
        check(xml.size <= MAX_LIST_BYTES) { "$url: the list is too large" }
        return parsePackageList(xml, base, os)
    }
}
