# Migration plan: AGP 9.1 and Readium 3.4.0

Status: **planned**, to be done after the Grimmory 3.6 work (`docs/grimmory-3.6-migration/`).
Written 2026-12-20 from what was found while trying to upgrade Readium for one bug.

## Why

Readium 3.1.2's Pdfium adapter counts PDF pages one too high (readium/kotlin-toolkit#811). The
consequences:
- its `currentLocator` is one page ahead of the page on screen;
- the first page is never reported;
- on the last page it reports nothing, and neither `go()` nor `goForward()` can reach that page.

Readium **3.4.0** fixes this (#812). Ember works around the bug in several places, the last-page part only
partly (`PdfLastPage.kt`). Moving to Readium 3.4.0 removes the workarounds and the bug.

Readium 3.4.0 can't be dropped in, though. It pulls the build forward:

| Readium 3.4.0 needs | Because | Ember on `master` (2026-12-20) |
|---|---|---|
| Kotlin compiler that reads 2.4 metadata (2.3+) | Readium is built with Kotlin 2.4 | 2.1.0. **2.3.21 in #113** |
| compileSdk 37 | `readium-navigator-media-*` AAR metadata | 36 |
| `desugar_jdk_libs` 2.1.5+ | same | 2.1.4 |
| **AGP 9.1+** | it brings androidx `core` 1.19 and `lifecycle` 2.11, whose AAR metadata require AGP 9.1 | **8.13.2** |
| minSdk 24 | Readium | 28 (fine) |

AGP 9 then unlocks the rest:
- Hilt 2.59+ needs AGP 9 (#113 had to stop at 2.58);
- Hilt 2.58 reads Kotlin metadata only up to 2.3, so Kotlin 2.4 has to wait for Hilt 2.59+.

## Order

1. **#113: Kotlin 2.3.21, KSP 2.3.16 (KSP2), Hilt 2.58, Room 2.8.4, serialization 1.11.0.** Done; it
   only needs to merge.
2. **AGP 9.1 migration** (its own PR; build only, no behaviour change).
3. **Readium 3.4.0** (its own PR), including the PDF changes below.

Each step: unit tests, `assembleDebug` and `assembleRelease` (R8), and a device pass (below).

## Step 2: AGP 9.1

Check against the AGP 9.0 and 9.1 release notes and migration guide when doing it. Known or likely:

- [ ] **AGP 9.1.x**, and the **Gradle** version it requires (Ember is on Gradle 8.13).
- [ ] **Built-in Kotlin.** AGP 9 compiles Kotlin itself.
  - Remove `org.jetbrains.kotlin.android` from both modules and from `[plugins]` in `libs.versions.toml`.
  - Keep the Compose and serialization compiler plugins (`kotlin.plugin.compose`,
    `kotlin.plugin.serialization`), aligned with the Kotlin version AGP uses.
  - `kotlin { compilerOptions { jvmTarget } }` (added in #113) may move or become unnecessary.
- [ ] **DSL changes** in `app/build.gradle.kts` and `core/build.gradle.kts`:
  - `android { … }` blocks deprecated in 8.x that are removed in 9;
  - `buildFeatures` defaults (e.g. `buildConfig`, `resValues`);
  - `testOptions`, `packaging`, `lint`, `signingConfigs`.
- [ ] **Hilt 2.61** (needs AGP 9), with **Kotlin 2.4.x** and a KSP version supporting it.
- [ ] **compileSdk 37** and **desugar_jdk_libs 2.1.5** can land here, so step 3 is only Readium. Keep
      **targetSdk 36** unless targeting 37 is wanted separately (that changes runtime behaviour).
      SDK Platform 37 installs itself when its license is accepted.
- [ ] **Other plugins:**
  - `org.jlleitschuh.gradle.ktlint` 12.1.2;
  - `com.mikepenz.aboutlibraries` 11.6.3;
  - `androidx.room`.

  Check each against AGP 9 and Gradle; bump them as needed.
- [ ] **Lint.** `lintDebug` already fails on `master` with 3 errors (see "Already broken" below); AGP 9's
      lint may add more.
- [ ] **CI** (`.github/workflows/ci.yml`): setup-java 17 may need 21 for AGP 9 / Gradle 9.
- [ ] **Release** (`.github/workflows/release.yml`): the same JDK, `assembleRelease bundleRelease` with
      its `-x lint… -x test…` flags.

## Step 3: Readium 3.4.0

Source: Readium's `docs/migration-guide.md` and `CHANGELOG.md` at tag `3.4.0` (3.2.0 and 3.3.0 included).

### Breaking changes that touch Ember

1. **PDF locators were one page too high.** Locators saved under 3.1.2 restore one page too far under
   3.4.0. Readium offers `Publication.migrateLegacyPdfiumLocator()`, applied once per stored locator.
2. **The Pdfium layout defaults to horizontal pages.** Ember uses vertical continuous scrolling: create the
   engine with `PdfiumEngineProvider(defaults = PdfiumDefaults(scroll = true))`. That's in
   `PdfReaderScreen.kt` and in `RestoredFragmentFactory.kt` (the dummy factory from #107).
   `scrollAxis` now only applies when `scroll` is on.
3. 3.3.0 deprecates Readium's `Instant` in favour of `kotlin.time.Instant`. Check for uses.
4. 3.4.0 minimum is API 24 (Ember is 28). LCP and EPUB changes are fixes Ember doesn't depend on.

### Ember code that works around the off-by-one

All of it must change together with the version, or pages shift the other way.

| Where | Today | With 3.4.0 |
|---|---|---|
| `PdfPageNavigation.positionOpeningPdfPage` | asks for position page + 1 (last page capped) | position = page |
| `PdfPageNavigation.pdfPageShown` | `round(totalProgression × pages)` (page k reports position k + 1) | the locator's `locations.position` |
| `ReaderViewModel.saveProgress` (PDF %) | page from `pdfPageShown` | page from `position`, % = (page − 1) / (pages − 1) |
| `CfiLocatorConverter.pdfPage` (core) | `position − 1` | `position` |
| `PdfLastPage.kt`, `pdfLastPagePending`, `pdfLastPageLocator`, the last-page poll and pause check in `PdfReaderScreen`, the `compileOnly` AndroidPdfViewer, the last-page branch of `goToPdfPage` | needed because no locator reaches the last page | **remove**; `go()` reaches every page |
| `sessionLocation` (reading sessions sent to Grimmory) | PDF `position`, one too high | correct with no change |

### Stored data

Ember stores PDF state in three places:

- **Reading progress** (`ReadingProgress.locatorJson` + `percentage`). The percentage is computed from
  the page Ember works out, so it's right for old and new data. **Open PDFs from the percentage and
  ignore the saved locator.** No per-row migration is needed: `ReaderViewModel` would use
  `locatorOpeningPdfPercentage` for PDFs instead of `localProgress.locatorJson.toLocator()`. New saves
  write correct locators.
- **Bookmarks.** Most carry an explicit page (`PdfBookmarkPage`, the `pdfPage` key), which is unaffected.
  Old ones without it are given a page by `keepPdfBookmarkPages` from their legacy locator. **Keep the
  3.1.2 formula for that backfill only**, because those locators are 3.1.2 ones.
- **Grimmory and kosync.** PDF progress syncs by page (`pdfProgress.page`) and percentage, not by locator,
  so it's unaffected.

So `migrateLegacyPdfiumLocator()` shouldn't be needed. Confirm while implementing that nothing else reads
a stored PDF locator's position.

### Tests

- [ ] `PdfPageNavigationTest`: rewrite for position = page. Keep the legacy backfill formula tested.
- [ ] `ReaderViewModelTest`: a PDF opens from its saved percentage, with a legacy locator present.
- [ ] `ProgressSyncManagerTest`: the PDF page from a locator (`CfiLocatorConverter.pdfPage`).

## Device checks (each step)

Use a short test PDF whose pages say their number in large type ("P1"…"P10"), so the page on screen can
be read off a screenshot. Any PDF tool can make one; import it in Ember (Library, then +).

- **PDF** (step 3):
  - open at the saved page, including one saved before the upgrade;
  - P1 and P10 are reachable by scrolling, by the progress bar and by a bookmark;
  - rotation on P1, a middle page and P10;
  - the page counter matches the page on screen;
  - progress syncs to Grimmory with the right page.
- **EPUB:**
  - open at the synced CFI;
  - turn pages;
  - rotate;
  - font change;
  - highlights and bookmarks (place, sync, open);
  - scroll mode with chapter pull.
- **Audiobook:** play, pause, skip, the sleep timer (Media3 session command), Up Next.
- **Library and Grimmory:** browse, filters, search, book detail, stats, notebook.

## Already broken (not part of this migration, but in the way)

- `lintDebug` fails on `master` (3 errors):
  - `WrongConstant` at `AudiobookPlaybackService.kt:226` (`SessionResult.RESULT_ERROR_NOT_SUPPORTED`;
    lint wants a `SessionError` code);
  - `UseAppTint`, twice, in `res/layout/widget_continue_reading.xml`.
- CI runs lint and unit tests with `continue-on-error: true`, so only `assembleDebug` can fail a run.
  Decide whether to make lint and tests gating once lint is clean.
- On Windows, `MigrationsTest` is skipped (since #113): androidx.sqlite's `SupportSQLiteDriver` checks paths
  with `/`. It runs on Linux CI.
