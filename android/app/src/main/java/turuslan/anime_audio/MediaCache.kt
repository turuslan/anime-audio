package turuslan.anime_audio

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import kotlin.io.path.div

typealias SizeAndTotal = Pair<Size, Size>

class MediaCache(val context: Context) {
    val sizeCache = mutableMapOf<Uid, SizeAndTotal>()
    fun getSize(uid: Uid): SizeAndTotal {
        return sizeCache.getOrPut(uid) {
            Pair(
                File(mediaPath(uid)).length(),
                mediaItemByUid(uid).size
            )
        }
    }

    val sizeFlows = mutableMapOf<Uid, MutableList<MutableStateFlow<SizeAndTotal>>>()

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

    fun subscribeSize(uid: Uid): Pair<StateFlow<Pair<Size, Size>>, () -> Unit> {
        val flow = MutableStateFlow(getSize(uid))
        sizeFlows.getOrPut(uid) { mutableListOf() }.add(flow)
        return Pair(flow) {
            sizeFlows[uid]?.remove(flow)
        }
    }
}
