package com.r1control.app.domain.usecase

import com.r1control.app.domain.model.Cast
import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.NowPlaying
import com.r1control.app.domain.repository.CastRepository
import com.r1control.app.domain.repository.SpeakerRepository

/**
 * The player's buttons, as one decision: what a press does depends on what the card shows.
 * Next is not here: `MusicStore.next` is the one Next, for both cards.
 *
 * A song of a myTube cast is controlled on its gateway: pressed on the speaker, myTube would take
 * the change for another app taking the speaker over and end the cast.
 */
class Transport(
    private val speaker: SpeakerRepository,
    private val cast: CastRepository,
    private val feed: SpeakerFeed,
) {
    /** Play/pause: pauses a playing song, resumes a paused one, does nothing while it downloads. */
    suspend fun toggle(phase: NowPlaying.Phase): CommandOutcome = when (phase) {
        NowPlaying.Phase.Playing -> send({ cast.pause(it) }) { speaker.pause() }
        NowPlaying.Phase.Paused -> send({ cast.resume(it) }) { speaker.resume() }
        is NowPlaying.Phase.Downloading -> CommandOutcome.Done
    }

    suspend fun stop(): CommandOutcome = send({ cast.stop(it) }) { speaker.stop() }

    suspend fun seek(positionS: Int): CommandOutcome {
        val at = positionS.coerceAtLeast(0)
        return send({ cast.seek(it, at) }) { speaker.seek(at) }
    }

    private suspend inline fun send(
        crossinline toCast: suspend (CastLink.Mytube) -> Unit,
        crossinline toSpeaker: suspend () -> Unit,
    ): CommandOutcome = command {
        val link = castLinkOf(feed.view.value)
        if (link != null) toCast(link) else toSpeaker()
    }
}

/** The cast the speaker plays, read or not; none when it plays its own songs. */
internal fun castLinkOf(view: SpeakerView): CastLink.Mytube? = when (val cast = view.snapshotOrNull()?.media?.cast) {
    is Cast.Read -> cast.link
    is Cast.Unread -> cast.link
    Cast.None, null -> null
}

internal fun castReadOf(view: SpeakerView): Cast.Read? = view.snapshotOrNull()?.media?.cast as? Cast.Read
