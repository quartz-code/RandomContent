package com.metrolist.music.playback

import kotlinx.coroutines.Job

/** Main-thread ownership of asynchronous queue work, including uncooperative network calls. */
internal class QueueRequests {
    var generation = 0L
        private set
    var initial: Job? = null
    var page: Job? = null
    private var restored = -1L
    val isRestored get() = generation == restored

    fun replace(restoring: Boolean = false) {
        generation++
        if (restoring) restored = generation
        initial?.cancel()
        page?.cancel()
    }
}
