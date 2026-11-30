package app.nexus.mobile.api

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class NexusApiTest {

    private fun api(status: HttpStatusCode, body: String, seen: MutableList<String> = mutableListOf()): NexusApi {
        val engine = MockEngine { request ->
            seen += request.method.value + " " + request.url.toString()
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return NexusApi("http://pc:8420/", HttpClient(engine) {
            expectSuccess = false
            install(ContentNegotiation) { json(NexusApi.json) }
        })
    }

    @Test
    fun parsesHomeRowsAndIgnoresUnknownFields() = runTest {
        val seen = mutableListOf<String>()
        val rows = api(
            HttpStatusCode.OK,
            """[{"id":"movies","title":"Movies","items":[{"id":7,"type":"MOVIE","title":"Arrival","year":2016,
               "thumbnailUrl":"/api/v1/items/7/thumbnail","progress":null,"addedAt":"2026-01-01T00:00:00Z","newField":1}]}]""",
            seen,
        ).home()
        assertEquals("GET http://pc:8420/api/v1/home", seen.single())
        assertEquals("Arrival", rows.single().items.single().title)
        assertNull(rows.single().items.single().progress)
    }

    @Test
    fun foldersAreRequestedByKindRootAndPath() = runTest {
        val seen = mutableListOf<String>()
        val listing = api(
            HttpStatusCode.OK,
            """{"rootId":3,"path":"Naruto","name":"Naruto","breadcrumbs":[{"rootId":3,"path":"Naruto","name":"Naruto"}],
               "folders":[{"rootId":3,"path":"Naruto/Movies","name":"Movies","fileCount":2,"watchedCount":0,"thumbnailUrl":null}],
               "files":[{"fileId":10,"itemId":4,"type":"EPISODE","name":"Naruto 001","subtitle":"S1 E1 · Episode 1",
               "durationMs":1400000,"resolution":"1080p","thumbnailUrl":"/api/v1/items/4/thumbnail","positionMs":0,"played":false}]}""",
            seen,
        ).folder("ANIME", 3, "Naruto")
        assertEquals("GET http://pc:8420/api/v1/folders?kind=ANIME&root=3&path=Naruto", seen.single())
        assertEquals("Movies", listing.folders.single().name)
        assertEquals(10, listing.files.single().fileId)
    }

    @Test
    fun problemResponsesBecomeTypedErrors() = runTest {
        val error = assertFailsWith<NexusApiException> {
            api(HttpStatusCode.NotFound, """{"code":"NOT_FOUND","detail":"Title not found."}""").item(99)
        }
        assertEquals(404, error.status)
        assertEquals("NOT_FOUND", error.code)
        assertEquals("Title not found.", error.message)
    }

    @Test
    fun startRequestCarriesTheDeviceProfile() = runTest {
        var body = ""
        val engine = MockEngine { request ->
            body = (request.body as io.ktor.http.content.TextContent).text
            respond(
                """{"sessionId":"s1","method":"DIRECT_PLAY","protocol":"HTTP","streamUrl":"/api/v1/stream/s1/t/file",
                   "itemId":5,"type":"MOVIE","title":"Arrival","displayTitle":"Arrival"}""",
                HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val api = NexusApi("http://pc:8420/", HttpClient(engine) {
            expectSuccess = false
            install(ContentNegotiation) { json(NexusApi.json) }
        })
        val profile = DeviceProfile(listOf("matroska"), listOf("hevc"), listOf("aac"), listOf("http", "hls"), selectsAudioTrack = true)
        val session = api.startPlayback(StartRequest(5, null, profile))
        assertEquals("http://pc:8420/api/v1/stream/s1/t/file", api.absolute(session.streamUrl))
        kotlin.test.assertTrue(body.contains("\"selectsAudioTrack\":true"), body)
        kotlin.test.assertTrue(body.contains("\"mediaItemId\":5"), body)
    }

    @Test
    fun serverAddressesAreNormalized() {
        assertEquals("http://192.168.1.20:8420/", Discovery.normalize("192.168.1.20"))
        assertEquals("http://pc:9000/", Discovery.normalize(" pc:9000 "))
        assertEquals("http://192.168.1.20:8420/", Discovery.normalize("http://192.168.1.20/"))
        assertNull(Discovery.normalize(""))
        assertNull(Discovery.normalize("ftp://pc"))
    }
}
