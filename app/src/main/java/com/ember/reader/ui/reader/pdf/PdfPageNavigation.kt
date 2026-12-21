package com.ember.reader.ui.reader.pdf

import kotlin.math.roundToInt
import org.readium.adapter.pdfium.navigator.PdfiumDefaults
import org.readium.adapter.pdfium.navigator.PdfiumEngineProvider
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions

/**
 * The PDF engine Ember reads with: pages in one vertical scroll. Readium 3.4 shows them side by
 * side unless told otherwise. Used for the reader and for the navigator restored after a rotation.
 */
@OptIn(ExperimentalReadiumApi::class)
internal fun emberPdfEngineProvider(): PdfiumEngineProvider =
    PdfiumEngineProvider(defaults = PdfiumDefaults(scroll = true))

/** The locator that makes the PDF navigator open [page] (counted from 1): its position. */
internal suspend fun Publication.locatorOpeningPdfPage(page: Int): Locator? {
    val positions = positions()
    if (positions.isEmpty()) return null
    return positions[page.coerceIn(1, positions.size) - 1]
}

/** The locator that makes the PDF navigator open the page a saved [percentage] (0-1) stands for. */
internal suspend fun Publication.locatorOpeningPdfPercentage(percentage: Float): Locator? {
    val pageCount = positions().size
    if (pageCount == 0) return null
    return locatorOpeningPdfPage(pdfPageAt(percentage, pageCount))
}

/**
 * The page (counted from 1) a PDF percentage stands for. The reader saves a PDF's
 * percentage as (page - 1) / (pages - 1); this is that sum the other way round.
 */
internal fun pdfPageAt(percentage: Float, pageCount: Int): Int {
    if (pageCount <= 1) return 1
    return (percentage * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1) + 1
}

/** The percentage (0-1) the reader saves for [page] (counted from 1) of [pageCount]. */
internal fun pdfPercentageOf(page: Int, pageCount: Int): Float {
    if (pageCount <= 1) return 1f
    return ((page - 1).toFloat() / (pageCount - 1)).coerceIn(0f, 1f)
}

/**
 * The page (counted from 1) a locator from the PDF navigator is on: its position. One without a
 * position gives it from its progression, which is (page - 1) / pages.
 */
internal fun pdfPageOf(locator: Locator, pageCount: Int): Int {
    if (pageCount <= 1) return 1
    val page = locator.locations.position
        ?: ((locator.locations.totalProgression ?: 0.0) * pageCount).roundToInt() + 1
    return page.coerceIn(1, pageCount)
}

/**
 * The page (counted from 1) a locator saved by Readium 3.1.2's PDF navigator was on, from its
 * progression. That navigator was a page out: showing page k it reported the position after it,
 * whose progression is k / pages. Only for locators stored before Ember moved to Readium 3.4:
 * PDF bookmarks from then that were never given their page.
 */
internal fun legacyPdfPageOf(totalProgression: Double, pageCount: Int): Int {
    if (pageCount <= 1) return 1
    return (totalProgression * pageCount).roundToInt().coerceIn(1, pageCount)
}

/**
 * The page (counted from 1) an entry in a PDF's contents points at. Readium gives such an
 * entry as the file with a "page=N" fragment.
 */
internal fun pdfPageOfFragments(fragments: List<String>): Int? =
    fragments.firstNotNullOfOrNull { fragment ->
        fragment.substringAfter("page=", missingDelimiterValue = "").takeWhile(Char::isDigit).toIntOrNull()
    }?.takeIf { it >= 1 }
