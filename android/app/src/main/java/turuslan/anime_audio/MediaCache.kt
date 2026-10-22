package turuslan.anime_audio

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.io.path.div

typealias SizeAndTotal = Pair<Size, Size>

class MediaCache(val context: Context) {
    private val sizeCache = mutableMapOf<Uid, MutableStateFlow<SizeAndTotal>>()
    private var loading: Pair<Uid, Job>? = null

    fun getSize(uid: Uid): MutableStateFlow<SizeAndTotal> {
        return sizeCache.getOrPut(uid) {
            MutableStateFlow(
                Pair(
                    File(mediaPath(uid)).length(),
                    mediaItemByUid(uid).size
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
        loading?.let {
            if (it.first == uid) {
                return
            }
            it.second.cancel()
            loading = null
        }
        loading = Pair(uid, scope.launch { asyncLoad(uid) })
    }

    private suspend fun asyncLoad(uid: Uid) {
        val state = getSize(uid)
        for (i in (state.value.first..<state.value.second).step(100000)) {
            delay(100L)
            state.value = state.value.copy(first = i)
        }
        state.value = state.value.copy(first = state.value.second)
    }
}
