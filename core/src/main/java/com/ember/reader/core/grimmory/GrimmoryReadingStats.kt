package com.ember.reader.core.grimmory

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/*
 * `GET /api/v1/stats/reading/...` (Grimmory 3.6.0+), which replaces the deprecated
 * `/user-stats`, and its conversion into the models the stats screen was written against.
 *
 * Every call takes `tz` (an IANA zone; the server defaults to UTC). Weekdays are ISO,
 * 1 = Monday. Unlike `/user-stats`, audiobook listening counts.
 */

@Serializable
internal data class StatsDays(
    val rows: List<StatsDayCount> = emptyList(),
    val streaks: StatsStreaks = StatsStreaks(),
)

/** A day with reading sessions: [day] is `YYYY-MM-DD` in the zone asked for. */
@Serializable
internal data class StatsDayCount(val day: String, val sessions: Long = 0)

/** All time, whatever year was asked for. [current] also counts a run that ended yesterday. */
@Serializable
internal data class StatsStreaks(val current: Int = 0, val longest: Int = 0, val readingDays: Int = 0)

@Serializable
internal data class StatsSlots(
    val rows: List<StatsSlot> = emptyList(),
    /** How many of each weekday the period covers, Monday first. */
    val days: List<Long> = emptyList(),
)

/** Reading time in one hour of one weekday ([weekday] ISO, 1 = Monday). */
@Serializable
internal data class StatsSlot(val weekday: Int, val hour: Int, val seconds: Long = 0)

@Serializable
internal data class StatsWeek(
    val rows: List<StatsWeekSession> = emptyList(),
    /** More than the server's cap (200) of sessions overlapped the week. */
    val truncated: Boolean = false,
)

/** One reading session; [start] and [end] are instants (`…Z`). */
@Serializable
internal data class StatsWeekSession(
    val bookId: Long,
    val title: String? = null,
    val format: String? = null,
    val start: String,
    val end: String,
)

@Serializable
internal data class StatsDistribution(val rows: List<StatsCount> = emptyList())

/** [value] is a status name, a rating number, or null; [books] how many books have it. */
@Serializable
internal data class StatsCount(val value: JsonElement? = null, val books: Long = 0)

@Serializable
internal data class StatsRows<T>(val rows: List<T> = emptyList())

@Serializable
internal data class StatsGenreTime(val genre: String, val seconds: Long = 0)

/** Days the old `last52Weeks` covered: today and the 364 before it. */
private const val STREAK_WINDOW_DAYS = 365L

/**
 * The streak card from two years of `days` ([thisYear] and [lastYear]): the numbers, and
 * `last52Weeks` rebuilt as the old endpoint sent it, oldest first, ending [today].
 */
internal fun streakOf(thisYear: StatsDays, lastYear: StatsDays, today: LocalDate): GrimmoryStreakResponse {
    val active = (thisYear.rows + lastYear.rows).filter { it.sessions > 0 }.map { it.day }.toSet()
    val first = today.minusDays(STREAK_WINDOW_DAYS - 1)
    return GrimmoryStreakResponse(
        currentStreak = thisYear.streaks.current,
        longestStreak = thisYear.streaks.longest,
        totalReadingDays = thisYear.streaks.readingDays,
        last52Weeks = (0 until STREAK_WINDOW_DAYS).map { offset ->
            val date = first.plusDays(offset).toString()
            GrimmoryStreakDay(date = date, active = date in active)
        },
    )
}

/** Reading time per hour of the day, every hour that has any. */
internal fun peakHoursOf(slots: StatsSlots): List<GrimmoryPeakHour> =
    slots.rows.groupBy { it.hour }
        .map { (hour, rows) -> GrimmoryPeakHour(hourOfDay = hour, sessionCount = 0, totalDurationSeconds = rows.sumOf { it.seconds }) }
        .sortedBy { it.hourOfDay }

/**
 * Reading time per weekday. [GrimmoryFavoriteDay.dayOfWeek] keeps the old endpoint's
 * Sunday-first numbering (1 = Sunday), which the stats screen orders by.
 */
internal fun favoriteDaysOf(slots: StatsSlots, locale: Locale = Locale.getDefault()): List<GrimmoryFavoriteDay> =
    slots.rows.groupBy { it.weekday }
        .filterKeys { it in 1..7 }
        .map { (weekday, rows) ->
            GrimmoryFavoriteDay(
                dayOfWeek = sundayFirst(weekday),
                dayName = DayOfWeek.of(weekday).getDisplayName(TextStyle.FULL, locale),
                sessionCount = 0,
                totalDurationSeconds = rows.sumOf { it.seconds },
            )
        }
        .sortedBy { it.dayOfWeek }

/**
 * The weekday-by-time grid. The new API has no single sessions, so each slot becomes one
 * point in the middle of its hour carrying the slot's minutes: the screen sums minutes per
 * weekday and 4-hour bucket, which gives the same grid.
 */
internal fun sessionScatterOf(slots: StatsSlots): List<GrimmorySessionScatter> =
    slots.rows.filter { it.weekday in 1..7 && it.seconds > 0 }.map { slot ->
        GrimmorySessionScatter(
            hourOfDay = slot.hour + 0.5,
            durationMinutes = slot.seconds / 60.0,
            dayOfWeek = sundayFirst(slot.weekday),
        )
    }

/**
 * The week's sessions as timeline entries. Times are given as local date-times in [zone]
 * (the old endpoint sent zone-less ones), and the duration is end minus start: the new API
 * doesn't send the recorded duration, so a paused session counts its pause.
 */
internal fun timelineOf(week: StatsWeek, zone: ZoneId): List<GrimmoryTimelineEntry> =
    week.rows.mapNotNull { session ->
        val start = parseInstant(session.start) ?: return@mapNotNull null
        val end = parseInstant(session.end) ?: return@mapNotNull null
        GrimmoryTimelineEntry(
            bookId = session.bookId,
            bookTitle = session.title.orEmpty(),
            bookType = session.format.orEmpty(),
            startDate = start.atZone(zone).toLocalDateTime().toString(),
            endDate = end.atZone(zone).toLocalDateTime().toString(),
            totalSessions = 1,
            totalDurationSeconds = Duration.between(start, end).seconds.coerceAtLeast(0),
        )
    }

/**
 * How many books have each read status. Only the status counts exist in the new API; the
 * rating and progress distributions are left empty (the stats screen doesn't show them).
 */
internal fun distributionsOf(status: StatsDistribution): GrimmoryBookDistributions =
    GrimmoryBookDistributions(
        ratingDistribution = emptyList(),
        progressDistribution = emptyList(),
        statusDistribution = status.rows.mapNotNull { row ->
            val name = (row.value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            GrimmoryStatusEntry(status = name, count = row.books.toInt())
        },
    )

/** Reading time per genre. The new API has no book or session counts per genre. */
internal fun genresOf(genres: StatsRows<StatsGenreTime>): List<GrimmoryGenreStat> =
    genres.rows.map {
        GrimmoryGenreStat(
            genre = it.genre,
            bookCount = null,
            totalSessions = 0,
            totalDurationSeconds = it.seconds,
            averageSessionsPerBook = 0.0,
        )
    }

/** ISO weekday (1 = Monday) to the old endpoints' numbering (1 = Sunday). */
private fun sundayFirst(isoWeekday: Int): Int = isoWeekday % 7 + 1

private fun parseInstant(value: String): Instant? = runCatching { Instant.parse(value) }.getOrNull()
