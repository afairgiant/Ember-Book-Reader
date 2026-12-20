package com.ember.reader.ui.reader.pdf

import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.github.barteksc.pdfviewer.PDFView
import kotlinx.coroutines.delay
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions

/*
 * The last page of a PDF, which Readium 3.1.2's Pdfium navigator can't reach.
 *
 * The navigator counts pages one too high (see PdfPageNavigation): on the last page its
 * page index is out of range, so it reports no locator there, and neither `go()` nor
 * `goForward()` can take it there. Its locators can't tell the last two pages apart either.
 * The PDF view it draws with knows the page exactly and can jump to any page, so the last
 * page goes through the view. Readium 3.4.0 fixes the navigator (readium/kotlin-toolkit#812);
 * this goes when Ember moves to it (see docs/agp9-readium-3.4-migration.md).
 */

/** Whether [page] (counted from 1) is the last of [pageCount], the page the navigator can't reach. */
internal fun isLastPdfPage(page: Int, pageCount: Int): Boolean = pageCount > 1 && page >= pageCount

/**
 * The locator Ember uses for "on the last page", which the navigator never reports: its last
 * position, with a progression of 1.0 so it can't be mistaken for the page before (which the
 * navigator reports with the same position). Pages, percentages and bookmarks then work it out
 * as the last page.
 */
internal suspend fun Publication.lastPdfPageLocator(): Locator? =
    positions().lastOrNull()?.let { last ->
        last.copy(locations = last.locations.copy(progression = 1.0, totalProgression = 1.0))
    }

/** The PDF view inside a Pdfium navigator [fragment], once its view exists. */
internal fun pdfViewOf(fragment: Fragment?): PDFView? = fragment?.view?.let(::findPdfView)

/** The PDF view in [view] or under it. */
internal fun findPdfView(view: View): PDFView? {
    if (view is PDFView) return view
    if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
            findPdfView(view.getChildAt(i))?.let { return it }
        }
    }
    return null
}

/** The page the view shows, counted from 1; null before it has a document. */
internal fun PDFView.shownPage(): Int? = if (isRecycled || pageCount == 0) null else currentPage + 1

/** Whether the view shows the last page of its document. */
internal fun PDFView.showsLastPage(): Boolean = shownPage()?.let { isLastPdfPage(it, pageCount) } == true

/**
 * Shows the last page, once the view has loaded its document. A navigator just made loads it
 * in the background (`jumpTo` does nothing before that), and when its first page renders it
 * jumps back to the page it was opened at, which can come after this jump. So the jump is
 * made again if the view lands back on the page before the last within [SETTLE_WINDOW_MS]:
 * that is the navigator's own page for a last-page opening, not the reader scrolling.
 * Gives up (false) when the document doesn't load within [LOAD_TIMEOUT_MS].
 */
internal suspend fun PDFView.showLastPage(): Boolean {
    var waited = 0L
    while (isRecycled || pageCount == 0) {
        if (waited >= LOAD_TIMEOUT_MS) return false
        delay(POLL_MS)
        waited += POLL_MS
    }
    val last = pageCount - 1
    jumpTo(last, false)
    var settled = 0L
    while (settled < SETTLE_WINDOW_MS) {
        delay(POLL_MS)
        settled += POLL_MS
        if (!isRecycled && currentPage == last - 1) jumpTo(last, false)
    }
    return true
}

private const val POLL_MS = 100L
private const val LOAD_TIMEOUT_MS = 5_000L
private const val SETTLE_WINDOW_MS = 1_500L
