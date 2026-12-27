package app.pulse.desktop

import com.metrolist.innertube.models.SongItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class Track(
    val videoId: String,
    val title: String,
    val artists: String,
    val thumbnail: String?,
    val durationSec: Int?,
    /** Who suggested it, in a Listen Together room. */
    val suggestedBy: String? = null,
    val artistNames: List<String> = artists.split(", "),
) {
    /** YouTube Music thumbnails carry their size in the URL; the player wants a big one. */
    val artwork: String? get() = thumbnail?.let(::largeThumbnail)

    companion object {
        fun from(song: SongItem) = Track(
            videoId = song.id,
            title = song.title,
            artists = song.artists.joinToString { it.name },
            thumbnail = song.thumbnail,
            durationSec = song.duration,
            artistNames = song.artists.map { it.name },
        )

        internal fun largeThumbnail(url: String): String =
            url.replace(Regex("""=w\d+-h\d+"""), "=w544-h544")
                .replace(Regex("""/(default|mqdefault|hqdefault|sddefault)\.jpg"""), "/hqdefault.jpg")
    }
}

enum class RepeatMode { OFF, ALL, ONE }

data class PlayerState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    /** 0..1 while the song downloads; null when not loading. */
    val loading: Float? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Float = 0.8f,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val error: String? = null,
    /** In a Listen Together room as a guest: the host's name. The host drives; local controls are off. */
    val followingHost: String? = null,
) {
    val current: Track? get() = queue.getOrNull(index)
}

/**
 * Pulse desktop: the queue and everything between "play this" and sound — resolve the stream,
 * download it, hand it to [AudioEngine], move on when it ends. The next song is downloaded in
 * the background, so changing songs is instant.
 */
class PlayerController(
    private val scope: CoroutineScope,
    private val history: History? = null,
    private val fetch: suspend (Track, (Float) -> Unit) -> File = ::fetchAudio,
) : RoomPlayer {
    /** A queue that never ends ("My pulse"): asked for more songs as the queue runs low. */
    fun interface Stream {
        suspend fun more(): List<Track>
        fun accepts(track: Track): Boolean = true
    }

    private val _stream = MutableStateFlow<Stream?>(null)
    /** The endless queue playing now, or null for an ordinary one. */
    val stream: StateFlow<Stream?> = _stream.asStateFlow()
    private var moreJob: Job? = null
    @Volatile private var afterMore: (() -> Unit)? = null

    private val engine = AudioEngine()
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()
    val levels = AudioLevels()
    private val _seeks = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    override val seeks: SharedFlow<Long> = _seeks
    override val livePositionMs: Long get() = if (_state.value.loading == null) engine.positionMs else 0L
    override val livePlaying: Boolean get() = engine.isPlaying

    /** A guest of a room listens to the host's choices; buttons and media keys do nothing. */
    private val following: Boolean get() = _state.value.followingHost != null

    private var loadJob: Job? = null
    private var prefetchJob: Job? = null
    private var shuffleOrder: List<Int> = emptyList()

    /** The song being heard, for the recap history: only time with sound counts. */
    private class Listening(val track: Track, val startedAt: Long)
    @Volatile private var listening: Listening? = null
    /** Songs in a row that could not be fetched; the queue stops instead of cycling through them for ever. */
    @Volatile private var failuresInRow = 0

    private var closed = false
    private var generation = 0L
    @Volatile internal var queueVersion = 0L
        private set
    private val ticker = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        while (isActive) {
            val playing = engine.isPlaying
            _state.update { it.copy(isPlaying = playing, positionMs = if (it.loading == null) engine.positionMs else it.positionMs, durationMs = engine.durationMs.takeIf { d -> d > 0 } ?: it.durationMs) }
            delay(if (playing) 200 else 500)
        }
    }

    init {
        engine.volume = _state.value.volume
        engine.onSamples = levels::feed
        ticker.start()
    }

    @Synchronized
    fun playQueue(tracks: List<Track>, start: Int, stream: Stream? = null, expectedVersion: Long? = null) {
        if (closed || tracks.isEmpty() || following || expectedVersion != null && expectedVersion != queueVersion) return
        queueVersion++
        failuresInRow = 0
        moreJob?.cancel()
        afterMore = null
        _stream.value = stream
        _state.update { it.copy(queue = tracks, index = start.coerceIn(tracks.indices), error = null) }
        rebuildShuffle()
        startCurrent()
    }

    @Synchronized
    fun enqueue(track: Track) {
        if (closed || following) return
        val wasEmpty = _state.value.queue.isEmpty()
        _state.update { it.copy(queue = it.queue + track) }
        shuffleOrder = shuffleOrder + _state.value.queue.lastIndex
        if (wasEmpty) playAt(0)
    }

    @Synchronized
    override fun playNext(track: Track) {
        if (closed || following) return
        val s = _state.value
        if (s.queue.isEmpty()) return enqueue(track)
        val insertAt = s.index + 1
        _state.update { it.copy(queue = it.queue.toMutableList().apply { add(insertAt, track) }) }
        // With shuffle on, "next" still means next: the order moves up past the new song, which goes
        // right after the current one, instead of being shuffled in somewhere.
        val shifted = shuffleOrder.map { if (it >= insertAt) it + 1 else it }.toMutableList()
        shifted.add(shifted.indexOf(s.index) + 1, insertAt)
        shuffleOrder = shifted
    }

    @Synchronized
    fun removeAt(position: Int) {
        val s = _state.value
        if (closed || following || position !in s.queue.indices || position == s.index) return
        _state.update { it.copy(queue = it.queue.filterIndexed { i, _ -> i != position }, index = if (position < it.index) it.index - 1 else it.index) }
        shuffleOrder = shuffleOrder.filterNot { it == position }.map { if (it > position) it - 1 else it }
    }

    @Synchronized
    internal fun cancelTopUp(source: Stream) {
        if (source !== _stream.value) return
        moreJob?.cancel()
        afterMore = null
    }

    /** A rejection can arrive after a manual skip or a switch to an unrelated queue. */
    @Synchronized
    internal fun reject(source: Stream, track: Track) {
        if (closed || following || source !== _stream.value) return
        val s = _state.value
        val ahead = if (s.shuffle) shuffleOrder.drop(shuffleOrder.indexOf(s.index) + 1) else s.queue.indices.drop(s.index + 1)
        ahead.filterNot { source.accepts(s.queue[it]) }.sortedDescending().forEach(::removeAt)
        if (s.current === track) {
            if (neighbour(+1) == null) stopCurrent()
            step(+1, userAction = true)
        }
    }

    @Synchronized
    fun playAt(position: Int) {
        if (closed || following || position !in _state.value.queue.indices) return
        queueVersion++
        _state.update { it.copy(index = position, error = null) }
        startCurrent()
    }

    @Synchronized
    fun togglePlay() {
        val s = _state.value
        when {
            following || s.current == null -> Unit
            s.loading != null -> Unit
            engine.isPlaying -> engine.pause()
            s.error == null && engine.durationMs > 0 && s.positionMs < s.durationMs - 500 -> engine.resume()
            else -> startCurrent()
        }
        _state.update { it.copy(isPlaying = engine.isPlaying) }
    }

    @Synchronized
    fun next() {
        if (!following) step(+1, userAction = true)
    }

    @Synchronized
    fun previous() {
        if (following) return
        if (engine.positionMs > 3_000) seekTo(0) else step(-1, userAction = true)
    }

    fun seekTo(ms: Long) {
        if (following) return
        engine.seek(ms)
        _state.update { it.copy(positionMs = ms) }
        _seeks.tryEmit(ms)
    }

    fun setVolume(value: Float) {
        engine.volume = value.coerceIn(0f, 1f)
        _state.update { it.copy(volume = engine.volume) }
    }

    @Synchronized
    fun toggleShuffle() {
        if (following) return
        _state.update { it.copy(shuffle = !it.shuffle) }
        rebuildShuffle()
    }

    fun cycleRepeat() = _state.update {
        if (following) return@update it
        it.copy(repeat = when (it.repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        })
    }

    @Synchronized
    fun close() {
        closed = true
        ticker.cancel()
        moreJob?.cancel()
        afterMore = null
        _stream.value = null
        stopCurrent()
    }

    private fun stopCurrent() {
        generation++
        loadJob?.cancel()
        prefetchJob?.cancel()
        finishListening()
        engine.stop()
        levels.reset()
        _state.update { it.copy(loading = null, isPlaying = false, positionMs = 0) }
    }

    /** Writes the song just heard to the history, if it was heard long enough to count. */
    private fun finishListening() {
        val done = listening ?: return
        listening = null
        val heardMs = engine.heardMs
        if (heardMs < History.MIN_PLAY_MS) return
        history?.add(History.Entry(done.track.videoId, done.track.title, done.track.artists, done.track.thumbnail, done.startedAt, heardMs))
    }

    @Synchronized
    override fun upcoming(): List<Track> {
        val s = _state.value
        if (s.index !in s.queue.indices) return emptyList()
        if (!s.shuffle) return s.queue.drop(s.index + 1)
        val at = shuffleOrder.indexOf(s.index)
        return shuffleOrder.drop(at + 1).mapNotNull { s.queue.getOrNull(it) }
    }

    // ---- a guest in a Listen Together room: the room decides, these do as told ----

    @Synchronized
    override fun follow(hostName: String?) {
        if (hostName != null && !following) {
            queueVersion++
            moreJob?.cancel()
            afterMore = null
            _stream.value = null
            if (_state.value.loading != null) stopCurrent()
        }
        _state.update { it.copy(followingHost = hostName, shuffle = if (hostName != null) false else it.shuffle) }
        if (hostName != null) rebuildShuffle()
    }

    @Synchronized
    override fun roomLoad(track: Track, upcoming: List<Track>, onReady: () -> Unit, onFailed: () -> Unit) {
        queueVersion++
        moreJob?.cancel()
        afterMore = null
        _stream.value = null
        _state.update { it.copy(queue = listOf(track) + upcoming, index = 0, error = null) }
        rebuildShuffle()
        startCurrent(autoPlay = false, onReady = onReady, onFailed = onFailed)
    }

    @Synchronized
    override fun roomQueue(upcoming: List<Track>) {
        val current = _state.value.current ?: return
        _state.update { it.copy(queue = listOf(current) + upcoming, index = 0) }
        rebuildShuffle()
    }

    override fun roomSeek(positionMs: Long) {
        engine.seek(positionMs)
        _state.update { it.copy(positionMs = positionMs) }
    }

    override fun roomResume() {
        engine.resume()
        _state.update { it.copy(isPlaying = engine.isPlaying) }
    }

    override fun roomPause() {
        engine.pause()
        _state.update { it.copy(isPlaying = false) }
    }

    /** For drawing the window in tests without the network. */
    internal fun showForPreview(preview: PlayerState) = _state.update { preview }

    // ---- inside ----

    private fun rebuildShuffle() {
        val s = _state.value
        val rest = s.queue.indices.filter { it != s.index }.shuffled()
        shuffleOrder = listOfNotNull(s.index.takeIf { it >= 0 }) + rest
    }

    /** Where [direction] leads from the current song, or null at the end of the queue. */
    private fun neighbour(direction: Int): Int? {
        val s = _state.value
        if (s.queue.isEmpty()) return null
        if (s.shuffle) {
            val at = shuffleOrder.indexOf(s.index)
            val n = at + direction
            return shuffleOrder.getOrNull(n) ?: if (s.repeat == RepeatMode.ALL) shuffleOrder.getOrNull(if (direction > 0) 0 else shuffleOrder.lastIndex) else null
        }
        val n = s.index + direction
        return when {
            n in s.queue.indices -> n
            s.repeat == RepeatMode.ALL -> if (direction > 0) 0 else s.queue.lastIndex
            else -> null
        }
    }

    private fun step(direction: Int, userAction: Boolean) {
        if (!userAction && _state.value.repeat == RepeatMode.ONE) {
            startCurrent()
            return
        }
        val target = neighbour(direction)
        // The end of an endless queue: wait for its next songs instead of stopping.
        if (target == null && direction > 0 && _stream.value != null) {
            loadMore { step(direction, userAction) }
            return
        }
        if (target == null) {
            stopCurrent()
            return
        }
        _state.update { it.copy(index = target, error = null) }
        startCurrent()
    }

    /**
     * Asks the endless queue for more and adds it at the end; [then] runs once they are in. One
     * request at a time: a slow answer is not asked for twice.
     */
    private fun loadMore(then: (() -> Unit)? = null) {
        val source = _stream.value ?: return
        // The queue ran out while a request was already on its way: go on when that one answers.
        if (then != null) afterMore = then
        if (moreJob?.isActive == true) return
        moreJob = scope.launch(Dispatchers.IO) {
            val batch = runCatching { source.more() }.getOrDefault(emptyList())
            synchronized(this@PlayerController) {
                ensureActive()
                if (closed || _stream.value !== source) return@launch
                moreJob = null
                val waiting = afterMore.also { afterMore = null }
                val more = batch.filter(source::accepts)
                if (more.isEmpty()) {
                    if (waiting != null) stopCurrent()
                    return@launch
                }
                _state.update { it.copy(queue = it.queue + more) }
                shuffleOrder = shuffleOrder + (shuffleOrder.size until _state.value.queue.size)
                waiting?.invoke()
            }
        }
    }

    private fun startCurrent(autoPlay: Boolean = true, onReady: (() -> Unit)? = null, onFailed: (() -> Unit)? = null) {
        if (closed) return
        val track = _state.value.current ?: return
        afterMore = null
        stopCurrent()
        val request = generation
        if (_stream.value != null && upcoming().size < STREAM_AHEAD) loadMore()
        _state.update { it.copy(durationMs = (track.durationSec ?: 0) * 1000L, loading = 0f, error = null) }
        loadJob = scope.launch(Dispatchers.IO) {
            val file = try {
                fetch(track) { p ->
                    synchronized(this@PlayerController) {
                        if (request == generation) _state.update { it.copy(loading = p) }
                    }
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                synchronized(this@PlayerController) {
                    ensureActive()
                    if (request != generation) return@launch
                    _state.update { it.copy(loading = null, error = describe(error)) }
                    failuresInRow++
                    onFailed?.invoke()
                }
                delay(1_500)
                synchronized(this@PlayerController) {
                    if (request == generation && !following && failuresInRow < maxOf(3, _state.value.queue.size)) {
                        step(+1, userAction = true)
                    }
                }
                return@launch
            }
            synchronized(this@PlayerController) {
                ensureActive()
                if (request != generation) return@launch
                failuresInRow = 0
                listening = Listening(track, System.currentTimeMillis())
                _state.update { it.copy(loading = null) }
                engine.play(
                    file,
                    startMs = 0,
                    onEnded = {
                        scope.launch {
                            synchronized(this@PlayerController) {
                                if (request == generation && !following) step(+1, userAction = false)
                            }
                        }
                    },
                    onError = { error ->
                        synchronized(this@PlayerController) {
                            if (request == generation) _state.update { it.copy(error = describe(error), isPlaying = false) }
                        }
                    },
                    startPaused = !autoPlay,
                )
                onReady?.invoke()
                prefetchNext()
            }
        }
    }

    private fun prefetchNext() {
        val next = neighbour(+1)?.let { _state.value.queue.getOrNull(it) } ?: return
        if (AudioDownloader.cached(next.videoId) != null) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) { runCatching { fetch(next) {} } }
    }

    private companion object {
        suspend fun fetchAudio(track: Track, progress: (Float) -> Unit): File {
            AudioDownloader.cached(track.videoId)?.let { return it }
            val stream = StreamResolver.resolve(track.videoId)
            return AudioDownloader.download(track.videoId, stream) { done, total ->
                if (total != null && total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
            }
        }

        /** Songs left in an endless queue when it asks for more. */
        const val STREAM_AHEAD = 4
    }

    private fun describe(error: Throwable): String = when {
        error.message?.contains("403") == true -> Strings.errorBlocked
        error is javax.sound.sampled.LineUnavailableException || error is IllegalArgumentException && error.message?.contains("line", true) == true -> Strings.errorNoSound
        error is java.net.UnknownHostException || error is java.net.SocketTimeoutException -> Strings.errorNetwork
        else -> Strings.errorGeneric
    }
}
