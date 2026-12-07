package com.r1control.app.domain.repository

import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.CastQueue
import com.r1control.app.domain.model.CastSession
import com.r1control.app.domain.model.Track

/**
 * A myTube cast's gateway, reached at the address the speaker named. Every call throws
 * [SpeakerException]; a queue sent with a stale version is [SpeakerException.Refused].
 */
interface CastRepository {
    suspend fun session(link: CastLink.Mytube): CastSession
    suspend fun pause(link: CastLink.Mytube)
    suspend fun resume(link: CastLink.Mytube)
    suspend fun next(link: CastLink.Mytube)
    suspend fun stop(link: CastLink.Mytube)
    suspend fun seek(link: CastLink.Mytube, positionS: Int)
    suspend fun jump(link: CastLink.Mytube, index: Int)
    suspend fun replaceQueue(link: CastLink.Mytube, version: Int, queue: CastQueue)

    /** The catalogue's id for a YouTube song, writing it there first: a cast plays only catalogue songs. */
    suspend fun catalogue(link: CastLink.Mytube, track: Track): String
}
