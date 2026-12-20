package com.ember.reader.core.grimmory

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GrimmoryBookMappersTest {

    private val bare = GrimmoryFullBook(id = 9L, title = "Bare")

    @Test
    fun `a book with no metadata, files or progress converts to empty values`() {
        val appBook = bare.toAppBook()
        val detail = bare.toBookDetail()
        val progress = bare.toAppBookProgress()

        assertEquals(emptyList<String>(), appBook.authors)
        assertNull(appBook.primaryFileType)
        assertNull(appBook.coverUpdatedOn)
        assertEquals(emptyList<GrimmoryAppBookFile>(), detail.files)
        assertNull(detail.primaryFileId)
        assertEquals(emptyList<String>(), detail.fileTypes)
        assertNull(progress.koreaderProgress)
        assertNull(progress.epubProgress)
    }

    @Test
    fun `the title comes from the metadata, since Grimmory leaves the top-level one empty`() {
        val book = GrimmoryFullBook(id = 3L, metadata = GrimmoryFullBookMetadata(title = "Dracula"))

        assertEquals("Dracula", book.toAppBook().title)
        assertEquals("Dracula", book.toBookSummary().title)
        assertEquals("Dracula", book.toBookDetail().title)
        assertEquals("Bare", bare.toAppBook().title)
    }

    @Test
    fun `read status names map to the enum, UNSET included, unknown ones to null`() {
        assertEquals(ReadStatus.UNSET, bare.copy(readStatus = "UNSET").toAppBook().readStatus)
        assertEquals(ReadStatus.RE_READING, bare.copy(readStatus = "RE_READING").toBookSummary().readStatus)
        assertNull(bare.copy(readStatus = "SOMETHING_NEW").toBookDetail().readStatus)
        assertNull(bare.toAppBookProgress().readStatus)
    }

    @Test
    fun `a file without an id is left out of the detail's files`() {
        val book = bare.copy(
            primaryFile = GrimmoryFullBookFile(id = null, bookType = "EPUB"),
            alternativeFormats = listOf(GrimmoryFullBookFile(id = 3L, bookType = "PDF")),
        )

        val files = book.toBookDetail().files!!

        assertEquals(listOf(3L), files.map { it.id })
        assertFalse(files.single().isPrimary)
    }

    @Test
    fun `KOReader progress goes back to the 0-1 scale`() {
        val progress = bare.copy(koreaderProgress = GrimmoryKoProgress(percentage = 100f)).toAppBookProgress()

        assertEquals(1f, progress.koreaderProgress!!.percentage)
    }

    @Test
    fun `the last browse page has no next page`() {
        val page = GrimmoryBrowsePage(
            content = listOf(bare),
            page = GrimmoryBrowsePageMetadata(number = 2, size = 1, totalElements = 3, totalPages = 3),
        ).toAppPage { it.toAppBook() }

        assertFalse(page.hasNext)
        assertEquals(2, page.page)
        assertEquals(true, page.hasPrevious)
    }
}
