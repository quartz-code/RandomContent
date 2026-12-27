package app.pulse.desktop

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.utils.completed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Pulse desktop: the signed-in account's music — liked songs and saved playlists — read with the
 * same calls the Android app's library sync makes.
 */
class LibraryModel(private val scope: CoroutineScope, private val source: Source = YouTubeLibrary) {
    data class Playlist(val id: String, val title: String, val subtitle: String?, val thumbnail: String?)

    interface Source {
        val session: Any?
        suspend fun tracks(id: String): Result<List<Track>>
        suspend fun playlists(): Result<List<Playlist>>
        suspend fun setLiked(id: String, like: Boolean): Boolean
    }

    private object YouTubeLibrary : Source {
        override val session get() = Account.info.value?.session
        override suspend fun tracks(id: String) = YouTube.playlist(id).completed().map { it.songs.map(Track::from) }
        override suspend fun playlists() = YouTube.library("FEmusic_liked_playlists").completed().map { page ->
            page.items.filterIsInstance<PlaylistItem>()
                .filterNot { it.id == "LM" || it.id == "SE" }
                .map { Playlist(it.id, it.title, it.songCountText ?: it.author?.name, it.thumbnail) }
        }
        override suspend fun setLiked(id: String, like: Boolean) = YouTube.likeVideo(id, like).isSuccess
    }

    private val _liked = MutableStateFlow<List<Track>?>(null)
    val liked: StateFlow<List<Track>?> = _liked.asStateFlow()
    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()
    private val _playlists = MutableStateFlow<List<Playlist>?>(null)
    val playlists: StateFlow<List<Playlist>?> = _playlists.asStateFlow()
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    private var revision = 0L
    private var session = source.session
    private val pending = mutableMapOf<String, Track?>()
    private var editsDuringRefresh: MutableMap<String, Track?>? = null

    fun refresh() {
        val request = ++revision
        val owner = source.session
        _failed.value = false
        if (owner == null || owner !== session) {
            session = owner
            pending.clear()
            editsDuringRefresh = null
            _liked.value = null
            _playlists.value = null
            _likedIds.value = emptySet()
            if (owner == null) return
        }
        // A slow playlist snapshot must not undo changes made while it was loading.
        val edits = pending.toMutableMap()
        editsDuringRefresh = edits
        scope.launch {
            val result = source.tracks("LM")
            if (request != revision || owner !== source.session) return@launch
            editsDuringRefresh = null
            result
                .onSuccess { page ->
                    val tracks = edits.values.filterNotNull().asReversed() + page.filterNot { it.videoId in edits }
                    _liked.value = tracks
                    _likedIds.value = tracks.map { it.videoId }.toSet()
                }
                .onFailure { _failed.value = true; _liked.update { it ?: edits.values.filterNotNull().asReversed() } }
        }
        scope.launch {
            val result = source.playlists()
            if (request != revision || owner !== source.session) return@launch
            result.onSuccess { _playlists.value = it }
                .onFailure { _failed.value = true; _playlists.update { it ?: emptyList() } }
        }
    }

    suspend fun playlistTracks(id: String) = source.tracks(id)

    /** Likes go to the account at once, as on the phone; the heart flips before the answer comes. */
    fun toggleLike(track: Track) {
        val id = track.videoId
        val owner = source.session ?: return
        // Restore publishes the session before the account details and initial refresh arrive.
        if (session == null) refresh()
        if (owner !== session || id in pending) return
        val like = id !in _likedIds.value
        pending[id] = track.takeIf { like }
        val index = _liked.value?.indexOfFirst { it.videoId == id } ?: -1
        fun applyLiked(value: Boolean) {
            editsDuringRefresh?.set(id, track.takeIf { value })
            _likedIds.update { if (value) it + id else it - id }
            _liked.update { tracks ->
                tracks?.filterNot { it.videoId == id }?.toMutableList()?.apply {
                    if (value) add(index.coerceIn(0, size), track)
                }
            }
        }
        applyLiked(like)
        scope.launch {
            if (owner !== source.session) return@launch
            val accepted = source.setLiked(id, like)
            if (owner !== source.session) return@launch
            pending.remove(id)
            if (!accepted) applyLiked(!like)
        }
    }
}
