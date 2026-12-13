package app.pulse.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.metrolist.music.pulse.recap.ReplayClip
import com.metrolist.music.pulse.recap.ReplayMixer
import com.metrolist.music.pulse.recap.ReplayTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private class DesktopClip(private val controller: PlayerController) : ReplayClip {
    private val engine = AudioEngine()
    @Volatile private var failed = false
    override var gain: Float
        get() = engine.volume
        set(value) { engine.volume = value * controller.state.value.volume }

    override suspend fun start(id: String) {
        val file = withContext(Dispatchers.IO) {
            AudioDownloader.cached(id) ?: AudioDownloader.download(id, StreamResolver.resolve(id)) { _, _ -> }
        }
        engine.play(file, 0, onEnded = { failed = true }, onError = { failed = true })
        while (engine.positionMs == 0L) {
            check(!failed)
            delay(40)
        }
        if (engine.durationMs > 45_000) engine.seek(minOf(30_000, engine.durationMs / 4))
    }

    override fun release() = engine.stop()
}

@Composable
fun rememberReplaySound(controller: PlayerController, together: TogetherSession): ReplayTransport? {
    val room by together.state.collectAsState()
    val state by controller.state.collectAsState()
    if (room.roomCode != null || state.loading != null) return null
    val transport = remember(controller) {
        ReplayTransport(ReplayMixer { DesktopClip(controller) }, state.isPlaying && state.volume > 0) {
            if (controller.state.value.isPlaying) controller.roomPause()
        }
    }
    DisposableEffect(transport) {
        val original = controller.state.value
        if (original.isPlaying) controller.roomPause()
        onDispose {
            transport.mixer.stop()
            val now = controller.state.value
            if (original.isPlaying && !now.isPlaying && now.current == original.current &&
                now.loading == null && together.state.value.roomCode == null
            ) controller.roomResume()
        }
    }
    LaunchedEffect(state.isPlaying) {
        if (controller.state.value.isPlaying) transport.pause()
    }
    return transport
}
