package com.metrolist.music.db

import com.metrolist.innertube.models.SongItem
import com.metrolist.music.db.entities.Playlist
import com.metrolist.music.db.entities.PlaylistEntity
import com.metrolist.music.ui.menu.PlaylistAddition
import com.metrolist.music.viewmodels.playlistRowId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistEditsTest {
    @Test
    fun localImportsAreVisibleInTheLibrary() {
        assertNotNull(PlaylistEntity.local("Imported").bookmarkedAt)
    }

    @Test
    fun repeatingTheSameServerSnapshotDoesNotToggleTheBookmark() {
        val playlist = PlaylistEntity(name = "Online", browseId = "PL")
        val saved = playlist.withBookmark(true)
        assertNotNull(saved.bookmarkedAt)
        assertEquals(saved, saved.withBookmark(true))
        val removed = saved.withBookmark(false)
        assertNull(removed.bookmarkedAt)
        assertEquals(removed, removed.withBookmark(false))
        assertNotNull(removed.withBookmark(true).bookmarkedAt)
    }

    @Test
    fun skipDuplicatesKeepsOnlyFirstNewOccurrencesInSelectionOrder() {
        val playlist = Playlist(PlaylistEntity.local("Local"), 2, emptyList())
        val ids = listOf("B", "A", "A", "C", "B", "D")
        val addition = PlaylistAddition(playlist, ids, listOf("A", "A"))
        assertEquals(listOf("B", "C", "D"), addition.newIds)
        assertEquals(3, addition.duplicateCount)
        assertEquals(ids, addition.ids)
    }

    @Test
    fun skipDuplicatesAlsoWorksOnAnEmptyPlaylist() {
        val playlist = Playlist(PlaylistEntity.local("Local"), 0, emptyList())
        val addition = PlaylistAddition(playlist, listOf("A", "A", "B"), emptyList())
        assertEquals(listOf("A", "B"), addition.newIds)
        assertEquals(1, addition.duplicateCount)
    }

    @Test
    fun repeatedPageKeepsDistinctOccurrencesOfOneTrack() {
        val first = SongItem("A", "Song", emptyList(), thumbnail = "", setVideoId = "one")
        val second = first.copy(setVideoId = "two")
        val songs = listOf(first, second, first).distinctBy { it.playlistRowId }
        assertEquals(listOf(first, second), songs)
        assertEquals(listOf(second), songs.filter { it.playlistRowId == second.playlistRowId })
    }
}
