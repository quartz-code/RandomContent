package com.metrolist.music.pulse.recap

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.metrolist.music.db.InternalDatabase
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.db.entities.ArtistEntity
import com.metrolist.music.db.entities.Event
import com.metrolist.music.db.entities.SongArtistMap
import com.metrolist.music.db.entities.SongEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RecapRepositoryTest {
    @Test
    fun rankingsIncludeMidnightMissingArtworkAndLongListeningTimes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java).allowMainThreadQueries().build()
        try {
            val db = MusicDatabase(room)
            val year = RecapPeriod(2026)
            db.insert(SongEntity(id = "s", title = "Song"))
            db.insert(ArtistEntity(id = "a", name = "Artist"))
            db.insert(SongArtistMap("s", "a", 0))
            db.insert(Event(songId = "s", timestamp = year.start, playTime = 60_000))
            db.insert(Event(songId = "s", timestamp = year.end.minusSeconds(1), playTime = Int.MAX_VALUE.toLong()))
            db.insert(Event(songId = "s", timestamp = year.end, playTime = 60_000))

            val recap = RecapRepository.load(db, year)
            assertEquals(2, recap.songs.single().plays)
            assertEquals("s", recap.replay.cues[Chapter.ARTIST])
            assertEquals("Song", recap.discovery)
            assertNull(recap.songs.single().thumbnailUrl)
            assertEquals(Int.MAX_VALUE + 60_000L, recap.numbers.totalMs)
            assertEquals(recap.numbers.totalMs, recap.artists.single().ms)
            assertEquals(recap.numbers.totalMs, recap.songs.single().ms)
        } finally {
            room.close()
        }
    }
}
