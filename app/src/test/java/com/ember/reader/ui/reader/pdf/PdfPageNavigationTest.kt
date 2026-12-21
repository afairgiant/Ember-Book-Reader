package com.ember.reader.ui.reader.pdf

import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.readium.r2.shared.publication.Locator

class PdfPageNavigationTest {

    // A real Locator needs Android's URI parser for its href, which unit tests lack.
    private fun locator(position: Int? = null, totalProgression: Double? = null): Locator = mockk {
        every { locations } returns Locator.Locations(position = position, totalProgression = totalProgression)
    }

    @Test
    fun `a percentage gives back the page it was saved from`() {
        assertEquals(1, pdfPageAt(0f, pageCount = 232))
        assertEquals(10, pdfPageAt(9f / 231f, pageCount = 232))
        assertEquals(232, pdfPageAt(1f, pageCount = 232))
        assertEquals(1, pdfPageAt(0.5f, pageCount = 1))
    }

    @Test
    fun `a page is saved as a percentage that runs from the first page to the last`() {
        assertEquals(0f, pdfPercentageOf(1, pageCount = 10))
        assertEquals(1f, pdfPercentageOf(10, pageCount = 10))
        assertEquals(1f, pdfPercentageOf(1, pageCount = 1))
        for (page in 1..232) {
            assertEquals(page, pdfPageAt(pdfPercentageOf(page, pageCount = 232), pageCount = 232))
        }
    }

    @Test
    fun `the page a locator is on is its position, first and last included`() {
        assertEquals(1, pdfPageOf(locator(position = 1, totalProgression = 0.0), pageCount = 10))
        assertEquals(4, pdfPageOf(locator(position = 4, totalProgression = 0.3), pageCount = 10))
        assertEquals(10, pdfPageOf(locator(position = 10, totalProgression = 0.9), pageCount = 10))
        assertEquals(10, pdfPageOf(locator(position = 12), pageCount = 10))
    }

    @Test
    fun `a locator without a position gives its page from where the page starts`() {
        assertEquals(1, pdfPageOf(locator(totalProgression = 0.0), pageCount = 10))
        assertEquals(7, pdfPageOf(locator(totalProgression = 0.6), pageCount = 10))
        assertEquals(10, pdfPageOf(locator(totalProgression = 0.9), pageCount = 10))
        assertEquals(1, pdfPageOf(locator(), pageCount = 10))
    }

    @Test
    fun `a locator saved under Readium 3_1_2 was a page out, and is read that way`() {
        // Showing page k, 3.1.2 reported the position after it: progression k / pages.
        assertEquals(1, legacyPdfPageOf(1.0 / 10, pageCount = 10))
        assertEquals(4, legacyPdfPageOf(4.0 / 10, pageCount = 10))
        assertEquals(9, legacyPdfPageOf(9.0 / 10, pageCount = 10))
        assertEquals(1, legacyPdfPageOf(0.0, pageCount = 10))
        assertEquals(1, legacyPdfPageOf(0.4, pageCount = 1))
    }

    @Test
    fun `a contents entry gives its page from the page fragment`() {
        assertEquals(12, pdfPageOfFragments(listOf("page=12")))
        assertEquals(7, pdfPageOfFragments(listOf("zoom=100", "page=7&view=Fit")))
        assertNull(pdfPageOfFragments(listOf("chapter-2")))
        assertNull(pdfPageOfFragments(listOf("page=0")))
        assertNull(pdfPageOfFragments(emptyList()))
    }
}
