# Grimmory API Reference

Reverse-engineered from Grimmory source (Spring Boot / Java 25) at tag **v3.0.0**, with the parts Ember depends on re-checked against **v3.5.0** and **v3.6.0**.
Base URL: `http(s)://<server>:<port>` (default port 6060).

> **v3.6.0 changes that affect Ember** (full mapping and plan: `docs/grimmory-3.6-migration/`):
> - Every `/api/v1/app/...` controller and `/api/v1/user-stats/...` is `@Deprecated(since="3.6.0", forRemoval = true)`. They still work in 3.6.0. Ember now reads books, progress, status, shelves, magic shelves, authors and notebook from the native endpoints; see [Browsing Books](#browsing-books-apiv1bookspage). Still on the app API: `app/series` (no full replacement yet; asked first, the series facet when it's gone), and on servers before 3.3.0 the book lists and filter options (fallback when the endpoint is missing). Stats come from [`/api/v1/stats/reading`](#reading-stats-apiv1statsreading-v360) (when missing, `/user-stats`).
> - Access tokens carry `scope: "api"` and refresh tokens are looked up by JWT ID. An access token from before the upgrade is rejected (401), but on a device the refresh then succeeded, so Ember carried on without a new sign-in.
> - `PATCH /api/koreader/users/me/sync-progress-with-grimmory` / `-booklore` are gone: a kosync push always updates the native EPUB progress (xpointer → CFI; a Readium locator fails that conversion harmlessly).
> - `FileMoveRequest` drops `bookIds` (Ember still sends it for older servers; unknown fields are ignored).

> **v3.5.0 changes that affect Ember** (sections not listed here were not re-audited and still describe v3.0.0):
> - Login and refresh return `isDefaultPassword` as a JSON boolean and add `expires` (seconds). Access tokens last 2 hours.
> - Bad credentials and rejected refresh tokens return `401` (v3.0.0 returned `400`).
> - A native progress write also overwrites the user's KOReader progress record. See [KOReader mirroring](#koreader-mirroring).
> - `AppBookDetail.files[]` entries carry `"primary": true` for the primary file. The detail has never had `primaryFile`, `libraryPath` or `hardcoverBookId`; those are on the full `Book` DTO.
> - Library and shelf icons are bare Lucide names (`"icon": "rocket"`, `"iconType": "LUCIDE"`); existing PrimeNG names were migrated.
> - OPDS authors and series navigation feeds are paginated.
> - OPDS entries for audiobooks now include cover links.
> - New `GET /api/v1/metadata/providers`; a disabled provider returns no search results and no error.
> - `MetadataProvider` adds `OpenLibrary` and `AppleBooks`; `BookMetadata` adds `openlibraryId`, `applebooksId`, `applebooksRating`, `applebooksReviewCount` and their `*Locked` flags.
> - App book lists now include physical books (no file, `isPhysical: true`, `primaryFileType: null`).

> **v3.0.0 highlights** (vs previous doc):
> - Entire `/api/v1/user-stats/**` subsystem now documented (previously undocumented, already used by Ember).
> - `AppBookDetail` per-format progress now includes `updatedAt`; removed `ttsPositionCfi` from the response and `trackPositionMs` from audiobook progress.
> - `koreaderProgress` on book detail is now `{percentage, device, deviceId, lastSyncTime}` (was `{percentage, document, timestamp}`).
> - `ReadStatus` is a 9-value enum — `UNREAD`, `READING`, `RE_READING`, `READ`, `PARTIALLY_READ`, `PAUSED`, `WONT_READ`, `ABANDONED`, `UNSET`. The old doc's `DNF` was never a valid value.
> - `POST /api/v1/books/progress` request now uses generic `fileProgress` as the primary shape; per-format siblings (`epubProgress`, `pdfProgress`, …) still accepted but marked `@Deprecated`.
> - New endpoints: `POST /api/v1/auth/logout`, `GET /api/v1/app/books/ids`, `GET /api/v1/app/books/{id}/progress`, `PUT /api/v1/app/books/{id}/progress`, `GET /api/v1/version/changelog`, all `/api/v1/user-stats/**`, `/api/v2/opds-users` admin CRUD.
> - `GET /api/koreader/users/auth` returns `{"username": "<username>"}` (the old `{"key": "..."}` shape was wrong).
> - `AppBookSummary` no longer carries `libraryName`, `subtitle`, `description`, `categories`, `publisher`, or `isbn13` — those live only on detail now. `alternativeFormats`, `supplementaryFiles`, and `dateFinished` are removed from `AppBookDetail`.
> - `AppLibrarySummary` adds `allowedFormats: List<BookFileType>` and `paths: [{id, path}]`.
> - `BookListRequest` (list query) adds ~25 new filter params (`series`, `tag`, `mood`, `narrator`, `ageRating`, `contentRating`, `publishedDate`, `fileSize`, per-provider rating buckets, comic-specific fields, `filterMode`, `magicShelfId`, `unshelved`, etc.).

---

## Table of Contents

1. [Authentication](#authentication)
2. [Users](#users)
3. [Browsing Books](#browsing-books-apiv1bookspage) (what Ember uses for book lists)
   - [Mobile App API](#mobile-app-api-apiv1app) (deprecated in v3.6.0)
4. [Books & Downloads](#books--downloads)
5. [Reading Progress](#reading-progress)
6. [Annotations](#annotations)
7. [Bookmarks](#bookmarks)
8. [Book Notes (V2 - CFI-based)](#book-notes-v2---cfi-based)
9. [Shelves](#shelves)
10. [OPDS Catalog](#opds-catalog)
11. [KoReader / Kosync](#koreader--kosync)
12. [Reading Stats](#reading-stats-apiv1statsreading-v360) (v3.6.0+); [User Stats](#user-stats) (deprecated)
13. [EPUB / PDF / CBX Readers](#epub--pdf--cbx-readers)
14. [Audiobook Reader](#audiobook-reader)
15. [Uploads & Bookdrop](#uploads--bookdrop)
16. [File Organization](#file-organization)
17. [Metadata Management](#metadata-management)
18. [Covers & Media](#covers--media)
19. [Kobo Sync](#kobo-sync)
20. [Komga Compatibility](#komga-compatibility)
21. [Settings & Admin](#settings--admin)
22. [WebSocket (STOMP)](#websocket-stomp)
23. [Enums & Types](#enums--types)
24. [Error Handling](#error-handling)
25. [Security Filter Chain](#security-filter-chain)
26. [Permissions](#permissions)

---

## Authentication

### JWT Token Flow

JWT Bearer tokens for most endpoints. Access tokens expire in **2 hours**, refresh tokens in **30 days**.

#### Login

```
POST /api/v1/auth/login
```

Request:
```json
{
  "username": "string",
  "password": "string"
}
```

Response `200`:
```json
{
  "accessToken": "eyJhbGc...",
  "refreshToken": "eyJhbGc...",
  "expires": 7200,
  "isDefaultPassword": false
}
```

> `isDefaultPassword` is a JSON boolean since v3.5.0 (v3.0.0 sent the string `"true"`/`"false"`). Omitted on refresh. `expires` is the access token lifetime in seconds and is new in v3.5.0.

Invalid credentials return `401` (`400` on v3.0.0).

#### Refresh Token

```
POST /api/v1/auth/refresh
```

Request: `{"refreshToken": "string"}`

Response `200`: `{"accessToken": "...", "refreshToken": "...", "expires": 7200}`

A rejected refresh token returns `401` (`400` on v3.0.0). Ember treats `400`, `401` and `403` alike: it clears the stored tokens and asks the user to sign in again.

> **Refresh tokens are not valid immediately.** They carry `nbf = issue time + 2 minutes`, so a refresh attempted within two minutes of login is rejected. In practice this only happens if an access token is rejected that soon after it was issued.

> **After v3.5.0 (unreleased at the time of writing):** access tokens must carry the scope `api`, and refresh tokens are looked up by JWT ID. Tokens issued by v3.0.0 have neither, so the first request after the server is upgraded forces one re-login. v3.5.0 itself does not do this yet.

#### Logout

```
POST /api/v1/auth/logout
```

Request (optional body):
```json
{ "refreshToken": "eyJhbGc..." }
```

Response `200`: `LogoutResponse`.

#### Register

```
POST /api/v1/auth/register
```

Admin-only. Creates an internal user. Response `204 No Content`.

#### Remote (Header-Based) Auth

```
GET /api/v1/auth/remote
```

Reads `X-Remote-Name`, `X-Remote-User`, `X-Remote-Email`, `X-Remote-Groups` headers (configurable names). Only available when remote auth is enabled.

Response `200`: `{"accessToken": "...", "refreshToken": "..."}`

#### OIDC (OpenID Connect)

```
GET  /api/v1/auth/oidc/state                    # Generate OIDC state token
POST /api/v1/auth/oidc/callback                 # Web callback (JSON body: state, code, codeVerifier, redirectUri, nonce)
POST /api/v1/auth/oidc/mobile/callback          # Mobile callback (query params: code, code_verifier, redirect_uri, nonce, state)
GET  /api/v1/auth/oidc/redirect                 # Browser redirect; passes tokens via fragment of app_redirect_uri
POST /api/v1/auth/oidc/backchannel-logout       # OpenID Connect back-channel logout (form-urlencoded logout_token)
```

### Auth Header

All authenticated endpoints require:
```
Authorization: Bearer <accessToken>
```

### OPDS Auth

OPDS endpoints accept **JWT Bearer** OR **HTTP Basic Auth**.

---

## Users

### Current User (full)

```
GET /api/v1/users/me
```

Response `200 BookLoreUser`:
- `id: Long`
- `username: String`
- `isDefaultPassword: boolean`
- `name: String`
- `email: String`
- `provisioningMethod: ProvisioningMethod` (enum)
- `assignedLibraries: List<Library>`
- `permissions: UserPermissions` (serialized with `is` prefix stripped, e.g. `"admin": true` — see [Permissions](#permissions))
- `userSettings: UserSettings` (nested reader settings, preferences, etc.)

### User Admin

```
GET    /api/v1/users                            # admin only
GET    /api/v1/users/{id}
PUT    /api/v1/users/{id}                       # admin only
DELETE /api/v1/users/{id}                       # admin only
PUT    /api/v1/users/change-password            # self
PUT    /api/v1/users/change-user-password       # admin only
PUT    /api/v1/users/{id}/settings              # self only
```

---

## Browsing Books (`/api/v1/books/page`)

The native, paged book list (v3.3.0+). Grimmory's web UI uses it; Ember uses it in place of the deprecated app lists.

```
GET /api/v1/books/page?page=0&size=50&sort=-addedOn&facet_logic=or&facet=library:2&facet=read_status:READING&query=…
```

Browse mode is on when any of `sort`, `facet`, `facet_logic`, `query`, `cursor` or `collapse_series` (3.6) is present; Ember always sends `facet_logic=or`. Without any, the endpoint pages the legacy way and ignores filters.

| Param | Notes |
|---|---|
| `page`, `size` | Zero-based page; `size` is clamped to 100 (`max-page-size`, 3.0–3.6). `cursor` is optional. |
| `sort` | Comma-separated keys, `-` for descending: `title`, `addedOn`, `lastReadTime`, `seriesName`, `seriesNumber`, `readStatus`, `personalRating`, `authorName`, … The server appends an `id` tie-breaker, so paging is stable. |
| `facet` | Repeatable `key:value`: `library:{id}`, `shelf:{id}`, `shelf:magic:{id}`, `series:{name}`, `author:{name}` (matched lower-cased), `language:{code}`, `file_type:{EPUB…}`, `read_status:{ReadStatus}`, `personal_rating:{1-10}`. Different keys are ANDed. **Spring splits a lone value on commas**: Ember sends a lone comma-containing facet twice. |
| `facet_logic` | How values of one key combine. 3.3 defaults to AND, 3.6 to OR (with `+`/`-` prefixes to require/exclude). Ember always sends `or` and no prefixes, which reads the same on both. Hidden in 3.6's API docs but honoured. |
| `query` | Free text: title, series, author, genre, tag, ISBN, ASIN. |

Response `200 BrowsePage<Book>`:
```json
{
  "content": [ { "id": 3, "title": "Dracula", "metadata": { "authors": ["Bram Stoker"], "seriesName": "Gothic Classics", "coverUpdatedOn": "…" }, "primaryFile": { "id": 3, "bookType": "EPUB", "fileSizeKb": 512 }, "readStatus": "READING", "epubProgress": { "cfi": "…", "percentage": 13.1 }, "koreaderProgress": { "percentage": 13.1 } } ],
  "page": { "number": 0, "size": 50, "totalElements": 7, "totalPages": 1, "cursor": "…" },
  "links": [ { "rel": "self", "href": "…" } ]
}
```

There is no `hasNext`: it is `page.number + 1 < page.totalPages`. Each link's `rel` is a string or an array. Items are the full native [`Book`](#get-book-full); note that its `koreaderProgress` is `{percentage}` only, on a **0–100** scale (the KOReader 0–1 value × 100), with no device. Ember converts it back to 0–1.

**A missing endpoint is not a 404.** Grimmory serves its web page (`index.html`, `200`, `text/html`) for any path it doesn't map, `/api/...` included (`WebMvcConfig`'s resource resolver, every version from 3.0.0). Ember treats an HTML reply to an API call as "this server lacks the endpoint" (`GrimmoryEndpointMissingException`), remembers that for the server, and uses the older endpoint.

How Ember maps the deprecated app endpoints:

| Deprecated | Native | Since |
|---|---|---|
| `GET app/books` | `books/page` with facets | 3.3.0 (older: the app endpoint, see below) |
| `GET app/books/search?q` | `books/page?query=q&sort=title` | 3.3.0 |
| `GET app/books/continue-reading` | `books/page?sort=-lastReadTime&facet=read_status:READING&facet=read_status:RE_READING&facet=file_type:<each but AUDIOBOOK>`, rows without `lastReadTime` dropped | 3.3.0 |
| `GET app/books/recently-added` | `books/page?sort=-addedOn`, kept to the last 30 days | 3.3.0 |
| `GET app/shelves/magic/{id}/books` | `books/page?facet=shelf:magic:{id}` | 3.3.0 |
| `GET app/series/{name}/books` | `books/page?facet=series:{name}&sort=seriesNumber,title` | 3.3.0 |
| `GET app/books/{id}`, `GET app/books/{id}/progress` | `GET books/{id}` (`?withDescription=true` for the description) | 3.0.0 |
| `PUT app/books/{id}/progress` | `POST books/progress` with `bookId` in the body | 3.0.0 |
| `PUT app/books/{id}/status` | `POST books/status` `{bookIds:[id], status}`; sets `dateFinished` for READ and clears it otherwise | 3.0.0 |
| `GET app/shelves` | `GET shelves` | 3.0.0 |
| `GET app/shelves/magic` | `GET /api/magic-shelves` (no `/v1`; `isPublic`, not `publicShelf`) | 3.0.0 |
| `GET app/authors` | `GET authors` (full list; `authors/page` is 3.6-only) | 3.0.0 |
| `GET app/notebook/books` + `…/entries` | `GET notebook/export` (every entry, newest first) | 3.0.0 |
| `GET app/filter-options` | `GET books/facets/author` and `…/language` (paged, `next` link) on 3.6.0+; `GET books/facets` (values inline, at most 100 each) on 3.3.0–3.5.x; the app endpoint before. Scoped by `facet=library:{id}` / `shelf:{id}` / `shelf:magic:{id}`. Facets carry only a language code; Ember names it on the device. | 3.3.0 |
| `GET app/series` | **Kept first** (the only source of read counts, totals and covers). If it's gone: `GET books/facets/series` (3.6.0+), names and book counts only, sorted on the device by name or size. | — |

## Mobile App API (`/api/v1/app/`)

> **Deprecated in v3.6.0, for removal.** Ember only calls `app/series` here, plus the book lists and `app/filter-options` on servers before 3.3.0. See [Browsing Books](#browsing-books-apiv1bookspage).

Lightweight endpoints for mobile clients. All require JWT auth.

### Current App User

```
GET /api/v1/app/users/me
```

Response `200 AppUserInfo`:
```json
{
  "isAdmin": true,
  "canUpload": true,
  "canDownload": true,
  "canAccessBookdrop": true,
  "maxFileUploadSizeMb": 500
}
```

### List Books (Paginated)

```
GET /api/v1/app/books
```

Query params (all optional; values bind via `BookListRequest`):

| Param | Type | Default | Description |
|-------|------|---------|-------------|
| `page` | int | server default | Zero-based page |
| `size` | int | server default | Items per page |
| `sort` | string | — | Sort field |
| `dir` | string | — | `asc` or `desc` |
| `libraryId` | long | — | Filter by library |
| `shelfId` | long | — | Filter by shelf |
| `magicShelfId` | long | — | Filter by magic shelf |
| `unshelved` | boolean | — | Books not on any shelf |
| `search` | string | — | Free-text search |
| `status` | `List<String>` | — | `ReadStatus` values (max 20) |
| `fileType` | `List<String>` | — | `BookFileType` values (max 20) |
| `minRating`, `maxRating` | int | — | Personal rating bounds |
| `authors`, `language`, `series`, `category`, `publisher`, `tag`, `mood`, `narrator`, `shelves`, `libraries` | `List<String>` | — | Multi-select facet filters (each max 20) |
| `ageRating`, `contentRating`, `matchScore`, `publishedDate`, `fileSize`, `personalRating`, `pageCount`, `shelfStatus` | `List<String>` | — | Bucket filters (max 20) |
| `amazonRating`, `goodreadsRating`, `hardcoverRating`, `lubimyczytacRating`, `ranobedbRating`, `audibleRating` | `List<String>` | — | Per-provider rating buckets |
| `comicCharacter`, `comicTeam`, `comicLocation`, `comicCreator` | `List<String>` | — | Comic-specific facets |
| `filterMode` | string | `or` | Combine-mode across filters: `or`, `and`, `not` |

Response `200 AppPageResponse<AppBookSummary>`:
```json
{
  "content": [
    {
      "id": 123,
      "title": "Book Title",
      "authors": ["Author Name"],
      "thumbnailUrl": null,
      "readStatus": "READING",
      "personalRating": 4,
      "seriesName": "Series",
      "seriesNumber": 1.0,
      "libraryId": 1,
      "addedOn": "2026-01-01T00:00:00Z",
      "lastReadTime": "2026-03-20T14:00:00Z",
      "readProgress": 0.42,
      "primaryFileType": "EPUB",
      "coverUpdatedOn": "2026-01-15T10:30:00Z",
      "audiobookCoverUpdatedOn": null,
      "isPhysical": false,
      "publishedDate": "2025-01-01",
      "pageCount": 350,
      "ageRating": null,
      "contentRating": null,
      "metadataMatchScore": 0.95,
      "fileSizeKb": 1024
    }
  ],
  "page": 0,
  "size": 50,
  "totalElements": 150,
  "totalPages": 3,
  "hasNext": true,
  "hasPrevious": false
}
```

> `AppBookSummary` no longer carries `libraryName`, `subtitle`, `description`, `categories`, `publisher`, or `isbn13`. Fetch the detail endpoint for those.

### All Book IDs Matching Filters

```
GET /api/v1/app/books/ids
```

Same query params as List Books. Returns `200 List<Long>` — every book ID matching the filter, unpaged. Use for bulk selection.

### Book Detail

```
GET /api/v1/app/books/{bookId}
```

Response `200 AppBookDetail`:
```json
{
  "id": 123,
  "title": "Book Title",
  "authors": ["Author Name"],
  "thumbnailUrl": null,
  "readStatus": "READING",
  "personalRating": 5,
  "seriesName": "Series Name",
  "seriesNumber": 1.0,
  "libraryId": 1,
  "addedOn": "2026-01-01T00:00:00Z",
  "lastReadTime": "2026-03-20T14:00:00Z",
  "subtitle": "Optional Subtitle",
  "description": "Book description...",
  "categories": ["Fiction"],
  "publisher": "Publisher Name",
  "publishedDate": "2025-01-01",
  "pageCount": 350,
  "isbn13": "978-...",
  "language": "en",
  "goodreadsRating": 4.2,
  "goodreadsReviewCount": 1500,
  "libraryName": "Library Name",
  "shelves": [{ "id": 1, "name": "Favorites", "icon": "star", "bookCount": 25, "publicShelf": false }],
  "readProgress": 0.42,
  "primaryFileType": "EPUB",
  "fileTypes": ["EPUB", "PDF"],
  "files": [{ "id": 456, "bookId": 123, "fileName": "book.epub", "bookType": "EPUB", "book": true, "primary": true }],
  "coverUpdatedOn": "2026-01-15T10:30:00Z",
  "audiobookCoverUpdatedOn": null,
  "isPhysical": false,
  "epubProgress": {
    "cfi": "epubcfi(/6/4...)",
    "href": "chapter1.xhtml",
    "percentage": 0.42,
    "updatedAt": "2026-03-20T14:00:00Z"
  },
  "pdfProgress": { "page": 50, "percentage": 0.17, "updatedAt": "..." },
  "cbxProgress": { "page": 10, "percentage": 0.05, "updatedAt": "..." },
  "audiobookProgress": {
    "positionMs": 360000,
    "trackIndex": 2,
    "percentage": 0.25,
    "updatedAt": "..."
  },
  "koreaderProgress": {
    "percentage": 0.42,
    "device": "KOReader",
    "deviceId": "uuid-string",
    "lastSyncTime": "2026-03-20T14:00:00Z"
  }
}
```

> The per-format progress response shapes **do not** include `ttsPositionCfi` or `trackPositionMs`. Those remain on the write-side DTOs (`EpubProgress`, `AudiobookProgress`) but not on the read-side.

> `files[]` entries are `AppBookFile`: `id`, `bookId`, `fileName`, `bookType`, `archiveType`, `fileSizeKb`, `extension`, `addedOn`, plus the booleans `book`, `folderBased` and `primary`. The Java fields are `isBook` and `isPrimary`; the `is` prefix is stripped on serialisation, as with [Permissions](#permissions). Ember takes the file ID for progress pushes from the entry with `"primary": true`.

> This response has no `primaryFile`, `libraryPath` or `hardcoverBookId`. For the primary file name or the Hardcover ID, use the full book (`GET /api/v1/books/{bookId}`): `primaryFile.fileName` and `metadata.hardcoverBookId` (a string).

> Percentages are on different scales: `koreaderProgress.percentage` is 0–1, the per-format ones (`epubProgress.percentage` and siblings) are 0–100, and `readProgress` is 0–1. `readProgress` prefers the KOReader value, then Kobo, then the per-format value, so it can be stale when the per-format value is newer. `epubProgress` is only present when a CFI is stored.

### Book Progress (Standalone)

```
GET /api/v1/app/books/{bookId}/progress
```

Response `200 AppBookProgressResponse` — same nested progress objects as the detail, plus `readProgress`, `readStatus`, `lastReadTime`. Use when you need progress without the heavy detail payload.

```
PUT /api/v1/app/books/{bookId}/progress
```

Request `UpdateProgressRequest`:
```json
{
  "fileProgress": {
    "bookFileId": 456,
    "positionData": "epubcfi(/6/4...)",
    "positionHref": "chapter1.xhtml",
    "progressPercent": 42.0,
    "ttsPositionCfi": null,
    "contentSourceProgressPercent": 25.4
  },
  "dateFinished": null
}
```

Legacy per-format fields (`epubProgress`, `pdfProgress`, `cbxProgress`, `audiobookProgress`) are still accepted but marked `@Deprecated`. Response `200 OK`.

For a PDF or comic file, `positionData` is the page number as a string. Anything that is not a whole number fails the request with `400`; null is accepted but leaves `pdfProgress` out of later reads. The legacy `pdfProgress` is `{ page, percentage }`, both required.

- `bookFileId` and `progressPercent` (0–100) are required in `fileProgress`.
- When `fileProgress` is present the server stores `positionData` as the EPUB CFI and ignores `epubProgress`.
- A `bookFileId` that does not exist fails the whole request with `404 Book file not found`, even if `epubProgress` is also present.
- If no CFI is stored (null `positionData`, or legacy `epubProgress` with a null `cfi`), later reads omit `epubProgress` entirely.
- `contentSourceProgressPercent` (0–100) is how far into the chapter at `positionHref` the position is. The server uses the pair to place the bookmark on a Kobo, for libraries with KEPUB conversion on. When they are missing it works both out from the CFI, and failing that from `progressPercent`.
- A push that reaches 99.5% marks the book `READ` and sets the finish date if it has none. `dateFinished` in the request always replaces the stored date.

#### How Ember pushes

Ember sends the real CFI of the first text on the open page, computed with the same foliate-js code the web reader uses, so the web reader opens on the same text. When it has no CFI (a fixed-layout book, a page with no text) it sends the placeholder `epubcfi(/6/2)`, which only keeps `epubProgress` readable. The CFI goes in both `fileProgress.positionData` and `epubProgress.cfi`. Ember sends `fileProgress` for the primary file together with `epubProgress` as the fallback for when no primary file is known, and retries once with `epubProgress` alone on a `404`. For a PDF it sends the page number in `fileProgress.positionData` and no `epubProgress`; when no primary file is known, or on a `404`, it sends `pdfProgress` instead.

With a real CFI, Ember sends neither `positionHref` nor `contentSourceProgressPercent` and leaves the server to work them out from the CFI. With the placeholder it sends the chapter's href and the position within it from Readium's locator, when the locator has them. (The web reader sends a table-of-contents href in the first and never sends the second.)

Ember never sends `dateFinished`. The server sets it when a push completes the book, and sending it with every push would move the date each time a finished book is opened.

#### How Ember pulls

Which side is further along is decided by percentage, taking the furthest of `koreaderProgress`, `epubProgress` and `pdfProgress`. When the user accepts a remote position whose `epubProgress.cfi` is real, Ember opens the CFI's chapter and goes to the text it points at; otherwise, or if the CFI does not resolve in the local file, it goes to the percentage. The CFI is used only when `epubProgress` is the position the chosen percentage came from (within 0.2%), so a KOReader position that is further along is opened by percentage.

#### KOReader mirroring

Since v3.5.0 every native progress write also overwrites the user's KOReader progress record for that book: device and device ID `"Grimmory"`, percentage = percent / 100, and `progress` = an xpointer converted from the stored CFI, or null if the CFI cannot be converted. The last writer wins, so a later kosync push replaces it and vice versa. A kosync push does not update the per-format progress.

- On v3.5.0 this happens only when the KOReader user has both sync and "sync with web reader" enabled. After v3.5.0 that toggle is removed and mirroring happens whenever KOReader sync is enabled.
- Ember therefore pushes to Grimmory first and kosync second, which leaves Ember's device name and locator in the KOReader record.
- **The placeholder CFI must not contain a `!` step.** `epubcfi(/6/2)` fails to parse in the CFI-to-xpointer conversion, so the mirrored `progress` stays null. A parseable CFI would be converted to a start-of-book xpointer and handed to KOReader devices on the same account. What a KOReader device does with a null `progress` has not been tested.
- **A real CFI is mirrored as a real position.** When Ember pushes a real CFI, the mirrored `progress` is the xpointer converted from it. With kosync enabled in Ember that record is replaced a moment later by Ember's own push; with it disabled, the mirrored record stays. Neither case has been checked against a KOReader device.
- On pull, Ember takes the further along of `koreaderProgress` and `epubProgress`, since either can be the stale one.

### Search / Home Feeds

```
GET /api/v1/app/books/search?q=...&page=0&size=20
GET /api/v1/app/books/continue-reading?limit=10
GET /api/v1/app/books/continue-listening?limit=10
GET /api/v1/app/books/recently-added?limit=10
GET /api/v1/app/books/recently-scanned?limit=10
GET /api/v1/app/books/random?page=0&size=20&libraryId=...
```

`search` and `random` return `AppPageResponse<AppBookSummary>`; the home feeds return `List<AppBookSummary>`.

### Update Read Status

```
PUT /api/v1/app/books/{bookId}/status
```

Request: `{ "status": "READING" }`. Values: see [ReadStatus](#readstatus). Response `200`.

### Update Rating

```
PUT /api/v1/app/books/{bookId}/rating
```

Request: `{ "rating": 4 }`. Value: integer 1–5. Response `200`.

### Libraries

```
GET /api/v1/libraries
```

> **Note:** `/api/v1/app/libraries` throws 500 due to a lazy-relation bug. First seen on v3.0.0 and still the case on a live v3.5.0 server. Use `/api/v1/libraries` instead.

Response `200 List<GrimmoryLibraryFull>`:
```json
[
  {
    "id": 1,
    "name": "Library Name",
    "icon": "rocket",
    "iconType": "LUCIDE",
    "fileNamingPattern": "{author}/{title}",
    "paths": [{ "id": 5, "libraryId": 1, "path": "/books/fiction" }]
  }
]
```

> Since v3.5.0 `icon` is a bare Lucide name for libraries and shelves, and existing PrimeNG names were migrated (for example `home` → `house`, `cog` → `settings`). Older servers still send PrimeNG names, so `GrimmoryIconMapper` accepts both.

### Authors

```
GET /api/v1/app/authors
```

| Param | Type | Default |
|-------|------|---------|
| `page` | int | 0 |
| `size` | int | 30 |
| `sort` | string | `name` |
| `dir` | string | `asc` |
| `libraryId` | long | — |
| `search` | string | — |
| `hasPhoto` | boolean | — |

Response `200 AppPageResponse<AppAuthorSummary>`: items carry `id`, `name`, `asin`, `bookCount`, `hasPhoto`.

```
GET /api/v1/app/authors/{authorId}
```

Response `200 AppAuthorDetail`: `id`, `name`, `description`, `asin`, `bookCount`, `hasPhoto`.

### Series

```
GET /api/v1/app/series
```

| Param | Type | Default |
|-------|------|---------|
| `page` | int | 0 |
| `size` | int | 20 |
| `sort` | string | `recentlyAdded` |
| `dir` | string | `desc` |
| `libraryId` | long | — |
| `search` | string | — |
| `status` | string | — (`in-progress` for series with active progress) |

Response `200 AppPageResponse<AppSeriesSummary>`:
```json
{
  "content": [
    {
      "seriesName": "Series Name",
      "bookCount": 5,
      "seriesTotal": 10,
      "authors": ["Author"],
      "booksRead": 3,
      "latestAddedOn": "2026-03-01T00:00:00Z",
      "coverBooks": [
        { "bookId": 123, "coverUpdatedOn": "...", "seriesNumber": 1.0, "primaryFileType": "EPUB" }
      ]
    }
  ]
}
```

```
GET /api/v1/app/series/{seriesName}/books?page=0&size=20&sort=seriesNumber&dir=asc&libraryId=...
```

Response `200 AppPageResponse<AppBookSummary>`.

### Shelves

```
GET /api/v1/app/shelves
GET /api/v1/app/shelves/magic
GET /api/v1/app/shelves/magic/{magicShelfId}/books?page=0&size=20
```

- `AppShelfSummary`: `id`, `name`, `icon`, `bookCount`, `publicShelf`.
- `AppMagicShelfSummary`: `id`, `name`, `icon`, `iconType`, `publicShelf`.

### Filter Options

```
GET /api/v1/app/filter-options?libraryId=...&shelfId=...&magicShelfId=...
```

Response `200 AppFilterOptions` — a record with counted lists for every facet the list endpoint supports: `authors`, `languages`, `readStatuses`, `fileTypes`, `categories`, `publishers`, `series`, `tags`, `moods`, `narrators`, `ageRatings`, `contentRatings`, `matchScores`, `publishedYears`, `fileSizes`, `personalRatings`, per-provider rating buckets (`amazonRatings`, `goodreadsRatings`, `hardcoverRatings`, `lubimyczytacRatings`, `ranobedbRatings`, `audibleRatings`), `pageCounts`, `shelfStatuses`, comic facets (`comicCharacters`, `comicTeams`, `comicLocations`, `comicCreators`), `shelves`, `libraries`.

Each entry is `{ "name": "...", "count": N }`; `languages` adds a `code` field.

### Notebook — Books with Annotations

```
GET /api/v1/app/notebook/books?page=0&size=20&search=...
```

Response `200 AppPageResponse<AppNotebookBookSummary>` — `bookId`, `bookTitle`, `noteCount`, `authors`, `coverUpdatedOn`.

### Notebook — Entries for a Book

```
GET /api/v1/app/notebook/books/{bookId}/entries?page=0&size=20&types=...&search=...&sort=date_desc
```

Response `200 AppPageResponse<AppNotebookEntry>` — `id`, `type`, `bookId`, `text`, `note`, `color`, `style`, `chapterTitle`, `createdAt`, `updatedAt`.

`type` is `HIGHLIGHT` (an annotation), `NOTE` (a V2 book note; `text` is the passage, `note` the note) or `BOOKMARK` (`text` is its title). `id` is the id of that annotation, book note or bookmark, so ids are unique only within a type. Entries carry no CFI. `createdAt` has no zone and is in the server's local time.

Ember reads both notebook endpoints for the "Include Grimmory" switch on its Notes screen, and hides an entry whose id matches the `remoteId` of a highlight or bookmark it already holds.

### Notebook — Update / Delete

```
PUT    /api/v1/app/notebook/entries/{entryId}?type=ANNOTATION
DELETE /api/v1/app/notebook/entries/{entryId}?type=ANNOTATION
```

Update body: `{ "note": "...", "color": "#RRGGBB" }`. Both endpoints require the `type` query parameter.

---

## Books & Downloads

### Get Book (full)

```
GET /api/v1/books/{bookId}?withDescription=false
```

Returns the full `Book` DTO (richer than `AppBookDetail` — includes metadata locks, embedded file details, etc.). Used by Ember's metadata editor.

### Get Books by IDs

```
GET /api/v1/books/batch?ids=1,2,3&withDescription=false
```

### Download Book

```
GET /api/v1/books/{bookId}/download
```

Requires `canDownload` or admin. Returns binary with `Content-Disposition`.

### Download All Formats (ZIP)

```
GET /api/v1/books/{bookId}/download-all
```

Zip of every file for the book, or a single file if only one format exists.

### Stream Book Content

```
GET /api/v1/books/{bookId}/content?bookType=EPUB
```

Supports HTTP `Range` header for partial content (`206`). Used by the in-app reader.

### Replace Book Content

```
PUT /api/v1/books/{bookId}/content?bookType=PDF
```

Raw binary body. Used by the web document viewer to persist annotation layers. Requires `canEditMetadata`. Response `204`.

### Delete Books

```
DELETE /api/v1/books?ids=1,2,3
```

Requires `canDeleteBook` or admin. Response `BookDeletionResponse`.

### Create Physical Book

```
POST /api/v1/books/physical
```

Body: `CreatePhysicalBookRequest`. Requires `canManageLibrary` or admin. Response `201 Book`.

### Duplicate Detection

```
POST /api/v1/books/duplicates
```

Body: `DuplicateDetectionRequest`. Requires `canManageLibrary` or admin. Response `List<DuplicateGroup>`.

### Toggle Physical Flag

```
PATCH /api/v1/books/{bookId}/physical?physical=true
```

### Attach Book Files (merge formats)

```
POST /api/v1/books/{targetBookId}/attach-file
```

Body `AttachBookFileRequest`: `{ "sourceBookIds": [...], "moveFiles": false }`. Consolidates single-file books into alternative formats of the target.

### Viewer Settings

```
GET /api/v1/books/{bookId}/viewer-setting?bookFileId=456
PUT /api/v1/books/{bookId}/viewer-setting
```

### Shelves Assignment

```
POST /api/v1/books/shelves
```

Body:
```json
{
  "bookIds": [1, 2],
  "shelvesToAssign": [5],
  "shelvesToUnassign": [6]
}
```

### Recommendations

```
GET /api/v1/books/{id}/recommendations?limit=25
```

Max `limit` is 25.

### Embedded / ComicInfo Metadata

```
GET /api/v1/books/{bookId}/file-metadata
GET /api/v1/books/{bookId}/cbx/metadata/comicinfo
```

---

## Reading Progress

### Update Progress

```
POST /api/v1/books/progress
```

Request `ReadProgressRequest`:
```json
{
  "bookId": 123,
  "fileProgress": {
    "bookFileId": 456,
    "positionData": "epubcfi(/6/4[chap1]!/4/2/16,/1:0,/1:100)",
    "positionHref": "chapter1.xhtml",
    "progressPercent": 42.0,
    "ttsPositionCfi": null
  },
  "dateFinished": null
}
```

At least one of `fileProgress`, the deprecated per-format siblings, or `dateFinished` must be present. The rules under [Book Progress (Standalone)](#book-progress-standalone), including [KOReader mirroring](#koreader-mirroring), apply to this endpoint as well.

**Deprecated but still accepted** (siblings of `fileProgress`):
- `epubProgress`: `{ cfi, href, percentage, ttsPositionCfi }` — `percentage` required; `cfi` is no longer required, but without it reads omit `epubProgress`
- `pdfProgress`: `{ page, percentage }` — both required
- `cbxProgress`: `{ page, percentage }` — both required
- `audiobookProgress`: `{ positionMs, trackIndex, trackPositionMs, percentage }` — `positionMs` and `percentage` required

Response: `204 No Content`.

### Batch Read Status

```
POST /api/v1/books/status
```

Request: `{ "bookIds": [1, 2], "status": "READING" }`. Response: `List<BookStatusUpdateResponse>`.

### Reset Progress

```
POST /api/v1/books/reset-progress?type=BOOKLORE
```

Body: `List<Long>` (max 500). `type` is `BOOKLORE`, `KOREADER`, or `KOBO`. Response: `List<BookStatusUpdateResponse>`.

### Personal Rating

```
PUT /api/v1/books/personal-rating
```

Request: `{ "ids": [1, 2], "rating": 4 }` (record — use `ids` not `bookIds`). Response: `List<PersonalRatingUpdateResponse>`.

```
POST /api/v1/books/reset-personal-rating
```

Body: `List<Long>` (max 500).

### Reading Sessions

```
POST /api/v1/reading-sessions
```

Request `ReadingSessionRequest`:
```json
{
  "bookId": 123,
  "bookType": "EPUB",
  "startTime": "2026-03-26T10:00:00Z",
  "endTime": "2026-03-26T11:00:00Z",
  "durationSeconds": 3600,
  "startProgress": 0.40,
  "endProgress": 0.45,
  "progressDelta": 0.05,
  "startLocation": "epubcfi(...)",
  "endLocation": "epubcfi(...)"
}
```

Response: `202 Accepted`.

`startLocation` and `endLocation` follow Grimmory's own readers: a CFI for an EPUB and the 1-based page number for a PDF. Ember leaves either one out when it has no real CFI or page. The web UI shows them only when they are page numbers ("Page 3 → 10").

```
GET /api/v1/reading-sessions/book/{bookId}?page=0&size=5
```

Response: `Page<ReadingSessionResponse>` (includes `createdAt`, `durationFormatted`, etc. alongside the input fields).

---

## Annotations

### List

```
GET /api/v1/annotations/book/{bookId}
GET /api/v1/annotations/{annotationId}
```

Response item shape:
```json
{
  "id": 1,
  "userId": 42,
  "bookId": 123,
  "cfi": "epubcfi(/6/4...)",
  "text": "Highlighted text",
  "color": "#FFFF00",
  "style": "highlight",
  "note": "My note",
  "chapterTitle": "Chapter 1",
  "createdAt": "2026-01-15T10:30:00",
  "updatedAt": "2026-01-15T10:30:00"
}
```

### Create

```
POST /api/v1/annotations
```

Request:
```json
{
  "bookId": 123,
  "cfi": "epubcfi(...)",
  "text": "Selected text (max 5000, required)",
  "color": "#FFFF00",
  "style": "highlight",
  "note": "Optional note (max 5000)",
  "chapterTitle": "Chapter 1 (max 500)"
}
```

Styles (validated via `@Pattern`, not an enum): `highlight`, `underline`, `strikethrough`, `squiggly`.

### Update / Delete

```
PUT    /api/v1/annotations/{annotationId}    # body: { color, style, note }
DELETE /api/v1/annotations/{annotationId}    # 204
```

The CFI of an annotation cannot be changed after it is created.

### How Ember syncs highlights

A highlight is pushed with the real CFI of its selection and is held on the device when it has none. A highlight pulled from the server is placed in the book from its CFI the first time its chapter is opened. Highlights an older Ember pushed with a number in `cfi` are replaced by the repair action in the highlights sheet: it creates a copy with a real CFI and then deletes the original.

---

## Bookmarks

### List / Get

```
GET /api/v1/bookmarks/book/{bookId}
GET /api/v1/bookmarks/{bookmarkId}
```

Shape:
```json
{
  "id": 1,
  "userId": 42,
  "bookId": 123,
  "cfi": "epubcfi(...)",
  "positionMs": null,
  "trackIndex": null,
  "pageNumber": null,
  "title": "Bookmark name",
  "color": "#FFFF00",
  "notes": "...",
  "priority": 3,
  "createdAt": "...",
  "updatedAt": "..."
}
```

Use `cfi` for EPUB, `pageNumber` for PDF, `positionMs`/`trackIndex` for audiobooks.

### Create / Update / Delete

```
POST   /api/v1/bookmarks
PUT    /api/v1/bookmarks/{bookmarkId}
DELETE /api/v1/bookmarks/{bookmarkId}
```

Create request:
```json
{
  "bookId": 123,
  "cfi": "epubcfi(...)",
  "positionMs": null,
  "trackIndex": null,
  "pageNumber": null,
  "title": "Bookmark name"
}
```

Update request (all optional): `title` (max 255), `cfi` (max 500), `color` (hex), `notes` (max 2000), `priority` (1–5), `pageNumber` (min 1).

### How Ember syncs bookmarks

An EPUB bookmark is pushed with the real CFI of the first text on its page and is held on the device when it has none. Ember does not send `pageNumber`, so PDF bookmarks are not synced.

Bookmarks an older Ember pushed with a number in `cfi` are fixed by the repair action in the bookmarks sheet: it sends a `PUT` with only `cfi` set. The server leaves fields that are null or absent in an update as they are (checked against v3.5.0), so the title, colour and notes are kept.

---

## Book Notes (V2 - CFI-based)

CFI-anchored notes, separate from annotations.

```
GET    /api/v2/book-notes/book/{bookId}
GET    /api/v2/book-notes/{noteId}
POST   /api/v2/book-notes
PUT    /api/v2/book-notes/{noteId}
DELETE /api/v2/book-notes/{noteId}
```

Create request:
```json
{
  "bookId": 123,
  "cfi": "epubcfi(...)",
  "selectedText": "passage (max 5000)",
  "noteContent": "note body (required)",
  "color": "#FFFF00",
  "chapterTitle": "Chapter 1 (max 500)"
}
```

Update request: `noteContent`, `color`, `chapterTitle`.

---

## Shelves

```
GET    /api/v1/shelves
POST   /api/v1/shelves
GET    /api/v1/shelves/{shelfId}/books
POST   /api/v1/shelves/{shelfId}/books           # { "bookId": 123 }
DELETE /api/v1/shelves/{shelfId}/books/{bookId}
```

Create body: `{ "name": "...", "icon": "star", "publicShelf": false }`.

Magic-shelf CRUD lives under `/api/v1/magic-shelves` (admin-configured; most clients only read via the app endpoints above).

---

## OPDS Catalog

OPDS 1.2 Atom XML. Accepts JWT Bearer OR HTTP Basic Auth.

### Navigation Feeds

```
GET /api/v1/opds/
GET /api/v1/opds/libraries
GET /api/v1/opds/shelves
GET /api/v1/opds/magic-shelves
GET /api/v1/opds/authors
GET /api/v1/opds/series
```

All return `application/atom+xml;profile=opds-catalog;kind=navigation`.

Since v3.5.0 the `authors` and `series` feeds are paginated: `?page=1&size=50` (one-based, default 50, maximum 100). A feed with more pages carries a feed-level link:

```xml
<link rel="next" href="/api/v1/opds/authors?page=2&amp;size=50"
      type="application/atom+xml;profile=opds-catalog;kind=navigation"/>
```

Ember follows `rel="next"` on navigation feeds until it runs out (capped at 50 pages) so the whole list is shown. Acquisition feeds are paginated the same way and are paged on demand.

### Acquisition Feeds

```
GET /api/v1/opds/catalog
GET /api/v1/opds/recent
GET /api/v1/opds/surprise
```

### Search

```
GET /api/v1/opds/search.opds       # OpenSearch description (public, no auth)
GET /api/v2/opds/search.opds
```

### Download & Cover

```
GET /api/v1/opds/{bookId}/download
GET /api/v1/opds/{bookId}/download?fileId=789       # specific format
GET /api/v1/opds/{bookId}/cover
```

Since v3.5.0 audiobook entries include cover links and the cover endpoint falls back to the audiobook cover. On v3.0.0 audiobooks had no cover link in OPDS.

### OPDS User Admin (v2)

Admin-only CRUD for OPDS/Basic-auth users:

```
GET    /api/v2/opds-users
POST   /api/v2/opds-users
PATCH  /api/v2/opds-users/{id}
DELETE /api/v2/opds-users/{id}
```

### OPDS Entry Example

```xml
<?xml version="1.0" encoding="UTF-8"?>
<feed xmlns="http://www.w3.org/2005/Atom"
      xmlns:opds="http://opds-spec.org/2010/catalog">
  <title>Grimmory OPDS Catalog</title>
  <entry>
    <title>Book Title</title>
    <author><name>Author Name</name></author>
    <link href="/api/v1/opds/123/download"
          rel="http://opds-spec.org/acquisition"
          type="application/epub+zip"/>
    <link href="/api/v1/opds/123/cover"
          rel="http://opds-spec.org/image"
          type="image/jpeg"/>
  </entry>
</feed>
```

---

## KoReader / Kosync

KOReader-compatible sync endpoints. Custom header auth.

### Auth Headers

```
x-auth-user: <username>
x-auth-key: <MD5 of password>
```

Accept `application/vnd.koreader.v1+json` on requests.

### Authorize

```
GET /api/koreader/users/auth
```

Response `200`:
```json
{ "username": "<username>" }
```

> Grimmory sends `{"username": "..."}`; earlier documentation showing `{"key": "user_key"}` was incorrect. Clients typically only check the status code.

### User Registration

```
POST /api/koreader/users/create
```

Always `403 Forbidden`. Users must be created via the Grimmory web UI.

### Get Progress

```
GET /api/koreader/syncs/progress/{bookHash}
```

`bookHash` is a partial MD5 matching KOReader's algorithm.

Response `200`:
```json
{
  "timestamp": 1711440600,
  "document": "abc123hash",
  "percentage": 0.67,
  "progress": "{\"chapter\":\"Chapter 5\"}",
  "device": "KOReader",
  "device_id": "uuid-string"
}
```

### Update Progress

```
PUT /api/koreader/syncs/progress
```

Request body uses the same shape as the GET response. Response: `{ "status": "progress updated" }`.

### KoReader User Settings (Grimmory-side)

```
GET   /api/v1/koreader-users/me
PUT   /api/v1/koreader-users/me                                   # body: { username, password }
PATCH /api/v1/koreader-users/me/sync?enabled=true
PATCH /api/v1/koreader-users/me/sync-progress-with-booklore?enabled=true
```

`KoreaderUser` response includes `username`, `password`, `passwordMD5`, `syncEnabled`, `syncWithBookloreReader`. Requires `canSyncKoReader` or admin.

> The `sync-progress-with-booklore` toggle and `syncWithBookloreReader` exist up to v3.5.0 and are removed after it. See [KOReader mirroring](#koreader-mirroring) for what the toggle controls.

> A progress record written by the server's own mirroring has device `"Grimmory"` and may have a null `progress`. A book that is known but has no KOReader progress returns `200` with `percentage: null`; an unknown hash returns `404`.

---

## Reading Stats (`/api/v1/stats/reading`, v3.6.0+)

Replaces `/user-stats` (deprecated in v3.6.0). Same permission (`canAccessUserStats` or admin). Every endpoint takes `tz` (IANA zone; **defaults to UTC**, where `/user-stats` used the server's zone) and optional book filters `facet`, `facet_logic`, `query`. Weekdays are ISO (1 = Monday). Unlike `/user-stats`, **audiobook listening counts**. Ember tries these first and falls back to `/user-stats` when they are missing (servers before 3.6.0 answer with their web page).

| Endpoint | Response | Ember uses it for |
|---|---|---|
| `GET days?year=YYYY` | `{rows:[{day:"YYYY-MM-DD", sessions}], streaks:{current, longest, readingDays}}`. `rows` are only days with sessions, in that year; `streaks` are all time (`current` counts a run that ended yesterday). | Streak numbers; the 52-week grid from this year's and last year's `rows`. |
| `GET week?week=YYYY-Www` | `{rows:[{bookId, title, format, start, end}], truncated}`; sessions overlapping the ISO week, instants (`…Z`), at most 200. No duration. | Weekly timeline (duration = end − start; times shown in the device's zone). |
| `GET slots?period=all\|YYYY\|YYYY-MM\|YYYY-Www` | `{rows:[{weekday, hour, seconds}], days:[7 counts, Monday first]}` | Peak hours (sum by hour), favourite days (sum by weekday), the weekday × time grid. |
| `GET distribution/{status\|rating\|stopped}` | `{rows:[{value, books}], other?, average?}`; `value` is a status name, a number or null. Counts books the user can see, `UNSET` included. | Status counts. |
| `GET genres` | `{rows:[{genre, seconds}]}`, top 36 by time. No book or session counts. | Genre time (the "N books" label is hidden on 3.6+). |
| `length`, `comparison`, `decade`, `flow`, `activity`, `series`, `series/summary`, `profile`, `days-to-finish?year` | See `StatsResponses.java`. | Not used. |

`/api/v1/stats/library/...` (`distribution/{dimension}`, `top/{kind}`) needs `canAccessLibraryStats`; Ember doesn't use it.

Gone with `/user-stats` (no equivalent on 3.6+): page-turner scores, all-time reading dates, per-session scatter points, session counts per hour or weekday, the progress buckets. Ember no longer calls `heatmap`, `dates` or `page-turner-scores`.

## User Stats

> **Deprecated in v3.6.0, for removal.** Ember calls these only on servers before 3.6.0. See [Reading Stats](#reading-stats-apiv1statsreading-v360).

All endpoints require `canAccessUserStats` or admin. All under `/api/v1/user-stats/`.

### Reading

| Endpoint | Query | Response |
|----------|-------|----------|
| `GET /reading/heatmap` | `year: int` | `List<{date, count}>` |
| `GET /reading/heatmap/monthly` | `year, month: int` | `List<{date, count}>` |
| `GET /reading/timeline` | `year, week: int` | `List<ReadingSessionTimelineResponse>` |
| `GET /reading/speed` | `year: int` | `List<ReadingSpeedResponse>` |
| `GET /reading/peak-hours` | `year?, month?: int` | `List<{hourOfDay, sessionCount, totalDurationSeconds}>` |
| `GET /reading/favorite-days` | `year?, month?: int` | `List<{dayOfWeek, dayName, sessionCount, totalDurationSeconds}>` |
| `GET /reading/genres` | — | `List<GenreStatisticsResponse>` |
| `GET /reading/completion-timeline` | `year: int` | `List<CompletionTimelineResponse>` |
| `GET /reading/book-completion-heatmap` | — | `List<BookCompletionHeatmapResponse>` |
| `GET /reading/page-turner-scores` | — | `List<PageTurnerScoreResponse>` |
| `GET /reading/completion-race` | `year: int` | `List<CompletionRaceResponse>` |
| `GET /reading/book-distributions` | — | `BookDistributionsResponse { ratingDistribution, progressDistribution, statusDistribution }` |
| `GET /reading/dates` | — | `List<{date, count}>` |
| `GET /reading/session-scatter` | `year: int` | `List<{hourOfDay, durationMinutes, dayOfWeek}>` |
| `GET /reading/streak` | — | `ReadingStreakResponse { currentStreak, longestStreak, totalReadingDays, last52Weeks: [{date, active}] }` |
| `GET /reading/book-timeline` | `year: int` | `List<BookTimelineResponse>` |

### Listening (audiobook)

| Endpoint | Query |
|----------|-------|
| `GET /listening/heatmap/monthly` | `year, month` |
| `GET /listening/weekly-trend` | `weeks` (default 26) |
| `GET /listening/completion` | — |
| `GET /listening/monthly-pace` | `months` (default 12) |
| `GET /listening/finish-funnel` | — |
| `GET /listening/peak-hours` | `year?, month?` |
| `GET /listening/genres` | — |
| `GET /listening/authors` | — |
| `GET /listening/session-scatter` | — |
| `GET /listening/longest-books` | — |

---

## EPUB / PDF / CBX Readers

Server-side streaming for the web reader; Ember mostly doesn't use these because it reads local files via Readium.

### EPUB

```
GET /api/v1/epub/{bookId}/info?bookType=EPUB
GET /api/v1/epub/{bookId}/file/{*filePath}
```

Info returns spine, manifest, TOC, metadata. The file endpoint serves individual files inside the EPUB (chapters, CSS, images, fonts) with cache headers.

### PDF

```
GET /api/v1/pdf/{bookId}/info?bookType=PDF
GET /api/v1/pdf/{bookId}/pages?bookType=PDF
```

Info returns `{ id, title, pageCount, outline, ... }`. Pages returns `[1, 2, …, N]`.

### CBX

```
GET /api/v1/cbx/{bookId}/pages?bookType=CBX
GET /api/v1/cbx/{bookId}/page-info?bookType=CBX
GET /api/v1/cbx/{bookId}/page-dimensions?bookType=CBX
```

---

## Audiobook Reader

```
GET /api/v1/audiobooks/{bookId}/info?bookType=AUDIOBOOK
GET /api/v1/audiobooks/{bookId}/stream?bookType=AUDIOBOOK&trackIndex=0
GET /api/v1/audiobooks/{bookId}/track/{trackIndex}/stream
GET /api/v1/audiobooks/{bookId}/cover
```

Streams support HTTP `Range` (`206`). The stream/cover endpoints also accept a `?token=<jwt>` query parameter for media players that can't set headers.

`AudiobookInfo` response includes the list of tracks, total duration, chapter markers, cover URL, etc.

---

## Uploads & Bookdrop

### Upload Book

```
POST /api/v1/files/upload
```

Multipart form: `file`, `libraryId`, `pathId`. Requires `canUpload` or admin. Response `204`.

### Upload to Bookdrop

```
POST /api/v1/files/upload/bookdrop
```

Multipart form: `file`. Same permission. Response `200 Book`.

### Bookdrop Management

```
GET  /api/v1/bookdrop/notification
GET  /api/v1/bookdrop/files?status=...&page=0&size=20&sort=...
POST /api/v1/bookdrop/imports/finalize
POST /api/v1/bookdrop/files/discard
POST /api/v1/bookdrop/rescan
POST /api/v1/bookdrop/files/extract-pattern
POST /api/v1/bookdrop/files/bulk-edit
```

All require `canAccessBookdrop` or admin.

Finalize body:
```json
{
  "selectAll": false,
  "excludedIds": [],
  "files": [
    { "fileId": 1, "libraryId": 2, "pathId": 3, "metadata": {...} }
  ],
  "defaultLibraryId": 2,
  "defaultPathId": 3
}
```

> **Note:** `pathId` is required. Omitting it (sending `null`) results in the file being counted as failed with no error detail returned.
> `metadata` can be omitted (`null`) if no edits were made.

Finalize response:
```json
{
  "totalFiles": 5,
  "successfullyImported": 4,
  "failed": 1,
  "processedAt": "2026-04-22T10:00:00Z",
  "results": []
}
```

> **Note:** `results` is always an empty array in observed server responses — per-file error detail is not populated. Failure reasons must be inferred from context.

---

## File Organization

```
POST /api/v1/files/move
```

Body:
```json
{
  "bookIds": [1, 2],
  "moves": [
    { "bookId": 1, "targetLibraryId": 5, "targetLibraryPathId": 10 }
  ]
}
```

Requires `canManageLibrary` or admin.

---

## Metadata Management

### Prospective (SSE)

```
POST /api/v1/books/{bookId}/metadata/prospective
```

Returns a `text/event-stream` of candidate `BookMetadata` records fetched from configured providers. Body: optional `FetchMetadataRequest`.

A provider that is disabled on the server returns nothing and no error. `provider` is set only on these candidates; it is not stored with the book.

### Providers

```
GET /api/v1/metadata/providers
```

New in v3.5.0 (`404` on older servers). Any authenticated user. Response `200`:

```json
[
  { "name": "Amazon", "enabled": true },
  { "name": "Google", "enabled": false }
]
```

`name` is a `MetadataProvider` value; `OpenLibrary` and `AppleBooks` are new in v3.5.0 and disabled by default. Ember offers only the enabled providers in the search form and falls back to Amazon, GoodReads, Google and Hardcover when this endpoint is missing.

### Save Metadata

```
PUT /api/v1/books/{bookId}/metadata?mergeCategories=false&replaceMode=REPLACE_ALL
```

Body: `MetadataUpdateWrapper` (book metadata fields plus lock flags). Response: updated `BookMetadata`.

### Bulk & Admin

```
PUT  /api/v1/books/bulk-edit-metadata
PUT  /api/v1/books/metadata/toggle-all-lock
PUT  /api/v1/books/metadata/toggle-field-locks
POST /api/v1/books/metadata/recalculate-match-scores      # admin
POST /api/v1/books/metadata/manage/consolidate
POST /api/v1/books/metadata/manage/delete
POST /api/v1/books/metadata/isbn-lookup
GET  /api/v1/books/metadata/detail/{provider}/{providerItemId}
```

### Metadata Covers

```
POST /api/v1/books/{bookId}/metadata/cover/upload            # multipart file
POST /api/v1/books/{bookId}/metadata/cover/from-url          # { "url": "..." }
POST /api/v1/books/{bookId}/metadata/audiobook-cover/upload
POST /api/v1/books/{bookId}/metadata/audiobook-cover/from-url
POST /api/v1/books/{bookId}/metadata/covers                  # SSE: Flux<CoverImage>
POST /api/v1/books/{bookId}/regenerate-cover
POST /api/v1/books/{bookId}/regenerate-audiobook-cover
POST /api/v1/books/{bookId}/generate-custom-cover
POST /api/v1/books/{bookId}/generate-custom-audiobook-cover
POST /api/v1/books/regenerate-covers?missingOnly=false
POST /api/v1/books/bulk-regenerate-covers                    # body: { bookIds: [...] }
POST /api/v1/books/bulk-generate-custom-covers
POST /api/v1/books/bulk-upload-cover                         # multipart: file + bookIds
```

---

## Covers & Media

```
GET /api/v1/media/book/{bookId}/cover
GET /api/v1/media/book/{bookId}/thumbnail
GET /api/v1/media/book/{bookId}/audiobook-cover
GET /api/v1/media/book/{bookId}/audiobook-thumbnail
GET /api/v1/media/book/{bookId}/cbx/pages/{pageNumber}?bookType=CBX
GET /api/v1/media/author/{authorId}/photo
GET /api/v1/media/author/{authorId}/thumbnail
GET /api/v1/media/bookdrop/{bookdropId}/cover
```

All return JPEGs with `Cache-Control`.

---

## Kobo Sync

Kobo e-reader compatibility under `/api/kobo/{token}/v1/...`. Token-based auth via URL path. Ember does not consume these.

```
POST /api/kobo/{token}/v1/auth/device
GET  /api/kobo/{token}/v1/initialization
GET  /api/kobo/{token}/v1/library/sync
GET  /api/kobo/{token}/v1/library/{bookId}/metadata
GET  /api/kobo/{token}/v1/library/{bookId}/state
PUT  /api/kobo/{token}/v1/library/{bookId}/state
GET  /api/kobo/{token}/v1/books/{bookId}/download
GET  /api/kobo/{token}/v1/books/{imageId}/thumbnail/{width}/{height}/{isGreyscale}/image.jpg
POST /api/kobo/{token}/v1/analytics/gettests
POST /api/kobo/{token}/v1/analytics/event
POST /api/kobo/{token}/v1/products/{bookId}/nextread
DELETE /api/kobo/{token}/v1/library/{bookId}
# plus a catch-all proxy at /api/kobo/{token}/**
```

---

## Komga Compatibility

Komga API v1 compatibility for comic reader apps (OPDS Basic-auth).

```
GET /komga/api/v1/libraries
GET /komga/api/v1/libraries/{libraryId}
GET /komga/api/v1/series?library_id=&page=0&size=20&unpaged=false
GET /komga/api/v1/series/{seriesId}
GET /komga/api/v1/series/{seriesId}/books
GET /komga/api/v1/series/{seriesId}/thumbnail
GET /komga/api/v1/books?library_id=&page=0&size=20
GET /komga/api/v1/books/{bookId}
GET /komga/api/v1/books/{bookId}/pages
GET /komga/api/v1/books/{bookId}/pages/{pageNumber}?convert=png
GET /komga/api/v1/books/{bookId}/file
GET /komga/api/v1/books/{bookId}/thumbnail
GET /komga/api/v1/collections?page=0&size=20
GET /komga/api/v2/users/me
```

Supports `?clean=true` to strip nulls, empty arrays, and `*Lock` fields from responses.

---

## Settings & Admin

### App Settings

```
GET  /api/v1/settings                # authenticated
PUT  /api/v1/settings                # admin; body: List<{ name, value }>
POST /api/v1/settings/oidc/test      # admin
GET  /api/v1/public-settings         # public
```

### Version & Health

```
GET /api/v1/version                  # { "version": "..." }
GET /api/v1/version/changelog        # List<ReleaseNote>
GET /api/v1/healthcheck              # public; { code, message: "Pong", data: { status, message, version, timestamp } }
```

### User Stats (see [User Stats](#user-stats))

---

## WebSocket (STOMP)

Endpoint: `ws://<server>:<port>/ws`

Auth: JWT in STOMP `Authorization` header.

Destinations:
- `/topic/*` — broadcast (library scan progress, metadata updates)
- `/queue/*` — point-to-point
- `/user/*` — per-user notifications

---

## Enums & Types

### ReadStatus

`UNREAD`, `READING`, `RE_READING`, `READ`, `PARTIALLY_READ`, `PAUSED`, `WONT_READ`, `ABANDONED`, `UNSET`

### BookFileType

`PDF`, `EPUB`, `CBX` (cbz/cbr/cb7), `FB2`, `MOBI`, `AZW3` (azw3/azw), `AUDIOBOOK` (m4b/m4a/mp3/opus). Older names `KEPUB` / `KFX` no longer appear in the enum.

### ResetProgressType

`BOOKLORE`, `KOREADER`, `KOBO`

### Annotation Style

Validated via `@Pattern`, not an enum: `highlight`, `underline`, `strikethrough`, `squiggly`.

### Color Format

Hex string `#RRGGBB` (e.g., `#FFFF00`).

### Percentage

Float `0.0` to `1.0` for kosync, `koreaderProgress` and `readProgress`. Per-format progress (`epubProgress.percentage`, `fileProgress.progressPercent` and siblings) is `0` to `100`.

### CFI

`epubcfi(/6/4[chap1]!/4/2/16,/1:0,/1:100)`

### Timestamps

ISO 8601 (`2026-03-26T10:30:00Z`). Unix seconds for kosync.

### Pagination (AppPageResponse)

```json
{
  "content": [],
  "page": 0,
  "size": 20,
  "totalElements": 0,
  "totalPages": 0,
  "hasNext": false,
  "hasPrevious": false
}
```

The classic Spring `Page<T>` wrapper (used by `/api/v1/books/page`, `/api/v1/reading-sessions/book/*`, `/api/v1/bookdrop/files`) carries the same data under different keys — Ember treats them as interchangeable.

---

## Error Handling

### Standard Error Response

```json
{
  "status": 400,
  "message": "Validation error",
  "errors": ["field: error message"]
}
```

### HTTP Status Codes

| Code | Meaning |
|------|---------|
| 200 | OK |
| 201 | Created |
| 202 | Accepted (async) |
| 204 | No Content |
| 206 | Partial Content (range) |
| 302 | Found (OIDC redirect) |
| 400 | Bad Request |
| 401 | Unauthorized |
| 403 | Forbidden |
| 404 | Not Found |
| 409 | Conflict (duplicate) |
| 429 | Rate Limited |
| 500 | Internal Server Error |
| 503 | Service Unavailable |

### Error Types

`BOOK_NOT_FOUND`, `LIBRARY_NOT_FOUND`, `SHELF_NOT_FOUND`, `INVALID_CREDENTIALS`, `GENERIC_UNAUTHORIZED`, `PERMISSION_DENIED`, `FORBIDDEN`, `METADATA_LOCKED`, `RATE_LIMITED`, `FORMAT_NOT_ALLOWED`, `FILE_TOO_LARGE`, `TASK_ALREADY_RUNNING`, `REMOTE_AUTH_DISABLED`.

---

## Security Filter Chain

Processed in order:

1. OPDS Basic Auth Filter
2. Komga Basic Auth Filter
3. KoReader Auth Filter
4. Kobo Auth Filter
5. Cover JWT Filter
6. Custom Font JWT Filter
7. EPUB Streaming JWT Filter
8. Audiobook Streaming JWT Filter
9. Dual JWT Authentication Filter (Bearer header / query param)

---

## Permissions

Granular flags on `UserPermissions` (serialized with the `is` prefix stripped, so `isAdmin` becomes `"admin": true`):

- `admin` — full access
- `canUpload`, `canDownload`, `canAccessBookdrop`
- `canEditMetadata`, `canManageLibrary`, `canDeleteBook`
- `canSyncKoReader`, `canSyncKobo`, `canEmailBook`, `canAccessOpds`
- `canManageMetadataConfig`, `canAccessLibraryStats`, `canAccessUserStats`
- `canAccessTaskManager`, `canManageGlobalPreferences`
- `canManageIcons`, `canManageFonts`, `canMoveOrganizeFiles`
- `canBulkAutoFetchMetadata`, `canBulkCustomFetchMetadata`, `canBulkEditMetadata`
- `canBulkRegenerateCover`, `canBulkLockUnlockMetadata`
- `canBulkResetBookloreReadProgress`, `canBulkResetKoReaderReadProgress`, `canBulkResetBookReadStatus`
- `demoUser` (serialized form of `isDemoUser`)

Enforced on endpoints via `@PreAuthorize("@securityUtil.<flag>() or @securityUtil.isAdmin()")` and custom `@CheckBookAccess` / `@CheckLibraryAccess` aspects.
