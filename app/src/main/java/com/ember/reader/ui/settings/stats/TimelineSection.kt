package com.ember.reader.ui.settings.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ember.reader.R
import com.ember.reader.core.grimmory.GrimmoryTimelineEntry
import com.ember.reader.ui.settings.components.SettingsLabel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields

@Composable
fun TimelineSection(
    stats: StatsData,
    onLoadTimeline: (year: Int, week: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val today = LocalDate.now()
    val weekFields = WeekFields.ISO
    var currentYear by remember { mutableIntStateOf(today.get(weekFields.weekBasedYear())) }
    var currentWeek by remember { mutableIntStateOf(today.get(weekFields.weekOfWeekBasedYear())) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SettingsLabel(
                text = stringResource(R.string.stats_reading_timeline),
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
            )

            IconButton(onClick = {
                val (year, week) = isoWeekShift(currentYear, currentWeek, -1)
                currentYear = year
                currentWeek = week
                onLoadTimeline(currentYear, currentWeek)
            }) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.stats_previous_week)
                )
            }

            Text(
                text = stringResource(R.string.stats_week_label, currentWeek, currentYear),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            IconButton(onClick = {
                val maxWeek = today.get(weekFields.weekOfWeekBasedYear())
                val maxYear = today.get(weekFields.weekBasedYear())
                if (currentYear < maxYear || (currentYear == maxYear && currentWeek < maxWeek)) {
                    val (year, week) = isoWeekShift(currentYear, currentWeek, 1)
                    currentYear = year
                    currentWeek = week
                    onLoadTimeline(currentYear, currentWeek)
                }
            }) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.stats_next_week)
                )
            }
        }

        val timeline = stats.timeline
        if (timeline != null && timeline.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 0.dp)
            ) {
                items(timeline) { entry ->
                    TimelineCard(entry)
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.stats_no_reading_this_week),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TimelineCard(entry: GrimmoryTimelineEntry, modifier: Modifier = Modifier) {
    StatCard(modifier = modifier.width(220.dp)) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = entry.bookTitle,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = timelineSpan(entry.startDate, entry.endDate),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = countOf(entry.totalSessions, "session"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = entry.totalDurationSeconds.formatDuration(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private val TIMELINE_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
private val TIMELINE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * The ISO week [weeks] weeks from week [week] of week-based year [year], as (year, week).
 * Years have 52 or 53 ISO weeks (2026 has 53), so this steps by date rather than by number.
 */
internal fun isoWeekShift(year: Int, week: Int, weeks: Long): Pair<Int, Int> {
    val monday = LocalDate.of(year, 1, 4)
        .with(WeekFields.ISO.weekOfWeekBasedYear(), week.toLong())
        .with(WeekFields.ISO.dayOfWeek(), 1)
        .plusWeeks(weeks)
    return monday.get(WeekFields.ISO.weekBasedYear()) to monday.get(WeekFields.ISO.weekOfWeekBasedYear())
}

/**
 * When a stretch of reading ran, from the two timestamps Grimmory gives for it: a day and
 * its hours when both fall on one day, otherwise the two days. The timestamps are local
 * date-times (the client converts Grimmory 3.6+'s instants) and are shown as written. Anything unreadable is shown as it came.
 */
internal fun timelineSpan(start: String, end: String): String {
    val from = runCatching { LocalDateTime.parse(start) }.getOrNull()
    val to = runCatching { LocalDateTime.parse(end) }.getOrNull()
    if (from == null || to == null) return "$start – $end"
    return if (from.toLocalDate() == to.toLocalDate()) {
        "${from.format(TIMELINE_DAY)} · ${from.format(TIMELINE_TIME)}–${to.format(TIMELINE_TIME)}"
    } else {
        "${from.format(TIMELINE_DAY)} – ${to.format(TIMELINE_DAY)}"
    }
}
