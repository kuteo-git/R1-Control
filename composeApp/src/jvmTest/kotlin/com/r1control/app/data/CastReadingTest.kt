package com.r1control.app.data

import com.r1control.app.data.remote.newHttpClient
import com.r1control.app.data.repository.HttpSpeakerRepository
import com.r1control.app.domain.model.Cast
import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.CastSession
import com.r1control.app.domain.model.R1Address
import com.r1control.app.domain.model.SavedAddress
import com.r1control.app.domain.repository.SpeakerException
import com.r1control.app.testing.FakeCast
import com.r1control.app.testing.MemoryPreferences
import com.r1control.app.testing.track
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The speaker names the cast it plays (`cast` in /api/media/state, 2026-12-07); the reading carries its queue. */
class CastReadingTest {
    private val prefs = MemoryPreferences(address = SavedAddress.Set(R1Address("10.0.0.5", 8088)))
    private val link = CastLink.Mytube("http://10.25.113.151:8180", "s1")

    /** media_playing.json with the pointer ControlServer adds while a cast's song plays. */
    private fun mediaWithCast(): String {
        val media = Json.parseToJsonElement(fixture("media_playing.json")).jsonObject
        val cast = JsonObject(mapOf("gateway" to JsonPrimitive(link.gateway), "session_id" to JsonPrimitive(link.sessionId)))
        return JsonObject(media + ("cast" to cast)).toString()
    }

    private fun repo(media: String, cast: FakeCast) = HttpSpeakerRepository(
        newHttpClient(
            MockEngine { request ->
                val body = when (request.url.encodedPath) {
                    "/api/state" -> fixture("state_idle.json")
                    "/api/media/state" -> media
                    "/api/bt/state" -> fixture("bt_idle.json")
                    else -> """{"ok":true}"""
                }
                respond(body.encodeToByteArray(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
        prefs, cast,
    )

    private val session = CastSession(listOf(track("a"), track("b")), currentIndex = 0, version = 3, ended = false)

    @Test fun aSpeakerPlayingItsOwnSongsHasNoCast() = runTest {
        assertEquals(Cast.None, repo(fixture("media_playing.json"), FakeCast(session)).snapshot().media.cast)
    }

    @Test fun aCastsQueueIsReadInTheSameReading() = runTest {
        val read = assertIs<Cast.Read>(repo(mediaWithCast(), FakeCast(session)).snapshot().media.cast)
        assertEquals(link, read.link)
        assertEquals(listOf("a", "b"), read.session.queue.map { it.id })
    }

    @Test fun aGatewayThatDoesNotAnswerLeavesTheCastUnreadAndTheReadingStands() = runTest {
        val cast = FakeCast(session).apply { failure = SpeakerException.Unreachable(RuntimeException("gateway")) }
        assertEquals(Cast.Unread(link), repo(mediaWithCast(), cast).snapshot().media.cast)
    }

    @Test fun anEndedCastIsNone() = runTest {
        assertEquals(Cast.None, repo(mediaWithCast(), FakeCast(session.copy(ended = true))).snapshot().media.cast)
    }
}
