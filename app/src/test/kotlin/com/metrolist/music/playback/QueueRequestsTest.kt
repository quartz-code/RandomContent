package com.metrolist.music.playback

import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class QueueRequestsTest {
    @Test fun replacementInvalidatesLateResultsAndDelayedSeek() {
        val requests = QueueRequests()
        requests.replace(restoring = true)
        val old = requests.generation
        requests.initial = Job()
        requests.page = Job()
        assertTrue(requests.isRestored)
        requests.replace()
        assertNotEquals(old, requests.generation)
        assertTrue(requests.initial!!.isCancelled)
        assertTrue(requests.page!!.isCancelled)
        assertFalse(requests.isRestored)
    }
}
