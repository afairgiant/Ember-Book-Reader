package com.ember.reader.ui.reader.pdf

import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ember.reader.core.model.PdfBookmarkPage
import com.ember.reader.core.readium.toLocator
import com.ember.reader.ui.common.ErrorScreen
import com.ember.reader.ui.common.LoadingScreen
import com.ember.reader.ui.reader.common.BookmarksSheet
import com.ember.reader.ui.reader.common.NavigatorContainer
import com.ember.reader.ui.reader.common.ReaderPreferencesSheet
import com.ember.reader.ui.reader.common.ReaderScaffold
import com.ember.reader.ui.reader.common.ReaderUiState
import com.ember.reader.ui.reader.common.ReaderViewModel
import com.ember.reader.ui.reader.common.SyncConflictDialog
import com.ember.reader.ui.reader.common.TableOfContentsSheet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.readium.adapter.pdfium.navigator.PdfiumEngineProvider
import org.readium.adapter.pdfium.navigator.PdfiumPreferences
import org.readium.adapter.pdfium.navigator.PdfiumSettings
import org.readium.r2.navigator.pdf.PdfNavigatorFactory
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.navigator.preferences.Fit
import org.readium.r2.shared.ExperimentalReadiumApi

private const val FRAGMENT_TAG = "pdf_navigator"
private const val CONTAINER_ID = 0x7F_FF_00_02

@OptIn(ExperimentalReadiumApi::class)
@Composable
fun PdfReaderScreen(onNavigateBack: () -> Unit, viewModel: ReaderViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val chromeVisible by viewModel.chromeVisible.collectAsStateWithLifecycle()
    val currentLocator by viewModel.currentLocator.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val hasBookOverride by viewModel.hasBookOverride.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val syncConflict by viewModel.syncConflict.collectAsStateWithLifecycle()
    val pendingNavigation by viewModel.pendingNavigation.collectAsStateWithLifecycle()
    val keepScreenOn by viewModel.keepScreenOn.collectAsStateWithLifecycle()

    var navigator by remember {
        mutableStateOf<PdfNavigatorFragment<PdfiumSettings, PdfiumPreferences>?>(null)
    }

    // Save progress and manage reading session on lifecycle changes
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    val activity = LocalContext.current as? android.app.Activity
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    // On the last page the navigator still holds the page it was on before
                    // (it can't report the last), so the PDF view decides; see PdfLastPage.
                    val onLastPage = pdfViewOf(navigator)?.showsLastPage() == true
                    val latest = if (onLastPage) {
                        viewModel.pdfLastPageLocator
                    } else {
                        navigator?.currentLocator?.value
                    }
                    // A rotation rebuilds the navigator at its own saved page, never the last:
                    // have the new one sent there. Only ever set here, so a jump still pending
                    // (rotated while opening) isn't lost.
                    if (onLastPage && activity?.isChangingConfigurations == true) {
                        viewModel.pdfLastPagePending = true
                    }
                    if (latest != null) {
                        viewModel.saveProgressLatest(latest)
                    } else {
                        viewModel.saveCurrentProgress()
                    }
                    viewModel.onSessionPause()
                }
                // A rotation stops and restarts the activity too; the reader stays open,
                // so there is nothing to push now, nor to pull when it starts again.
                androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                    if (activity?.isChangingConfigurations != true) viewModel.onReaderStopped()
                androidx.lifecycle.Lifecycle.Event.ON_START -> viewModel.onReaderRestarted()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    viewModel.onSessionResume()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep screen on while reading
    val view = LocalView.current
    DisposableEffect(keepScreenOn) {
        if (keepScreenOn) {
            view.keepScreenOn = true
        }
        onDispose { view.keepScreenOn = false }
    }

    // Apply orientation lock
    val context = LocalContext.current
    DisposableEffect(preferences.orientationLock) {
        val activity = context as? android.app.Activity
        if (activity != null) {
            activity.requestedOrientation = when (preferences.orientationLock) {
                com.ember.reader.core.model.OrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                com.ember.reader.core.model.OrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                com.ember.reader.core.model.OrientationLock.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        onDispose {
            (context as? android.app.Activity)?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Apply brightness setting to window
    DisposableEffect(preferences.brightness) {
        val activity = context as? android.app.Activity
        if (activity != null && preferences.brightness >= 0) {
            val params = activity.window.attributes
            params.screenBrightness = preferences.brightness
            activity.window.attributes = params
        }
        onDispose {
            val act = context as? android.app.Activity
            if (act != null) {
                val params = act.window.attributes
                params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                act.window.attributes = params
            }
        }
    }

    var showBookmarks by remember { mutableStateOf(false) }
    var showToc by remember { mutableStateOf(false) }
    var showPreferences by remember { mutableStateOf(false) }
    var showBookmarkDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Volume button page turning
    DisposableEffect(preferences.volumePageTurn, navigator) {
        val nav = navigator
        if (preferences.volumePageTurn && nav != null) {
            com.ember.reader.MainActivity.volumeKeyHandler = { forward ->
                scope.launch {
                    // The navigator can't turn onto the last page or back off it (it doesn't
                    // know it's there after a jump; see PdfLastPage): the view does those two.
                    val pdfView = pdfViewOf(nav)
                    val shown = pdfView?.shownPage()
                    val pageCount = pdfView?.pageCount ?: 0
                    when {
                        shown != null && !forward && isLastPdfPage(shown, pageCount) ->
                            pdfView.jumpTo(shown - 2, false)
                        shown != null && forward && isLastPdfPage(shown + 1, pageCount) ->
                            pdfView.jumpTo(shown, false)
                        forward -> nav.goForward()
                        else -> nav.goBackward()
                    }
                }
            }
        } else {
            com.ember.reader.MainActivity.volumeKeyHandler = null
        }
        onDispose {
            com.ember.reader.MainActivity.volumeKeyHandler = null
        }
    }

    when (val state = uiState) {
        ReaderUiState.Loading -> LoadingScreen()
        is ReaderUiState.Error -> ErrorScreen(state.message)
        is ReaderUiState.Ready -> {
            // Adjust the locator's totalProgression for page-based display
            val totalPages = state.publication.metadata.numberOfPages ?: 0

            // Goes to [page], counted from 1; false when it can't, so the caller can fall back.
            // The last page goes through the PDF view, as no locator reaches it (see
            // PdfLastPage); any other the roundabout locator way.
            suspend fun goToPdfPage(page: Int): Boolean {
                val pdfView = pdfViewOf(navigator)
                if (pdfView != null && isLastPdfPage(page, totalPages)) {
                    return pdfView.showLastPage()
                }
                val target = state.publication.locatorOpeningPdfPage(page) ?: return false
                return navigator?.go(target) == true
            }

            // The navigator reports nothing on the last page, so the page label, the bookmark
            // button and the saved progress would keep the page before; it can also report its
            // own starting page after a jump there. And leaving the last page it may report
            // nothing either (its own locator hasn't changed). So watch the view: whenever it
            // and the reader disagree about being on the last page, put the reader right.
            LaunchedEffect(navigator) {
                val nav = navigator ?: return@LaunchedEffect
                val lastPage = viewModel.pdfLastPageLocator ?: return@LaunchedEffect
                while (true) {
                    delay(LAST_PAGE_POLL_MS)
                    val onLastPage = pdfViewOf(nav)?.showsLastPage() ?: continue
                    val readerOnLastPage = viewModel.currentLocator.value == lastPage
                    if (onLastPage && !readerOnLastPage) {
                        viewModel.onLocatorChanged(lastPage)
                    } else if (!onLastPage && readerOnLastPage) {
                        viewModel.onLocatorChanged(nav.currentLocator.value)
                    }
                }
            }
            val loc = currentLocator
            // Derive current page from totalProgression (more reliable than position)
            val currentPage = if (loc != null && totalPages > 0) {
                pdfPageShown(loc.locations.totalProgression ?: 0.0, totalPages)
            } else {
                null
            }
            val hasBookmark = currentPage != null && bookmarks.any { PdfBookmarkPage.of(it.locatorJson) == currentPage }

            // Bookmarks from before pages were kept get theirs, so that they can sync too.
            LaunchedEffect(bookmarks, totalPages) {
                if (totalPages > 0) {
                    viewModel.keepPdfBookmarkPages { locatorJson ->
                        locatorJson.toLocator()?.locations?.totalProgression?.let { pdfPageShown(it, totalPages) }
                    }
                }
            }

            val displayLocator = if (loc != null && currentPage != null) {
                val pageBasedProgression = if (totalPages <= 1) {
                    1.0
                } else {
                    ((currentPage - 1).toDouble() / (totalPages - 1)).coerceIn(0.0, 1.0)
                }
                loc.copy(
                    locations = loc.locations.copy(
                        totalProgression = pageBasedProgression
                    ),
                    title = "Page $currentPage of $totalPages"
                )
            } else {
                loc
            }

            ReaderScaffold(
                title = state.book.title,
                chromeVisible = chromeVisible,
                currentLocator = displayLocator,
                hasBookmarkAtCurrentPosition = hasBookmark,
                onNavigateBack = onNavigateBack,
                onToggleBookmark = {
                    val removed = currentPage?.let(viewModel::removePdfBookmark) ?: viewModel.toggleBookmark()
                    if (!removed) showBookmarkDialog = true
                },
                onOpenBookmarks = { showBookmarks = true },
                onOpenTableOfContents = if (state.publication.tableOfContents.isEmpty()) {
                    null
                } else {
                    { showToc = true }
                },
                onOpenPreferences = { showPreferences = true },
                onSeekToProgression = { progression ->
                    scope.launch {
                        if (totalPages > 0) {
                            if (!goToPdfPage(pdfPageAt(progression, totalPages))) {
                                state.publication.locatorOpeningPdfPercentage(progression)?.let { navigator?.go(it) }
                            }
                        } else {
                            state.publication.locatorOpeningPdfPercentage(progression)?.let { navigator?.go(it) }
                        }
                    }
                },
                brightness = preferences.brightness,
                onBrightnessChange = { newBrightness -> viewModel.updatePreferences(preferences.copy(brightness = newBrightness)) },
                edgeBrightnessSwipe = preferences.edgeBrightnessSwipe,
                streaming = state.streaming,
                showProgressIndicator = preferences.showProgressIndicator,
            ) {
                NavigatorContainer(
                    key = state.publication,
                    containerId = CONTAINER_ID,
                    fragmentTag = FRAGMENT_TAG,
                    fragmentClass = PdfNavigatorFragment::class.java,
                    fragmentFactory = PdfNavigatorFactory(
                        publication = state.publication,
                        pdfEngineProvider = PdfiumEngineProvider()
                    ).createFragmentFactory(
                        // After a rotation, carry on from the page being read.
                        initialLocator = viewModel.currentLocator.value ?: state.initialLocator,
                        initialPreferences = viewModel.readingPreferences(state).toPdfiumPreferences()
                    ),
                    locatorFlow = { fragment ->
                        (
                            @Suppress("UNCHECKED_CAST")
                            (fragment as? PdfNavigatorFragment<PdfiumSettings, PdfiumPreferences>)
                            )?.currentLocator
                    },
                    onLocatorChanged = viewModel::onLocatorChanged,
                    onNavigatorReady = { fragment ->
                        navigator = @Suppress("UNCHECKED_CAST")
                        (fragment as? PdfNavigatorFragment<PdfiumSettings, PdfiumPreferences>)
                        // Find the PDFView inside the fragment and set its background
                        // so page spacing shows as a visible divider
                        fragment.view?.let { root ->
                            findPdfView(root)?.setBackgroundColor(android.graphics.Color.DKGRAY)
                                ?: root.setBackgroundColor(android.graphics.Color.DKGRAY)
                        }
                        // Opened or rotated on the last page: no locator gets the navigator there.
                        if (viewModel.pdfLastPagePending) {
                            viewModel.pdfLastPagePending = false
                            scope.launch { pdfViewOf(fragment)?.showLastPage() }
                        }
                    }
                )
            }

            // Handle sync navigation (accept remote progress): the page when the remote
            // stored one, since a percentage can be a page off; otherwise the percentage.
            LaunchedEffect(pendingNavigation, navigator) {
                val pending = pendingNavigation ?: return@LaunchedEffect
                val nav = navigator ?: return@LaunchedEffect
                val page = pending.pdfPage
                    ?: pending.percentage?.takeIf { totalPages > 0 }?.let { pdfPageAt(it, totalPages) }
                if (page == null || !goToPdfPage(page)) {
                    pending.percentage?.let { state.publication.locatorOpeningPdfPercentage(it) }?.let { nav.go(it) }
                }
                viewModel.onNavigationHandled()
            }

            // Apply PDF preferences
            androidx.compose.runtime.LaunchedEffect(preferences, navigator) {
                val nav = navigator ?: return@LaunchedEffect
                nav.submitPreferences(preferences.toPdfiumPreferences())
            }

            // Tap to toggle the bars: one listener a navigator. Added with the preferences,
            // it was added again on each change, and one tap then toggled the bars as many times.
            androidx.compose.runtime.DisposableEffect(navigator) {
                val nav = navigator
                val listener = object : org.readium.r2.navigator.input.InputListener {
                    override fun onTap(event: org.readium.r2.navigator.input.TapEvent): Boolean {
                        viewModel.toggleChrome()
                        return true
                    }
                }
                nav?.addInputListener(listener)
                onDispose { nav?.removeInputListener(listener) }
            }

            if (showBookmarkDialog) {
                var bookmarkName by remember { mutableStateOf("") }
                val pageTitle = currentPage?.let { "Page $it" } ?: ""
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showBookmarkDialog = false },
                    title = { androidx.compose.material3.Text("Add Bookmark") },
                    text = {
                        Column {
                            if (pageTitle.isNotBlank()) {
                                androidx.compose.material3.Text(
                                    pageTitle,
                                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 8.dp)
                                )
                            }
                            androidx.compose.material3.OutlinedTextField(
                                value = bookmarkName,
                                onValueChange = { bookmarkName = it },
                                label = { androidx.compose.material3.Text("Name (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            val name = bookmarkName.ifBlank { pageTitle }
                            currentPage?.let { viewModel.addPdfBookmark(name, it) } ?: viewModel.addBookmark(name)
                            showBookmarkDialog = false
                        }) { androidx.compose.material3.Text("Save") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            showBookmarkDialog = false
                        }) { androidx.compose.material3.Text("Cancel") }
                    }
                )
            }

            if (showBookmarks) {
                BookmarksSheet(
                    bookmarks = bookmarks,
                    onNavigate = { bookmark ->
                        scope.launch {
                            // By its page where it has one: a bookmark from the server has
                            // no locator of the reader's to go to.
                            val page = PdfBookmarkPage.of(bookmark.locatorJson)
                            if (page == null || !goToPdfPage(page)) {
                                bookmark.locatorJson.toLocator()?.let { navigator?.go(it) }
                            }
                        }
                        showBookmarks = false
                    },
                    onDelete = viewModel::deleteBookmark,
                    onDismiss = { showBookmarks = false }
                )
            }

            if (showToc) {
                TableOfContentsSheet(
                    publication = state.publication,
                    currentLocator = currentLocator,
                    onNavigate = { locator ->
                        scope.launch {
                            // An entry names its page; the navigator has to be asked for it
                            // the same roundabout way as any other page number.
                            val page = pdfPageOfFragments(locator.locations.fragments)
                            if (page == null || !goToPdfPage(page)) navigator?.go(locator)
                        }
                        showToc = false
                    },
                    onDismiss = { showToc = false }
                )
            }

            if (showPreferences) {
                ReaderPreferencesSheet(
                    preferences = preferences,
                    onPreferencesChanged = viewModel::updatePreferences,
                    onDismiss = { showPreferences = false },
                    isPdf = true,
                    hasOverride = hasBookOverride,
                    onResetToDefaults = viewModel::resetPreferencesToDefaults
                )
            }

            syncConflict?.let { conflict ->
                SyncConflictDialog(
                    conflict = conflict,
                    onAcceptRemote = viewModel::acceptRemoteProgress,
                    onKeepLocal = viewModel::dismissSyncConflict
                )
            }
        }
    }
}

private fun com.ember.reader.core.model.ReaderPreferences.toPdfiumPreferences(): PdfiumPreferences {
    val fit = when (pdfFitMode) {
        com.ember.reader.core.model.PdfFitMode.WIDTH -> Fit.WIDTH
        com.ember.reader.core.model.PdfFitMode.CONTAIN -> Fit.CONTAIN
    }
    return runCatching {
        PdfiumPreferences(
            fit = fit,
            pageSpacing = pdfPageSpacing.toDouble()
        )
    }.getOrElse {
        timber.log.Timber.w(it, "PdfiumPreferences creation failed, using defaults")
        PdfiumPreferences()
    }
}

/** Recursively find the PDFView (com.github.barteksc.pdfviewer.PDFView) in the view tree */

/** How often the reader checks whether the PDF view has reached the last page (see PdfLastPage). */
private const val LAST_PAGE_POLL_MS = 400L
