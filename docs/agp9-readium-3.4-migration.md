# Migration plan: AGP 9 and Readium 3.4.0

Status: **done**. Step 1 #113, step 2 #115 (AGP 9.5.3), step 3 Readium 3.4.0 (see its section).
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
| Kotlin compiler that reads 2.4 metadata (2.3+) | Readium is built with Kotlin 2.4 | 2.1.0 → **2.3.21** (#113) |
| compileSdk 37 | `readium-navigator-media-*` AAR metadata | 36 → **37** (step 2) |
| `desugar_jdk_libs` 2.1.5+ | same | 2.1.4 → **2.1.5** (step 2) |
| **AGP 9.1+** | it brings androidx `core` 1.19 and `lifecycle` 2.11, whose AAR metadata require AGP 9.1 | 8.13.2 → **9.5.3** (step 2) |
| minSdk 24 | Readium | 28 (fine) |

AGP 9 then unlocks the rest:
- Hilt 2.59+ needs AGP 9 (#113 had to stop at 2.58);
- Hilt 2.58 reads Kotlin metadata only up to 2.3, so Kotlin 2.4 has to wait for Hilt 2.59+.

## Order

1. **#113: Kotlin 2.3.21, KSP 2.3.16 (KSP2), Hilt 2.58, Room 2.8.4, serialization 1.11.0.** Merged.
2. **AGP 9 migration** (its own PR; build only, no behaviour change). Done: AGP 9.5.3, see below.
3. **Readium 3.4.0** (its own PR), including the PDF changes below. Done.

Each step: unit tests, `assembleDebug` and `assembleRelease` (R8), and a device pass (below).

## Step 2: AGP 9 (done)

Went to the newest stable AGP, **9.5.3**, rather than 9.1: same work, and nothing to redo later. What it took:

- [x] **AGP 9.5.3 and Gradle 9.6.0**, the minimum for AGP 9.5. AGP 9.5 still runs on JDK 17.
      The release workflow did need one change, found only when v0.21.0 was tagged: AGP 9 doesn't create
      `testReleaseUnitTest` (unit tests run for debug only), so its `-x testReleaseUnitTest` stopped the
      build before it began. It was removed.
- [x] **Built-in Kotlin.**
  - `org.jetbrains.kotlin.android` is gone from both modules, the root build and `[plugins]`.
  - AGP asks for Kotlin 2.2.10, and Gradle resolves it to the 2.3.21 that the Compose and serialization
    plugins bring, so Kotlin stays at 2.3.21.
  - `kotlin { compilerOptions { jvmTarget } }` works unchanged.
- [x] **`applicationVariants` is gone.** The APK is still named `ember-<version>.apk` (the release
      workflow publishes it under that name), now set through `androidComponents.onVariants`.
- [x] **`sourceSets` `srcDirs(…)`** is deprecated: `assets.directories += …` in `core`.
- [x] **JUnit Platform launcher.** Gradle 9 no longer supplies it, so `junit-platform-launcher` 1.10.3 is
      declared `testRuntimeOnly` in both modules.
- [x] **Hilt 2.61.** It works with KSP 2.3.16 and Kotlin 2.3.21. Kotlin 2.4 isn't needed: a 2.3 compiler
      reads Readium's 2.4 metadata.
- [x] **compileSdk 37, desugar_jdk_libs 2.1.5.** targetSdk stays 36.
- [x] **Other plugins unchanged.** ktlint 12.1.2, AboutLibraries 11.6.3 and Room's plugin all work on
      Gradle 9.6 and AGP 9.5. Newer releases exist (ktlint 15, AboutLibraries 15) if wanted later.
- [x] **Lint.** AGP 9's lint found one new error: an unmarked use of Media3's unstable `sessionExtras`
      (`AudiobookViewModel.connectToService`), now opted in. That leaves the 3 older errors.
- [x] **Checks:**
  - `assembleDebug`, `assembleRelease` (R8) and `bundleRelease` pass;
  - 829 unit tests pass, with 8 skipped on Windows;
  - `ktlintCheck` passes;
  - on the phone: library, an EPUB (open at the synced position, turn a page, push on close), an
    audiobook (play, pause, sleep timer set and turned off) and a PDF.

## Step 3: Readium 3.4.0 (done)

What it took, beyond the plan below:

- **Readium's newer libraries are now Ember's too.** Readium 3.4.0 brings newer versions at run time:
  - Compose 1.10/1.11, lifecycle 2.11, androidx core 1.19, fragment 1.9;
  - Media3 1.11, coroutines 1.11, jsoup 1.23.

  Ember compiled against its own older versions and ran on these. That crashed the book detail page
  (`NoSuchMethodError` on Compose's `FlowRow`). Ember now declares them itself (Compose BOM
  2026.06.01, Compose 1.11.4, Material3 1.4.0), so it compiles against what runs. When Readium is
  bumped again, compare `:app:dependencies` for `debugCompileClasspath` and `debugRuntimeClasspath`.
- **Plan kept:**
  - PDFs open from their percentage;
  - a bookmark without a page uses the 3.1.2 formula (`legacyPdfPageOf`), both to open it and to
    give it its page;
  - page = locator position everywhere else;
  - `PdfLastPage.kt`, the last-page code from #114 and the `compileOnly` AndroidPdfViewer are gone;
  - one `emberPdfEngineProvider()` (vertical scroll) serves the reader and the rotation restore.
- **Lint.** The newer Compose lint flags string resources read through `LocalContext` in composables
  (`LocalContextGetResourceValueCall`): the audiobook skip sheet and the dev log screen now use
  `LocalResources`. `lintDebug` is back to the 3 older errors.
- **`migrateLegacyPdfiumLocator()` wasn't needed.** No stored PDF locator is opened as it is.
  `CfiLocatorConverter.pdfPage` reads position = page. It's used only when Grimmory has no page count;
  otherwise the page comes from the percentage, which is right for old rows too.
- **Checked on the phone:**
  - a progress row saved under 3.1.2 at page 4 (`position 5`) opens on page 4;
  - the first page now reports "Page 1";
  - the bar reaches page 10 at 100%, and rotation stays on page 10;
  - reopening at 100% opens page 10, and scrolling back saves page 9 as `position 9`;
  - the bookmark dialog shows the right page;
  - EPUB sync, the audiobook (play, sleep timer), Browse, library filters, Settings and Stats all work;
    the book detail page no longer crashes.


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

- [x] `PdfPageNavigationTest`: rewritten for position = page, the legacy formula tested on its own.
- [ ] `ReaderViewModelTest`: a PDF opens from its saved percentage, with a legacy locator present. Not
      done: loading a PDF publication in that test needs a lot of mocking. The rule rests on
      `locatorOpeningPdfPercentage` and `pdfPageAt`, which are tested; checked on the phone instead.
- [x] `ProgressSyncManagerTest` and `CfiLocatorConverterTest`: a PDF locator's page is its position.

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

## Lint and CI (fixed after the migration)

- The 3 old lint errors are gone:
  - `AudiobookPlaybackService` uses `SessionError.ERROR_NOT_SUPPORTED`, the same value under Media3's
    current name.
  - The widget layout keeps `android:tint`, with `tools:ignore="UseAppTint"`. Lint's `app:tint` is
    AppCompat's, and does nothing in a home-screen widget (RemoteViews).
- CI now fails on lint errors and unit-test failures, as well as on the build. Each check still runs
  after an earlier one fails.
- On Windows, `MigrationsTest` is still skipped (androidx.sqlite's `SupportSQLiteDriver` checks paths
  with `/`). It runs, and now counts, on Linux CI.
