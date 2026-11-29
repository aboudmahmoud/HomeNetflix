package app.nexus.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nexus.mobile.api.EpisodeSummary
import app.nexus.mobile.api.ItemDetail
import app.nexus.mobile.api.NexusApi
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun TitleScreen(api: NexusApi, state: AppState, id: Long, refreshKey: Int) {
    var reload by remember { mutableStateOf(0) }
    val (load, retry) = rememberLoad(api, id, refreshKey, reload) { api.item(id) }
    LoadContent(load, retry) { detail ->
        TitleContent(api, state, detail, refreshKey + reload, onChanged = { reload++ })
    }
}

@Composable
private fun TitleContent(api: NexusApi, state: AppState, d: ItemDetail, refreshKey: Int, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val isShow = d.type == "SHOW"
    var season by remember(d.id) {
        mutableStateOf(d.nextUp?.seasonNumber ?: d.seasons?.firstOrNull()?.seasonNumber)
    }
    val (episodes, retryEpisodes) = rememberLoad(api, d.id, season, refreshKey) {
        if (isShow) api.episodes(d.id, season) else emptyList()
    }
    val progress = d.progress
    val file = d.files?.firstOrNull()

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f)) {
                d.thumbnailUrl?.let {
                    AsyncImage(api.absolute(it), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to NexusColors.Bg)))
                IconButton(
                    onClick = { state.back() },
                    modifier = Modifier.statusBarsPadding().padding(8.dp).background(Color(0x80000000), CircleShape),
                ) { Icon(NexusIcons.Back, "Back", tint = Color.White) }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                d.showTitle?.let { show ->
                    Text(show, color = NexusColors.Muted, modifier = Modifier.clickable { d.showId?.let { state.open(Screen.Title(it)) } })
                }
                Text(d.title, fontSize = 26.sp, fontWeight = FontWeight.Black, lineHeight = 30.sp)
                Text(
                    join(
                        d.year?.toString(),
                        if (d.type == "EPISODE") episodeCode(d.seasonNumber, d.episodeNumber) else null,
                        d.runtimeMinutes?.let { "$it min" } ?: file?.durationMs?.let(::formatTime),
                        d.seasons?.size?.takeIf { isShow && it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" },
                        file?.video?.resolution,
                    ),
                    color = NexusColors.Muted, modifier = Modifier.padding(top = 6.dp),
                )
                Spacer(Modifier.height(14.dp))

                val playLabel = when {
                    isShow && d.nextUp != null -> (if (d.nextUp.positionMs > 0) "Resume " else "Play ") +
                        (episodeCode(d.nextUp.seasonNumber, d.nextUp.episodeNumber) ?: d.nextUp.title)
                    progress != null && !progress.played && progress.positionMs > 0 -> "Resume " + formatTime(progress.positionMs)
                    else -> "Play"
                }
                PrimaryButton("▶  $playLabel", onClick = { state.play(d.id) }, white = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                    if (!isShow && progress != null && !progress.played && progress.positionMs > 0) {
                        OutlinedButton(onClick = { state.play(d.id, 0) }) {
                            Icon(NexusIcons.Replay, null, tint = NexusColors.Ink, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start over", color = NexusColors.Ink)
                        }
                    }
                    val played = progress?.played == true
                    OutlinedButton(onClick = {
                        scope.launch {
                            runCatching { api.setPlayed(d.id, !played) }
                            onChanged()
                        }
                    }) {
                        Icon(NexusIcons.Check, null, tint = NexusColors.Ink, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (played) "Mark unwatched" else "Mark watched", color = NexusColors.Ink)
                    }
                }
                d.overview?.let { Text(it, modifier = Modifier.padding(top = 14.dp), lineHeight = 21.sp) }
                Spacer(Modifier.height(18.dp))
            }
        }
        if (isShow) {
            item {
                val seasons = d.seasons.orEmpty()
                if (seasons.size > 1) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        seasons.forEach { s ->
                            FilterChip(
                                selected = season == s.seasonNumber,
                                onClick = { season = s.seasonNumber },
                                label = { Text(s.title) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = NexusColors.Ink, selectedLabelColor = Color.Black,
                                ),
                            )
                        }
                    }
                } else {
                    Text("Episodes", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp))
                }
                Spacer(Modifier.height(8.dp))
            }
            when (episodes) {
                is Load.Ready -> items(episodes.value, key = { it.id }) { EpisodeRow(it, api, state) }
                is Load.Failed -> item { Message(episodes.message, action = "Retry", onAction = retryEpisodes) }
                Load.Loading -> item { Spacer(Modifier.height(40.dp)) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun EpisodeRow(e: EpisodeSummary, api: NexusApi, state: AppState) {
    Row(
        Modifier.fillMaxWidth().clickable { state.play(e.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(140.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(4.dp)).background(NexusColors.Surface2)) {
            e.thumbnailUrl?.let {
                AsyncImage(api.absolute(it), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Icon(NexusIcons.Play, null, tint = Color.White, modifier = Modifier.align(Alignment.Center).size(28.dp))
            val duration = e.durationMs
            if (!e.played && e.positionMs > 0 && duration != null && duration > 0) {
                ProgressLine(e.positionMs.toFloat() / duration, Modifier.align(Alignment.BottomCenter).padding(4.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(e.episodeNumber?.let { "$it." }, e.title).joinToString(" "),
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                join(e.durationMs?.let(::formatTime), e.resolution, if (e.played) "Watched" else null),
                color = NexusColors.Muted, fontSize = 12.sp,
            )
        }
    }
}
