package com.metrolist.music.playback

import com.metrolist.music.extensions.toMediaItem
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.playback.queues.Queue
import com.metrolist.music.playback.queues.forQueueAddition
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class QueueStatusFilterTest {
    private fun item(id: String, explicit: Boolean = false, video: Boolean = false) =
        MediaMetadata(
            id = id, title = id, artists = emptyList(), duration = 0, explicit = explicit,
            musicVideoType = if (video) "MUSIC_VIDEO_TYPE_OMV" else null,
        ).toMediaItem()

    private val items = listOf(item("a", explicit = true), item("b"), item("c", explicit = true), item("d"))

    @Test
    fun `filtering keeps the selected song as the start item`() {
        val status = Queue.Status(null, items, mediaItemIndex = 3, position = 500L).filterExplicit()

        assertEquals(listOf("b", "d"), status.items.map { it.mediaId })
        assertEquals("d", status.items[status.mediaItemIndex].mediaId)
        assertEquals(500L, status.position)
    }

    @Test
    fun `filtered start song falls through to the next kept song`() {
        val status = Queue.Status(null, items, mediaItemIndex = 2, position = 500L).filterExplicit()

        assertEquals("d", status.items[status.mediaItemIndex].mediaId)
        assertEquals(0L, status.position)
    }

    @Test
    fun `album selection refers to the original list even after hiding earlier tracks`() {
        val album = listOf(item("a", explicit = true), item("b"), item("clip", video = true), item("d"))
        val selected = album.last()
        val status = Queue.Status(null, album, album.indexOf(selected), position = 500L)
            .filterExplicit().filterVideoSongs(true)
        assertEquals(1, status.mediaItemIndex)
        assertEquals("d", status.items[status.mediaItemIndex].mediaId)
        assertEquals(500L, status.position)
    }

    @Test
    fun `a missing preload does not replace the first returned item`() {
        val status = Queue.Status(null, items, mediaItemIndex = 0).filterExplicit()
        assertEquals(-1, status.preloadIndex("a"))
        assertEquals(1, status.preloadIndex("d"))
        assertEquals(0, status.preloadIndex("b"))
        assertEquals(-1, Queue.Status(null, emptyList(), -1).preloadIndex("missing"))
    }

    @Test
    fun `adding multiple songs respects both filters and the duplicate preference`() {
        val batch = items + item("d") + item("video", video = true)
        assertEquals(listOf("d"), batch.forQueueAddition(true, true, true, "b").map { it.mediaId })
        assertEquals(listOf("b", "d", "d"), batch.forQueueAddition(true, true, false, "b").map { it.mediaId })
        assertEquals(listOf("b", "d"), batch.forQueueAddition(true, true, true, null).map { it.mediaId })
        assertEquals(batch, batch.forQueueAddition(false, false, false, null))
    }

    @Test
    fun `all hidden items leave an empty queue with no stale position`() {
        val hidden = listOf(item("a", explicit = true), item("v", video = true))
        val status = Queue.Status(null, hidden, 1, 200L).filterExplicit().filterVideoSongs(true)
        assertEquals(0, status.items.size)
        assertEquals(0, status.mediaItemIndex)
        assertEquals(0L, status.position)
    }
}
