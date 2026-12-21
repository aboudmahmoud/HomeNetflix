package app.nexus.mobile.api

import kotlinx.serialization.Serializable

// Mirrors of the server's JSON (contract: shared/api/openapi.json). Unknown fields are ignored.

@Serializable
data class SystemInfo(val serverId: String, val serverName: String, val version: String)

@Serializable
data class ItemCard(
    val id: Long,
    val type: String,
    val title: String,
    val year: Int? = null,
    val category: String? = null,
    val resolution: String? = null,
    val durationMs: Long? = null,
    val seasonCount: Int? = null,
    val episodeCount: Int? = null,
    val thumbnailUrl: String? = null,
    val subtitle: String? = null,
    val progress: Double? = null,
)

@Serializable
data class HomeRow(val id: String, val title: String, val items: List<ItemCard>)

@Serializable
data class UserProgress(val positionMs: Long = 0, val durationMs: Long? = null, val played: Boolean = false)

@Serializable
data class EpisodeRef(
    val id: Long,
    val title: String,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val positionMs: Long = 0,
)

@Serializable
data class VideoDetail(val codec: String? = null, val width: Int? = null, val height: Int? = null, val resolution: String? = null)

@Serializable
data class StreamView(
    val id: Long,
    val type: String,
    val index: Int,
    val codec: String? = null,
    val language: String? = null,
    val title: String? = null,
)

@Serializable
data class FileDetail(
    val id: Long,
    val fileName: String,
    val container: String? = null,
    val sizeBytes: Long = 0,
    val durationMs: Long? = null,
    val video: VideoDetail? = null,
    val audio: List<StreamView> = emptyList(),
    val subtitles: List<StreamView> = emptyList(),
)

@Serializable
data class SeasonSummary(val id: Long, val seasonNumber: Int, val title: String, val episodeCount: Int = 0)

@Serializable
data class ItemDetail(
    val id: Long,
    val type: String,
    val title: String,
    val year: Int? = null,
    val overview: String? = null,
    val runtimeMinutes: Int? = null,
    val showId: Long? = null,
    val showTitle: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val thumbnailUrl: String? = null,
    val files: List<FileDetail>? = null,
    val seasons: List<SeasonSummary>? = null,
    val progress: UserProgress? = null,
    val nextUp: EpisodeRef? = null,
)

@Serializable
data class EpisodeSummary(
    val id: Long,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val title: String,
    val durationMs: Long? = null,
    val resolution: String? = null,
    val thumbnailUrl: String? = null,
    val positionMs: Long = 0,
    val played: Boolean = false,
)

// ---------------------------------------------------------------- playback

@Serializable
data class DeviceProfile(
    val containers: List<String>,
    val videoCodecs: List<String>,
    val audioCodecs: List<String>,
    val protocols: List<String>,
    val maxHeight: Int? = null,
    val selectsAudioTrack: Boolean = false,
    val highBitDepthH264: Boolean = false,
)

@Serializable
data class StartRequest(
    val mediaItemId: Long,
    val startPositionMs: Long? = null,
    val deviceProfile: DeviceProfile,
    val mediaFileId: Long? = null,
)

@Serializable
data class UpdateRequest(val positionMs: Long)

@Serializable
data class HeartbeatRequest(val positionMs: Long, val paused: Boolean)

@Serializable
data class StopRequest(val positionMs: Long)

@Serializable
data class SubtitleOption(
    val id: Long,
    val language: String? = null,
    val title: String? = null,
    val codec: String? = null,
    val forced: Boolean = false,
    val external: Boolean = false,
    val supported: Boolean = false,
    val url: String? = null,
    /** Added from a player: can be removed again (its id is negative). */
    val added: Boolean = false,
)

/** A subtitle file in the library that can be added to the playing video. */
@Serializable
data class SubtitleCandidate(
    val path: String,
    val name: String,
    val folder: String = "",
    val sizeBytes: Long = 0,
    val language: String? = null,
    val nearby: Boolean = false,
)

@Serializable
data class AttachSubtitleRequest(val path: String, val language: String? = null)

@Serializable
data class NextEpisode(
    val id: Long,
    val title: String,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
)

@Serializable
data class SessionView(
    val sessionId: String,
    val method: String,
    val reasons: List<String> = emptyList(),
    val protocol: String,
    val streamUrl: String,
    val streamOffsetMs: Long = 0,
    val startPositionMs: Long = 0,
    val durationMs: Long? = null,
    val itemId: Long,
    val type: String,
    val title: String,
    val displayTitle: String,
    val showId: Long? = null,
    val subtitles: List<SubtitleOption> = emptyList(),
    val nextEpisode: NextEpisode? = null,
)

@Serializable
data class Problem(val code: String? = null, val detail: String? = null)

// ---------------------------------------------------------------- folders (anime and shows as laid out on disk)

@Serializable
data class FolderCrumb(val rootId: Long, val path: String, val name: String)

@Serializable
data class FolderEntry(
    val rootId: Long,
    val path: String,
    val name: String,
    val fileCount: Int,
    val watchedCount: Int,
    val thumbnailUrl: String? = null,
    val moved: Boolean = false,
)

@Serializable
data class FileEntry(
    val fileId: Long,
    val itemId: Long,
    val type: String,
    val name: String,
    val subtitle: String? = null,
    val durationMs: Long? = null,
    val resolution: String? = null,
    val thumbnailUrl: String? = null,
    val positionMs: Long = 0,
    val played: Boolean = false,
    val moved: Boolean = false,
)

/** Moves a folder ([root] + [path]) or one file to "MOVIES", "SHOWS" or "ANIME"; [kind] null undoes a move. */
@Serializable
data class MoveRequest(val root: Long? = null, val path: String? = null, val fileId: Long? = null, val kind: String? = null)

@Serializable
data class MoveResult(val files: Int = 0)

@Serializable
data class FolderListing(
    val rootId: Long? = null,
    val path: String = "",
    val name: String? = null,
    val breadcrumbs: List<FolderCrumb> = emptyList(),
    val folders: List<FolderEntry> = emptyList(),
    val files: List<FileEntry> = emptyList(),
)
