package com.metrolist.music.ui.screens.recap

import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.metrolist.music.LocalListenTogetherManager
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.listentogether.RoomRole
import com.metrolist.music.playback.MusicService
import com.metrolist.music.pulse.recap.ReplayClip
import com.metrolist.music.pulse.recap.ReplayMixer
import com.metrolist.music.pulse.recap.ReplayTransport
import kotlinx.coroutines.delay

private class AndroidClip(private val service: MusicService) : ReplayClip {
    private val player = ExoPlayer.Builder(service).setMediaSourceFactory(service.replaySourceFactory()).build()
    override var gain: Float
        get() = player.volume
        set(value) { player.volume = value * service.playerVolume.value * .8f }

    override suspend fun start(id: String) {
        player.setMediaItem(MediaItem.Builder().setMediaId(id).setUri(id).setCustomCacheKey(id).build())
        player.prepare()
        while (player.playbackState != Player.STATE_READY) {
            player.playerError?.let { throw it }
            delay(40)
        }
        if (player.duration > 45_000) player.seekTo(minOf(30_000, player.duration / 4))
        player.setHandleAudioBecomingNoisy(true)
        player.play()
        while (!player.isPlaying) {
            player.playerError?.let { throw it }
            delay(40)
        }
    }

    override fun release() = player.release()
}

@Composable
internal fun rememberReplaySound(): ReplayTransport? {
    val connection = LocalPlayerConnection.current ?: return null
    val role = LocalListenTogetherManager.current?.role?.collectAsStateWithLifecycle(initialValue = RoomRole.NONE)
    val casting = connection.service.castConnectionHandler?.isCasting?.collectAsStateWithLifecycle()
    val ready by connection.service.isPlayerReady.collectAsStateWithLifecycle()
    if (!ready || casting?.value == true || (role != null && role.value != RoomRole.NONE)) return null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val main = connection.player
    val transport = remember(main) {
        ReplayTransport(ReplayMixer { AndroidClip(connection.service) }, main.isPlaying && !connection.isMuted.value) {
            if (main.playWhenReady) main.pause()
        }
    }
    DisposableEffect(transport, lifecycle) {
        val item = main.currentMediaItem
        val resume = main.playWhenReady
        if (resume) main.pause()
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) transport.pause()
            }
        }
        main.addListener(listener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) transport.pause()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            main.removeListener(listener)
            transport.mixer.stop()
            if (resume && item != null && main.currentMediaItem == item && !main.playWhenReady &&
                casting?.value != true && (role == null || role.value == RoomRole.NONE)
            ) main.play()
        }
    }
    if (transport.running) {
        DisposableEffect(transport) {
            val manager = connection.service.getSystemService(AudioManager::class.java)
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setOnAudioFocusChangeListener { focus ->
                    if (focus < 0) transport.pause()
                }.build()
            if (manager?.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) transport.pause()
            onDispose { manager?.abandonAudioFocusRequest(request) }
        }
    }
    return transport
}
