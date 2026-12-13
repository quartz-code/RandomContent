package com.metrolist.music.pulse.recap

import com.metrolist.music.db.MusicDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class RecapSong(val id: String, val title: String, val artist: String, val thumbnailUrl: String?, val plays: Int, val ms: Long)

data class RecapArtist(val id: String, val name: String, val thumbnailUrl: String?, val ms: Long)

data class RecapAlbum(val id: String, val title: String, val artist: String, val thumbnailUrl: String?, val ms: Long)

data class Recap(
    val period: RecapPeriod,
    val numbers: RecapNumbers,
    val songs: List<RecapSong>,
    val artists: List<RecapArtist>,
    val album: RecapAlbum?,
    val songCount: Int,
    val artistCount: Int,
    val newSongs: Int,
    val replay: Replay,
    val discovery: String?,
)

object RecapRepository {
    suspend fun load(database: MusicDatabase, period: RecapPeriod): Recap = withContext(Dispatchers.IO) {
        val from = period.start
        val to = period.end
        // Rankings use (from, to], while counts use [from, to]. Room stores milliseconds.
        val fromExclusive = from.minusNanos(1_000_000)
        val toInclusive = to.minusNanos(1_000_000)
        val plays = database.recapPlays(from, to).map { Play(it.timestamp, it.playTime, it.songId) }
        val numbers = RecapCalculator.numbers(plays, period)
        val songs = database.mostPlayedSongsStats(fromExclusive, limit = 5, toTimeStamp = toInclusive).first().map {
            RecapSong(
                id = it.id,
                title = it.title,
                artist = it.artists.joinToString { a -> a.name }.ifBlank { it.artistName.orEmpty() },
                thumbnailUrl = it.thumbnailUrl,
                plays = it.songCountListened,
                ms = it.timeListened ?: 0L,
            )
        }
        val artists = database.mostPlayedArtists(fromExclusive, limit = 5, toTimeStamp = toInclusive).first().map {
            RecapArtist(it.id, it.artist.name, it.artist.thumbnailUrl, it.timeListened ?: 0L)
        }
        val album = database.mostPlayedAlbums(fromExclusive, limit = 1, toTimeStamp = toInclusive).first().firstOrNull()?.let {
            RecapAlbum(it.id, it.album.title, it.artists.joinToString { a -> a.name }, it.album.thumbnailUrl, it.timeListened ?: 0L)
        }
        val songCount = database.getUniqueSongCountInRange(from, toInclusive).first()
        val newSongs = database.recapNewSongs(from, to)
        val discovery = if (newSongs > 0) database.recapLead(from, to, newOnly = true) else null
        val replay = replay(
            period, plays, numbers, songs.map { it.id }, songCount, newSongs,
            database.recapTotalMs(period.previous().start, from), discovery,
            artists.firstOrNull()?.let { database.recapLead(from, to, artist = it.id) },
            album?.let { database.recapLead(from, to, album = it.id) },
        )
        Recap(
            period, numbers, songs, artists, album, songCount,
            database.getUniqueArtistCountInRange(from, toInclusive).first(), newSongs, replay,
            discovery?.let { database.getSongById(it)?.song?.title },
        )
    }

    /** Years and months with a recap, newest first; a year comes before its months. */
    suspend fun entries(database: MusicDatabase): List<RecapEntry> = withContext(Dispatchers.IO) {
        val months = database.recapMonths().mapNotNull { row -> RecapPeriod.parse(row.month)?.let { RecapEntry(it, row.totalMs) } }
        listRecaps(months)
    }

    suspend fun minutesIn(database: MusicDatabase, period: RecapPeriod): Long =
        withContext(Dispatchers.IO) { database.recapTotalMs(period.start, period.end) / 60_000 }
}
