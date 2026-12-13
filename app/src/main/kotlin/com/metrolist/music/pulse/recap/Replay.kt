package com.metrolist.music.pulse.recap

import java.time.LocalDateTime

enum class Chapter {
    INTRO, MINUTES, SONG, MIX, ARTIST, ALBUM, TIME, MONTHS, DISCOVERY, HABITS, DETAIL, CHANGE, PORTRAIT, CARD
}

enum class ReplayLook { AURORA, RETRO, NEON, EDITORIAL, DREAM, WINTER, MONO }

enum class Habit {
    NIGHT, EARLY, EVENING, DAYLIGHT, WEEKEND, WEEKDAY, DISCOVERY, FAMILIAR,
    REPEAT, VARIETY, DAILY, STREAK, RESIDENCY, BALANCE, SNAPSHOT
}

enum class Highlight { DAY, WEEKEND, SHARE, RETURNS, SEASONS, WEEK, RANGE, GROWTH, DECLINE }

data class Evidence(val kind: Highlight, val number: Int, val songId: String? = null)
data class Portrait(val habit: Habit, val number: Int)

data class Replay(
    val look: ReplayLook,
    val portrait: Portrait,
    val detail: Evidence?,
    val change: Evidence?,
    val cues: Map<Chapter, String>,
) {
    fun chapters(artist: Boolean, album: Boolean, year: Boolean) = buildList {
        add(Chapter.INTRO)
        add(Chapter.MINUTES)
        if (Chapter.SONG in cues) add(Chapter.SONG)
        if (Chapter.MIX in cues) add(Chapter.MIX)
        if (artist) add(Chapter.ARTIST)
        if (album) add(Chapter.ALBUM)
        add(Chapter.TIME)
        if (year) add(Chapter.MONTHS)
        if (year && Chapter.DISCOVERY in cues) add(Chapter.DISCOVERY)
        add(Chapter.HABITS)
        if (detail != null) add(Chapter.DETAIL)
        if (change != null) add(Chapter.CHANGE)
        add(Chapter.PORTRAIT)
        add(Chapter.CARD)
    }
}

/** Choose evidence from the period, never from a random impression or an unrelated listener. */
fun replay(
    period: RecapPeriod,
    history: List<Play>,
    numbers: RecapNumbers,
    top: List<String>,
    songCount: Int,
    newSongs: Int,
    previousMs: Long,
    discovery: String?,
    artistSong: String?,
    albumSong: String? = null,
    now: LocalDateTime = LocalDateTime.now(),
): Replay {
    val start = period.start
    val end = period.end
    val plays = history.filter { it.ms > 0 && it.time >= start && it.time < end }
    val total = numbers.totalMs.coerceAtLeast(1)
    fun share(ms: Long) = (100.0 * ms / total).toInt()
    val weekend = share(plays.filter { it.time.dayOfWeek.value >= 6 }.sumOf { it.ms })
    val favourite = numbers.favouritePart
    val part = share(numbers.byPartOfDay.maxOrNull() ?: 0)
    val ratio = 100 * newSongs / songCount.coerceAtLeast(1)
    val lead = top.firstOrNull()
    val repeats = plays.filter { it.songId == lead }
    val days = repeats.map { it.time.toLocalDate() }.distinct().size
    val quarters = repeats.map { (it.time.monthValue - 1) / 3 }.distinct().size
    val weight = share(repeats.sumOf { it.ms })
    val span = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt()
    val seed = if (period.isYear) period.year else period.year * 12 + requireNotNull(period.month)
    val rotation = ReplayLook.entries.filterNot { it == ReplayLook.WINTER }
    val look = if (period.month == 12) ReplayLook.WINTER
        else rotation[(period.year + (period.month ?: 0)) % rotation.size]
    val candidates = buildList {
        if (plays.size < 8 || numbers.activeDays < 3) return@buildList
        if (part >= 55 && favourite != null) {
            val habit = when (favourite) {
                PartOfDay.MORNING -> Habit.EARLY
                PartOfDay.DAY -> Habit.DAYLIGHT
                PartOfDay.EVENING -> Habit.EVENING
                PartOfDay.NIGHT -> Habit.NIGHT
            }
            add(Portrait(habit, part))
        }
        if (weekend >= 58) add(Portrait(Habit.WEEKEND, weekend))
        if (weekend <= 8 && numbers.activeDays >= 8) add(Portrait(Habit.WEEKDAY, 100 - weekend))
        if (songCount >= 10 && ratio >= 70) add(Portrait(Habit.DISCOVERY, ratio))
        if (songCount >= 10 && ratio <= 15) add(Portrait(Habit.FAMILIAR, 100 - ratio))
        if (weight >= 30 && repeats.size >= 4) add(Portrait(Habit.REPEAT, weight))
        if (songCount >= 20 && songCount >= plays.size * .8) add(Portrait(Habit.VARIETY, songCount))
        if (numbers.activeDays >= span * .8) add(Portrait(Habit.DAILY, numbers.activeDays))
        if (numbers.longestStreak >= 7) add(Portrait(Habit.STREAK, numbers.longestStreak))
        if (days >= 6) add(Portrait(Habit.RESIDENCY, days))
        if (numbers.byPartOfDay.all { share(it) >= 15 }) add(Portrait(Habit.BALANCE, part))
    }
    val portrait = candidates.getOrNull(seed % candidates.size.coerceAtLeast(1))
        ?: Portrait(Habit.SNAPSHOT, numbers.activeDays)

    val weeklyPeak = repeats.groupingBy {
        it.time.toLocalDate().minusDays(it.time.dayOfWeek.value - 1L)
    }.eachCount().values.maxOrNull() ?: 0
    val facts = buildList {
        if (numbers.activeDays < 2) return@buildList
        if (period.isYear && quarters == 4) add(Evidence(Highlight.SEASONS, quarters, lead))
        if (weeklyPeak >= 4) add(Evidence(Highlight.WEEK, weeklyPeak, lead))
        if (days >= 3 && portrait.habit != Habit.RESIDENCY) add(Evidence(Highlight.RETURNS, days, lead))
        if (weight in 5..99 && portrait.habit != Habit.REPEAT) add(Evidence(Highlight.SHARE, weight, lead))
        if (weekend in 1..99 && portrait.habit !in listOf(Habit.WEEKEND, Habit.WEEKDAY)) add(Evidence(Highlight.WEEKEND, weekend))
        if (numbers.busiestDayMs >= total / 10) add(Evidence(Highlight.DAY, share(numbers.busiestDayMs)))
        if (songCount > 1) {
            val average = plays.groupBy { it.time.toLocalDate() }.values
                .map { day -> day.distinctBy { it.songId }.size }.average()
            add(Evidence(Highlight.RANGE, kotlin.math.round(average).toInt()))
        }
    }
    val detail = facts.firstOrNull { it.kind == Highlight.SEASONS } ?: facts.getOrNull(seed % facts.size.coerceAtLeast(1))
    val delta = kotlin.math.round((total.toDouble() / previousMs.coerceAtLeast(1) - 1) * 100).toInt()
    val change = if (now >= end && previousMs >= 30 * 60_000L && kotlin.math.abs(delta) in 5..999) {
        Evidence(if (delta > 0) Highlight.GROWTH else Highlight.DECLINE, kotlin.math.abs(delta))
    } else null

    fun best(filter: (Play) -> Boolean) = plays.asSequence().filter(filter).filter { it.songId.isNotBlank() }
        .groupingBy { it.songId }.fold(0L) { ms, play -> ms + play.ms }.maxByOrNull { it.value }?.key
    val cues = buildMap {
        if (lead == null) return@buildMap
        Chapter.entries.forEach { put(it, top[it.ordinal % top.size]) }
        put(Chapter.SONG, lead)
        put(Chapter.CARD, lead)
        if (top.size < 2) remove(Chapter.MIX)
        if (discovery == null) remove(Chapter.DISCOVERY) else {
            put(Chapter.DISCOVERY, discovery)
            put(Chapter.HABITS, discovery)
        }
        artistSong?.let { put(Chapter.ARTIST, it) }
        albumSong?.let { put(Chapter.ALBUM, it) }
        best { RecapCalculator.partOf(it.time) == favourite }?.let { put(Chapter.TIME, it) }
        val month = numbers.busiestMonth
        if (month != null) best { it.time.monthValue == month }?.let { put(Chapter.MONTHS, it) }
        val detailSong = when (detail?.kind) {
            Highlight.DAY -> best { it.time.toLocalDate() == numbers.busiestDay }
            Highlight.WEEKEND -> best { it.time.dayOfWeek.value >= 6 }
            else -> detail?.songId
        }
        detailSong?.let { put(Chapter.DETAIL, it) }
    }
    return Replay(look, portrait, detail, change, cues)
}
