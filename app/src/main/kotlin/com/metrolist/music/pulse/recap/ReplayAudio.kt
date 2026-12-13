package com.metrolist.music.pulse.recap

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

interface ReplayClip {
    var gain: Float
    suspend fun start(id: String)
    fun release()
}

/** One active clip and, only during a transition, a second one. Called on the UI thread. */
class ReplayMixer(private val create: () -> ReplayClip) {
    private var active: ReplayClip? = null
    private var pending: ReplayClip? = null
    private var current: String? = null
    private var transition: Job? = null

    suspend fun transition(id: String): Boolean {
        cancelPending()
        if (id == current) return true
        val next = try {
            create()
        } catch (_: Exception) {
            return false
        }
        val job = currentCoroutineContext().job
        transition = job
        pending = next
        val old = active
        try {
            next.gain = 0f
            if (withTimeoutOrNull(15_000) { next.start(id) } == null) return false
            for (step in 1..16) {
                val fraction = step / 16f
                next.gain = fraction
                old?.gain = 1f - fraction
                delay(35)
            }
            old?.release()
            active = next
            pending = null
            current = id
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        } finally {
            if (transition === job) transition = null
            if (pending === next) {
                pending = null
                next.release()
                old?.gain = 1f
            }
        }
    }

    private fun cancelPending() {
        val job = transition ?: return
        transition = null
        val clip = pending
        pending = null
        job.cancel()
        clip?.release()
        active?.gain = 1f
    }

    fun stop() {
        cancelPending()
        active?.release()
        active = null
        current = null
    }
}
