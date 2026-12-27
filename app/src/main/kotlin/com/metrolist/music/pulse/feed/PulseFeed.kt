package com.metrolist.music.pulse.feed

import com.metrolist.innertube.models.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Pulse: how "My pulse" chooses. Stored as JSON, so new options keep old choices readable. */
@Serializable
data class PulseSettings(
    val character: Character = Character.MIX,
    val language: Language = Language.ANY,
    /** A mood or genre from YouTube Music's own list, or none. */
    val mood: Mood? = null,
    /** Another character and mood for some parts of the day, if the listener wants that. */
    val schedule: Schedule = Schedule(),
) {
    enum class Character {
        /** Mostly new to you, now and then something you know. */
        MIX,
        /** Only songs you have not liked or played. */
        UNFAMILIAR,
        /** Close to what you like, familiar songs welcome. */
        FAVORITE,
        /** Starting from what is popular now. */
        POPULAR,
    }

    enum class Language { ANY, RUSSIAN, FOREIGN }

    @Serializable
    data class Mood(val title: String, val browseId: String, val params: String? = null)

    /** The four parts of the day, by the hour each starts; night runs past midnight. */
    enum class DayPart(val fromHour: Int) {
        MORNING(6), DAY(11), EVENING(17), NIGHT(23);

        companion object {
            fun at(hour: Int): DayPart = entries.lastOrNull { hour >= it.fromHour } ?: NIGHT
        }
    }

    /** What a part of the day changes; null keeps the main choice. */
    @Serializable
    data class Slot(val character: Character? = null, val mood: Mood? = null)

    @Serializable
    data class Schedule(val enabled: Boolean = false, val slots: Map<DayPart, Slot> = emptyMap())

    /** What the pulse plays at [hour]: the main choice, with this part of the day's changes on top. */
    fun at(hour: Int): PulseSettings {
        if (!schedule.enabled) return this
        val slot = schedule.slots[DayPart.at(hour)] ?: return this
        return copy(character = slot.character ?: character, mood = slot.mood ?: mood)
    }

    /** The choice that matters to the mixer; the schedule itself does not change what fits. */
    internal fun picking(): PulseSettings = copy(schedule = Schedule())

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String?): PulseSettings =
            text?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: PulseSettings()
    }
}

/**
 * What the listener told the pulse with "not for me": the songs, and how often each artist was
 * turned down. Two refusals and an artist stops coming.
 */
@Serializable
data class PulseMemory(
    val dislikedSongs: List<String> = emptyList(),
    val artistStrikes: Map<String, Int> = emptyMap(),
    /** [PulseMixer.songKey] of turned-down songs: the same song under another video id stays away too. */
    val dislikedKeys: List<String> = emptyList(),
    /** [PulseMixer.songKey] of what the pulse played lately, so a new start does not begin with the same songs. */
    val recent: List<String> = emptyList(),
) {
    val bannedArtists: Set<String> get() = artistStrikes.filterValues { it >= BAN_AFTER }.keys

    fun dislike(song: SongItem): PulseMemory {
        val key = PulseMixer.songKey(song)
        if (song.id in dislikedSongs || key in dislikedKeys) return this
        return copy(
            dislikedSongs = (dislikedSongs + song.id).takeLast(MAX_SONGS),
            dislikedKeys = (dislikedKeys + key).takeLast(MAX_SONGS),
            artistStrikes = song.artists.map { PulseMixer.artistKey(it.name) }.filter { it.isNotEmpty() }.distinct()
                .fold(artistStrikes) { strikes, artist -> strikes + (artist to (strikes[artist] ?: 0) + 1) },
        )
    }

    fun played(songs: List<SongItem>): PulseMemory =
        if (songs.isEmpty()) this else copy(recent = (recent + songs.map(PulseMixer::songKey)).asReversed().distinct().take(MAX_RECENT).reversed())

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val BAN_AFTER = 2
        private const val MAX_SONGS = 1000
        private const val MAX_RECENT = 300
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String?): PulseMemory =
            text?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: PulseMemory()
    }
}

/**
 * Pulse: picks the next songs out of what the sources offered. Pure, so it is tested: no repeats
 * in a session, nothing turned down, the chosen character and language, and variety — the same
 * artist never twice in a row, at most twice in one batch.
 */
object PulseMixer {
    /** How many picks back an artist may not come again. */
    private const val ARTIST_GAP = 3
    private const val PER_ARTIST = 2

    fun artistKey(name: String): String = name.trim().lowercase()

    fun hasCyrillic(text: String): Boolean = text.any { it in 'Ѐ'..'ӿ' }

    private val brackets = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val featuring = Regex("""\s+(feat\.?|ft\.?|featuring|при уч\.?)\s.*$""")
    private val separators = Regex("""[^\p{L}\p{N}]+""")

    /**
     * The same song under any of its video ids: YouTube Music offers one track as the audio, the
     * clip, a lyric video and uploads, each with its own id. "Title (Official Video)" by "Artist"
     * and "Title" by "Artist feat. X" give the same key.
     */
    fun songKey(song: SongItem): String {
        val title = song.title.lowercase().replace(brackets, "").replace(featuring, "").replace(separators, " ").trim()
        val artist = song.artists.firstOrNull()?.name.orEmpty().lowercase().replace(featuring, "").replace(separators, " ").trim()
        return "$artist|${title.ifEmpty { song.id }}"
    }

    /** Whether [song] may play at all under [settings]; independent of what was picked before. */
    fun acceptable(song: SongItem, settings: PulseSettings, known: Set<String>, memory: PulseMemory, banned: Set<String> = memory.bannedArtists, key: String = songKey(song)): Boolean {
        if (song.id in memory.dislikedSongs || key in memory.dislikedKeys) return false
        if (song.artists.any { artistKey(it.name) in banned }) return false
        if (settings.character == PulseSettings.Character.UNFAMILIAR && song.id in known) return false
        val text = song.title + " " + song.artists.joinToString(" ") { it.name }
        return when (settings.language) {
            PulseSettings.Language.ANY -> true
            PulseSettings.Language.RUSSIAN -> hasCyrillic(text)
            PulseSettings.Language.FOREIGN -> !hasCyrillic(text)
        }
    }

    fun pick(
        candidates: List<SongItem>,
        settings: PulseSettings,
        known: Set<String>,
        played: Set<String>,
        memory: PulseMemory,
        recentArtists: List<String>,
        limit: Int,
        random: Random = Random.Default,
    ): List<SongItem> {
        val banned = memory.bannedArtists
        // [played] holds ids and [songKey]s alike.
        val ids = HashSet<String>()
        val keys = HashSet<String>()
        // Prefer the audio before deduplicating by title, even when its clip was offered first.
        val fresh = candidates.sortedBy { it.isVideoSong }.filter { song ->
            if (song.id in played || song.id in ids) return@filter false
            val key = songKey(song)
            key !in played && acceptable(song, settings, known, memory, banned, key) && keys.add(key) && ids.add(song.id)
        }
        // Proper songs before videos and uploads, which radios mix in; each kept in the sources' order.
        val ordered = lightlyShuffled(fresh, random).sortedBy { if (it.isVideoSong) 1 else 0 }
        val knownEvery = when (settings.character) {
            PulseSettings.Character.MIX -> 4 // one in four may be a song you know
            PulseSettings.Character.FAVORITE -> 1
            PulseSettings.Character.POPULAR -> 2
            PulseSettings.Character.UNFAMILIAR -> Int.MAX_VALUE
        }
        val queue = if (settings.character == PulseSettings.Character.FAVORITE) ordered.sortedByDescending { it.id in known } else ordered

        val picked = mutableListOf<SongItem>()
        val recent = recentArtists.takeLast(ARTIST_GAP).toMutableList()
        val perArtist = mutableMapOf<String, Int>()
        var knownCount = 0
        fun tryPick(strict: Boolean) {
            for (song in queue) {
                if (picked.size >= limit) return
                if (song in picked) continue
                val keys = song.artists.map { artistKey(it.name) }.distinct()
                if (strict && keys.any { it.isNotEmpty() && it in recent }) continue
                if (keys.any { (perArtist[it] ?: 0) >= PER_ARTIST }) continue
                val isKnown = song.id in known
                // At most one familiar song in every [knownEvery] picks, counting this one.
                if (isKnown && knownEvery > 1 && (knownCount + 1).toLong() * knownEvery > picked.size + knownEvery.toLong()) continue
                picked += song
                if (isKnown) knownCount++
                keys.forEach { perArtist[it] = (perArtist[it] ?: 0) + 1 }
                recent += keys
                while (recent.size > ARTIST_GAP) recent.removeAt(0)
            }
        }
        tryPick(strict = true)
        // Few artists on offer: let one come back sooner rather than stop the music.
        if (picked.size < limit) tryPick(strict = false)
        return picked
    }

    /** Neighbours swap now and then, so two sessions from the same seeds do not sound the same. */
    private fun lightlyShuffled(list: List<SongItem>, random: Random): List<SongItem> {
        val out = list.toMutableList()
        for (i in 0 until out.size - 1) {
            if (random.nextInt(3) == 0) {
                val t = out[i]
                out[i] = out[i + 1]
                out[i + 1] = t
            }
        }
        return out
    }
}

/**
 * Pulse: an endless stream of songs for "My pulse". It starts radios from seed songs (recent likes
 * and favourites, a mood's playlists, or what is popular), takes from the account's own mix when
 * there are no seeds, and lets the listener steer: a like becomes the next seed, "not for me" is
 * remembered. Network and library come in through interfaces, so the whole loop is tested.
 */
class PulseFeed(
    private val source: Source,
    private val library: Library,
    private val memoryStore: MemoryStore,
    settings: PulseSettings,
    private val random: Random = Random.Default,
) {
    /** What this pulse plays now; [retune] changes it on the way, say when the evening comes. */
    var settings: PulseSettings = settings.picking()
        private set

    data class Page(val items: List<SongItem>, val continuation: String?)

    interface Source {
        /** A radio of songs like [seedId]; [continuation] for the next page of the same radio. */
        suspend fun radio(seedId: String, continuation: String?): Page
        /** The account's own endless mix (works signed out too, then it is generic). */
        suspend fun personalMix(continuation: String?): Page
        suspend fun moodSongs(mood: PulseSettings.Mood): List<SongItem>
        suspend fun popularSongs(): List<SongItem>
    }

    interface Library {
        /** Songs liked, in the library or listened to: "familiar". */
        suspend fun knownIds(): Set<String>
        /** Recent likes and most played, best first. */
        suspend fun seedIds(): List<String>
    }

    interface MemoryStore {
        suspend fun load(): PulseMemory
        suspend fun save(memory: PulseMemory)
    }

    private var started = false
    private var known: Set<String> = emptySet()
    private var memory = PulseMemory()
    private val seeds = ArrayDeque<String>()
    private val steeredBy = HashSet<String>()
    private val radios = HashMap<String, String?>()
    private val finishedRadios = HashSet<String>()
    private var mixContinuation: String? = null
    private var mixFinished = false
    private var fetches = 0
    private var popularTried = false
    private val pool = mutableListOf<SongItem>()
    private val emitted = LinkedHashSet<String>()
    private val emittedKeys = HashSet<String>()
    private val recentArtists = ArrayDeque<String>()

    /** Songs this pulse has given out, so a song in the player can be recognised as the pulse's. */
    val played: Set<String> get() = emitted

    suspend fun next(limit: Int = BATCH, allow: (SongItem) -> Boolean = { true }): List<SongItem> {
        if (limit <= 0) return emptyList()
        start()
        pool.removeAll { !allow(it) }
        val played = emitted + emittedKeys
        val lately = if (settings.character == PulseSettings.Character.FAVORITE) emptySet() else memory.recent.toSet()
        val avoid = played + lately
        fun pick(exclude: Set<String>) = PulseMixer.pick(pool, settings, known, exclude, memory, recentArtists.toList(), limit, random)

        // Quotas apply to the whole batch. A large pool may still lack eligible artists or unfamiliar songs.
        var out = emptyList<SongItem>()
        for (round in 0 until MAX_ROUNDS) {
            if (round > 0 || pool.size < limit * 2) pool += attempt(emptyList()) { fetch() }.filter(allow)
            out = pick(avoid)
            if (out.isEmpty() && !popularTried) {
                popularTried = true
                val popular = attempt(emptyList()) { source.popularSongs() }
                    .filter { allow(it) && accepts(it) }
                pool += popular
                popular.take(SEEDS).forEach { seeds.addFirst(it.id) }
                if (popular.isNotEmpty()) out = pick(avoid)
            }
            if (out.size == limit || (seeds.isEmpty() && mixFinished)) break
        }
        // An exhausted source may have returned the only playable song on its first page.
        if (out.isEmpty() && lately.isNotEmpty()) out = pick(played)
        for (song in out) {
            emitted += song.id
            emittedKeys += PulseMixer.songKey(song)
            song.artists.forEach { recentArtists.addLast(PulseMixer.artistKey(it.name)) }
            while (recentArtists.size > 6) recentArtists.removeFirst()
        }
        val remaining = HashSet<String>()
        val banned = memory.bannedArtists
        pool.removeAll { song ->
            val key = PulseMixer.songKey(song)
            song.id in emitted || key in emittedKeys || key in lately ||
                !PulseMixer.acceptable(song, settings, known, memory, banned, key) || !remaining.add(song.id)
        }
        // Highly repetitive radios can supply hundreds of tracks by a single artist per batch.
        if (pool.size > MAX_POOL) pool.subList(MAX_POOL, pool.size).clear()
        if (out.isNotEmpty()) {
            memory = memory.played(out)
            attempt(Unit) { memoryStore.save(memory) }
        }
        // Wander: a song the pulse found becomes a seed too, so the stream drifts into new music
        // instead of circling the same few radios.
        if (settings.character != PulseSettings.Character.FAVORITE) out.filter { it.id !in known }.randomOrNull(random)?.let { seeds.addLast(it.id) }
        return out
    }

    /**
     * Plays to [next] from now on, without starting over: what was played stays played and what
     * was turned down stays turned down, but the seeds come anew, from the new mood or character.
     */
    fun retune(next: PulseSettings) {
        val wanted = next.picking()
        if (wanted == settings) return
        settings = wanted
        started = false
        seeds.clear()
        pool.clear()
        radios.clear()
        finishedRadios.clear()
        mixContinuation = null
        mixFinished = false
        fetches = 0
        popularTried = false
    }

    /** Whether [song] may still come, after what was turned down since it was queued. */
    fun accepts(song: SongItem): Boolean = PulseMixer.acceptable(song, settings, known, memory)

    /** Songs this pulse already gave out before the app was closed: not again, and known as its own. */
    fun alreadyPlayed(ids: Collection<String>) {
        emitted += ids
    }

    /** A like steers the pulse: the next songs come from around this one. */
    fun liked(songId: String) {
        if (songId in memory.dislikedSongs || !steeredBy.add(songId)) return
        seeds.remove(songId)
        seeds.addFirst(songId)
    }

    /** "Not for me": never this song again, and an artist turned down twice stops coming. */
    suspend fun disliked(song: SongItem) {
        // A restored queue can receive feedback before it has requested its first page.
        if (!started) memory = memoryStore.load()
        memory = memory.dislike(song)
        memoryStore.save(memory)
        seeds.remove(song.id)
        pool.removeAll { !PulseMixer.acceptable(it, settings, known, memory) }
    }

    /** A cancelled queue must not fall through to a different source or record more history. */
    private suspend inline fun <T> attempt(fallback: T, load: () -> T): T {
        val result = try {
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            fallback
        }
        currentCoroutineContext().ensureActive()
        return result
    }

    private suspend fun start() {
        if (started) return
        known = attempt(emptySet()) { library.knownIds() }
        memory = attempt(PulseMemory()) { memoryStore.load() }
        val mood = settings.mood
        val first: List<String> = when {
            mood != null -> attempt(emptyList()) { source.moodSongs(mood) }.also { pool += it.shuffled(random) }.map { it.id }
            settings.character == PulseSettings.Character.POPULAR -> attempt(emptyList()) { source.popularSongs() }.also { pool += it; popularTried = true }.map { it.id }
            else -> attempt(emptyList()) { library.seedIds() }
        }
        // Not always the same first radio: the top seeds, in a different order each time.
        val top = first.filterNot { it in memory.dislikedSongs || it in seeds }.take(SEEDS).shuffled(random)
        seeds.addAll(top)
        started = true
    }

    private suspend fun fetch(): List<SongItem> {
        fetches++
        // The account's mix every few fetches keeps it fresh; with no seeds at all it is the source.
        val useMix = !mixFinished && (seeds.isEmpty() || (settings.mood == null && settings.character == PulseSettings.Character.MIX && fetches % MIX_EVERY == 0))
        if (useMix) {
            val page = source.personalMix(mixContinuation)
            mixContinuation = page.continuation
            if (page.continuation == null) mixFinished = true
            return page.items
        }
        repeat(seeds.size) {
            val seed = seeds.removeFirst()
            if (seed in finishedRadios) return@repeat
            seeds.addLast(seed)
            val page = source.radio(seed, radios[seed])
            radios[seed] = page.continuation
            if (page.continuation == null) finishedRadios += seed
            // A radio opens with its seed: that song was chosen by the listener, not found for them.
            return page.items.filter { it.id != seed || seed !in known }
        }
        return emptyList()
    }

    companion object {
        const val BATCH = 12
        private const val MAX_ROUNDS = 6
        private const val MAX_POOL = BATCH * MAX_ROUNDS
        private const val SEEDS = 12
        private const val MIX_EVERY = 3
    }
}
