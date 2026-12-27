/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.db

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.music.db.entities.Playlist
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.db.entities.PlaylistSongMap
import com.metrolist.music.db.entities.SongEntity
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.ui.menu.preparePlaylistAddition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AddSongsToPlaylistTest {
    private lateinit var database: InternalDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `bulk add is safe when called from main thread`() =
        runBlocking {
            val playlist =
                PlaylistEntity(
                    id = "playlist",
                    name = "Playlist",
                    bookmarkedAt = LocalDateTime.of(2026, 1, 1, 0, 0),
                )
            withContext(Dispatchers.IO) {
                database.dao.insert(playlist)
                database.dao.insert(SongEntity(id = "song", title = "Song"))
            }

            assertTrue(Looper.getMainLooper().isCurrentThread)
            database.dao.addSongsToPlaylist(
                Playlist(playlist, 0, emptyList()),
                listOf("song" to null),
            )

            assertEquals(listOf("song"), database.dao.playlistSongIds("playlist"))
        }

    @Test
    fun `append inserts after sparse playlist positions`() =
        runBlocking {
            val playlist =
                PlaylistEntity(
                    id = "playlist",
                    name = "Playlist",
                    bookmarkedAt = LocalDateTime.of(2026, 1, 1, 0, 0),
                )
            withContext(Dispatchers.IO) {
                database.dao.insert(playlist)
                listOf("first", "last", "new").forEach {
                    database.dao.insert(SongEntity(id = it, title = it))
                }
                database.dao.insert(PlaylistSongMap(playlistId = playlist.id, songId = "first", position = 0))
                database.dao.insert(PlaylistSongMap(playlistId = playlist.id, songId = "last", position = 5))
            }

            database.dao.addSongsToPlaylist(
                Playlist(playlist, 2, emptyList()),
                listOf("new" to null),
            )

            assertEquals(listOf("first", "last", "new"), database.dao.playlistSongIds(playlist.id))
        }

    @Test
    fun `bulk add participates in an outer suspending transaction`() =
        runBlocking {
            val playlist =
                PlaylistEntity(
                    id = "playlist",
                    name = "Playlist",
                    bookmarkedAt = LocalDateTime.of(2026, 1, 1, 0, 0),
                )
            withContext(Dispatchers.IO) {
                database.dao.insert(playlist)
                database.dao.insert(SongEntity(id = "song", title = "Song"))
            }

            val result =
                runCatching {
                    MusicDatabase(database).withTransaction {
                        addSongsToPlaylist(
                            Playlist(playlist, 0, emptyList()),
                            listOf("song" to null),
                        )
                        error("roll back")
                    }
                }

            assertTrue(result.isFailure)
            assertEquals(emptyList<String>(), database.dao.playlistSongIds("playlist"))
        }

    @Test
    fun `remove reverse selection by row id preserves remaining duplicate and positions`() =
        runBlocking {
            val dao = database.dao
            val playlist = PlaylistEntity.local("Playlist")
            val ids = listOf("A", "B", "C", "B", "E")
            withContext(Dispatchers.IO) {
                dao.insert(playlist)
                ids.distinct().forEach { dao.insert(SongEntity(id = it, title = it)) }
                dao.addSongsToPlaylist(Playlist(playlist, 0, emptyList()), ids.mapIndexed { i, id -> id to "set$i" })

                val before = dao.playlistSongMaps(playlist.id, 0)
                val removed = dao.removePlaylistSongs(playlist.id, setOf(before[3].id, before[0].id))
                assertEquals(listOf("set0", "set3"), removed.map { it.setVideoId })
                val after = dao.playlistSongMaps(playlist.id, 0)
                assertEquals(listOf("B", "C", "E"), after.map { it.songId })
                assertEquals(listOf("set1", "set2", "set4"), after.map { it.setVideoId })
                assertEquals(listOf(0, 1, 2), after.map { it.position })
                assertEquals(3, dao.nextPlaylistSongPosition(playlist.id))
                assertTrue(dao.removePlaylistSongs(playlist.id, setOf(before[3].id)).isEmpty())
            }
        }

    @Test
    fun `bulk likes insert unknown songs and preserve existing download and stats`() =
        runBlocking {
            val dao = database.dao
            val cached = SongEntity(id = "A", title = "Custom", totalPlayTime = 5000L, isDownloaded = true, explicit = true)
            withContext(Dispatchers.IO) { dao.insert(cached) }
            val selection = listOf("A", "B", "A").map { MediaMetadata(it, "Remote", emptyList(), 42) }
            val changed = dao.updateSelection(selection) { it.toggleLike(syncToYouTube = false) }
            assertEquals(listOf("A", "B"), changed.map { it.id })
            val stored = checkNotNull(dao.songEntity("A"))
            assertTrue(stored.liked)
            assertNotNull(stored.likedDate)
            assertNotNull(stored.inLibrary)
            assertEquals(cached, stored.copy(liked = false, likedDate = null, inLibrary = null))
            assertTrue(dao.songEntity("B")?.liked == true)
            assertTrue(dao.updateSelection(selection) { it.withLibraryMembership(true) }.isEmpty())
        }

    @Test
    fun `concurrent saves and rebookmark keep one playlist with both occurrences`() =
        runBlocking {
            val dao = database.dao
            val item = PlaylistItem("PL", "Online", null, "2 songs", null, null, null, null)
            val songs = listOf("first", "second").map { MediaMetadata("A", "A", emptyList(), 42, setVideoId = it) }
            val saves = List(2) { async(Dispatchers.IO) { dao.setOnlinePlaylistBookmark(item, true, songs) } }
            assertEquals(1, saves.awaitAll().count { it })
            val saved = dao.playlistEntitiesByNameAsc().single()
            assertNotNull(saved.bookmarkedAt)
            assertEquals(2, saved.remoteSongCount)
            assertTrue(dao.setOnlinePlaylistBookmark(item, false, emptyList()))
            assertTrue(dao.bookmarkedPlaylistBrowseIds().isEmpty())
            assertTrue(dao.setOnlinePlaylistBookmark(item.copy(title = "Updated"), true, songs))
            val restored = dao.playlistEntitiesByNameAsc().single()
            assertEquals(saved.id, restored.id)
            assertEquals("Updated", restored.name)
            assertNotNull(restored.bookmarkedAt)
            withContext(Dispatchers.IO) {
                val rows = dao.playlistSongMaps(saved.id, 0)
                assertEquals(listOf("A", "A"), rows.map { it.songId })
                assertEquals(listOf("first", "second"), rows.map { it.setVideoId })
            }
        }

    @Test
    fun `bookmark and contents roll back together on failure`() =
        runBlocking {
            val item = PlaylistItem("PL", "Online", null, "1 song", null, null, null, null)
            val result = runCatching {
                MusicDatabase(database).withTransaction {
                    setOnlinePlaylistBookmark(item, true, listOf(MediaMetadata("A", "A", emptyList(), 42)))
                    error("roll back")
                }
            }
            assertEquals("roll back", result.exceptionOrNull()?.message)
            assertTrue(database.dao.playlistEntitiesByNameAsc().isEmpty())
            assertEquals(null, database.dao.songEntity("A"))
        }

    @Test
    fun `missing input differs from all songs already present`() =
        runBlocking {
            val dao = database.dao
            val playlist = Playlist(PlaylistEntity.local("Target"), 0, emptyList())
            withContext(Dispatchers.IO) {
                dao.insert(playlist.playlist)
                dao.insert(SongEntity(id = "A", title = "A"))
                dao.addSongsToPlaylist(playlist, listOf("A" to null))
            }
            assertEquals(null, dao.preparePlaylistAddition(playlist, emptyList()))
            val duplicates = checkNotNull(dao.preparePlaylistAddition(playlist, listOf("A")))
            assertEquals(1, duplicates.duplicateCount)
            assertTrue(duplicates.newIds.isEmpty())
            assertEquals(listOf("A"), duplicates.ids)
            assertEquals(listOf("A"), dao.playlistSongIds(playlist.id))
        }

    @Test
    fun `a stale library page cannot restore an unsaved playlist or remove a new bookmark`() =
        runBlocking {
            val dao = database.dao
            val remote = PlaylistItem("PL", "Online", null, "1 song", null, null, null, null)
            val id = checkNotNull(dao.applyPlaylistBookmarkSnapshot(null, remote))
            val saved = checkNotNull(dao.playlistEntityByBrowseId("PL"))
            assertTrue(dao.setOnlinePlaylistBookmark(remote, false, emptyList()))
            assertEquals(null, dao.applyPlaylistBookmarkSnapshot(saved, remote))
            val unsaved = checkNotNull(dao.playlistEntityByBrowseId("PL"))
            assertEquals(null, unsaved.bookmarkedAt)
            assertTrue(dao.setOnlinePlaylistBookmark(remote, true, emptyList()))
            dao.applyPlaylistBookmarkSnapshot(unsaved, null)
            val restored = dao.playlistEntitiesByNameAsc().single()
            assertEquals(id, restored.id)
            assertNotNull(restored.bookmarkedAt)
            dao.applyPlaylistBookmarkSnapshot(restored, null)
            assertTrue(dao.bookmarkedPlaylistBrowseIds().isEmpty())
        }

    @Test
    fun `a playlist created during a refresh is not inserted twice`() =
        runBlocking {
            val dao = database.dao
            val remote = PlaylistItem("PL", "Server", null, "1 song", null, null, null, null)
            assertTrue(dao.setOnlinePlaylistBookmark(remote.copy(title = "Local"), true, emptyList()))
            assertEquals(null, dao.applyPlaylistBookmarkSnapshot(null, remote))
            val current = dao.playlistEntitiesByNameAsc().single()
            assertEquals("Local", current.name)
            assertEquals(current.id, dao.applyPlaylistBookmarkSnapshot(current, remote))
            assertEquals("Server", dao.playlistEntitiesByNameAsc().single().name)
        }
}
