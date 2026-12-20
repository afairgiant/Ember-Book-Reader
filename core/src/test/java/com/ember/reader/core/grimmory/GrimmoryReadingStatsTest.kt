package com.ember.reader.core.grimmory

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GrimmoryReadingStatsTest {

    @Test
    fun `the 52-week grid is the 365 days up to today, oldest first, across the year boundary`() {
        val today = LocalDate.of(2027, 1, 2)
        val thisYear = StatsDays(
            rows = listOf(StatsDayCount("2027-01-01", 1)),
            streaks = StatsStreaks(current = 3, longest = 7, readingDays = 20),
        )
        val lastYear = StatsDays(rows = listOf(StatsDayCount("2026-12-30", 2), StatsDayCount("2026-12-31", 1)))

        val streak = streakOf(thisYear, lastYear, today)

        assertEquals(365, streak.last52Weeks.size)
        assertEquals("2026-01-03", streak.last52Weeks.first().date)
        assertEquals("2027-01-02", streak.last52Weeks.last().date)
        val active = streak.last52Weeks.filter { it.active }.map { it.date }
        assertEquals(listOf("2026-12-30", "2026-12-31", "2027-01-01"), active)
        assertEquals(3, streak.currentStreak)
        assertEquals(7, streak.longestStreak)
        assertEquals(20, streak.totalReadingDays)
    }

    private val slots = StatsSlots(
        rows = listOf(
            StatsSlot(weekday = 1, hour = 9, seconds = 600), // Monday 09:00
            StatsSlot(weekday = 1, hour = 21, seconds = 1200), // Monday 21:00
            StatsSlot(weekday = 7, hour = 9, seconds = 300), // Sunday 09:00
        ),
    )

    @Test
    fun `peak hours sum the weekdays of each hour`() {
        assertEquals(
            listOf(9 to 900L, 21 to 1200L),
            peakHoursOf(slots).map { it.hourOfDay to it.totalDurationSeconds },
        )
    }

    @Test
    fun `favourite days keep the Sunday-first numbering the screen orders by`() {
        val days = favoriteDaysOf(slots, Locale.ENGLISH)

        assertEquals(listOf(1 to "Sunday", 2 to "Monday"), days.map { it.dayOfWeek to it.dayName })
        assertEquals(listOf(300L, 1800L), days.map { it.totalDurationSeconds })
    }

    @Test
    fun `the scatter has one point per slot, in its hour, carrying its minutes`() {
        val points = sessionScatterOf(slots)

        assertEquals(3, points.size)
        val sunday = points.single { it.dayOfWeek == 1 }
        assertEquals(9.5, sunday.hourOfDay)
        assertEquals(5.0, sunday.durationMinutes)
        assertTrue(points.filter { it.dayOfWeek == 2 }.map { it.hourOfDay.toInt() / 4 }.containsAll(listOf(2, 5)))
    }

    @Test
    fun `timeline entries are local times in the zone, timed end minus start`() {
        val week = StatsWeek(
            rows = listOf(
                StatsWeekSession(bookId = 3, title = "Dracula", format = "EPUB", start = "2026-12-31T23:30:00Z", end = "2027-01-01T00:10:00Z"),
                StatsWeekSession(bookId = 4, title = null, format = null, start = "not a time", end = "2027-01-01T00:10:00Z"),
            ),
        )

        val entries = timelineOf(week, ZoneId.of("America/New_York"))

        val entry = entries.single()
        assertEquals("2026-12-31T18:30", entry.startDate)
        assertEquals("2026-12-31T19:10", entry.endDate)
        assertEquals(40 * 60L, entry.totalDurationSeconds)
        assertEquals("EPUB", entry.bookType)
        assertEquals(1, entry.totalSessions)
    }

    @Test
    fun `status distribution keeps the named statuses and drops values that aren't names`() {
        val distributions = distributionsOf(
            StatsDistribution(
                rows = listOf(
                    StatsCount(JsonPrimitive("READING"), 3),
                    StatsCount(JsonPrimitive(5), 1),
                    StatsCount(JsonNull, 2),
                ),
            ),
        )

        assertEquals(listOf("READING" to 3), distributions.statusDistribution.map { it.status to it.count })
        assertTrue(distributions.ratingDistribution.isEmpty())
    }

    @Test
    fun `genres carry time only`() {
        val genre = genresOf(StatsRows(listOf(StatsGenreTime("Horror", 3600)))).single()

        assertEquals(3600L, genre.totalDurationSeconds)
        assertNull(genre.bookCount)
        assertFalse(genre.genre.isBlank())
    }
}
