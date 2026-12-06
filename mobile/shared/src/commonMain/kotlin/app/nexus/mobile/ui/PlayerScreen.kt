package app.nexus.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nexus.mobile.api.NexusApi
import app.nexus.mobile.api.NexusApiException
import app.nexus.mobile.api.SessionView
import app.nexus.mobile.api.StartRequest
import app.nexus.mobile.api.describe
import app.nexus.mobile.platform.Platform
import app.nexus.mobile.platform.PlayerEvents
import app.nexus.mobile.platform.PlayerHandle
import app.nexus.mobile.platform.VideoPlayer
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HEARTBEAT_MS = 10_000L
private const val NEXT_EPISODE_COUNTDOWN = 10

/**
 * Asks the server for a playback session with this phone's device profile (normally the original file, played
 * directly) and reports the position every 10 s and on exit, which drives resume and Continue Watching.
 */
@Composable
fun PlayerScreen(
    api: NexusApi,
    platform: Platform,
    itemId: Long,
    startPositionMs: Long?,
    fileId: Long? = null,
    onClose: () -> Unit,
    onNextEpisode: (Long) -> Unit,
) {
    var session by remember(itemId) { mutableStateOf<SessionView?>(null) }
    var error by remember(itemId) { mutableStateOf<String?>(null) }
    var position by remember(itemId) { mutableLongStateOf(0L) }
    var playing by remember(itemId) { mutableStateOf(false) }
    var ended by remember(itemId) { mutableStateOf(false) }
    var countdown by remember(itemId) { mutableStateOf<Int?>(null) }
    val handle = remember(itemId) { PlayerHandle() }
    var showSubtitles by remember(itemId) { mutableStateOf(false) }
    var selectedSubtitleUrl by remember(itemId) { mutableStateOf<String?>(null) }
    val currentSession by rememberUpdatedState(session)
    val currentPosition by rememberUpdatedState(position)

    DisposableEffect(Unit) {
        platform.setPlayerMode(true)
        onDispose { platform.setPlayerMode(false) }
    }

    LaunchedEffect(itemId) {
        try {
            val s = api.startPlayback(StartRequest(itemId, startPositionMs, platform.deviceProfile(), fileId))
            position = s.startPositionMs
            session = s
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.describe()
        }
    }

    // Heartbeats; the server forgets idle sessions, so a 404 means "start again where we are".
    LaunchedEffect(session?.sessionId) {
        val s = session ?: return@LaunchedEffect
        while (true) {
            delay(HEARTBEAT_MS)
            try {
                api.heartbeat(s.sessionId, position, paused = !playing)
            } catch (e: NexusApiException) {
                if (e.status == 404) {
                    runCatching { api.startPlayback(StartRequest(itemId, position, platform.deviceProfile(), fileId)) }
                        .onSuccess { session = it }
                    return@LaunchedEffect
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // network blip: try again next time
            }
        }
    }

    // Report the final position when the screen goes away (back, next episode, app closed).
    DisposableEffect(itemId) {
        onDispose {
            val s = currentSession ?: return@onDispose
            val last = currentPosition
            @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
            GlobalScope.launch { withContext(NonCancellable) { runCatching { api.stopPlayback(s.sessionId, last) } } }
        }
    }

    LaunchedEffect(countdown) {
        val left = countdown ?: return@LaunchedEffect
        if (left <= 0) {
            session?.nextEpisode?.let { onNextEpisode(it.id) }
        } else {
            delay(1_000)
            countdown = left - 1
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val s = session
        if (s != null) {
            VideoPlayer(
                url = api.absolute(s.streamUrl),
                startInStreamMs = (s.startPositionMs - s.streamOffsetMs).coerceAtLeast(0),
                externalSubtitles = s.subtitles.filter { it.external && it.supported && it.url != null }
                    .map { api.absolute(it.url!!) to it.language },
                selectedSubtitleUrl = selectedSubtitleUrl,
                handle = handle,
                events = object : PlayerEvents {
                    override fun onPosition(streamPositionMs: Long, isPlaying: Boolean) {
                        position = s.streamOffsetMs + streamPositionMs
                        playing = isPlaying
                    }

                    override fun onEnded() {
                        ended = true
                        s.durationMs?.let { position = it }
                        if (s.nextEpisode != null) countdown = NEXT_EPISODE_COUNTDOWN else onClose()
                    }

                    override fun onError(message: String) {
                        error = message
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (error == null) {
            CircularProgressIndicator(color = NexusColors.Accent, modifier = Modifier.align(Alignment.Center))
        }

        // Title + back (the native controls handle play/pause, seeking, audio and subtitle choice), and a button
        // to add subtitles from this phone or the library.
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(NexusIcons.Back, "Back", tint = Color.White) }
            s?.let {
                Column(Modifier.weight(1f)) {
                    Text(it.title, fontWeight = FontWeight.SemiBold, color = Color.White)
                    if (it.type == "EPISODE" && it.displayTitle != it.title) {
                        Text(it.displayTitle, fontSize = 12.sp, color = Color(0xB3FFFFFF))
                    }
                }
                TextButton(onClick = { showSubtitles = true }) {
                    Icon(NexusIcons.Subtitles, null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text("Subtitles", color = Color.White)
                }
            }
        }

        if (showSubtitles && s != null) {
            SubtitlesSheet(
                api = api,
                sessionId = s.sessionId,
                current = s.subtitles,
                onChanged = { list, added ->
                    session = s.copy(subtitles = list)
                    selectedSubtitleUrl = added?.url?.let { api.absolute(it) }
                    if (added != null) showSubtitles = false
                },
                onClose = { showSubtitles = false },
            )
        }

        error?.let { message ->
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(message, color = Color.White)
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onClose) { Text("Close", color = Color.White) }
            }
        }

        val next = s?.nextEpisode
        val duration = s?.durationMs ?: 0
        val nearEnd = next != null && duration > 0 && position > duration - minOf(30_000L, duration / 10)
        if (next != null && (nearEnd || ended || countdown != null)) {
            Column(
                Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 72.dp)
                    .background(Color(0xE6181820), RoundedCornerShape(8.dp)).padding(14.dp).width(260.dp),
            ) {
                Text(countdown?.let { "Next episode in $it" } ?: "Next episode", color = Color(0xB3FFFFFF), fontSize = 12.sp)
                Text(
                    listOfNotNull(episodeCode(next.seasonNumber, next.episodeNumber), next.title).joinToString(" · "),
                    fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.padding(vertical = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PrimaryButton("Play now", onClick = { onNextEpisode(next.id) }, white = true)
                    if (countdown != null) {
                        TextButton(onClick = {
                            countdown = null
                            if (ended) onClose()
                        }) { Text("Cancel", color = Color.White) }
                    }
                }
            }
        }
    }
}
