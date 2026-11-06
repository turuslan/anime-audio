package turuslan.anime_audio

import android.annotation.SuppressLint
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import turuslan.anime_audio.ui.theme.AnimeAudioTheme
import kotlin.time.Duration.Companion.milliseconds

// https://github.com/androidx/androidx/pull/916
@Composable
fun <T> StateFlow<T>.collectAsStateFix(): State<T> {
    val state = remember { mutableStateOf(value) }
    @SuppressLint("RememberReturnType") remember(this) { state.value = value }
    LaunchedEffect(this) { collect { state.value = it } }
    return state
}

fun roundDown(x: Long, y: Long) = (x / y) * y
fun roundNext(x: Long, y: Long) = roundDown(x, y) + y

fun fmtTime(ms: Long): String {
    val s = ms / 1000
    val m = s / 60
    val h = m / 60
    val mmss = "${"${m % 60}".padStart(2, '0')}:${"${s % 60}".padStart(2, '0')}"
    return if (h != 0L) "$h:$mmss" else mmss
}

fun Modifier.borderTopBottom(color: Color, top: Boolean, bottom: Boolean) = this.drawWithContent {
    drawContent()
    val width = 1f
    if (top) {
        drawLine(
            color = color,
            start = Offset(0f, 0f),
            end = Offset(size.width, 0f),
            strokeWidth = width,
        )
    }
    if (bottom) {
        drawLine(
            color = color,
            start = Offset(0f, size.height),
            end = Offset(size.width, size.height),
            strokeWidth = width,
        )
    }
}

val json = Json.Default

typealias Time = Long
typealias Uid = String
typealias Size = Long

@Serializable
data class MediaItem(
    val uid: Uid,
    val name: String,
    val children: List<MediaItem>?,
    val size: Size,
) {
    fun sequence(stack: MutableList<MediaItem> = mutableListOf()): Sequence<List<MediaItem>> {
        val item = this
        return sequence {
            stack.add(item)
            children?.let { children ->
                yieldAll(
                    children.asSequence().flatMap { it.sequence(stack) })
            } ?: yield(stack)
            stack.removeAt(stack.lastIndex)
        }
    }
}

data class HomeItem(
    val stack: List<Pair<Uid, String>>,
    val time: Time,
    val completed: Boolean,
    val lastListenTime: Time?,
) {
    fun listening(): Boolean {
        return !completed && lastListenTime != null
    }

    fun new(): Boolean {
        return !completed && lastListenTime == null
    }

    val rootUid get() = stack[0].first
    val playUid get() = stack.last().first
}

@Serializable
data class IDbMediaRoot(
    val rootUid: String,
    val lastItemUid: Uid,
    val lastItemTime: Time?,
    val lastListenTime: Time,
)

data class MediaRoot(
    val lastItemUid: Uid?,
    val lastItemTime: Time?,
    val lastListenTime: Time?,
    val item: MediaItem,
) {
    fun advance(): MediaRoot {
        if (lastItemTime != null) return this
        var found = lastItemUid === null
        for (stack in item.sequence()) {
            val item = stack.last()
            if (found) return this.copy(lastItemUid = item.uid, lastItemTime = 0)
            if (item.uid == lastItemUid) found = true
        }
        return this
    }

    fun completed(): Boolean {
        return advance().lastItemTime == null
    }

    fun home(): HomeItem {
        val completed = completed()
        val advanced = (if (completed) this.copy(lastItemUid = null) else this).advance()
        val stack = item.sequence().find { it.last().uid == advanced.lastItemUid }!!
            .map { Pair(it.uid, it.name) }
        return HomeItem(stack, advanced.lastItemTime!!, completed, lastListenTime)
    }
}

var itemsJson = listOf<MediaItem>()

fun mediaItemByUid(uid: Uid): MediaItem {
    fun find(items: List<MediaItem>): MediaItem? {
        return items.asSequence()
            .map { if (it.uid == uid) it else it.children?.let { children -> find(children) } }
            .find { it != null }
    }
    return find(itemsJson)!!
}

@Serializable
data class ApiRequest(val name: String, val args: List<JsonElement>)

@Serializable
data class ApiResponse<T>(val result: T)

class RawApi(val url: String) {
    suspend inline fun <reified T> call(name: String, args: List<JsonElement>): T {
        val res = httpClient.post(url) {
            setBody(json.encodeToString(ApiRequest(name, args)))
        }
        return json.decodeFromString<ApiResponse<T>>(res.bodyAsText()).result
    }
}

// TODO: sync writes to db, then db returns combined result
suspend fun apiHome(server: String): Result<List<HomeItem>> {
    val api = RawApi("http://$server/api")
    val roots = try {
        api.call<List<IDbMediaRoot>>(
            "syncTime", listOf(json.encodeToJsonElement(listOf<String>()))
        )
    } catch (e: java.io.IOException) {
        return Result.failure(e)
    }.associateBy { it.rootUid }
    return Result.success(itemsJson.map {
        val root = roots[it.uid]
        MediaRoot(root?.lastItemUid, root?.lastItemTime, root?.lastListenTime, it).home()
    })
}

@Composable
fun UiHomeList(label: String, items: State<List<HomeItem>>, onClick: (HomeItem) -> Unit) {
    Column(modifier = Modifier.padding(bottom = 16.dp)) {
        Text(label, fontSize = 20.sp)
        for (item in items.value) {
            val brief = item.new() || item.completed
            Text(
                if (brief) item.stack[0].second else item.stack.joinToString(" / ") { it.second },
                modifier = Modifier
                    .padding(start = 16.dp)
                    .fillMaxWidth()
                    .borderTopBottom(Color(0xffe0e0e0), true, true)
                    .clickable { onClick(item) })
        }
    }
}

enum class PlayerState {
    CacheMiss, CacheLoading, CacheReady, Playing, Paused,
}

@Composable
fun UiPlayer(playUid: Uid, playTime: MutableState<Time>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mediaCache = MediaCache.get(context)

    val state = remember { mutableStateOf(PlayerState.CacheMiss) }
    val playerDuration = remember { mutableStateOf<Long?>(null) }
    val player = remember(playUid) { ExoPlayer.Builder(context).build() }
    val size = remember(playUid) { mediaCache.getSize(playUid) }.collectAsStateFix()

    LaunchedEffect(playUid) {
        state.value = if (sizeReady(size.value)) PlayerState.CacheReady else PlayerState.CacheMiss
        playerDuration.value = null
    }
    DisposableEffect(playUid) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                state.value = if (playing) PlayerState.Playing else PlayerState.Paused
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                playerDuration.value =
                    if (player.duration != C.TIME_UNSET) player.duration else null
                // TODO: STATE_ENDED
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(playUid, state.value, size.value) {
        if (state.value == PlayerState.CacheLoading && sizeReady(size.value)) {
            state.value = PlayerState.CacheReady
        }
    }
    LaunchedEffect(playUid, state.value) {
        when (state.value) {
            PlayerState.CacheLoading -> mediaCache.loadNow(playUid, scope)
            PlayerState.CacheReady -> {
                player.setMediaItem(mediaCache.mediaItem(playUid), playTime.value)
                player.prepare()
            }

            else -> {}
        }
    }
    LaunchedEffect(state.value == PlayerState.Playing) {
        while (state.value == PlayerState.Playing) {
            val time = player.currentPosition
            playTime.value = time
            val next = roundNext(time, 1000)
            delay((next - time).milliseconds)
        }
    }

    // TODO: progress bar, fill or border
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                when (state.value) {
                    PlayerState.CacheMiss -> state.value = PlayerState.CacheLoading
                    PlayerState.CacheReady, PlayerState.Paused -> player.play()
                    PlayerState.Playing -> player.pause()
                    else -> {}
                }
            }) {
        Text(
            when (state.value) {
                PlayerState.CacheMiss -> "\uD83D\uDCE6"
                PlayerState.CacheLoading -> "${100 * size.value.first / size.value.second}%"
                PlayerState.CacheReady, PlayerState.Paused -> "▶\uFE0F"
                PlayerState.Playing -> "⏸\uFE0F"
            }, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(fmtTime(playTime.value), modifier = Modifier.weight(1f))
            Text(playerDuration.value?.let { fmtTime(it) } ?: "??:??")
        }
    }
}

@Composable
fun UiHome(modifier: Modifier = Modifier) {
    // TODO
    val server = "192.168.0.100:3001"

    val context = LocalContext.current
    val mediaCache = remember { MediaCache.get(context) }

    val scroll = rememberScrollState()
    val home = remember { mutableStateOf(listOf<HomeItem>()) }
    val listListening = remember { derivedStateOf { home.value.filter { it.listening() } } }
    val listNew = remember { derivedStateOf { home.value.filter { it.new() } } }
    val listCompleted = remember { derivedStateOf { home.value.filter { it.completed } } }

    val selected = remember { mutableStateOf<HomeItem?>(null) }
    val playTime = remember { mutableLongStateOf(0) }
    LaunchedEffect(selected.value?.playUid) { selected.value?.let { playTime.longValue = it.time } }

    fun updateTime() {
        // TODO
    }

    fun onHomeItemClick(item: HomeItem) {
        if (item.rootUid == selected.value?.rootUid) return
        updateTime()
        selected.value = item
    }

    LaunchedEffect(Unit) {
        mediaCache.server = server
    }
    LaunchedEffect(Unit) {
        // TODO: retry when server online
        apiHome(server).getOrNull()?.let { home.value = it }
    }
    LaunchedEffect(listListening.value, listNew.value, listCompleted.value) {
        val first = listListening.value.firstOrNull() ?: listNew.value.firstOrNull()
        ?: listCompleted.value.firstOrNull()
        first?.let { selected.value = it }
    }

    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(8.dp)
        ) {
            UiHomeList("listening", listListening) { onHomeItemClick(it) }
            UiHomeList("new", listNew) { onHomeItemClick(it) }
            UiHomeList("completed", listCompleted) { onHomeItemClick(it) }
        }
        selected.value?.let { selected ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .borderTopBottom(Color(0xff000000), true, false)
                    .padding(8.dp)
            ) {
                Text(selected.stack.joinToString(" / ") { it.second })
                UiPlayer(selected.playUid, playTime)
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        itemsJson = json.decodeFromString(
            resources.openRawResource(R.raw.items).bufferedReader().use { it.readText() })

        enableEdgeToEdge()
        setContent {
            AnimeAudioTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    UiHome(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}
