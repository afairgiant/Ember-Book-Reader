# PR 3: filter options, series list, cleanup

Branch: `refactor/grimmory-facets-series`
Depends on: PR 1 (fallback helper, browse wire models).
Mapping reference: [README.md](README.md)

## Goal

Move the last two `/api/v1/app/*` calls: `app/filter-options` and `app/series`. If Grimmory removes them
before it ships a real replacement, Ember should degrade instead of breaking.

## Status of the two endpoints (Grimmory 3.6.0)

- **`app/filter-options`** can be replaced now:
  - 3.6: `GET /api/v1/books/facets/{name}`, values paged, with `search`.
  - 3.3–3.5: `GET /api/v1/books/facets`, with every group's values inline, at most 100 per facet.
  - 3.0–3.2: no facet API. Keep `app/filter-options`.
- **`app/series`** has **no full replacement**. Grimmory's own web sidebar still calls it
  (`app.sidebar.component.ts`, around line 281), and its series browser downloads every book and builds
  series client-side.
  - The closest is `GET /api/v1/books/facets/series` (3.6): series names with book counts only. There is
    no `seriesTotal`, `booksRead`, authors, covers or server-side sort.
  - So keep calling `app/series` and add a degraded fallback for when it disappears.

---

## Part A: filter options (`GrimmoryAppClient.getFilterOptions`, around line 310)

Today `LibraryViewModel.kt` (around line 220) uses `authors[]{name,count}` and
`languages[]{code,label,count}`. `readStatuses` and `fileTypes` are decoded; check whether the filter
sheet reads them.

- [ ] New `GrimmoryFeature.FACETS_BY_NAME`, a 3-level chain:
  1. 3.6 (`FACETS_BY_NAME`): `GET books/facets/author` and `GET books/facets/language`, each with the
     scope facet, `facet_logic=or`, `size=100`, and paged until done or a cap (say 1,000 authors). On a
     404 →
  2. 3.3–3.5 (`BROWSE_BOOKS`): `GET books/facets` with the scope facet and `facet_logic=or`. Take the
     `author` and `language` groups' inline links. When missing (an HTML reply or a 404) →
  3. 3.0–3.2: today's `app/filter-options`.
- [ ] Scope parameter: `libraryId` → `facet=library:{id}`; `shelfId` → `facet=shelf:{id}`;
      `magicShelfId` → `facet=shelf:magic:{id}`.
- [ ] Wire model `GrimmoryFacetGroups(facets: List<GrimmoryFacetGroup(metadata: {key, title, hasItems?}, links: List<GrimmoryFacetLink(title?, value?, properties: {numberOfItems?}?)>)>)`.
      Leave `rel` undeclared, since it can be a string or an array.
- [ ] Map: author → `GrimmoryFilterItem(name = value ?: title, count = numberOfItems)`. Language →
      `GrimmoryLanguageItem(code = value, label = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault()).ifBlank { null }, count)`.
      That gives back the label the facet API doesn't send.
- [ ] **Check the facet key names on 3.3 and 3.6** (`author` vs `authors`, `language`) against a live
      `/books/facets` response before coding. Capture it as test JSON.
- [ ] **Check how the selected filter values are sent back.** PR 1's `getBooks` sends
      `facet=author:{name}`. The value from the facet link must be the same string the server matches on
      (it could be an id rather than a name). Use the link's `value` verbatim.
- [ ] Tests:
  - each level of the chain, from captured 3.5 and 3.6 JSON;
  - a 404 at each step;
  - language label mapping ("en" → "English", unknown code → null);
  - the `LibraryViewModelTest` around line 107 still passes.

## Part B: series list (`GrimmoryAppClient.getSeries`, around line 236; `CatalogViewModel.kt`, around lines 514–540)

Primary: keep `app/series` (it's the only source of `booksRead`, `seriesTotal` and covers).

- [ ] Wrap it in a fallback (`GrimmoryFeature.APP_SERIES`). When missing (an HTML reply or a 404), use the degraded path:
  - 3.6+: page through `GET books/facets/series?size=100` → `GrimmoryAppSeries(seriesName = value,
    bookCount = numberOfItems)`, with no authors, covers, `booksRead` or `seriesTotal`.
  - Sort client-side by name or book count. Progress-based sorts aren't possible, so the sort menu should
    offer only those two in degraded mode. Expose a `degraded` flag in `CatalogUiState.SeriesSuccess`.
  - Covers: the series card must cope with empty `coverBooks` (check `SeriesCoverBook` rendering). Lazily
    loading the first book's cover via `getSeriesBooks(name, size=1)` per visible card is optional, and
    only if it's cheap.
  - Before 3.6 with `app/series` gone can't happen (the removal is in a later version), so no third level
    is needed.
- [ ] Tests: `CatalogViewModelSeriesTest` (around line 111) still passes. Add a test: 404 on `app/series` →
      the facets path, with the right entries and the degraded flag.
- [ ] **Upstream:** open an issue or discussion on grimmory-tools/grimmory asking for a non-deprecated
      series summary endpoint (name, book count, series total, books read, authors, cover book ids, server
      sort), or for `app/series` to be un-deprecated. Link it here: _(issue link)_.
      When it ships, swap the primary path to it and keep `app/series` as the legacy branch.

## Part C: cleanup and guard rails

- [ ] Grep `core/src/main` for `/api/v1/app/` and `/api/v1/user-stats/`. Every hit must sit inside a
      legacy branch of `GrimmoryEndpointFallback`. Add a short comment on each: `// legacy: Grimmory < X.Y`.
- [ ] Optional: a unit test that scans the client sources and fails if `/api/v1/app/` appears outside an
      allow-list, so new code can't reintroduce it.
- [ ] `docs/grimmory-api.md`: facets section, series status, and a table of the fallbacks with each one's
      minimum server version.
- [ ] `CLAUDE.md` "Known Limitations": add the series degraded mode, if it's reachable.

## Part D: later (not this PR), tracked here so it isn't forgotten

- [ ] When Grimmory actually removes `/api/v1/app/*` (watch the release notes for 3.7+), run the full
      device checklists from PR 1 and PR 2 against that release.
- [ ] When Ember raises its minimum Grimmory version:
  - to ≥ 3.3: delete the `BROWSE_BOOKS` legacy branches;
  - to ≥ 3.6: delete the `STATS_V2` legacy branches and the 3.3–3.5 facets level.
- [ ] Re-check `KomgaController` and the deprecated metadata-detail endpoints: Ember doesn't use them
      today (verified for 3.6.0).

## On-device checks

- [ ] On 3.6, the library filter sheet:
  - authors list (search, counts);
  - languages with readable names;
  - filtering by each one gives the same books as the web UI's filter.
- [ ] The same, scoped to a shelf and to a magic shelf.
- [ ] On a 3.5 server (or with the fallback forced in debug), the filter sheet still fills.
- [ ] The series tab is unchanged on 3.6. In a debug build with `app/series` forced to 404, the degraded
      list shows names and counts, and opening a series works.

## Done when

- `filter-options` reads facets on 3.3+.
- `app/series` survives its removal in degraded form.
- No deprecated path is used outside a commented legacy branch.
- The upstream issue is filed.

---

## Outcome (2026-12-20)

Done on `refactor/grimmory-facets-series` (stacked on #110). Checked on a phone against Grimmory 3.6+:

- **Filter options.** Opening My Library calls `books/facets/author` and `books/facets/language` with
  `facet=library:1`. The sheet lists the authors with counts scoped to the library (Howard Pyle 1, not his
  2 overall) and "English (7)", named on the device from the `en` code. Picking Bram Stoker sends
  `facet=author:bram stoker` and shows Dracula alone.
- **Series.** Still read from `app/series` first, as intended: Gothic Classics, 2 books. The facet fallback
  can't be reached on a real server yet (3.6 and 3.7 both still have `app/series`); it is unit-tested.

Changes from the plan:
- **No "degraded" flag in the UI.** The cover stack already shows a placeholder when a series has no cover
  books. The two sorts the facet can't do ("Most Read", "Recent") fall back to sorting by name.
- **`GrimmoryFeature.availability`** replaces `since`: `APP_SERIES` is an endpoint that will be *removed*.
- **Cleanup check:** every remaining deprecated path sits in a fallback. The optional source-scanning
  test was skipped.
- **Also fixed:** the `FileMoveRequest.bookIds` comment, which PR 1's step 5 listed.
- **Not done (needs the user):** the upstream issue asking Grimmory for a series summary endpoint to
  replace `app/series`.
