package com.metrolist.music.playback

import com.metrolist.music.models.PersistPlayerState
import java.io.NotSerializableException
import java.io.ObjectInputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlaybackSnapshotTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun interruptedSaveKeepsLastCompleteSnapshot() {
        val file = folder.newFile("queue")
        file.saveSnapshot("old")
        file.saveSnapshot("current")
        assertThrows(NotSerializableException::class.java) {
            file.saveSnapshot(arrayListOf("first", Any()))
        }
        assertEquals("current", ObjectInputStream(file.inputStream()).use { it.readObject() })
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
    }

    @Test
    fun onlyNewerMatchingPlaybackProgressOverridesQueue() {
        val state = PersistPlayerState(true, 0, false, 1f, 9000L, 2, 3, 100L)
        assertEquals(9000L, state.resumePosition(99, 2, 40))
        assertEquals(40L, state.resumePosition(101, 2, 40))
        assertEquals(40L, state.resumePosition(99, 1, 40))
        assertEquals(40L, state.copy(currentPosition = -1).resumePosition(99, 2, 40))
    }
}
