package app.nexus.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.nexus.mobile.api.Discovery
import app.nexus.mobile.api.NexusApi
import app.nexus.mobile.platform.Platform
import app.nexus.mobile.platform.PlatformBackHandler

sealed interface Screen {
    data object Home : Screen
    data class Browse(val key: String, val title: String, val type: String?, val category: String?) : Screen
    data object Search : Screen
    data class Title(val id: Long) : Screen
    /** Anime / shows as on disk: one folder ([rootId] null = the top level of every matching library). */
    data class Folder(val key: String, val title: String, val kind: String, val rootId: Long?, val path: String?) : Screen
    data class Player(val itemId: Long, val startPositionMs: Long?, val fileId: Long? = null) : Screen
}

private data class Tab(val screen: Screen, val label: String, val icon: ImageVector)

private val Tabs = listOf(
    Tab(Screen.Home, "Home", NexusIcons.Home),
    Tab(Screen.Browse("movies", "Movies", "MOVIE", null), "Movies", NexusIcons.Movie),
    Tab(Screen.Folder("shows", "TV Shows", "SHOWS", null, null), "Shows", NexusIcons.Tv),
    Tab(Screen.Folder("anime", "Anime", "ANIME", null, null), "Anime", NexusIcons.Star),
    Tab(Screen.Search, "Search", NexusIcons.Search),
)

private const val SERVER_KEY = "server.url"

/** App navigation: one back stack per session, rooted at a bottom-bar tab. */
class AppState(val platform: Platform) {
    var api by mutableStateOf<NexusApi?>(null)
        private set
    var serverName by mutableStateOf("")
        private set
    val stack = mutableStateListOf<Screen>(Screen.Home)

    /** Bumped when returning from the player so pages reload progress. */
    var refreshKey by mutableStateOf(0)
        private set

    val current: Screen get() = stack.last()

    fun savedServer(): String? = platform.getString(SERVER_KEY)

    fun connected(baseUrl: String, name: String) {
        api?.close()
        api = NexusApi(baseUrl)
        serverName = name
        platform.putString(SERVER_KEY, baseUrl)
        stack.clear()
        stack.add(Screen.Home)
    }

    fun disconnect() {
        api?.close()
        api = null
    }

    fun open(screen: Screen) {
        stack.add(screen)
    }

    fun selectTab(screen: Screen) {
        stack.clear()
        stack.add(screen)
    }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        val left = stack.removeAt(stack.lastIndex)
        if (left is Screen.Player) refreshKey++
        return true
    }

    fun play(itemId: Long, startPositionMs: Long? = null, fileId: Long? = null) =
        open(Screen.Player(itemId, startPositionMs, fileId))

    /** The player moved on to the next episode: replace the player entry. */
    fun replacePlayer(itemId: Long) {
        if (current is Screen.Player) stack[stack.lastIndex] = Screen.Player(itemId, null)
    }
}

@Composable
fun App(platform: Platform) {
    val state = remember { AppState(platform) }
    var checkedSaved by remember { mutableStateOf(false) }

    NexusTheme {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = NexusColors.Bg, contentColor = NexusColors.Ink) {
            val api = state.api
            if (api == null) {
                ConnectScreen(
                    platform = platform,
                    savedServer = if (checkedSaved) null else state.savedServer(),
                    onSavedChecked = { checkedSaved = true },
                    onConnected = { url, name -> state.connected(url, name) },
                )
            } else {
                MainScaffold(state, api)
            }
        }
    }
}

@Composable
private fun MainScaffold(state: AppState, api: NexusApi) {
    val screen = state.current
    PlatformBackHandler(enabled = state.stack.size > 1) { state.back() }

    if (screen is Screen.Player) {
        PlayerScreen(
            api = api,
            platform = state.platform,
            itemId = screen.itemId,
            startPositionMs = screen.startPositionMs,
            fileId = screen.fileId,
            onClose = { state.back() },
            onNextEpisode = { state.replacePlayer(it) },
        )
        return
    }
    LaunchedEffect(Unit) { state.platform.setPlayerMode(false) }

    val root = state.stack.first()
    Scaffold(
        containerColor = NexusColors.Bg,
        bottomBar = {
            NavigationBar(containerColor = NexusColors.Surface) {
                Tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = root == tab.screen,
                        onClick = { state.selectTab(tab.screen) },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color.White,
                            selectedTextColor = Color.White,
                            indicatorColor = NexusColors.Accent,
                            unselectedIconColor = NexusColors.Muted,
                            unselectedTextColor = NexusColors.Muted,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val refresh = state.refreshKey
            when (screen) {
                Screen.Home -> HomeScreen(api, state, refresh)
                is Screen.Browse -> BrowseScreen(api, state, screen, refresh)
                is Screen.Folder -> FolderScreen(api, state, screen, refresh)
                Screen.Search -> SearchScreen(api, state)
                is Screen.Title -> TitleScreen(api, state, screen.id, refresh)
                is Screen.Player -> Unit
            }
        }
    }
}
