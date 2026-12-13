package com.metrolist.music.pulse.recap

import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReplayTest {
    private val period = RecapPeriod(2025)
    private val plays = listOf(
        Play(period.start.plusHours(6), 600_000, "early"),
        Play(period.start.plusMonths(2).plusHours(23), 1_800_000, "night"),
        Play(period.start.plusMonths(2).plusHours(9), 600_000, "early"),
        Play(period.end, 5_000_000, "outside"),
    )
    private fun story(now: LocalDateTime = period.end) = replay(
        period, plays, RecapCalculator.numbers(plays, period), listOf("night", "early"),
        2, 1, 6_000_000, "early", "night", "early", now,
    )

    @Test
    fun cuesUseTheRelevantSubsetAndIgnoreNextYear() {
        val replay = story()
        assertEquals("night", replay.cues[Chapter.TIME])
        assertEquals("night", replay.cues[Chapter.MONTHS])
        assertEquals("early", replay.cues[Chapter.DISCOVERY])
        assertEquals("early", replay.cues[Chapter.ALBUM])
        assertEquals(Habit.SNAPSHOT, replay.portrait.habit)
        assertFalse("outside" in replay.cues.values)
        assertEquals(Evidence(Highlight.DECLINE, 50), replay.change)
        assertNull(story(period.end.minusDays(1)).change)
        assertEquals(Chapter.CARD, replay.chapters(true, true, true).last())
    }

    @Test
    fun differentMonthsRotateEvidenceWithoutRandomizingRereads() {
        fun month(m: Int): Replay {
            val p = RecapPeriod(2025, m)
            val history = List(28) { Play(p.start.plusDays(it.toLong()).plusHours(23), 180_000, "same") }
            return replay(p, history, RecapCalculator.numbers(history, p), listOf("same"), 1, 0, 0, null, null)
        }
        val months = (1..12).map(::month)
        assertEquals(month(4), month(4))
        assertTrue(months.map { it.portrait.habit }.distinct().size >= 4)
        assertTrue(months.map { it.detail?.kind }.distinct().size >= 2)
        assertEquals(ReplayLook.WINTER, months.last().look)
        assertEquals(7, months.map { it.look }.distinct().size)
        assertTrue(months.all { Chapter.MIX !in it.chapters(false, false, false) })
    }

    private class Clip : ReplayClip {
        override var gain = 0f
        var releases = 0
        val started = CompletableDeferred<Unit>()
        override suspend fun start(id: String) {
            started.complete(Unit)
            if (id == "blocked") awaitCancellation()
            if (id == "offline") error("offline")
        }
        override fun release() { releases++ }
    }

    @Test
    fun cancelledOrFailedTransitionNeverDiscardsThePlayingClip() = runBlocking {
        val clips = mutableListOf<Clip>()
        val mixer = ReplayMixer { Clip().also(clips::add) }
        assertTrue(mixer.transition("first"))
        assertTrue(mixer.transition("first"))
        assertEquals(1, clips.size)
        assertFalse(mixer.transition("offline"))
        val job = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { mixer.transition("blocked") }
        clips.last().started.await()
        assertTrue(mixer.transition("first"))
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, clips.last().releases)
        assertEquals(1f, clips.first().gain)
        assertEquals(0, clips.first().releases)
        assertTrue(mixer.transition("second"))
        assertEquals(1, clips.first().releases)
        mixer.stop()
        mixer.stop()
        assertTrue(clips.all { it.releases == 1 })
    }
}
