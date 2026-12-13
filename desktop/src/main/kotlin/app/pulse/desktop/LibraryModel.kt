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
class LibraryModel(private val scope: CoroutineScope) {
    data class Playlist(val id: String, val title: String, val subtitle: String?, val thumbnail: String?)

    private val _liked = MutableStateFlow<List<Track>?>(null)
    val liked: StateFlow<List<Track>?> = _liked.asStateFlow()
    private val _likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likedIds: StateFlow<Set<String>> = _likedIds.asStateFlow()
    private val _playlists = MutableStateFlow<List<Playlist>?>(null)
    val playlists: StateFlow<List<Playlist>?> = _playlists.asStateFlow()
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    private var revision = 0L
    private val pending = mutableSetOf<String>()

    fun refresh() {
        val request = ++revision
        if (!Account.signedIn) {
            pending.clear()
            _liked.value = null
            _playlists.value = null
            _likedIds.value = emptySet()
            return
        }
        _failed.value = false
        scope.launch {
            YouTube.playlist("LM").completed()
                .onSuccess { page ->
                    if (request != revision) return@launch
                    val tracks = page.songs.map(Track::from)
                    _liked.value = tracks
                    _likedIds.value = tracks.map { it.videoId }.toSet()
                }
                .onFailure { if (request == revision) { _failed.value = true; _liked.update { it ?: emptyList() } } }
        }
        scope.launch {
            YouTube.library("FEmusic_liked_playlists").completed()
                .onSuccess { page ->
                    if (request != revision) return@launch
                    _playlists.value = page.items.filterIsInstance<PlaylistItem>()
                        .filterNot { it.id == "LM" || it.id == "SE" }
                        .map { Playlist(it.id, it.title, it.songCountText ?: it.author?.name, it.thumbnail) }
                }
                .onFailure { if (request == revision) { _failed.value = true; _playlists.update { it ?: emptyList() } } }
        }
    }

    suspend fun playlistTracks(id: String): List<Track>? =
        YouTube.playlist(id).completed().getOrNull()?.songs?.map(Track::from)

    /** Likes go to the account at once, as on the phone; the heart flips before the answer comes. */
    fun toggleLike(track: Track) {
        val id = track.videoId
        val owner = Account.info.value ?: return
        if (!pending.add(id)) return
        val like = id !in _likedIds.value
        val index = _liked.value?.indexOfFirst { it.videoId == id } ?: -1
        fun applyLiked(value: Boolean) {
            _likedIds.update { if (value) it + id else it - id }
            _liked.update { tracks ->
                tracks?.filterNot { it.videoId == id }?.toMutableList()?.apply {
                    if (value) add(index.coerceIn(0, size), track)
                }
            }
        }
        applyLiked(like)
        scope.launch {
            val result = YouTube.likeVideo(id, like)
            if (owner !== Account.info.value) return@launch
            pending.remove(id)
            applyLiked(if (result.isSuccess) like else !like)
        }
    }
}
