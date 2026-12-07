package com.r1control.app.ui

import com.r1control.app.domain.model.Cast
import com.r1control.app.domain.model.CastLink
import com.r1control.app.domain.model.CastSession
import com.r1control.app.domain.model.MediaStatus
import com.r1control.app.domain.model.NowPlaying
import com.r1control.app.domain.model.adding
import com.r1control.app.domain.model.moving
import com.r1control.app.domain.model.removing
import com.r1control.app.domain.usecase.CommandOutcome
import com.r1control.app.domain.usecase.MusicStore
import com.r1control.app.domain.usecase.SpeakerFeed
import com.r1control.app.domain.repository.SpeakerException
import com.r1control.app.testing.FakeCast
import com.r1control.app.testing.FakeSpeaker
import com.r1control.app.testing.media
import com.r1control.app.testing.musicStore
import com.r1control.app.testing.speakerSnapshot
import com.r1control.app.testing.track
import com.r1control.app.ui.Problem
import com.r1control.app.ui.music.NowPlayingPage
import com.r1control.app.ui.music.NowPlayingViewModel
import com.r1control.app.ui.music.nowPlayingPageOf
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A myTube cast's queue is kept on its gateway (2026-12-07): R1 Control showed the speaker's own
 * queue, one song long, and every press on the speaker made myTube end the cast as taken over.
 */
class CastQueueTest {
    private val link = CastLink.Mytube("http://10.0.0.2:8180", "s1")
    private val abc = CastSession(listOf(track("a"), track("b"), track("c")), currentIndex = 1, version = 4, ended = false)

    // The queue a press sends.

    @Test fun removingASongKeepsThePlayingOnePlaying() {
        assertEquals(listOf("b", "c"), abc.removing(0)?.ids)
        assertEquals(0, abc.removing(0)?.currentIndex)
        assertEquals(1, abc.removing(2)?.currentIndex)
    }

    @Test fun thePlayingSongIsNotRemovedHere() {
        assertNull(abc.removing(1), "stop ends the playing song")
    }

    @Test fun aMovedSongTakesThePlayingOneAlong() {
        val moved = abc.moving(1, 2)!!
        assertEquals(listOf("a", "c", "b"), moved.ids)
        assertEquals(2, moved.currentIndex)
        assertEquals(0, abc.moving(2, 0)!!.ids.indexOf("c"))
        assertEquals(2, abc.moving(2, 0)!!.currentIndex)
    }

    @Test fun aMoveFollowsThePlayingPlaceNotItsSongWhenASongIsThereTwice() {
        val twice = CastSession(listOf(track("a"), track("b"), track("a")), currentIndex = 2, version = 1, ended = false)
        val moved = twice.moving(0, 1)!!
        assertEquals(listOf("b", "a", "a"), moved.ids)
        assertEquals(2, moved.currentIndex, "the second a plays on where it is")
        assertEquals(0, twice.moving(2, 0)!!.currentIndex)
    }

    @Test fun anAddedSongGoesLast() {
        assertEquals(listOf("a", "b", "c", "d"), abc.adding("d").ids)
        assertEquals(1, abc.adding("d").currentIndex)
    }

    // The app, over a speaker that plays a cast.

    private class Rig(scope: kotlinx.coroutines.CoroutineScope, session: CastSession, link: CastLink.Mytube) {
        val speaker = FakeSpeaker()
        val cast = FakeCast(session)
        val feed = SpeakerFeed(speaker, scope)
        val store: MusicStore = musicStore(speaker, feed, scope, cast = cast)
        val vm = NowPlayingViewModel(store, feed, scope)

        init {
            // The speaker holds one song of the cast; the gateway holds the queue.
            speaker.current = speakerSnapshot(
                media(MediaStatus.Playing, session.currentId, title = "T", durationS = 200, queue = listOf(track(session.currentId)),
                    cast = Cast.Read(link, session)),
            )
            feed.refresh()
        }
    }

    private fun TestScope.rig(session: CastSession = abc) = Rig(backgroundScope, session, link).also { runCurrent() }

    @Test fun theNowPlayingPageShowsTheCastsQueue() = runTest {
        val rig = rig()
        val page = assertIs<NowPlayingPage.FromCast>(nowPlayingPageOf(rig.store.state.value, rig.feed.view.value))
        assertEquals(listOf("ta", "tb", "tc"), page.queue.map { it.title })
        assertEquals(page.queue[1].id, page.currentId)
    }

    @Test fun aSongQueuedTwiceIsTwoRowsAndEachRowEditsItsOwnPlace() = runTest {
        val rig = rig(CastSession(listOf(track("a"), track("b"), track("a")), currentIndex = 0, version = 7, ended = false))
        val page = assertIs<NowPlayingPage.FromCast>(nowPlayingPageOf(rig.store.state.value, rig.feed.view.value))
        assertEquals(3, page.queue.size, "a repeated song is not folded away")
        assertEquals(3, page.queue.map { it.id }.toSet().size, "rows have keys of their own")
        assertEquals(page.queue[0].id, page.currentId, "the first a is the one playing")
        rig.vm.onRemove(page.queue[2])
        runCurrent()
        assertEquals(listOf("queue v7 a,b @0"), rig.cast.calls, "the X of the second a removes the second a")
    }

    @Test fun theButtonsGoToTheGatewayNotTheSpeaker() = runTest {
        val rig = rig()
        rig.store.transport.toggle(NowPlaying.Phase.Playing)
        rig.store.transport.seek(42)
        rig.store.next()
        rig.store.transport.stop()
        assertEquals(listOf("pause", "seek 42", "next", "stop"), rig.cast.calls)
        assertEquals(emptyList(), rig.speaker.calls, "a press on the speaker ends the cast as taken over")
    }

    @Test fun nextIsOfferedWhileTheCastHasASongAfterThisOne() = runTest {
        val rig = rig()
        backgroundCollect(rig.store.canNext)
        assertTrue(rig.store.canNext.value)
        val last = rig(abc.copy(currentIndex = 2))
        backgroundCollect(last.store.canNext)
        assertFalse(last.store.canNext.value)
    }

    @Test fun rowsEditTheQueueOnTheGatewayWithItsVersion() = runTest {
        val rig = rig()
        val rows = assertIs<NowPlayingPage.FromCast>(nowPlayingPageOf(rig.store.state.value, rig.feed.view.value)).queue
        rig.vm.onPlay(2)
        rig.vm.onRemove(rows[0])
        rig.vm.onMove(0, 2)
        runCurrent()
        assertEquals(listOf("jump 2", "queue v4 b,c @0", "queue v4 b,c,a @0"), rig.cast.calls)
        assertEquals(emptyList(), rig.speaker.calls)
    }

    @Test fun aSongAddedFromThePhoneIsWrittenToTheCatalogueFirst() = runTest {
        val rig = rig()
        rig.cast.catalogueIds = mapOf("yt1" to "cat1")
        assertEquals(CommandOutcome.Done, rig.store.castAdd(track("yt1")))
        assertEquals(listOf("catalogue yt1", "queue v4 a,b,c,cat1 @1"), rig.cast.calls)
    }

    @Test fun aSongAddedWhileTheCastMovedOnGoesOnTheQueueAsItIsNow() = runTest {
        // Writing to the catalogue takes the gateway seconds; a song that ends meanwhile moves the
        // queue's version, and the add was refused as stale.
        val rig = rig()
        rig.cast.catalogueIds = mapOf("yt1" to "cat1")
        rig.cast.whileCataloguing = { rig.cast.session = abc.copy(currentIndex = 2, version = 5) }
        assertEquals(CommandOutcome.Done, rig.store.castAdd(track("yt1")))
        assertEquals("queue v5 a,b,c,cat1 @2", rig.cast.calls.last())
    }

    @Test fun aRefusedEditOnTheNowPlayingPageSaysSo() = runTest {
        // Two quick edits: the second carries the version the first one moved, and is refused.
        val rig = rig()
        val rows = assertIs<NowPlayingPage.FromCast>(nowPlayingPageOf(rig.store.state.value, rig.feed.view.value)).queue
        rig.cast.failure = SpeakerException.Refused("HTTP 409")
        rig.vm.onRemove(rows[0])
        runCurrent()
        assertIs<Problem.Failed>(rig.vm.problem.value, "the row stays where it was, and nothing says why")
    }

    @Test fun anEditOverAQueueThatChangedIsRefusedAndTheQueueIsReadAgain() = runTest {
        val rig = rig()
        val reads = rig.speaker.snapshots
        rig.cast.failure = SpeakerException.Refused("HTTP 409")
        val outcome = rig.store.castMove(0, 2)
        runCurrent()
        assertIs<CommandOutcome.Failed>(outcome)
        assertTrue(rig.speaker.snapshots > reads, "the queue as it is now is read back")
    }

    private fun <T> TestScope.backgroundCollect(flow: StateFlow<T>) {
        backgroundScope.launch { flow.collect {} }
        runCurrent()
    }
}
