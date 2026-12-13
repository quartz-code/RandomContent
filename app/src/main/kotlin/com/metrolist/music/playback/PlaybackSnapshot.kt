package com.metrolist.music.playback

import com.metrolist.music.models.PersistPlayerState
import java.io.File
import java.io.ObjectOutputStream
import java.io.Serializable
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Only replace a readable snapshot after the entire new object has been serialized. */
internal fun File.saveSnapshot(value: Serializable) {
    val part = File(parentFile, "$name.tmp")
    try {
        ObjectOutputStream(part.outputStream().buffered()).use { it.writeObject(value) }
        Files.move(part.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        part.delete()
    }
}

internal fun PersistPlayerState.resumePosition(queueSavedAt: Long, index: Int, fallback: Long): Long =
    if (timestamp > queueSavedAt && index >= 0 && currentMediaItemIndex == index && currentPosition >= 0) {
        currentPosition
    } else fallback
