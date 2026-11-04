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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.io.path.div

typealias SizeAndTotal = Pair<Size, Size>

val httpClient = HttpClient(io.ktor.client.engine.cio.CIO)

class MediaCache(val context: Context) {
    private val sizeCache = mutableMapOf<Uid, MutableStateFlow<SizeAndTotal>>()
    private var loading: Pair<Uid, Job>? = null
    var server: String? = null

    fun getSize(uid: Uid): MutableStateFlow<SizeAndTotal> {
        return sizeCache.getOrPut(uid) {
            MutableStateFlow(
                Pair(
                    File(mediaPath(uid)).length(), mediaItemByUid(uid).size
                )
            )
        }
    }

    fun mediaPath(uid: Uid): String {
        val path = context.externalCacheDir!!.toPath() / "media" / "$uid.mp3"
        return path.toString()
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

    fun loadNow(uid: Uid, scope: CoroutineScope) {
        if (server == null) {
            return
        }
        val state = getSize(uid)
        if (state.value.first >= state.value.second) {
            return
        }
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
        loading = Pair(uid, scope.launch(Dispatchers.IO) {
            last?.join()
            asyncLoad(uid)
        })
    }

    private suspend fun asyncLoad(uid: Uid) {
        if (server == null) {
            return
        }
        val state = getSize(uid)
        var offset = state.value.first
        val total = state.value.second
        if (offset >= total) {
            return
        }
        val url = "http://$server/media/$uid.mp3"
        try {
            httpClient.prepareGet(url) {
                header(HttpHeaders.Range, "bytes=$offset-$total")
            }.execute { res ->
                // TODO: is range supported?
                val body = res.bodyAsChannel()
                val buffer = ByteArray(1.shl(20))
                while (!body.isClosedForRead) {
                    val n = body.readAvailable(buffer)
                    if (n == -1) break
                    if (offset + n > total) break
                    val chunk = buffer.slice(0..<n)
                    // TODO: write queue
                    offset += n
                    state.value = state.value.copy(first = offset)
                }
            }
        } catch (e: java.io.IOException) {
        }
        // TODO: completed?
    }
}
