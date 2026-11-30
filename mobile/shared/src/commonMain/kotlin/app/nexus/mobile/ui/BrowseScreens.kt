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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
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
    "movies" to Screen.Folder("movies", "Movies", "MOVIES", null, null),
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
