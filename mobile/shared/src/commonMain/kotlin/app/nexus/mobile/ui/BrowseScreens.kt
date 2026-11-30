package app.nexus.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nexus.mobile.api.ItemCard
import app.nexus.mobile.api.NexusApi
import app.nexus.mobile.api.describe
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

private val RowTabs = mapOf(
    "movies" to Screen.Browse("movies", "Movies", "MOVIE", null),
    "shows" to Screen.Folder("shows", "TV Shows", "SHOWS", null, null),
    "anime" to Screen.Folder("anime", "Anime", "ANIME", null, null),
)

@Composable
fun HomeScreen(api: NexusApi, state: AppState, refreshKey: Int) {
    val (load, retry) = rememberLoad(api, refreshKey) { api.home().filter { it.items.isNotEmpty() } }
    LoadContent(load, retry) { rows ->
        if (rows.isEmpty()) {
            Message(
                title = "Your library is empty",
                text = "Add the folders with your movies and series on the server PC (Libraries page in the Nexus " +
                    "desktop or web app). They show up here after the scan.",
                action = "Refresh",
                onAction = retry,
            )
            return@LoadContent
        }
        val hero = (rows.firstOrNull { it.id == "recently-added" } ?: rows.first()).items.first()
        LazyColumn(Modifier.fillMaxSize()) {
            item { Hero(hero, api, state) }
            items(rows, key = { it.id }) { row ->
                CardRow(row.title, row.items, api, state, RowTabs[row.id]?.let { tab -> { state.selectTab(tab) } })
            }
        }
    }
}

@Composable
private fun Hero(item: ItemCard, api: NexusApi, state: AppState) {
    Box(Modifier.fillMaxWidth().aspectRatio(4f / 3.4f)) {
        item.thumbnailUrl?.let {
            AsyncImage(api.absolute(it), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color(0x66000000), 0.45f to Color.Transparent, 1f to NexusColors.Bg),
            ),
        )
        Text(
            "NEXUS", color = NexusColors.Accent, fontSize = 24.sp, fontWeight = FontWeight.Black,
            modifier = Modifier.statusBarsPadding().padding(16.dp),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(item.title, fontSize = 30.sp, fontWeight = FontWeight.Black, lineHeight = 34.sp, maxLines = 2)
            Text(item.subtitleText(), color = NexusColors.Muted, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("▶  Play", onClick = { state.play(item.id) }, white = true)
                androidx.compose.material3.OutlinedButton(onClick = { state.open(Screen.Title(item.id)) }) {
                    Text("More info", color = NexusColors.Ink)
                }
            }
        }
    }
}

private val Sorts = listOf("title" to "A–Z", "-addedAt" to "Recently added", "-year" to "Newest")

@Composable
fun BrowseScreen(api: NexusApi, state: AppState, screen: Screen.Browse, refreshKey: Int) {
    var sort by remember(screen.key) { mutableStateOf("title") }
    val items = remember(screen.key, sort) { mutableStateListOf<ItemCard>() }
    var cursor by remember(screen.key, sort) { mutableStateOf<String?>(null) }
    var total by remember(screen.key, sort) { mutableStateOf(0) }
    var loading by remember(screen.key, sort) { mutableStateOf(true) }
    var error by remember(screen.key, sort) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    val grid = rememberLazyGridState()

    suspend fun loadPage(next: String?) {
        loading = true
        try {
            val page = api.browse(screen.type, screen.category, sort, next)
            if (next == null) items.clear()
            items.addAll(page.items)
            cursor = page.nextCursor
            total = page.total
            error = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.describe()
        } finally {
            loading = false
        }
    }

    LaunchedEffect(screen.key, sort, refreshKey, attempt) { loadPage(null) }
    val nearEnd by remember {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= grid.layoutInfo.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, cursor) {
        if (nearEnd && cursor != null && !loading) loadPage(cursor)
    }

    if (error != null && items.isEmpty()) {
        Message(error!!, action = "Retry", onAction = { attempt++ })
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        state = grid,
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(screen.title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    if (total > 0) Text("$total titles", color = NexusColors.Muted, modifier = Modifier.padding(bottom = 5.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                    Sorts.forEach { (value, label) ->
                        FilterChip(
                            selected = sort == value,
                            onClick = { sort = value },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NexusColors.Ink,
                                selectedLabelColor = Color.Black,
                            ),
                        )
                    }
                }
            }
        }
        items(items, key = { it.id }) { TitleCard(it, api, state) }
        if (!loading && items.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Nothing here yet.", color = NexusColors.Muted, modifier = Modifier.padding(top = 24.dp))
            }
        }
    }
}

@Composable
fun SearchScreen(api: NexusApi, state: AppState) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ItemCard>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            results = null
            return@LaunchedEffect
        }
        delay(300) // debounce typing
        try {
            results = api.search(q)
            error = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.describe()
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search titles") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
        when {
            error != null -> Message(error!!)
            results?.isEmpty() == true -> Message("No titles match your search.")
            results != null -> LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(results!!, key = { it.id }) { TitleCard(it, api, state) }
            }
        }
    }
}
