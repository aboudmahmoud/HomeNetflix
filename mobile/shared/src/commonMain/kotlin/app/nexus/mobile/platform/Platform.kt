package app.nexus.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.nexus.mobile.api.DeviceProfile

/** What the shared code needs from the phone. Implemented per platform (Android: androidMain). */
interface Platform {
    /** Persistent key/value settings (the server address). */
    fun getString(key: String): String?
    fun putString(key: String, value: String?)

    /**
     * Asks for permission to reach devices on the home network when the OS requires it (Android 17+).
     * Returns whether access is allowed.
     */
    suspend fun ensureLocalNetworkAccess(): Boolean

    /** "192.168.1." style prefixes of the networks this device is on, for server discovery. */
    fun subnetPrefixes(): List<String>

    /** Hosts worth trying first (e.g. the emulator's alias for the development PC). */
    fun extraHosts(): List<String>

    /** Full-screen landscape while a video plays. */
    fun setPlayerMode(enabled: Boolean)

    /** What this device's video player decodes, reported to the server so it can pick direct play. */
    fun deviceProfile(): DeviceProfile
}

/** Handles the system back gesture/button while [enabled]. */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

/** Events the native video player reports to the shared player screen. */
interface PlayerEvents {
    fun onPosition(streamPositionMs: Long, isPlaying: Boolean)
    fun onEnded()
    fun onError(message: String)
}

/** Commands from the shared player screen to the native player. */
class PlayerHandle {
    internal var seekImpl: (Long) -> Unit = {}
    internal var togglePlayImpl: () -> Unit = {}

    fun seekTo(streamPositionMs: Long) = seekImpl(streamPositionMs)
    fun togglePlay() = togglePlayImpl()
}

/**
 * Native video surface with its own controls (Android: Media3 ExoPlayer + PlayerView, which also provides the
 * audio-track and subtitle menus). [url] changes when the server restarts the stream at another position.
 * When [externalSubtitles] change (subtitles added from the player) the video reloads where it is, and the
 * subtitles at [selectedSubtitleUrl] are switched on.
 */
@Composable
expect fun VideoPlayer(
    url: String,
    startInStreamMs: Long,
    externalSubtitles: List<Pair<String, String?>>,
    selectedSubtitleUrl: String?,
    handle: PlayerHandle,
    events: PlayerEvents,
    modifier: Modifier,
)

/**
 * The phone's file picker for a subtitle file. Returns the function that opens it; [onPicked] gets the file's name
 * and contents, [onError] a message when it cannot be read or is larger than [maxBytes].
 */
@Composable
expect fun rememberSubtitleFilePicker(
    maxBytes: Long,
    onPicked: (name: String, bytes: ByteArray) -> Unit,
    onError: (String) -> Unit,
): () -> Unit
