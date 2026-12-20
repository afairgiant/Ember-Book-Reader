# Grimmory 3.6.0 API migration

Grimmory v3.6.0 (released 2026-12-11) marks every `/api/v1/app/*` controller and `/api/v1/user-stats/*`
`@Deprecated(since="3.6.0", forRemoval = true)`. They still work in 3.6.0 and return the same data; they
will be removed in a later release. No upstream migration notes exist; this mapping was derived from the
v3.5.0..v3.6.0 diff and from what Grimmory's own web UI now calls.

## Plans

Ember supports Grimmory back to v3.0.0, so every replacement below is checked against 3.0.0.

| PR | Plan | Scope |
|---|---|---|
| 1 | [pr1-books-progress.md](pr1-books-progress.md) | Book lists, search, detail, progress, status, shelves, magic shelves, series books, authors, notebook |
| 2 | [pr2-stats.md](pr2-stats.md) | `/user-stats` → `/stats/reading`, timeline week fix |
| 3 | [pr3-series-filters.md](pr3-series-filters.md) | Filter options, series list (blocked upstream), final cleanup |

Order: PR 1 → PR 2 → PR 3. PR 2 depends on the fallback helper PR 1 adds.

## Already-live changes in 3.6.0 (no Ember change required)

- **Auth tokens are scoped.** Access tokens need `scope=api`; refresh tokens are looked up by JWT ID. No DB
  migration, so every session from 3.5 is rejected once after the server upgrades. Ember already handles it
  ("session expired, sign in again").
- **Kosync "sync with web reader" toggle removed** (`PATCH /api/koreader/users/me/sync-progress-with-*`).
  Sync is always on; Ember never used the toggle. The server now always tries an xpointer→CFI conversion
  on the pushed `progress`; Ember's Readium locator fails that conversion harmlessly (logged warning).
- **`FileMoveRequest.bookIds` removed.** Ember still sends it; Spring ignores unknown fields. Keep sending
  it for older servers; fix the comment in `OrganizeFilesModels.kt`.

## Shared facts about the replacements

- `GET /api/v1/books/page` returns `BrowsePage<Book>`:
  `{content, page:{number,size,totalElements,totalPages,cursor}, links:[{rel,href,type}]}`.
  No `hasNext`: use `page.number + 1 < page.totalPages`.
- Browse mode is triggered by any of `sort`, `facet`, `facet_logic`, `query`, `cursor`, `collapse_series`.
  Plain `page`/`size` work; cursor is optional.
- `max-page-size` is 100 (also on 3.5). Ember's reconcile asks for 200 and silently gets 100.
- Sort: `sort=key` / `sort=-key`, comma-separated (`title`, `addedOn`, `seriesName`, `seriesNumber`,
  `lastReadTime`, `readStatus`, `personalRating`, …). No separate `dir`.
- Facets: `facet=key:value`, repeatable. 3.6 ORs values inside a group by default; 3.5 ANDs. **Always send
  `facet_logic=or` and no `+`/`-` prefixes** to behave the same on both. Keys: `library`, `shelf`,
  `shelf:magic:{id}`, `series`, `author`, `language`, `file_type`, `read_status`, `personal_rating`.
- `Book` DTO vs `GrimmoryAppBook`: descriptive fields live under `metadata.*` (authors, seriesName,
  seriesNumber, pageCount, publishedDate, ageRating, contentRating, coverUpdatedOn,
  audiobookCoverUpdatedOn); file type and size under `primaryFile.*`; `readProgress` is gone.

## `/api/v1/app/*` → replacement

| Ember call | Replacement | Oldest server | Notes |
|---|---|---|---|
| `GET app/books` (filters) | `GET books/page?sort=-addedOn&facet_logic=or&facet=…` | 3.3.0 | min/max rating → one `personal_rating:n` facet per value |
| `GET app/books/search?q` | `GET books/page?query=q&sort=-addedOn` | 3.3.0 | |
| `GET app/books/continue-reading` | `GET books/page?sort=-lastReadTime&facet=read_status:READING&facet=read_status:RE_READING&facet_logic=or` + non-audiobook `file_type` facets | 3.3.0 | drop rows with null `lastReadTime` client-side; paged, not a list |
| `GET app/books/recently-added` | `GET books/page?sort=-addedOn&size=N` | 3.3.0 | old endpoint had a 30-day window: filter `addedOn` client-side |
| `GET app/books/{id}` | `GET books/{id}?withDescription=true` | 3.0.0 | Ember already has `getBookDetailFull`; `files[]` → `primaryFile` + `alternativeFormats[]` |
| `GET app/books/{id}/progress` | `GET books/{id}` (progress fields) | 3.0.0 | **`koreaderProgress` is `{percentage}` only, 0–100 not 0–1, no `device`** (`ProgressSyncManager.kt` ~319, ~555) |
| `PUT app/books/{id}/progress` | `POST books/progress` with `bookId` in body | 3.0.0 | 204 |
| `PUT app/books/{id}/status` | `POST books/status` `{bookIds:[id], status}` | 3.0.0 | always sets `dateFinished` for READ and clears it otherwise |
| `GET app/shelves` | `GET shelves` | 3.0.0 | drop-in superset |
| `GET app/shelves/magic` | `GET /api/magic-shelves` (no `/v1`) | 3.0.0 | field is `isPublic`, not `publicShelf` |
| `GET app/shelves/magic/{id}/books` | `GET books/page?facet=shelf:magic:{id}` | 3.3.0 | |
| `GET app/series` | **none** | — | Grimmory's own web sidebar still calls it. Keep it, with a degraded fallback (PR 3). |
| `GET app/series/{name}/books` | `GET books/page?facet=series:{name}&sort=seriesNumber` | 3.3.0 | no path encoding issues |
| `GET app/authors` | `GET authors` (full list) | 3.0.0 | `authors/page` is 3.6-only |
| `GET app/filter-options` | partial: `books/facets` (3.5 inline values) / `books/facets/{name}` (3.6) | 3.3.0 | 3-level fallback in PR 3; language labels rebuilt on device |
| `GET app/notebook/books` | page `GET notebook` and group by `bookId` | 3.0.0 | `notebook/books` is capped at 50, no authors or cover |
| `GET app/notebook/books/{id}/entries` | `GET notebook?bookId={id}` | 3.0.0 | entries carry `bookTitle`/`primaryBookType` |

## `/api/v1/user-stats/*` → `/api/v1/stats/reading/*` (3.6-only: fall back to user-stats when missing)

Send `tz=<ZoneId.systemDefault()>` on every call (defaults to UTC). Weekdays are ISO (1 = Monday).
Audiobook time is now included.

| Ember call | Replacement | Gaps |
|---|---|---|
| `streak` | `days?year=YYYY` → `streaks{current,longest,readingDays}` | 52-week grid: build from `rows` of this year + last year |
| `timeline?year&week` | `week?week=YYYY-Www` | no `durationSeconds` (end − start); times are UTC Instants; capped at 200 |
| `peak-hours` | `slots?period=all`, sum by `hour` | no `sessionCount` (unused) |
| `favorite-days` | same `slots`, sum by `weekday` | no `dayName` |
| `session-scatter?year` | `slots?period=YYYY` → 7×6 grid directly | no per-session points (UI does not need them) |
| `book-distributions` | `distribution/status` | counts visible books, includes `UNSET` |
| `genres` | `genres` → `{genre, seconds}` | **no `bookCount`** (shown in the UI) |
| `heatmap`, `dates`, `page-turner-scores` | `days` / none / none | unused by the UI: delete from the client |

`POST /api/v1/reading-sessions` is unchanged and not deprecated.

## Existing Ember bug found along the way

The timeline sends `Year.now()` together with an ISO week number. Around New Year it should send the
week-based year (`IsoFields.WEEK_BASED_YEAR`).
