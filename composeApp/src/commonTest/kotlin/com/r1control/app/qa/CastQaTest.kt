package com.r1control.app.qa

import com.r1control.app.domain.model.Cast
import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.CastSession
import com.r1control.app.domain.model.MediaStatus
import com.r1control.app.domain.model.NowPlaying
import com.r1control.app.domain.repository.SpeakerException
import com.r1control.app.domain.usecase.SearchMusic
import com.r1control.app.domain.usecase.SpeakerFeed
import com.r1control.app.testing.FakeCast
import com.r1control.app.testing.FakeSpeaker
import com.r1control.app.testing.MemoryPreferences
import com.r1control.app.testing.media
import com.r1control.app.testing.musicStore
import com.r1control.app.testing.speakerSnapshot
import com.r1control.app.testing.track
import com.r1control.app.ui.Problem
import com.r1control.app.ui.music.MusicViewModel
import com.r1control.app.ui.music.NowPlayingPage
import com.r1control.app.ui.music.NowPlayingViewModel
import com.r1control.app.ui.music.nowPlayingPageOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** QA of R1 Control over a myTube cast (2026-12-07), from what a person sees and presses. */
class CastQaTest {
    private val link = CastLink.Mytube("http://10.0.0.2:8180", "s1")
    private val queue = CastSession(listOf(track("a"), track("b"), track("c")), currentIndex = 1, version = 2, ended = false)

    private class Rig(scope: CoroutineScope) {
        val speaker = FakeSpeaker()
        val cast = FakeCast()
        val prefs = MemoryPreferences()
        val feed = SpeakerFeed(speaker, scope)
        val store = musicStore(speaker, feed, scope, prefs, cast)
        val music = MusicViewModel(SearchMusic(speaker, prefs) { 7 }, prefs, store, feed, scope)
        val nowPlaying = NowPlayingViewModel(store, feed, scope)

        fun reads(cast: Cast, id: String = "b") {
            speaker.current = speakerSnapshot(media(MediaStatus.Playing, id, title = "T", durationS = 200, queue = listOf(track(id)), cast = cast))
            feed.refresh()
        }

        fun page() = nowPlayingPageOf(store.state.value, feed.view.value)
    }

    private fun TestScope.rig(): Rig = Rig(backgroundScope).also {
        backgroundScope.launch { it.store.casting.collect {} }
        backgroundScope.launch { it.store.canNext.collect {} }
        backgroundScope.launch { it.music.state.collect {} }
        runCurrent()
    }

    @Test fun theQueueButtonIsOfferedOnlyWhileACastPlays() = runTest {
        val rig = rig()
        rig.reads(Cast.None)
        runCurrent()
        assertFalse(rig.music.casting.value, "no cast: no button")
        rig.cast.session = queue
        rig.reads(Cast.Read(link, queue))
        runCurrent()
        assertTrue(rig.music.casting.value)
        rig.reads(Cast.None)
        runCurrent()
        assertFalse(rig.music.casting.value, "the cast ended: the button goes")
    }

    @Test fun aSongThatCouldNotBeQueuedSaysSoAndTheNextOneClearsIt() = runTest {
        val rig = rig()
        rig.reads(Cast.Read(link, queue))
        runCurrent()
        rig.cast.failure = SpeakerException.Refused("not in the catalogue")
        rig.music.onQueue(track("x"))
        runCurrent()
        assertIs<Problem.Failed>(rig.music.state.value.problem)
        rig.cast.failure = null
        rig.music.onQueue(track("y"))
        runCurrent()
        assertEquals(Problem.None, rig.music.state.value.problem)
    }

    @Test fun aSongThatCouldNotBeQueuedStopsSayingSoOnceTheSpeakerAnswersAgain() = runTest {
        // A command's failure clears itself: it stayed up until another song was queued.
        val rig = rig()
        rig.reads(Cast.Read(link, queue))
        runCurrent()
        rig.cast.failure = SpeakerException.Unreachable(Exception("down"))
        rig.music.onQueue(track("x"))
        runCurrent()
        assertIs<Problem.Failed>(rig.music.state.value.problem)
        rig.cast.failure = null
        advanceTimeBy(4_001)
        rig.reads(Cast.Read(link, queue))
        runCurrent()
        assertEquals(Problem.None, rig.music.state.value.problem)
    }

    @Test fun aCastWhoseGatewayDidNotAnswerIsStillControlledThere() = runTest {
        val rig = rig()
        rig.reads(Cast.Unread(link))
        runCurrent()
        rig.store.transport.toggle(NowPlaying.Phase.Playing)
        rig.store.transport.stop()
        assertEquals(listOf("pause", "stop"), rig.cast.calls, "a press on the speaker would end the cast as taken over")
        assertEquals(emptyList(), rig.speaker.calls)
        assertFalse(rig.store.canNext.value, "no queue read: no next to offer")
        assertIs<NowPlayingPage.FromSpeaker>(rig.page(), "the speaker's own song is all there is to show")
    }

    @Test fun anEndedCastHandsTheButtonsBackToTheSpeaker() = runTest {
        val rig = rig()
        rig.reads(Cast.None)
        runCurrent()
        rig.store.transport.toggle(NowPlaying.Phase.Playing)
        assertEquals(listOf("pause"), rig.speaker.calls)
        assertEquals(emptyList(), rig.cast.calls)
    }

    @Test fun thePlayingRowsXSendsNothing() = runTest {
        val rig = rig()
        rig.cast.session = queue
        rig.reads(Cast.Read(link, queue))
        runCurrent()
        val page = assertIs<NowPlayingPage.FromCast>(rig.page())
        rig.nowPlaying.onRemove(page.queue[1])
        runCurrent()
        assertEquals(emptyList(), rig.cast.calls, "stop ends the playing song; its X does not")
    }
}
