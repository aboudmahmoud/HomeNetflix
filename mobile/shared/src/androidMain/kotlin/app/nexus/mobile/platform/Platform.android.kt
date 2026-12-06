package app.nexus.mobile.platform

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

/**
 * Media3 ExoPlayer in a [PlayerView]. The view's own controls give play/pause, seeking and the settings menu with
 * audio-track and subtitle selection (embedded tracks plus the server-converted subtitle files).
 * The settings menu also has Playback speed (up to 2x); the chosen speed carries over to the next episode.
 */
/** The speed picked in the player's settings menu, reused by the next player (next episode) in this app session. */
private var lastPlaybackSpeed = 1f

@OptIn(UnstableApi::class)
@Composable
actual fun VideoPlayer(
    url: String,
    startInStreamMs: Long,
    externalSubtitles: List<Pair<String, String?>>,
    selectedSubtitleUrl: String?,
    handle: PlayerHandle,
    events: PlayerEvents,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val currentEvents by rememberUpdatedState(events)
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
            setPlaybackSpeed(lastPlaybackSpeed)
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) currentEvents.onEnded()
            }

            override fun onPlayerError(error: PlaybackException) {
                currentEvents.onError("This video could not be played (${error.errorCodeName}).")
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                lastPlaybackSpeed = playbackParameters.speed
            }
        }
        player.addListener(listener)
        handle.seekImpl = { player.seekTo(it) }
        handle.togglePlayImpl = { if (player.isPlaying) player.pause() else player.play() }
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(url, externalSubtitles) {
        // Same stream, new subtitle list (added from the player): reload where the video is now.
        val sameStream = player.currentMediaItem?.localConfiguration?.uri?.toString() == url
        val start = if (sameStream) player.currentPosition.coerceAtLeast(0) else startInStreamMs
        val subtitles = externalSubtitles.map { (subUrl, language) ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(subUrl))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(language)
                .setSelectionFlags(if (subUrl == selectedSubtitleUrl) C.SELECTION_FLAG_DEFAULT else 0)
                .setId(subUrl)
                .build()
        }
        if (selectedSubtitleUrl != null) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setSelectUndeterminedTextLanguage(true)
                .build()
        }
        val item = MediaItem.Builder()
            .setUri(url)
            .apply { if (url.contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setSubtitleConfigurations(subtitles)
            .build()
        player.setMediaItem(item, start)
        player.prepare()
    }

    // Position reports for progress, heartbeats and the next-episode prompt.
    LaunchedEffect(player) {
        while (true) {
            val pos = player.currentPosition
            if (pos != C.TIME_UNSET) currentEvents.onPosition(pos, player.isPlaying)
            delay(500)
        }
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                setShowSubtitleButton(true)
                setShowNextButton(false)
                setShowPreviousButton(false)
                controllerShowTimeoutMs = 3_000
                keepScreenOn = true
            }
        },
        modifier = modifier,
    )
}

@Composable
actual fun rememberSubtitleFilePicker(
    maxBytes: Long,
    onPicked: (name: String, bytes: ByteArray) -> Unit,
    onError: (String) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val picked by rememberUpdatedState(onPicked)
    val failed by rememberUpdatedState(onError)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            var name = "subtitles.srt"
            var size = -1L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = cursor.getString(it) ?: name }
                    cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { if (!cursor.isNull(it)) size = cursor.getLong(it) }
                }
            }
            if (size > maxBytes) {
                failed("That file is too large: subtitle files can be up to ${maxBytes / (1024 * 1024)} MB.")
                return@rememberLauncherForActivityResult
            }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null) failed("That file could not be read.") else picked(name, bytes)
        } catch (e: Exception) {
            failed("That file could not be read: ${e.message}")
        }
    }
    // Subtitle files have no reliable MIME type on Android, so every file is offered; the server checks the name.
    return { launcher.launch("*/*") }
}
