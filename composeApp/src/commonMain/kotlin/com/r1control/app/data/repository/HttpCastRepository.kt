package com.r1control.app.data.repository

import com.r1control.app.data.remote.R1Http
import com.r1control.app.data.remote.R1Json
import com.r1control.app.data.remote.dto.CastIdsDto
import com.r1control.app.data.remote.dto.CastQueueBodyDto
import com.r1control.app.data.remote.dto.CastSessionDto
import com.r1control.app.data.remote.dto.ExternalVideoDto
import com.r1control.app.data.remote.toDomain
import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.CastQueue
import com.r1control.app.domain.model.CastSession
import com.r1control.app.domain.model.Track
import com.r1control.app.domain.repository.CastRepository
import com.r1control.app.domain.repository.SpeakerException
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import io.ktor.http.takeFrom
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** myTube's gateway, at the address the speaker named for its cast. */
class HttpCastRepository(client: HttpClient) : CastRepository {
    private val http = R1Http(client)

    override suspend fun session(link: CastLink.Mytube): CastSession {
        val text = http.call(HttpMethod.Get, at(link, ""))
        return decode<CastSessionDto>(text, "cast session").toDomain(link.gateway)
    }

    override suspend fun pause(link: CastLink.Mytube) = command(link, "pause")
    override suspend fun resume(link: CastLink.Mytube) = command(link, "resume")
    override suspend fun next(link: CastLink.Mytube) = command(link, "next")
    override suspend fun stop(link: CastLink.Mytube) = command(link, "stop")

    override suspend fun seek(link: CastLink.Mytube, positionS: Int) =
        command(link, "seek", buildJsonObject { put("position_s", positionS.coerceAtLeast(0)) }.toString())

    override suspend fun jump(link: CastLink.Mytube, index: Int) =
        command(link, "jump", buildJsonObject { put("index", index) }.toString())

    override suspend fun replaceQueue(link: CastLink.Mytube, version: Int, queue: CastQueue) {
        val body = R1Json.encodeToString(CastQueueBodyDto(version, queue.ids.map(::CastIdsDto), queue.currentIndex))
        http.call(HttpMethod.Put, at(link, "/queue"), body)
    }

    override suspend fun catalogue(link: CastLink.Mytube, track: Track): String {
        val body = buildJsonObject { put("url", "https://www.youtube.com/watch?v=${track.id}") }.toString()
        val text = http.call(HttpMethod.Post, { takeFrom("${link.gateway}/api/videos/external") }, body)
        // An empty id is the gateway saying no: the song was not written, so it cannot be queued.
        return decode<ExternalVideoDto>(text, "catalogue").videoId.orEmpty()
            .ifEmpty { throw SpeakerException.Refused("not in the catalogue") }
    }

    private suspend fun command(link: CastLink.Mytube, name: String, body: String = "{}") {
        http.call(HttpMethod.Post, at(link, "/$name"), body)
    }

    private fun at(link: CastLink.Mytube, tail: String): io.ktor.http.URLBuilder.() -> Unit =
        { takeFrom("${link.gateway}/api/cast/sessions/${link.sessionId}$tail") }

    private inline fun <reified T> decode(text: String, what: String): T = try {
        R1Json.decodeFromString<T>(text)
    } catch (_: SerializationException) {
        throw SpeakerException.BadReply(what)
    } catch (_: IllegalArgumentException) {
        throw SpeakerException.BadReply(what)
    }
}
