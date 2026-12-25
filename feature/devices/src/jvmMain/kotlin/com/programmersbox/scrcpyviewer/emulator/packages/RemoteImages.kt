package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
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

private const val BASE_URL = "https://dl.google.com/android/repository/sys-img/"
private val lists = listOf("android", "google_apis", "google_apis_playstore", "android-wear", "android-tv")

/** Today's lists are under 300 KB. */
private const val MAX_LIST_BYTES = 16L * 1024 * 1024

/** The versions Google offers for download, asked for once and kept for the session. */
class RemoteImages(private val client: HttpClient, private val os: OpenPlatform = OpenPlatform.current()) {
    /** Its own scope, so a caller that gives up does not stop the load others wait for. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var shared: Deferred<Result<List<RemotePackage>>>? = null

    /** All five lists, or a failure, after which the next call asks again. */
    suspend fun load(): Result<List<RemotePackage>> {
        val load = synchronized(lock) {
            shared ?: scope.async {
                runCatching { fetchAll() }.onFailure { synchronized(lock) { shared = null } }
            }.also { shared = it }
        }
        return load.await()
    }

    private suspend fun fetchAll(): List<RemotePackage> = coroutineScope {
        lists.map { async { fetch(it) } }.awaitAll().flatten()
    }

    private suspend fun fetch(list: String): List<RemotePackage> {
        val base = "$BASE_URL$list/"
        val xml = client.prepareGet("${base}sys-img2-4.xml").execute { response ->
            check(response.status.isSuccess()) { "$list: ${response.status}" }
            response.bodyAsChannel().readRemaining(MAX_LIST_BYTES + 1).readByteArray()
        }
        check(xml.size <= MAX_LIST_BYTES) { "$list: the list is too large" }
        return parsePackageList(xml, base, os)
    }
}
