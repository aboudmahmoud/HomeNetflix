package app.nexus.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.UserAgent
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.delete
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/** A problem returned by the server (RFC 9457), with its stable machine-readable code. */
class NexusApiException(val status: Int, val code: String, message: String) : Exception(message)

/**
 * Typed client for the Nexus server API (contract: shared/api/openapi.json). There are no accounts: every call is
 * anonymous. [baseUrl] is e.g. "http://192.168.1.20:8420/".
 */
class NexusApi(val baseUrl: String, engine: HttpClient = defaultHttpClient()) {

    private val http = engine.config {
        defaultRequest { url(baseUrl) }
    }

    /** Server-relative URLs (thumbnails, streams, subtitles) → absolute. */
    fun absolute(path: String): String =
        if (path.startsWith("http://") || path.startsWith("https://")) path
        else baseUrl.trimEnd('/') + "/" + path.trimStart('/')

    suspend fun info(): SystemInfo = get("api/v1/system/info").body()

    suspend fun home(): List<HomeRow> = get("api/v1/home").body()

    /** One folder of movies ("MOVIES"), shows ("SHOWS") or anime ("ANIME") as on disk; the top level when [root] is null. */
    suspend fun folder(kind: String, root: Long?, path: String?): FolderListing =
        checked(http.get("api/v1/folders") {
            parameter("kind", kind)
            parameter("root", root)
            parameter("path", path)
        }).body()

    /** Moves a folder (with everything in it) or one file to another section, or back with kind null. */
    suspend fun moveToSection(request: MoveRequest): MoveResult =
        checked(http.put("api/v1/folders/category") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }).body()

    suspend fun item(id: Long): ItemDetail = get("api/v1/items/$id").body()

    suspend fun episodes(showId: Long, season: Int?): List<EpisodeSummary> =
        checked(http.get("api/v1/items/$showId/episodes") { parameter("season", season) }).body()

    suspend fun search(q: String): List<ItemCard> =
        checked(http.get("api/v1/search") {
            parameter("q", q)
            parameter("limit", 40)
        }).body()

    suspend fun setPlayed(itemId: Long, played: Boolean) {
        checked(if (played) http.post("api/v1/me/played/$itemId") else http.delete("api/v1/me/played/$itemId"))
    }

    suspend fun startPlayback(request: StartRequest): SessionView =
        checked(http.post("api/v1/playback/sessions") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }).body()

    suspend fun seekPlayback(sessionId: String, positionMs: Long): SessionView =
        checked(http.patch("api/v1/playback/sessions/$sessionId") {
            contentType(ContentType.Application.Json)
            setBody(UpdateRequest(positionMs))
        }).body()

    suspend fun heartbeat(sessionId: String, positionMs: Long, paused: Boolean) {
        checked(http.post("api/v1/playback/sessions/$sessionId/heartbeat") {
            contentType(ContentType.Application.Json)
            setBody(HeartbeatRequest(positionMs, paused))
        })
    }

    suspend fun stopPlayback(sessionId: String, positionMs: Long) {
        checked(http.post("api/v1/playback/sessions/$sessionId/stop") {
            contentType(ContentType.Application.Json)
            setBody(StopRequest(positionMs))
        })
    }

    // ------------------------------------------------------------ subtitles added from the player

    suspend fun subtitles(sessionId: String): List<SubtitleOption> =
        get("api/v1/playback/sessions/$sessionId/subtitles").body()

    /** Subtitle files near the video, or anywhere in its library folder when [query] is given. */
    suspend fun subtitleCandidates(sessionId: String, query: String?): List<SubtitleCandidate> =
        checked(http.get("api/v1/playback/sessions/$sessionId/subtitles/candidates") {
            parameter("q", query?.takeIf { it.isNotBlank() })
        }).body()

    suspend fun attachSubtitle(sessionId: String, path: String, language: String?): List<SubtitleOption> =
        checked(http.post("api/v1/playback/sessions/$sessionId/subtitles") {
            contentType(ContentType.Application.Json)
            setBody(AttachSubtitleRequest(path, language?.takeIf { it.isNotBlank() }))
        }).body()

    /** Uploads a subtitle file from this phone (.srt, .ass, .ssa, .vtt; up to 5 MB). */
    suspend fun uploadSubtitle(sessionId: String, fileName: String, bytes: ByteArray, language: String?): List<SubtitleOption> =
        checked(http.submitFormWithBinaryData(
            url = "api/v1/playback/sessions/$sessionId/subtitles/upload",
            formData = formData {
                append("file", bytes, Headers.build {
                    append(HttpHeaders.ContentType, "application/octet-stream")
                    append(HttpHeaders.ContentDisposition, "filename=\"${fileName.replace("\"", "")}\"")
                })
            },
        ) {
            parameter("language", language?.takeIf { it.isNotBlank() })
        }).body()

    suspend fun removeSubtitle(sessionId: String, streamId: Long): List<SubtitleOption> =
        checked(http.delete("api/v1/playback/sessions/$sessionId/subtitles/$streamId")).body()

    fun close() = http.close()

    private suspend fun get(path: String): HttpResponse = checked(http.get(path))

    private suspend fun checked(response: HttpResponse): HttpResponse {
        if (response.status.isSuccess()) return response
        val problem = runCatching { response.body<Problem>() }.getOrNull()
        throw NexusApiException(
            response.status.value,
            problem?.code ?: "HTTP_${response.status.value}",
            problem?.detail ?: response.status.description,
        )
    }

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }

        fun defaultHttpClient(timeoutMs: Long = 20_000): HttpClient = HttpClient {
            expectSuccess = false
            install(ContentNegotiation) { json(json) }
            // The server dashboard labels streams by app ("Android app · 192.168.1.30").
            install(UserAgent) { agent = "NexusAndroid/0.1" }
            install(HttpTimeout) {
                requestTimeoutMillis = timeoutMs
                connectTimeoutMillis = minOf(timeoutMs, 5_000)
            }
        }
    }
}

/** Human-readable message for anything a call can throw. */
fun Throwable.describe(): String = when (this) {
    is NexusApiException -> message ?: "The server refused the request."
    else -> "Cannot reach the Nexus server. Check that it is running and that this phone is on the same Wi-Fi."
}
