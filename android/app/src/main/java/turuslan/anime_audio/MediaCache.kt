package turuslan.anime_audio

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.div

typealias SizeAndTotal = Pair<Size, Size>
typealias OnRemaining = (Int) -> Unit

fun sizeReady(size: SizeAndTotal) = size.first == size.second

val httpClient = HttpClient(io.ktor.client.engine.cio.CIO)

class MediaCache(val context: Context) {
    private val sizeCache = mutableMapOf<Uid, MutableStateFlow<SizeAndTotal>>()
    private var loading: Pair<Uid, Job>? = null
    var server: String? = null
    private val preloads = mutableMapOf<Uid, Pair<MutableList<Uid>, OnRemaining>>()
    private val preloadScope = CoroutineScope(Dispatchers.IO)

    fun getSize(uid: Uid): MutableStateFlow<SizeAndTotal> {
        return sizeCache.getOrPut(uid) {
            MutableStateFlow(
                Pair(
                    File(mediaPath(uid).toString()).length(), mediaItemByUid(uid).size
                )
            )
        }
    }

    fun mediaPath(uid: Uid): Path {
        return context.externalCacheDir!!.toPath() / "media" / "$uid.mp3"
    }

    companion object {
        var instance: MediaCache? = null
        fun get(context: Context): MediaCache {
            if (instance == null) {
                instance = MediaCache(context)
            }
            return instance!!
        }
    }

    fun loadNow(uid: Uid, scope: CoroutineScope, after: () -> Unit) {
        if (server == null) {
            return
        }
        val state = getSize(uid)
        if (sizeReady(state.value)) {
            scope.launch {
                after()
                schedulePreload()
            }
            return
        }
        assert(state.value.first <= state.value.second)
        val last = loading?.second
        loading?.let {
            if (it.second.isActive) {
                if (it.first == uid) {
                    return
                }
                it.second.cancel()
            }
            loading = null
        }
        loading = Pair(uid, scope.launch {
            last?.let { withContext(NonCancellable) { it.join() } }
            withContext(Dispatchers.IO) { asyncLoad(uid) }
            loading = null
            after()
            schedulePreload()
        })
    }

    fun ready(uid: Uid): Boolean {
        return sizeReady(getSize(uid).value)
    }

    fun preload(rootUid: Uid, uids: List<Uid>, onRemaining: OnRemaining) {
        val uids = uids.filter { !ready(it) }.toMutableList()
        onRemaining(uids.size)
        // TODO: cancel existing
        preloads[rootUid] = Pair(uids, onRemaining)
        schedulePreload()
    }

    fun dontPreload(rootUid: Uid) {
        // TODO: cancel existing
        preloads.remove(rootUid)
        schedulePreload()
    }

    private fun schedulePreload() {
        if (loading != null) return
        preloads.values.removeIf { (uids, onRemaining) ->
            uids.removeIf { ready(it) }
            onRemaining(uids.size)
            uids.isEmpty()
        }
        preloads.values.firstOrNull()?.first?.first()?.let { loadNow(it, preloadScope) {} }
    }

    private suspend fun asyncLoad(uid: Uid) {
        if (server == null) {
            return
        }
        val state = getSize(uid)
        assert(!sizeReady(state.value))
        var offset = state.value.first
        val total = state.value.second
        val path = mediaPath(uid).createParentDirectories()
        val url = "http://$server/media/$uid.mp3"
        try {
            httpClient.prepareGet(url) {
                header(HttpHeaders.Range, "bytes=$offset-$total")
            }.execute { res ->
                // TODO: is range supported?
                val body = res.bodyAsChannel()
                val buffer = ByteArray(1.shl(20))
                FileOutputStream(File(path.toString()), true).use { file ->
                    while (!body.isClosedForRead) {
                        val n = body.readAvailable(buffer)
                        if (n == -1) break
                        if (offset + n > total) break
                        file.write(buffer, 0, n)
                        offset += n
                        state.value = state.value.copy(first = offset)
                    }
                }
            }
        } catch (e: java.io.IOException) {
            // TODO: error ui
        }
        // TODO: completed?
    }

    fun mediaItem(uid: Uid): androidx.media3.common.MediaItem {
        return androidx.media3.common.MediaItem.fromUri(mediaPath(uid).toUri().toString())
    }
}
