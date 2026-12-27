package app.pulse.desktop

import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import com.metrolist.music.pulse.feed.PulseFeed
import com.metrolist.music.pulse.feed.PulseMemory
import com.metrolist.music.pulse.feed.PulseSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class DesktopPulseTest {
    @get:Rule val folder = TemporaryFolder()

    private class Source : PulseFeed.Source {
        val started = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<List<SongItem>>()
        val toppingUp = CompletableDeferred<Unit>()
        var slowRadio = false
        override suspend fun personalMix(continuation: String?): PulseFeed.Page {
            started.complete(Unit)
            return PulseFeed.Page(reply.await(), null)
        }
        override suspend fun radio(seedId: String, continuation: String?): PulseFeed.Page {
            if (slowRadio) {
                toppingUp.complete(Unit)
                awaitCancellation()
            }
            return PulseFeed.Page(emptyList(), null)
        }
        override suspend fun moodSongs(mood: PulseSettings.Mood) = emptyList<SongItem>()
        override suspend fun popularSongs() = emptyList<SongItem>()
    }

    @Test
    fun characterAndLanguageSurviveRestart() {
        val chosen = PulseSettings(
            character = PulseSettings.Character.UNFAMILIAR,
            language = PulseSettings.Language.RUSSIAN,
        )
        withPlayer { _, pulse, _ -> pulse.saveSettings(chosen) }
        withPlayer { _, pulse, _ -> assertEquals(chosen, pulse.settings.value) }
    }

    @Test
    fun rejectionDoesNotWaitForASlowTopUp() = withPlayer { player, pulse, source ->
        source.reply.complete((1..12).map { song(it) })
        pulse.start()
        pulse.starting.first { !it }
        source.slowRadio = true
        player.playAt(9)
        source.toppingUp.await()
        val rejected = player.state.value.current!!
        pulse.dislike(rejected)
        player.state.first { it.current != rejected }
        assertEquals(10, player.state.value.index)
        assertEquals(listOf(rejected.videoId), PulseMemory.fromJson(File(folder.root, "pulse_memory.json").readText()).dislikedSongs)
    }

    private fun song(id: Int, artist: String = "Artist $id") =
        SongItem(id = "s$id", title = "Song $id", artists = listOf(Artist(artist, null)), thumbnail = "")

    @Test
    fun lateStartDoesNotReplaceNewQueue() = withPlayer { player, pulse, source ->
        pulse.start()
        source.started.await()
        val selected = Track.from(song(2))
        player.playQueue(listOf(selected), 0)
        source.reply.complete(listOf(song(1)))
        pulse.starting.first { !it }
        assertEquals(selected, player.state.value.current)
        assertNull(player.stream.value)
        assertNull(pulse.feed.value)
    }

    @Test
    fun aGuestNeverStartsAPersonalStream() = withPlayer { player, pulse, source ->
        player.follow("Host")
        pulse.start()
        assertEquals(false, source.started.isCompleted)
        assertEquals(false, pulse.starting.value)
        assertNull(pulse.feed.value)
    }

    @Test
    fun secondStrikeRemovesAlreadyQueuedSongsOfTheSameArtist() = withPlayer { player, pulse, source ->
        val memory = File(folder.root, "pulse_memory.json")
        val name = "Artist, With Comma"
        memory.writeText(PulseMemory().dislike(song(0, name)).toJson())
        source.reply.complete(listOf(song(1, name)) + (2..10).map { song(it) } + song(11, name))
        pulse.start()
        pulse.starting.first { !it }
        val queue = player.state.value.queue
        assertEquals(2, queue.count { it.artists == name })
        player.playAt(queue.indexOfFirst { it.artists == name })
        val rejected = player.state.value.current!!
        pulse.dislike(rejected)
        player.state.first { it.current != rejected }
        assertNotEquals(name, player.state.value.current?.artists)
        assertEquals(emptyList(), player.upcoming().filter { it.artists == name })
        assertEquals(setOf(name.lowercase()), PulseMemory.fromJson(memory.readText()).bannedArtists)
    }

    private fun withPlayer(test: suspend (PlayerController, DesktopPulse, Source) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val controller = PlayerController(scope) { _, _ -> awaitCancellation() }
        val source = Source()
        val history = History(File(folder.root, "history"))
        val pulse = DesktopPulse(scope, controller, LibraryModel(scope), history, folder.root) { source }
        try {
            withTimeout(5_000) { test(controller, pulse, source) }
        } finally {
            controller.close()
            scope.cancel()
        }
    }
}
