package com.r1control.app.testing

import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.CastQueue
import com.r1control.app.domain.model.CastSession
import com.r1control.app.domain.model.Track
import com.r1control.app.domain.repository.CastRepository
import com.r1control.app.domain.repository.SpeakerException

/** A myTube gateway that records every call, as `"<name> <args>"`, and can be told to refuse. */
class FakeCast(var session: CastSession = CastSession(emptyList(), 0, 1, ended = false)) : CastRepository {
    val calls = mutableListOf<String>()
    var failure: SpeakerException? = null

    /** The catalogue's id for each YouTube id written; a song not listed keeps its own. */
    var catalogueIds: Map<String, String> = emptyMap()

    /** Runs while a song is written to the catalogue, which takes the real gateway seconds. */
    var whileCataloguing: () -> Unit = {}

    private fun record(call: String) {
        calls += call
        failure?.let { throw it }
    }

    override suspend fun session(link: CastLink.Mytube): CastSession {
        failure?.let { throw it }
        return session
    }

    override suspend fun pause(link: CastLink.Mytube) = record("pause")
    override suspend fun resume(link: CastLink.Mytube) = record("resume")
    override suspend fun next(link: CastLink.Mytube) = record("next")
    override suspend fun stop(link: CastLink.Mytube) = record("stop")
    override suspend fun seek(link: CastLink.Mytube, positionS: Int) = record("seek $positionS")
    override suspend fun jump(link: CastLink.Mytube, index: Int) = record("jump $index")

    override suspend fun replaceQueue(link: CastLink.Mytube, version: Int, queue: CastQueue) =
        record("queue v$version ${queue.ids.joinToString(",")} @${queue.currentIndex}")

    override suspend fun catalogue(link: CastLink.Mytube, track: Track): String {
        record("catalogue ${track.id}")
        whileCataloguing()
        return catalogueIds[track.id] ?: track.id
    }
}
