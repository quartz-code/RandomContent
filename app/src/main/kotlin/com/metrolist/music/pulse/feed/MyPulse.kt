package com.metrolist.music.pulse.feed

import android.content.Context
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.music.constants.HideExplicitKey
import com.metrolist.music.constants.HideVideoSongsKey
import com.metrolist.music.constants.PulseFeedSettingsKey
import com.metrolist.music.db.MusicDatabase
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.pulse.AccountLibrary
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.safeDataStoreEdit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pulse: "My pulse" on the phone — the [PulseFeed] wired to YouTube Music, the library and the
 * stored settings. The player gets it as a [com.metrolist.music.playback.queues.PulseQueue]; the
 * page talks to it for likes, "not for me" and the settings.
 */
@Singleton
class MyPulse @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: MusicDatabase,
) {
    private val lock = Mutex()
    private val _feed = MutableStateFlow<PulseFeed?>(null)

    /** The pulse playing now, or null when the player plays something else. */
    val feed: StateFlow<PulseFeed?> = _feed.asStateFlow()

    /** The last start found nothing to play: no internet, or nothing fits the settings. */
    private val _empty = MutableStateFlow(false)
    val empty: StateFlow<Boolean> = _empty.asStateFlow()

    val settings: Flow<PulseSettings> = context.dataStore.data.map { PulseSettings.fromJson(it[PulseFeedSettingsKey]) }

    private suspend fun storedSettings(): PulseSettings = PulseSettings.fromJson(context.dataStore.data.first()[PulseFeedSettingsKey])

    suspend fun saveSettings(settings: PulseSettings) {
        context.safeDataStoreEdit { it[PulseFeedSettingsKey] = settings.toJson() }
    }

    /** A start is under way: the first songs are being picked (with a slow VPN, for a while). */
    private val _starting = MutableStateFlow(false)
    val starting: StateFlow<Boolean> = _starting.asStateFlow()

    fun requesting(startPulse: Boolean) {
        _starting.value = startPulse
        _empty.value = false
    }

    /** The pulse that played last, kept for a while after something else took the player. */
    @Volatile
    private var last: PulseFeed? = null
    @Volatile
    private var lastStoppedAt = 0L

    /**
     * The pulse to play with the stored settings; it becomes "the one playing" once its first songs
     * arrive. Back from the downloads or an album, the last pulse goes on with new songs instead of
     * starting over from the same seeds; new settings start a new one.
     */
    suspend fun newFeed(): PulseFeed {
        val current = storedSettings().at(LocalTime.now().hour)
        val previous = last
        val resumable = previous != null && previous.settings == current.picking() &&
            System.currentTimeMillis() - lastStoppedAt < RESUME_WITHIN_MS
        return if (resumable) previous else PulseFeed(YouTubePulseSource(), DatabaseLibrary(), accountMemory(), current)
    }

    suspend fun begin(feed: PulseFeed): List<SongItem> =
        runCatching { next(feed) }.getOrDefault(emptyList())

    /**
     * The pulse that played when the app was closed, back with the same songs in the player: it
     * goes on from where it was instead of becoming a plain list the page does not know.
     */
    suspend fun restored(songIds: List<String>): PulseFeed {
        val current = storedSettings().at(LocalTime.now().hour)
        return PulseFeed(YouTubePulseSource(), DatabaseLibrary(), accountMemory(), current).also { it.alreadyPlayed(songIds) }
    }

    /** Called on the player thread after the request generation and the filtered songs are checked. */
    fun ready(feed: PulseFeed, hasSongs: Boolean) {
        _starting.value = false
        _empty.value = !hasSongs
        if (hasSongs) {
            _feed.value = feed
            last = feed
        }
    }

    /** More songs, only while [feed] is still the one playing. */
    suspend fun more(feed: PulseFeed): List<SongItem> =
        if (_feed.value === feed) runCatching { next(feed) }.getOrDefault(emptyList()) else emptyList()

    /** The player moved on to an album, a playlist, a search result: the pulse is not playing. */
    fun stopped() {
        if (_feed.value != null) lastStoppedAt = System.currentTimeMillis()
        _feed.value = null
        requesting(false)
    }

    private suspend fun next(feed: PulseFeed, limit: Int = PulseFeed.BATCH): List<SongItem> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val prefs = context.dataStore.data.first()
                val hideExplicit = prefs[HideExplicitKey] == true
                val hideVideos = prefs[HideVideoSongsKey] == true
                feed.retune(PulseSettings.fromJson(prefs[PulseFeedSettingsKey]).at(LocalTime.now().hour))
                // A heart pressed anywhere (player, notification) on one of the pulse's songs steers it.
                runCatching { database.pulseRecentLikes(RECENT_LIKES) }.getOrDefault(emptyList())
                    .asReversed()
                    .filter { it in feed.played }
                    .forEach(feed::liked)
                feed.next(limit) { (!hideExplicit || !it.explicit) && (!hideVideos || !it.isVideoSong) }
            }
        }

    suspend fun liked(feed: PulseFeed, songId: String) {
        lock.withLock { if (feed === _feed.value) feed.liked(songId) }
    }

    /** "Not for me": remembered here and, signed in, told to YouTube Music too. */
    suspend fun disliked(feed: PulseFeed, song: MediaMetadata, onRecorded: () -> Unit) {
        withContext(Dispatchers.IO) {
            lock.withLock { feed.disliked(song.toYTItem()) }
        }
        if (feed === _feed.value) onRecorded()
        withContext(Dispatchers.IO) {
            if (AccountLibrary.accountKey(context.dataStore.data.first()) != null) YouTube.dislikeVideo(song.id)
        }
    }

    /** Whether a song already queued should go after what was turned down; false outside a pulse. */
    fun unwanted(song: MediaMetadata): Boolean {
        val feed = _feed.value ?: return false
        return !feed.accepts(song.toYTItem())
    }

    /** YouTube Music's own moods and genres, in the app's language; empty when it does not answer. */
    suspend fun moods(): List<PulseSettings.Mood> = withContext(Dispatchers.IO) { YouTubePulseSource.moods() }

    private inner class DatabaseLibrary : PulseFeed.Library {
        override suspend fun knownIds(): Set<String> = database.pulseKnownSongIds().toSet()

        override suspend fun seedIds(): List<String> {
            val likes = database.pulseRecentLikes(SEEDS)
            val played = database.pulseMostPlayed(LocalDateTime.now().minusDays(60), SEEDS)
            // Alternate, so neither the latest likes nor the old favourites take over.
            return (0 until maxOf(likes.size, played.size)).flatMap { listOfNotNull(likes.getOrNull(it), played.getOrNull(it)) }.distinct()
        }
    }

    private suspend fun accountMemory() =
        DataStoreMemory(AccountLibrary.accountKey(context.dataStore.data.first()))

    private inner class DataStoreMemory(account: String?) : PulseFeed.MemoryStore {
        private val key = AccountLibrary.memoryKey(account)

        override suspend fun load(): PulseMemory = PulseMemory.fromJson(context.dataStore.data.first()[key])

        override suspend fun save(memory: PulseMemory) {
            context.safeDataStoreEdit { it[key] = memory.toJson() }
        }
    }

    private companion object {
        const val SEEDS = 25
        const val RECENT_LIKES = 5
        const val RESUME_WITHIN_MS = 6 * 60 * 60 * 1000L
    }
}
