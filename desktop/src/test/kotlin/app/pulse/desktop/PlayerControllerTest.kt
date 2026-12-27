package app.pulse.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerControllerTest {
    private val songs = (1..8).map { Track("id$it", "Song $it", "Artist", null, 200) }
    private val pick = Track("pick", "Pick", "Friend", null, 200)

    @Test
    fun shuffleEditsKeepThePlayedPrefixAndPlayNext() = withController { c ->
        c.playQueue(songs.take(5), 0)
        c.toggleShuffle()
        c.next()
        val now = c.state.value.current
        val rest = c.upcoming()
        c.playNext(pick)
        c.enqueue(songs.last())
        assertEquals(listOf(pick) + rest + songs.last(), c.upcoming())
        c.removeAt(c.state.value.queue.indexOf(rest.first()))
        assertEquals(listOf(pick) + rest.drop(1) + songs.last(), c.upcoming())
        c.removeAt(0)
        assertEquals(now, c.state.value.current)
        assertEquals(listOf(pick) + rest.drop(1) + songs.last(), c.upcoming())
    }

    @Test
    fun joiningAnEmptyRoomStopsLocalLoadingAndTopUps() = withController { c ->
        c.playQueue(songs.take(1), 0, PlayerController.Stream { awaitCancellation() })
        c.follow("Host")
        c.roomPause()
        assertEquals(null, c.stream.value)
        assertEquals(null, c.state.value.loading)
        assertEquals(false, c.livePlaying)
    }

    @Test
    fun lateRejectionDoesNotSkipAnotherSongOrEditAnotherQueue() = withController { c ->
        val stream = object : PlayerController.Stream {
            override suspend fun more(): List<Track> = emptyList()
            override fun accepts(track: Track) = track != songs.last()
        }
        c.playQueue(songs, 0, stream)
        c.next()
        c.reject(stream, songs.first())
        assertEquals(songs[1], c.state.value.current)
        assertEquals(songs.drop(2).dropLast(1), c.upcoming())
        c.playQueue(songs, 0)
        c.reject(stream, songs.first())
        assertEquals(songs.first(), c.state.value.current)
        assertEquals(songs.drop(1), c.upcoming())
    }

    @Test
    fun playNextIsNextEvenWhenShuffling() = withController { c ->
        c.showForPreview(PlayerState(queue = songs, index = 2))
        c.toggleShuffle()
        c.playNext(pick)
        val upcoming = c.upcoming()
        assertEquals("pick", upcoming.first().videoId)
        // Nothing lost or doubled: everything but the current song is still ahead.
        assertEquals((songs + pick).map { it.videoId }.toSet() - "id3", upcoming.map { it.videoId }.toSet())
        assertEquals(songs.size, upcoming.size)
    }

    @Test
    fun aGuestsButtonsDoNothing() = withController { c ->
        c.showForPreview(PlayerState(queue = songs, index = 0))
        c.follow("Host")
        c.playNext(pick)
        c.removeAt(3)
        c.toggleShuffle()
        assertEquals(songs, c.state.value.queue)
        assertEquals(false, c.state.value.shuffle)
        c.follow(null)
        c.playNext(pick)
        assertEquals("pick", c.upcoming().first().videoId)
    }

    @Test
    fun anEndlessQueueTopsItselfUpAndEndsWithTheNextQueue() = withController { c ->
        var asked = 0
        val endless = PlayerController.Stream {
            asked++
            (1..3).map { Track("more$asked-$it", "More", "Pulse", null, 200) }
        }
        c.playQueue(songs.take(2), 0, endless)
        // Two songs left of an endless queue: it asks for more at once and adds them at the end.
        waitFor { c.state.value.queue.size >= 5 }
        assertEquals(listOf("id1", "id2", "more1-1", "more1-2", "more1-3"), c.state.value.queue.take(5).map { it.videoId })
        assertEquals(endless, c.stream.value)
        // Any other queue is an ordinary one: the endless one stops being asked.
        c.playQueue(songs, 0)
        assertEquals(null, c.stream.value)
    }

    @Test
    fun closeCancelsAnEndlessQueueEvenIfTheServerRepliesLate() = withController { c ->
        val started = java.util.concurrent.CountDownLatch(1)
        val reply = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        c.playQueue(songs.take(1), 0, PlayerController.Stream {
            started.countDown()
            reply.await(5, java.util.concurrent.TimeUnit.SECONDS)
            done.countDown()
            listOf(pick)
        })
        check(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
        c.close()
        reply.countDown()
        check(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
        c.playQueue(songs, 3)
        assertEquals(null, c.stream.value)
        assertEquals(null, c.state.value.loading)
        assertEquals(songs.take(1), c.state.value.queue)
        assertEquals(false, c.state.value.isPlaying)
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "timed out" }
            Thread.sleep(20)
        }
    }

    private fun withController(block: (PlayerController) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            block(PlayerController(scope) { _, _ -> awaitCancellation() })
        } finally {
            scope.cancel()
        }
    }
}
