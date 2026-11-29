package app.nexus.mobile.platform

import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.nexus.mobile.api.DeviceProfile
import java.net.Inet4Address
import java.net.NetworkInterface

class AndroidPlatform(private val activity: ComponentActivity) : Platform {

    private val prefs = activity.getSharedPreferences("nexus", Context.MODE_PRIVATE)
    private var pendingPermission: CompletableDeferred<Boolean>? = null

    // Must be registered while the activity is being created.
    private val permissionLauncher = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingPermission?.complete(it)
        pendingPermission = null
    }

    override suspend fun ensureLocalNetworkAccess(): Boolean {
        if (Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK) return true
        if (ContextCompat.checkSelfPermission(activity, LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return true
        val result = pendingPermission ?: CompletableDeferred<Boolean>().also {
            pendingPermission = it
            permissionLauncher.launch(LOCAL_NETWORK)
        }
        return result.await()
    }

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }

    override fun subnetPrefixes(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { it.hostAddress!!.substringBeforeLast('.') + "." }
            .distinct()
    }.getOrDefault(emptyList())

    /** In the Android emulator, 10.0.2.2 is the PC the emulator runs on. */
    override fun extraHosts(): List<String> = if (isEmulator()) listOf("10.0.2.2") else emptyList()

    override fun setPlayerMode(enabled: Boolean) {
        activity.runOnUiThread {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            if (enabled) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                controller.show(WindowInsetsCompat.Type.systemBars())
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    override fun deviceProfile(): DeviceProfile = AndroidDeviceProfile.current

    private fun isEmulator(): Boolean =
        Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.HARDWARE.contains("ranchu")

    private companion object {
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        const val LOCAL_NETWORK_SDK = 37
    }
}

/**
 * What ExoPlayer can play on this phone: its built-in extractors (MP4, Matroska/WebM, MPEG-TS) and the decoders
 * the device actually has, read from [MediaCodecList]. Audio tracks are switched by ExoPlayer itself.
 */
object AndroidDeviceProfile {
    val current: DeviceProfile by lazy {
        val mimes = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
            .flatMap { it.supportedTypes.toList() }
            .map { it.lowercase() }
            .toSet()
        fun has(mime: String) = mime in mimes

        val video = buildList {
            if (has(MediaFormat.MIMETYPE_VIDEO_AVC)) add("h264")
            if (has(MediaFormat.MIMETYPE_VIDEO_HEVC)) add("hevc")
            if (has(MediaFormat.MIMETYPE_VIDEO_VP9)) add("vp9")
            if (has(MediaFormat.MIMETYPE_VIDEO_VP8)) add("vp8")
            if (Build.VERSION.SDK_INT >= 29 && has(MediaFormat.MIMETYPE_VIDEO_AV1)) add("av1")
            if (has(MediaFormat.MIMETYPE_VIDEO_MPEG4)) add("mpeg4")
            if (has(MediaFormat.MIMETYPE_VIDEO_MPEG2)) add("mpeg2video")
        }
        val audio = buildList {
            if (has(MediaFormat.MIMETYPE_AUDIO_AAC)) add("aac")
            if (has(MediaFormat.MIMETYPE_AUDIO_MPEG)) add("mp3")
            if (has(MediaFormat.MIMETYPE_AUDIO_OPUS)) add("opus")
            if (has(MediaFormat.MIMETYPE_AUDIO_VORBIS)) add("vorbis")
            if (has(MediaFormat.MIMETYPE_AUDIO_FLAC)) add("flac")
            if (has(MediaFormat.MIMETYPE_AUDIO_AC3)) add("ac3")
            if (has(MediaFormat.MIMETYPE_AUDIO_EAC3)) add("eac3")
            if (Build.VERSION.SDK_INT >= 29 && has(MediaFormat.MIMETYPE_AUDIO_AC4)) add("ac4")
            if (has("audio/vnd.dts")) add("dts")
            if (has("audio/raw")) add("pcm_s16le")
        }
        DeviceProfile(
            containers = listOf("mp4", "mov", "matroska", "webm", "mpegts"),
            videoCodecs = video,
            audioCodecs = audio,
            protocols = listOf("http", "hls"),
            selectsAudioTrack = true,
            highBitDepthH264 = false,
        )
    }
}
