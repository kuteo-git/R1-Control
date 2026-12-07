package com.r1control.app.data

import com.r1control.app.data.remote.newHttpClient
import com.r1control.app.data.repository.HttpCastRepository
import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.CastQueue
import com.r1control.app.domain.repository.SpeakerException
import com.r1control.app.testing.track
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import java.text.Normalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Against the gateway's own words: the session body is `docs/fixtures/cast_session.json`, read from it on 2026-12-07. */
class HttpCastRepositoryTest {
    private val link = CastLink.Mytube("http://10.25.113.151:8180", "444b563d-3c32-4609-80c3-e15ec9efaf80")
    private val requests = mutableListOf<HttpRequestData>()
    private val bodies = mutableListOf<String>()

    private fun repo(status: HttpStatusCode = HttpStatusCode.OK, body: String = "{}") = HttpCastRepository(
        newHttpClient(
            MockEngine { request ->
                requests += request
                bodies += request.body.toByteArray().decodeToString()
                respond(body.encodeToByteArray(), status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
    )

    private fun sent(): JsonObject = Json.parseToJsonElement(bodies.single()).jsonObject

    @Test fun theSessionIsReadWithItsQueueTitlesAndArtwork() = runTest {
        val session = repo(body = fixture("cast_session.json")).session(link)
        assertEquals("/api/cast/sessions/${link.sessionId}", requests.single().url.encodedPath)
        assertEquals(listOf("pcTdo0o_VSc", "sztIS5hUfDg", "oEOzh-_VTDM"), session.queue.map { it.id })
        // YouTube's titles come decomposed (NFD); they draw the same, so the test compares composed forms.
        assertEquals("Nỗi Buồn Chim Sáo- Phi Nhung", Normalizer.normalize(session.queue[1].title, Normalizer.Form.NFC))
        assertEquals("PHI NHUNG FAN CLUB", session.queue[1].artist)
        assertEquals("1:59:56", session.queue[0].duration)
        assertEquals("4:39", session.queue[1].duration)
        assertEquals("http://10.25.113.151:8180/media/thumbnails/sztIS5hUfDg.jpg", session.queue[1].thumbnailUrl, "a relative thumbnail is on the gateway")
        assertEquals("https://i.ytimg.com/vi/pcTdo0o_VSc/hqdefault.jpg", session.queue[0].thumbnailUrl)
        assertEquals(0, session.currentIndex)
        assertEquals(1, session.version)
        assertFalse(session.ended)
    }

    @Test fun theQueueIsReplacedWithTheVersionItWasReadAt() = runTest {
        repo().replaceQueue(link, 4, CastQueue(listOf("a", "b"), 1))
        assertEquals(HttpMethod.Put, requests.single().method)
        assertEquals("/api/cast/sessions/${link.sessionId}/queue", requests.single().url.encodedPath)
        assertEquals(Json.parseToJsonElement("""{"version":4,"items":[{"video_id":"a"},{"video_id":"b"}],"current_index":1}"""), sent())
    }

    @Test fun aQueueThatChangedSinceIsRefused() = runTest {
        assertFailsWith<SpeakerException.Refused> {
            repo(HttpStatusCode.Conflict, """{"code":"stale_version"}""").replaceQueue(link, 1, CastQueue(listOf("a"), 0))
        }
    }

    @Test fun seekAndJumpCarryTheGatewaysFieldNames() = runTest {
        val r = repo()
        r.seek(link, 180)
        r.jump(link, 2)
        assertEquals(listOf("/seek", "/jump"), requests.map { it.url.encodedPath.removePrefix("/api/cast/sessions/${link.sessionId}") })
        assertEquals(listOf("""{"position_s":180}""", """{"index":2}"""), bodies)
    }

    @Test fun aSongFromThePhoneIsWrittenToTheCatalogueByItsYouTubeAddress() = runTest {
        val id = repo(body = """{"videoId":"abc123"}""").catalogue(link, track("abc123"))
        assertEquals("abc123", id)
        assertEquals("/api/videos/external", requests.single().url.encodedPath)
        assertEquals(Json.parseToJsonElement("""{"url":"https://www.youtube.com/watch?v=abc123"}"""), sent())
    }

    @Test fun anEmptyCatalogueIdIsARefusal() = runTest {
        assertFailsWith<SpeakerException.Refused> { repo(body = """{"videoId":""}""").catalogue(link, track("x")) }
    }
}
