# PR 2: stats off `/api/v1/user-stats/*`

Branch: `refactor/grimmory-stats-v2`
Depends on: PR 1 (`GrimmoryEndpointFallback`). If PR 2 lands first, move the helper into this PR.
Mapping reference: [README.md](README.md)

## Goal

Read stats from `/api/v1/stats/reading/*` on Grimmory 3.6+. Keep `/user-stats` for 3.0–3.5 through
the fallback. Fix the New Year week bug.

## Approach (decided)

- New `GrimmoryFeature.STATS_V2`: try `/stats/reading/*`, and when it's missing (an HTML reply, see PR 1) use `/user-stats/*`.
- **Keep the UI models** (`GrimmoryStreakResponse`, `GrimmoryTimelineEntry`, `GrimmoryPeakHour`,
  `GrimmoryFavoriteDay`, `GrimmorySessionScatter`, `GrimmoryBookDistributions`, `GrimmoryGenreStat` in
  `GrimmoryModels.kt`, around lines 290–394). Map the new responses into them, so the stats sections
  don't change, apart from the few gaps below.
- Send `tz=ZoneId.systemDefault().id` on every new call. It defaults to UTC; the old endpoints used the
  server's zone.
- Each stats function makes its own call. Don't build a cross-call cache; `slots` is just fetched twice
  where two charts need it.

## Behaviour changes users will see (accept, or note in the release notes)

- **Audiobook listening time is now counted** in the streak, calendar, peak hours and favorite days. It
  was excluded before.
- **Genre rows lose "N books"**: the new API has no per-genre book count. Make `GrimmoryGenreStat.bookCount`
  nullable and hide the text when it is null (`LibrarySection.kt`, around line 183).
- **The status distribution counts books the user can see**, including books with no progress (`UNSET`).
  Ember only reads READ, READING and UNREAD, so the numbers can shift slightly.
- **Timeline durations are `end − start`**, not the recorded `durationSeconds` (which excludes pauses),
  so they can be a little longer.

---

## Step 1: wire DTOs (new `GrimmoryStatsV2Models.kt`)

- [ ] `StatsDays(rows: List<StatsDayCount(day: String, sessions: Long)>, streaks: StatsStreaks(current, longest, readingDays))`
- [ ] `StatsSlots(rows: List<StatsSlot(weekday: Int /*ISO 1=Mon*/, hour: Int, seconds: Long)>, days: List<Long>)`
- [ ] `StatsWeek(rows: List<StatsWeekSession(bookId, title, format: String?, start: String, end: String)>, truncated: Boolean)`
- [ ] `StatsDistribution(rows: List<StatsCount(value: JsonElement, books: Long)>)`.
      `value` is `Object` on the server: a string for status, a number for rating.
- [ ] `StatsRows<T>(rows: List<T>)` and `StatsGenreTime(genre: String, seconds: Long)`.

## Step 2: client (`GrimmoryClient.kt`, around lines 320–430)

Each function keeps its signature and return type. Each row below is one checkbox.

| Function | Modern call | Mapping into the existing model |
|---|---|---|
| [ ] `getReadingStreak` | `days?year=Y` **and** `days?year=Y-1` | `currentStreak/longestStreak/totalReadingDays` ← `streaks` (from either call: they are all-time). `last52Weeks`: for each date in the last 364 days, `active` = present in the two calls' `rows`. **Check that the shape (oldest first? padded to a whole week?) matches what `ActivitySection.kt` (around lines 42–46) expects**, by comparing with a v3.5 response. |
| [ ] `getReadingTimeline(year, week)` | `week?week=%d-W%02d` | One entry per row: `bookId`, `bookTitle=title`, `bookType=format`, `startDate/endDate` = the Instant **converted to local `LocalDateTime` ISO strings** (so `timelineSpan` keeps parsing), `totalSessions=1`, `totalDurationSeconds = end − start`. Log when `truncated`. |
| [ ] `getPeakHours` | `slots?period=all` | Group by `hour` and sum `seconds` → `GrimmoryPeakHour(hourOfDay, sessionCount=0, totalDurationSeconds)`. Fill missing hours only if the old endpoint did. |
| [ ] `getFavoriteDays` | `slots?period=all` | Group by `weekday`. **Convert ISO to Ember's Sunday-first**: `dayOfWeek = weekday % 7 + 1`. Then `PatternsSection.kt` (around line 56) stays unchanged. `dayName` = `DayOfWeek.of(weekday).getDisplayName(TextStyle.FULL, Locale.getDefault())`. |
| [ ] `getSessionScatter(year)` | `slots?period=$year` | One synthetic point per slot: `hourOfDay = hour + 0.5`, `durationMinutes = seconds / 60.0`, `dayOfWeek` Sunday-first as above. `ActivitySection.kt` (around lines 195–205) sums minutes into a 7×6 grid, so its output is identical. **Read that fold first to confirm it sums minutes and doesn't count points.** |
| [ ] `getBookDistributions` | `distribution/status` | `statusDistribution` ← rows (`value.jsonPrimitive.content` → status, `books` → count). `ratingDistribution` ← `distribution/rating` **only if it is used** (it isn't today: leave it empty). `progressDistribution` empty. |
| [ ] `getGenreStats` | `genres` | `genre`, `totalDurationSeconds = seconds`, `bookCount = null`, `totalSessions = 0`, `averageSessionsPerBook = 0`. |

- [ ] **Delete** `getReadingHeatmap`, `getReadingDates` and `getPageTurnerScores` and their models. No UI
      uses them, and the new API has no equivalent for the last two. Also delete their test in
      `GrimmoryClientTest` (around line 159).
- [ ] Every modern call goes through `fallback.run(serverId, STATS_V2, …)`, and the legacy branch is
      today's code.
- [ ] `getReadingStreak`, `getPeakHours` and `getGenreStats` already wrap `withAuth`. Keep error handling
      identical: `StatsViewModel` uses `.getOrNull()` per section.

## Step 3: callers and UI

- [ ] **Week bug.** `StatsViewModel.kt` (around line 108) and `ServerListViewModel.kt` (around lines
      104–105) pass `Year.now()` with an ISO week number. Use
      `LocalDate.now().get(IsoFields.WEEK_BASED_YEAR)` together with
      `get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)`. Do the same wherever the user steps between weeks
      (`StatsViewModel.kt`, around lines 53–63): carry a week-based (year, week) pair, not a calendar year.
- [ ] `TimelineSection.kt` (around lines 181–191) `timelineSpan`: it needs no change if step 2 hands it
      local ISO strings. Add a test for a session crossing midnight.
- [ ] `LibrarySection.kt` (around line 183): hide "N books" when `bookCount == null`.
- [ ] `ServerListViewModel.kt` (around lines 110–130): the quick stats use `currentStreak` and sum the
      week's `totalDurationSeconds`. Check that both are still right.

## Step 4: tests

- [ ] `GrimmoryClientTest`: one test per stats function on the modern path, fed by captured v3.6 JSON
      (`core/src/test/resources/grimmory/v3.6/stats-*.json`). Assert the mapped model. Cover:
  - weekday conversion: ISO 7 (Sun) → 1, ISO 1 (Mon) → 2;
  - Instant → local time;
  - the 52-week fill across a year boundary.
- [ ] One test per function that a 404 falls back to `/user-stats/...`.
- [ ] `StatsViewModelTest`: mocks return the internal models, so it should stay green. Add a test for
      the week-based year: 2027-01-01 (a Friday) is ISO week 53 of 2026.
- [ ] `./gradlew testDebugUnitTest` is green.

## Step 5: docs

- [ ] `docs/grimmory-api.md`: a stats section for `/stats/reading/*` (`tz`, ISO weekdays, audiobooks
      included), and mark `/user-stats` as legacy (≤ 3.5).
- [ ] Release notes: the four behaviour changes above.

## Step 6: on-device checks

- [ ] On 3.6, the stats screen compares with Grimmory's web stats page:
  - streaks: current, longest and days;
  - the year calendar;
  - the reading clock (peak hours);
  - favorite days;
  - genres (time);
  - the weekly sessions list.
- [ ] Step the timeline back across the New Year boundary.
- [ ] On a ≤ 3.5 server (or with the fallback forced in a debug build), every section still loads.
- [ ] The server list's quick stats (streak, this week's time) show.
- [ ] The server logs show no `/api/v1/user-stats/` calls on 3.6.

## Done when

- `/user-stats` is only reached through the legacy branches.
- The three unused stats calls are deleted.
- The week bug is fixed and tested.

---

## Outcome (2026-12-20)

Done on `refactor/grimmory-stats-v2` (stacked on #109). Checked on a phone against both kinds of server:

- **Grimmory 3.6+** (the test server once really upgraded): every stats call goes to `/api/v1/stats/reading/*`
  with the phone's zone. The screen showed what `/user-stats` had shown before the upgrade:
  - streak 0, longest 1, 1 reading day, and the same calendar square;
  - session patterns: Wednesday 8a–12p;
  - peak hours 09:00 4m and 10:00 5m; Wednesday 10m;
  - status counts;
  - genres, with no "N books" label;
  - week 45 timeline: Nov 4, 09:55–10:00, matching the recent sessions list.

  The server list's quick stats use `days` and `week` too.
- **Before 3.6** (the same server before its upgrade): the stats endpoints answer with Grimmory's web page.
  Ember logs "lacks STATS_V2" once and every section loads from `/user-stats`. This exposed that a missing
  endpoint is a 200 HTML page, not a 404; that fix went into #109.

Changes from the plan:
- Stats failures are now logged (`Grimmory: reading stats failed`). The stats screen swallows them.
- The timeline's week arrows assumed 52 weeks a year; they step by date now (`isoWeekShift`; 2026 has 53).
- After the server upgrade the refresh token kept working (401, refresh, 200): no new sign-in was needed.
  Earlier notes said 3.6 forces one; that was wrong for this upgrade.
