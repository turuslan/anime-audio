package turuslan.anime_audio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import turuslan.anime_audio.ui.theme.AnimeAudioTheme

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

@Composable
fun UiHome(modifier: Modifier = Modifier) {
    // TODO
    val server = "192.168.0.100:3001"

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mediaCache = remember { MediaCache.get(context) }
    val selected = remember { mutableStateOf<HomeItem?>(null) }
    val rootUid = selected.value?.let { it.stack[0].first }
    val playUid = selected.value?.stack?.last()?.first
    val home = remember { mutableStateOf(listOf<HomeItem>()) }
    val listListening = remember { derivedStateOf { home.value.filter { it.listening() } } }
    val listNew = remember { derivedStateOf { home.value.filter { it.new() } } }
    val listCompleted = remember { derivedStateOf { home.value.filter { it.completed } } }
    val scroll = rememberScrollState()

    fun updateTime() {
        // TODO
    }

    fun onHomeItemClick(item: HomeItem) {
        if (item.stack[0].first == rootUid) return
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
    LaunchedEffect(playUid) {
        playUid?.let { mediaCache.loadNow(it, scope) }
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

                val size = remember(playUid) { mediaCache.getSize(playUid!!) }.collectAsState()
                fun mb(n: Size) = "${n.shr(20)}mb"
                Text(
                    "cache: ${100 * size.value.first / size.value.second}% ${mb(size.value.first)}/${
                        mb(
                            size.value.second
                        )
                    }"
                )
                // TODO: player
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
