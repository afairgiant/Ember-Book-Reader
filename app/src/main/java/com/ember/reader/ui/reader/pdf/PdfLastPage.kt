package com.ember.reader.ui.reader.pdf

import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.github.barteksc.pdfviewer.PDFView
import kotlinx.coroutines.delay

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
 * Shows the last page, once the view has loaded its document: a navigator just made loads it
 * in the background, then jumps to its first page itself, so the jump waits for both.
 * Gives up (false) when the document doesn't load within [LOAD_TIMEOUT_MS].
 */
internal suspend fun PDFView.showLastPage(): Boolean {
    var waited = 0L
    while (isRecycled || pageCount == 0) {
        if (waited >= LOAD_TIMEOUT_MS) return false
        delay(POLL_MS)
        waited += POLL_MS
    }
    // Let the navigator's own jump to its starting page (made when the first page renders) go first.
    delay(SETTLE_MS)
    jumpTo(pageCount - 1, false)
    return true
}

private const val POLL_MS = 100L
private const val LOAD_TIMEOUT_MS = 5_000L
private const val SETTLE_MS = 300L
