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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import turuslan.anime_audio.ui.theme.AnimeAudioTheme
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// https://github.com/androidx/androidx/pull/916
@Composable
fun <T> StateFlow<T>.collectAsStateFix(): State<T> {
    val state = remember { mutableStateOf(value) }
    @SuppressLint("RememberReturnType") remember(this) { state.value = value }
    LaunchedEffect(this) { collect { state.value = it } }
    return state
}

@Composable
fun SyncEffect(vararg keys: Any?, f: () -> Unit) {
    remember(*keys) {
        f()
        null
    }
}

@Composable
fun <T> rememberKeyState(key: Any?, f: () -> T): MutableState<T> {
    val state = remember { mutableStateOf(f()) }
    SyncEffect(key) { state.value = f() }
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

fun Modifier.progress(color: Color, f: Float) = this.drawWithContent {
    drawContent()
    val width = 8f
    drawLine(
        color = color,
        start = Offset(0f, size.height),
        end = Offset(f * size.width, size.height),
        strokeWidth = width,
    )
}

val json = Json.Default

typealias Time = Long
typealias Uid = String
typealias Size = Long

fun timeNow(): Time {
    return Instant.now().toEpochMilli()
}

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
) {
    constructor(db: DbMediaRoot) : this(
        db.rootUid, db.lastItemUid, db.lastItemTime, db.lastListenTime
    )

    fun db() = DbMediaRoot(
        rootUid, lastItemUid, lastItemTime, lastListenTime
    )
}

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

fun dbToMediaRoot(db: DbMediaRoot?, item: MediaItem): MediaRoot {
    return MediaRoot(db?.lastItemUid, db?.lastItemTime, db?.lastListenTime, item)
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

suspend fun apiSyncTime(server: String, roots: List<DbMediaRoot>): Result<List<DbMediaRoot>> {
    val api = RawApi("http://$server/api")
    return Result.runCatching {
        api.call<List<IDbMediaRoot>>(
            "syncTime", listOf(json.encodeToJsonElement(roots.map { IDbMediaRoot(it) }))
        ).map { it.db() }
    }
}

fun getHomeItems(roots: List<DbMediaRoot>): List<HomeItem> {
    val roots = roots.associateBy { it.rootUid }
    return itemsJson.map { dbToMediaRoot(roots[it.uid], it).home() }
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

// TODO: fix ui during/after preloaded current episode
@Composable
fun UiPlayer(
    playUid: Uid,
    playTime: MutableState<Time>,
    playEnded: MutableState<Boolean>,
    autoPlay: Boolean,
    onUserInteract: () -> Unit,
    onPauseArg: () -> Unit
) =
    key(playUid) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val mediaCache = MediaCache.get(context)

        val player = remember { ExoPlayer.Builder(context).build() }
        val size = remember { mediaCache.getSize(playUid) }.collectAsState()
        val initState =
            { if (sizeReady(size.value)) PlayerState.CacheReady else PlayerState.CacheMiss }
        val state = remember { mutableStateOf(initState()) }
        val playerDuration = remember { mutableStateOf<Long?>(null) }
        val onPause = rememberUpdatedState(onPauseArg)

        DisposableEffect(Unit) {
            val mediaSession = MediaSession.Builder(context, player).build()
            onDispose { mediaSession.release() }
        }
        DisposableEffect(Unit) {
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    state.value = if (playing) PlayerState.Playing else PlayerState.Paused
                    if (!playing) this.onPause()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    playerDuration.value =
                        if (player.duration != C.TIME_UNSET) player.duration else null

                    if (playerDuration.value != null && player.playbackState == Player.STATE_ENDED) {
                        playEnded.value = true
                        this.onPause()
                    }
                }

                fun onPause() {
                    playTime.value = player.currentPosition
                    onPause.value()
                }
            }
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
                player.release()
            }
        }
        LaunchedEffect(state.value) {
            when (state.value) {
                PlayerState.CacheLoading -> mediaCache.loadNow(playUid, scope) {
                    assert(state.value == PlayerState.CacheLoading)
                    state.value = initState()
                    if (state.value == PlayerState.CacheReady) {
                        player.playWhenReady = true
                    }
                }

                PlayerState.CacheReady -> {
                    if (autoPlay) {
                        player.playWhenReady = true
                    }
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
        LaunchedEffect(Unit) {
            if (autoPlay && state.value == PlayerState.CacheMiss) {
                state.value = PlayerState.CacheLoading
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .let {
                    when (state.value) {
                        PlayerState.CacheMiss, PlayerState.CacheLoading -> it.progress(
                            Color(0xff_c0a0ff), size.value.first.toFloat() / size.value.second
                        )

                        PlayerState.CacheReady, PlayerState.Paused, PlayerState.Playing -> playerDuration.value?.let { duration ->
                            it.progress(
                                Color(0xff_ffa0a0), playTime.value.toFloat() / duration
                            )
                        } ?: it
                    }
                }
                .clickable {
                    // TODO: actual "play", not "loading"
                    onUserInteract()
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
            Row(
                verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
            ) {
                Text(fmtTime(playTime.value), modifier = Modifier.weight(1f))
                Text(playerDuration.value?.let { fmtTime(it) } ?: "??:??")
            }
        }
    }

@Composable
fun UiHomeRoot(
    selected: HomeItem,
    onUserInteract: () -> Unit,
    onChange: (DbMediaRoot, HomeItem) -> Unit
) =
    key(selected.rootUid) {
        val context = LocalContext.current
        val mediaCache = MediaCache.get(context)

        val playUid = rememberUpdatedState(selected.playUid)
        val playTime = rememberKeyState(selected.playUid) { selected.time }
        val playEnded = rememberKeyState(selected.playUid) { false }
        val autoPlay = remember { mutableStateOf(false) }
        val lastTimeWritten = rememberKeyState<Time?>(selected.playUid) { selected.time }
        val preloadChecked = remember { mutableStateOf(false) }
        val preloadedAll = remember { mutableStateOf(false) }
        val preloadRemaining = remember { mutableStateOf<Int?>(null) }

        val updateTime = rememberUpdatedState {
            val timeNull = if (playEnded.value) null else playTime.value
            if (lastTimeWritten.value == timeNull) return@rememberUpdatedState
            lastTimeWritten.value = timeNull
            val mediaRoot = dbToMediaRoot(
                DbMediaRoot(selected.rootUid, selected.playUid, timeNull, timeNow()),
                itemsJson.find { it.uid == selected.rootUid }!!
            ).advance()
            if (mediaRoot.lastItemUid != selected.playUid) {
                autoPlay.value = true
            }
            onChange(
                DbMediaRoot(
                    selected.rootUid,
                    mediaRoot.lastItemUid!!,
                    mediaRoot.lastItemTime,
                    mediaRoot.lastListenTime!!,
                ),
                mediaRoot.home(),
            )
        }
        LaunchedEffect(selected.time) {
            playTime.value = selected.time
        }
        LaunchedEffect(Unit) {
            snapshotFlow { playTime.value }.conflate().collect {
                updateTime.value()
                delay(20.seconds)
            }
        }
        DisposableEffect(Unit) {
            onDispose { updateTime.value() }
        }
        LaunchedEffect(Unit) {
            snapshotFlow { preloadChecked.value }
                .takeWhile { !preloadedAll.value }
                .distinctUntilChanged()
                .collect { preload ->
                    if (preload) {
                        val mediaItem = itemsJson.find { it.uid == selected.rootUid }!!
                        val uids =
                            mediaItem.sequence().map { it.last().uid }
                                .dropWhile { it != playUid.value }
                                .toList()
                        if (uids.isEmpty()) {
                            preloadedAll.value = true
                        }
                        mediaCache.preload(selected.rootUid, uids) {
                            preloadRemaining.value = it
                            if (it == 0) {
                                preloadedAll.value = true
                            }
                        }
                    } else {
                        preloadRemaining.value = null
                        mediaCache.dontPreload(selected.rootUid)
                    }
                }
        }
        DisposableEffect(Unit) {
            onDispose { mediaCache.dontPreload(selected.rootUid) }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .borderTopBottom(Color(0xff000000), true, false)
                .padding(8.dp)
        ) {
            Text(selected.stack.joinToString(" / ") { it.second })
            if (!preloadedAll.value) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                        Checkbox(preloadChecked.value, { preloadChecked.value = it })
                    }
                    Text("Preload")
                    preloadRemaining.value?.let { Text(", $it remaining") }
                }
            }
            UiPlayer(
                selected.playUid,
                playTime,
                playEnded,
                autoPlay.value,
                onUserInteract,
            ) { updateTime.value() }
        }
    }

@Composable
fun UiHome(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mediaCache = remember { MediaCache.get(context) }

    val scroll = rememberScrollState()
    val dbRoots = remember { mutableStateOf<List<DbMediaRoot>>(listOf()) }
    val home = remember { derivedStateOf { getHomeItems(dbRoots.value) } }
    val listListening = remember { derivedStateOf { home.value.filter { it.listening() } } }
    val listNew = remember { derivedStateOf { home.value.filter { it.new() } } }
    val listCompleted = remember { derivedStateOf { home.value.filter { it.completed } } }

    val userSelected = remember { mutableStateOf(false) }
    val userInteracted = remember { mutableStateOf(false) }
    val selected = remember { mutableStateOf<HomeItem?>(null) }
    val syncing = remember { mutableStateOf(true) }
    val dbServer = remember { mutableStateOf<String?>(null) }
    val server = remember { mutableStateOf<String?>(null) }

    fun onHomeItemClick(item: HomeItem) {
        userSelected.value = true
        selected.value = item
    }

    LaunchedEffect(Unit) {
        dbServer.value = db.dao.kvGet(serverKey) ?: "192.168.0.100:3001"
        server.value = dbServer.value
        snapshotFlow { server.value }.collect { mediaCache.server = it }
    }
    LaunchedEffect(Unit) {
        dbRoots.value = db.dao.mediaRoots()
        snapshotFlow { syncing.value }.collect {
            if (!syncing.value) return@collect
            server.value?.let { server ->
                apiSyncTime(server, dbRoots.value).getOrNull()?.let { roots2 ->
                    dbRoots.value = db.syncTimeMerge(dbRoots.value, roots2)
                    if (dbServer.value != server) {
                        dbServer.value = server
                        db.dao.kvSet(DbKv(serverKey, server))
                    }
                }
            }
            syncing.value = false
        }
    }
    LaunchedEffect(home.value) {
        if (userInteracted.value) return@LaunchedEffect
        selected.value?.let { selected ->
            home.value.find {
                it.rootUid == selected.rootUid
                        && (it.lastListenTime ?: 0) > (selected.lastListenTime ?: 0)
            }
        }?.let { selected.value = it }
    }
    LaunchedEffect(listListening.value, listNew.value, listCompleted.value) {
        if (userSelected.value) return@LaunchedEffect
        val first = listListening.value.maxByOrNull { it.lastListenTime ?: 0 }
            ?: listNew.value.firstOrNull()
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
            Row(Modifier.padding(bottom = 16.dp)) {
                TextField(
                    server.value ?: "",
                    onValueChange = { server.value = it },
                    enabled = dbServer.value != null && !syncing.value,
                    singleLine = true,
                    suffix = { if (server.value != dbServer.value) Text("*") },
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { syncing.value = true },
                    enabled = !syncing.value,
                    shape = RoundedCornerShape(1.dp),
                ) { Text("Sync") }
            }
            UiHomeList("listening", listListening) { onHomeItemClick(it) }
            UiHomeList("new", listNew) { onHomeItemClick(it) }
            UiHomeList("completed", listCompleted) { onHomeItemClick(it) }
        }
        selected.value?.let { selected2 ->
            // TODO: update dbRoots on first "play", move "new"/"completed" to "listening"
            UiHomeRoot(
                selected2,
                onUserInteract = {
                    userSelected.value = true
                    userInteracted.value = true
                },
                onChange = { dbRoot, home ->
                    scope.launch { db.dao.updateTime(listOf(dbRoot)) }
                    dbRoots.value.indexOfFirst { it.rootUid == dbRoot.rootUid }.let { i ->
                        if (i == -1) {
                            dbRoots.value += listOf(dbRoot)
                        } else {
                            val dbRoot1 = dbRoots.value[i]
                            if (dbRoot.lastItemTime == null || dbRoot1.lastItemUid != dbRoot.lastItemUid) {
                                dbRoots.value = dbRoots.value.toMutableList().also {
                                    it[i] = dbRoot
                                }
                            }
                        }
                    }
                    if (dbRoot.lastItemTime == null) {
                        selected.value = null
                    } else if (dbRoot.lastItemUid != selected2.playUid) {
                        selected.value = home
                    }
                }
            )
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        itemsJson = json.decodeFromString(
            resources.openRawResource(R.raw.items).bufferedReader().use { it.readText() })

        if (_db == null) _db = Db(applicationContext)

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
