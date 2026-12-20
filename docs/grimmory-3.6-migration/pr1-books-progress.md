# PR 1: books, progress, status, shelves, notebook off `/api/v1/app/*`

Branch: `refactor/grimmory-native-book-api`
Depends on: nothing. PR 2 reuses the fallback helper added here.
Mapping reference: [README.md](README.md)

## Goal

Stop calling every deprecated `/api/v1/app/*` endpoint except `app/series` and `app/filter-options`
(PR 3). Keep Grimmory 3.0.0 through 3.6.0 working.

## Approach (decided)

1. **Keep Ember's internal models and map at the client boundary.** `GrimmoryAppPage`, `GrimmoryAppBook`,
   `GrimmoryBookSummary`, `GrimmoryBookDetail`, `GrimmoryAppBookProgress`, `GrimmoryNotebookBook`,
   `GrimmoryNotebookEntry`, `GrimmoryAppShelf`, `GrimmoryAppMagicShelf` and `GrimmoryAppAuthor` stay as
   they are. Callers and their tests barely change. Each client function decodes the new wire DTO and
   converts it. (Renaming the internal types is out of scope.)
2. **One wire DTO for Grimmory's native `Book`.** Extend the existing `GrimmoryFullBook`
   (`GrimmoryFullBookModels.kt`); it already decodes `GET /api/v1/books/{id}`. Do not add a second one.
3. **Fall back to the old endpoint only where the new one is missing on old servers.** Only
   `GET /api/v1/books/page` is newer than 3.0.0 (it arrived in **3.3.0**). Everything else in this PR exists
   in 3.0.0 and switches unconditionally.
4. **Detect support by the reply, not by version.** `GET /api/v1/version` fetches from GitHub on every call
   and dev builds report odd strings. Try the new endpoint; if it is missing, remember for that server (in memory,
   per app run) and use the old one.

## Server compatibility

| Endpoint | 3.0–3.2 | 3.3–3.5 | 3.6 |
|---|---|---|---|
| `GET books/page` (browse mode) | no → fall back to `app/*` | yes | yes |
| `GET books/{id}`, `POST books/progress`, `POST books/status` | yes | yes | yes |
| `GET shelves`, `GET /api/magic-shelves`, `GET authors`, `GET notebook` | yes | yes | yes |

Facets: send `facet_logic=or`, and never `+`/`-` prefixes. That reads the same on 3.3 (where the default
is AND) and 3.6 (where it is OR, with prefixes). Groups are always ANDed.

---

## Step 1: fallback helper (new)

- [ ] New `core/.../grimmory/GrimmoryEndpointFallback.kt`, `@Singleton`, constructor-injected.
  - `enum class GrimmoryFeature { BROWSE_BOOKS }`. PR 2 adds `STATS_V2`, PR 3 adds `FACETS_BY_NAME`.
  - `suspend fun <T> run(serverId: Long, feature, modern: suspend () -> Result<T>, legacy: suspend () -> Result<T>): Result<T>`
    - Known unsupported → `legacy()`.
    - Otherwise `modern()`. On failure with `GrimmoryHttpException(statusCode = 404)` → mark unsupported,
      log once with Timber, return `legacy()`.
    - Any other failure is returned as-is (no fallback on 401/500/network).
  - State: `ConcurrentHashMap<Pair<Long, GrimmoryFeature>, Boolean>`. Add `forget(serverId)`.
- [ ] Call `forget(serverId)` when a server is edited, deleted or re-logged-in (so an upgraded server is
      retried). Find the spots: server save in `ServerFormViewModel`, delete in the server repository,
      `GrimmoryTokenManager` on fresh login.
- [ ] Unit test `GrimmoryEndpointFallbackTest`:
  - modern ok;
  - 404 → legacy, and the second call skips modern;
  - 500 → no fallback;
  - `forget` resets.

## Step 2: wire DTOs

- [ ] `GrimmoryFullBookModels.kt`: add the fields `Book` has that the mappers need (all nullable, with
      defaults):
  - `GrimmoryFullBook`:
    - `lastReadTime`, `addedOn`, `readStatus: String?`, `personalRating`, `dateFinished`, `isPhysical`,
      `shelves: List<GrimmoryShelfSummary>?`, `alternativeFormats: List<GrimmoryFullBookFile>?`,
      `seriesBookIds`.
    - Progress fields: `epubProgress`, `pdfProgress`, `cbxProgress`, `audiobookProgress` (reuse the
      existing types).
    - `koreaderProgress: GrimmoryKoProgress?` (new type, `percentage` only: **0–100**).
  - `GrimmoryFullBookFile`: `bookType`, `fileSizeKb`.
  - `GrimmoryFullBookMetadata`: `description`, `pageCount`, `coverUpdatedOn`, `audiobookCoverUpdatedOn`,
    `ageRating`, `contentRating`.
- [ ] New `GrimmoryBrowseModels.kt`:
  - `GrimmoryBrowsePage<T>(content, page: GrimmoryBrowsePageMetadata)`.
  - `GrimmoryBrowsePageMetadata(number, size, totalElements, totalPages, cursor?)`.
  - Ignore `links`: their `rel` is a string or an array, so leave it undeclared.
  - `GrimmorySpringPage<T>(content, page: {number,size,totalElements,totalPages})` for `/notebook`.
- [ ] `GrimmoryAppMagicShelf`: decode `isPublic` too (`@SerialName("isPublic")` into a new field, or a
      wire DTO + map). It must still read `publicShelf` from the legacy path, or the shelf is dropped.
- [ ] Notebook wire entry: `bookTitle`, `style`, `primaryBookType` on top of today's
      `GrimmoryNotebookEntry` fields.

## Step 3: mappers (new `GrimmoryBookMappers.kt`, internal, pure functions)

- [ ] `GrimmoryFullBook.toAppBook()`:
  - Top-level: `id`, `title`, `libraryId`, `libraryName`, `readStatus` (parse safely: unknown → null),
    `personalRating`, `addedOn`, `lastReadTime`, `isPhysical`, `metadataMatchScore`.
  - From `metadata`: `authors`, `coverUpdatedOn`, `audiobookCoverUpdatedOn`, `seriesName`,
    `seriesNumber`, `publishedDate`, `pageCount`, `ageRating`, `contentRating`.
  - `primaryFileType` = `primaryFile.bookType`; `fileSizeKb` = `primaryFile.fileSizeKb`.
- [ ] `toBookSummary()` (for continue-reading and recently-added): `readProgress` = the best of the
      per-format percentages ÷ 100. **Check what `readProgress` is used for in `CatalogViewModel`/`SyncWorker`
      first**, and use null if nothing relies on it.
- [ ] `toBookDetail()`: every `GrimmoryBookDetail` field.
  - From `metadata.*`: `subtitle`, `description`, `categories`, `publisher`, `isbn13`, `language`,
    `goodreadsRating`, `goodreadsReviewCount`.
  - `files` is built from `primaryFile` (`isPrimary = true`) plus `alternativeFormats`. The computed
    `primaryFileId` and `primaryFileBookType` must keep working.
  - `fileTypes` is the distinct `bookType`s of those files.
  - `readProgress = null`.
- [ ] `toAppBookProgress()`:
  - **`koreaderProgress.percentage / 100`**, so the existing 0–1 contract in `resolveGrimmoryPercentage`
    holds. `device`, `deviceId` and `lastSyncTime` are null.
  - `readProgress = null`. `readStatus` and `lastReadTime` come from the book.
- [ ] `GrimmoryBrowsePage<T>.toAppPage(transform)`:
  - `page = number`, `size`, `totalElements`, `totalPages`.
  - `hasNext = number + 1 < totalPages`, `hasPrevious = number > 0`.
- [ ] Unit tests `GrimmoryBookMappersTest`, fed with real v3.6.0 JSON, captured into
      `core/src/test/resources/grimmory/v3.6/`. Cover:
  - a book with no metadata;
  - an audiobook (cover field);
  - `readStatus: "UNSET"`;
  - a book with no progress;
  - KOReader progress at 42.5 → 0.425;
  - alternative formats;
  - the last page (`hasNext = false`).

## Step 4: `GrimmoryAppClient` / `GrimmoryClient`

Keep each function's signature so callers don't change. Each row below is one checkbox.

| Function | File | New call |
|---|---|---|
| [ ] `getBooks` | `GrimmoryAppClient.kt` | `BROWSE_BOOKS` fallback. Modern: `GET /api/v1/books/page`, as described below. |
| [ ] `searchBooks` | same | Modern: `books/page?query=q&sort=-addedOn&page&size`. Legacy: today's call. |
| [ ] `getMagicShelfBooks` | same | Modern: `books/page?facet=shelf:magic:{id}&facet_logic=or&page&size`. |
| [ ] `getSeriesBooks` | same | Modern: `books/page?facet=series:{name}&facet_logic=or&sort=seriesNumber&page&size`. The name is a query parameter, so drop the `URLEncoder` path hack. Keep it in the legacy branch. |
| [ ] `getRecentlyAdded` | same | Modern: `books/page?sort=-addedOn&page=0&size=limit` → `toBookSummary()`. Drop items with `addedOn` older than 30 days, to match the old endpoint. |
| [ ] `getShelves` | same | `GET /api/v1/shelves` unconditionally (same fields). |
| [ ] `getMagicShelves` | same | `GET /api/magic-shelves` unconditionally; map `isPublic`. |
| [ ] `getAuthors` | same | `GET /api/v1/authors` (full list) unconditionally. Page and filter by `search` client-side so the signature and the caller's `hasNext` loop still work. Confirm `AuthorSummary` has `id`, `name`, `bookCount`, `hasPhoto` on 3.0.0. |
| [ ] `getNotebookEntries` | same | `GET /api/v1/notebook?bookId&page&size` unconditionally → `GrimmorySpringPage` → `GrimmoryAppPage`. |
| [ ] `getNotebookBooks` | same | Page through `GET /api/v1/notebook` and group by `bookId` (`noteCount` = count, `bookTitle` from the entry). `authors` and `coverUpdatedOn` are empty: check how `GrimmoryNotebookRepository` and the notebook UI use them, and fetch `books/{id}` only if the UI shows them. See the note below. |
| [ ] `getContinueReading` | `GrimmoryClient.kt` | `BROWSE_BOOKS` fallback. Modern: `books/page?sort=-lastReadTime&facet=read_status:READING&facet=read_status:RE_READING&facet=file_type:<each non-AUDIOBOOK type>&facet_logic=or&size=limit`. Drop rows with null `lastReadTime`, then `toBookSummary()`. **Check whether the old endpoint excluded audiobooks** (`UserBookProgressRepository` in v3.5.0), and match it. |
| [ ] `getBookDetail` | same | `GET /api/v1/books/{id}?withDescription=true` → `toBookDetail()`. |
| [ ] `getAppBookProgress` | same | `GET /api/v1/books/{id}` → `toAppBookProgress()`. |
| [ ] `putAppBookProgress` | same | `POST /api/v1/books/progress`, with the body as the request plus `bookId`. Add a wire DTO `GrimmoryReadProgressRequest(bookId, fileProgress, epubProgress, pdfProgress, dateFinished)`. A 204 is success. |
| [ ] `updateReadStatus` | same | `POST /api/v1/books/status` with `{bookIds:[id], status}`. Ignore the response body. |

`getBooks` modern parameter mapping:

| Old param | New |
|---|---|
| `page`, `size` | same. **Cap `size` at 100** (the server clamps anyway). |
| `sort` + `dir` | `sort=<key>` or `sort=-<key>`. Map Ember's sort keys: `addedOn`, `title`, `lastReadTime`, and `series` → `seriesName,seriesNumber`. Grep the callers for every value used. |
| `libraryId` | `facet=library:{id}` |
| `shelfId` | `facet=shelf:{id}` |
| `status` | `facet=read_status:{S}` |
| `search` | `query={s}` |
| `fileType` | `facet=file_type:{T}` |
| `minRating..maxRating` | one `facet=personal_rating:{n}` for each n in the range |
| `authors` | one `facet=author:{name}` per name. **Check the old param's format first (comma-separated?).** |
| `language` | `facet=language:{code}` |
| always | `facet_logic=or`, so browse mode is on even with no filters |

Notebook note: decide by reading `GrimmoryNotebookRepository.kt` (around lines 60–110) and its UI. If
cover and authors are shown, use `GET /api/v1/books/{id}` per book (there's a ≤ N books cap). It already
calls `getBookDetail` per book at around line 89 for the file type. The new entries carry
`primaryBookType`, so **that per-book call can be removed.**

## Step 5: callers

- [ ] `BookRepository.kt`, around line 391: reconcile asks for `size = 200`, but the server returns 100.
      Make it 100, and confirm the loop pages by `hasNext`, not by "got fewer than size".
- [ ] `ProgressSyncManager.kt`:
  - Around line 307–311: update the scale comment (koreader is converted to 0–1 in the mapper).
  - Around line 319: `source = koreaderProgress?.device ?: "Grimmory"` will now always be "Grimmory".
    Acceptable: KOReader device names still come from the kosync pull (around line 279). Simplify to
    `"Grimmory"`.
  - Around line 541–566: update the KDoc. The `readProgress` branch becomes dead for the native endpoint:
    keep it for the legacy path, or delete it along with the field. Decide, then make the tests match.
  - Around lines 437, 461, 497, 517: there is still a 404 retry on a stale `bookFileId`. Verify
    `POST /books/progress` returns 404 for an unknown `bookFileId` exactly as the app endpoint did (both
    call `bookService.updateReadProgress`). If it doesn't, adjust the retry condition.
- [ ] `BookDetailViewModel.kt`:
  - Around line 167: unchanged signature. **Also** around line 177: it now fetches `getBookDetailFull` as
    well as `getBookDetail`, which is the same endpoint twice. Fetch once and derive both.
    (The double load seen on device on 2026-12-20 was the Room re-emission loop, fixed in PR #108. Rebase
    on it: `loadServer` now runs only when the server or Grimmory book id changes.)
  - Around line 264: setting a status ≠ READ now clears `dateFinished` on the server. Check that nothing
    in Ember relies on it persisting.
- [ ] `GrimmoryNotebookRepository.kt`: as decided in step 4.
- [ ] `CatalogViewModel.kt` around line 339: library count with `size=1` works (`totalElements`).
      Around line 534: series loop, untouched (PR 3). Around line 562: authors loop via the new paging.
- [ ] `NewBooksChecker.kt` around line 66 and `ServerListViewModel.kt` around line 137: unchanged, but
      verify that the 30-day filter doesn't hide "new" books.
- [ ] `OrganizeFilesModels.kt` around line 32: fix the comment. `bookIds` is ignored from 3.6, but keep
      sending it for older servers.

## Step 6: tests

- [ ] `GrimmoryAppClientTest`:
  - Update the tests for `getBooks` (around lines 81, 115), `searchBooks` (around 143) and
    `getSeriesBooks` (around 264) to assert the new URL and params.
  - Add a legacy-fallback case: 404 on `/books/page` → `/app/books` is called.
- [ ] `GrimmoryClientTest`: `getBookDetail` (around 200, 436), `getContinueReading` (around 224),
      `putAppBookProgress` (around 253: assert POST, path, `bookId` in body), `getAppBookProgress`
      (around 281: KOReader 42.5 → 0.425).
- [ ] New tests: `updateReadStatus` body and path; `getShelves`; `getMagicShelves` (`isPublic`);
      `getNotebookEntries`; `getNotebookBooks` grouping.
- [ ] `ProgressSyncManagerTest`: mocks return internal models, so they should still pass. Add one test
      where KOReader progress from the mapper (0.6) beats EPUB (40) → 0.6.
- [ ] `CatalogViewModelShelfPreviewTest`, `BookRepositoryTest`, `NewBooksTest`, `NextInSeriesTest`,
      `OrganizeFilesViewModelTest`: run them; fix only what the signatures force.
- [ ] `./gradlew testDebugUnitTest` is green.

## Step 7: docs

- [ ] `docs/grimmory-api.md`: rewrite the sections for every endpoint switched. Note `/books/page` 3.3+,
      the fallback, the facet rules, KOReader ×100, and the status `dateFinished` behaviour.
- [ ] `docs/grimmory-3.6-migration/README.md`: tick off the rows done.

## Step 8: on-device checks (Grimmory 3.6 test server; ideally also a ≤ 3.2 server for the fallback)

- [ ] Library tab:
  - Each library opens with the right count.
  - Sort by every option.
  - Each filter: status, file type, rating range, author, language, and two filters combined.
- [ ] Search finds by title, author and series.
- [ ] Shelves, magic shelves (including public ones from another user), and series books open in order.
- [ ] The home rows (continue reading, recently added) show the same books as Grimmory's web dashboard.
- [ ] Book detail: description, series, library, shelves, rating and status change. Mark finished →
      the web UI shows it read with a finish date.
- [ ] Progress:
  - Read an EPUB → the web reader opens at the same spot.
  - Read in the web reader → Ember pulls it.
  - Push from KOReader → Ember pulls the right %.
  - PDF page sync both ways.
- [ ] Notebook: book list, entries, and opening a highlight.
- [ ] New-books notification still fires for a freshly added book.
- [ ] The server's logs show no `/api/v1/app/` calls except `app/series` and `app/filter-options`.

## Done when

- No `/api/v1/app/` string is left in `core/src/main` except `getSeries`, `getFilterOptions` and the
  legacy branches.
- Tests are green, and the device checklist passes on 3.6.

---

## Outcome (2026-12-20)

Done on `refactor/grimmory-native-book-api`. Checked on a phone against Grimmory 3.6.0: home, Browse (continue
reading, recently added, library counts, shelves, magic shelves), library list with sort and filters, search, book
detail, read status, EPUB progress push and pull (round trip of the CFI), authors, an author's books, series books,
Kobo shelf, notebook. The only `/api/v1/app/` calls left are `app/series` and `app/filter-options`. 805 unit tests pass.

Changes from the plan, and what was learned:

- **`Book.title` is always empty** on the server (no mapper sets it); the title is `metadata.title`.
  `GrimmoryFullBook.displayTitle` reads it. This also fixed Organize Files' preview, which always showed a blank
  title. Hand-written test JSON had hidden it: the device check caught it.
- **Notebook** uses `GET /api/v1/notebook/export` (all entries in one request, 3.0.0+) instead of paging
  `/notebook`, and an unseen book is added from `GET /books/{id}`. `GrimmoryNotebookBook` is gone.
- **`readProgress` removed** from `GrimmoryAppBookProgress` and `GrimmoryBookDetail`, with the sync fallback
  that read it; `source` of a Grimmory pull is always "Grimmory" (KOReader device names still come from kosync).
- **Book detail makes one request** (`getBookDetailFull(withDescription = true)` → `toBookDetail()`).
- **Facet comma gotcha**: Spring splits a lone `facet` value on commas; a lone comma-containing facet is sent twice.
- **Ratings**: the filter sheet's 0–5 values are sent as-is, as the old endpoint compared them with the stored
  1–10 rating (that mismatch predates this PR). `maxRating = 0` ("unrated") has no facet: those books are
  picked client-side from each page.
- **Fallback reset** is wired to server save, re-login and delete (`ServerRepository`).
- Not checked on a device: a server older than 3.3.0 (the fallback is unit-tested), PDF progress, a KOReader push,
  a magic shelf with books (the server has none).
- **A missing endpoint answers 200 with the web page, not 404** (found on device on 2026-12-20, when the
  test server turned out to lack the 3.6 stats endpoints). Grimmory serves `index.html` for every unmapped
  path, `/api/...` included, on all versions. The fallback now also triggers on an HTML reply
  (`GrimmoryEndpointMissingException`); before this fix, book lists would have failed on servers before 3.3.0.
