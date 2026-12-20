package com.ember.reader.ui.book

import androidx.lifecycle.SavedStateHandle
import com.ember.reader.core.grimmory.GrimmoryAppBook
import com.ember.reader.core.grimmory.GrimmoryAppClient
import com.ember.reader.core.grimmory.GrimmoryAppPage
import com.ember.reader.core.grimmory.GrimmoryFullBook
import com.ember.reader.core.grimmory.GrimmoryFullBookMetadata
import com.ember.reader.core.grimmory.GrimmoryClient
import com.ember.reader.core.grimmory.GrimmoryTokenManager
import com.ember.reader.core.hardcover.HardcoverTokenManager
import com.ember.reader.core.model.Book
import com.ember.reader.core.model.BookFormat
import com.ember.reader.core.model.Server
import com.ember.reader.core.repository.AppPreferencesRepository
import com.ember.reader.core.repository.BookRepository
import com.ember.reader.core.repository.BookmarkRepository
import com.ember.reader.core.repository.HighlightRepository
import com.ember.reader.core.repository.ReadingProgressRepository
import com.ember.reader.core.repository.ServerAppearanceResolver
import com.ember.reader.core.repository.ServerRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookDetailViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    private val server = Server(
        id = 1L,
        name = "Grimmory",
        url = "http://grimmory.test",
        opdsUsername = "",
        opdsPassword = "",
        kosyncUsername = "",
        kosyncPassword = "",
        isGrimmory = true,
    )

    private val dracula = Book(
        id = "local-dracula",
        serverId = 1L,
        opdsEntryId = "urn:booklore:book:3",
        title = "Dracula",
        format = BookFormat.EPUB,
        series = "Gothic Classics",
    )

    /** Stands in for Room's `observeById`: re-emits whenever the books table is written. */
    private val bookEmissions = MutableSharedFlow<Book?>(replay = 1)

    private val bookRepository = mockk<BookRepository>(relaxed = true)
    private val serverRepository = mockk<ServerRepository>()
    private val readingProgressRepository = mockk<ReadingProgressRepository>()
    private val bookmarkRepository = mockk<BookmarkRepository>()
    private val highlightRepository = mockk<HighlightRepository>()
    private val grimmoryClient = mockk<GrimmoryClient>()
    private val grimmoryAppClient = mockk<GrimmoryAppClient>(relaxed = true)
    private val grimmoryTokenManager = mockk<GrimmoryTokenManager>()
    private val hardcoverTokenManager = mockk<HardcoverTokenManager>()
    private val serverAppearanceResolver = mockk<ServerAppearanceResolver>()
    private val appPreferencesRepository = mockk<AppPreferencesRepository>()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { bookRepository.observeById(dracula.id) } returns bookEmissions
        coEvery { bookRepository.getById(dracula.id) } returns dracula
        coEvery { serverRepository.getById(1L) } returns server
        every { readingProgressRepository.observeByBookId(any()) } returns flowOf(null)
        every { bookmarkRepository.observeByBookId(any()) } returns flowOf(emptyList())
        every { highlightRepository.observeByBookId(any()) } returns flowOf(emptyList())
        every { grimmoryTokenManager.isLoggedIn(1L) } returns true
        every { hardcoverTokenManager.isConnected() } returns false
        every { serverAppearanceResolver.appearances } returns flowOf(emptyMap())
        every { appPreferencesRepository.audiobookUpNextFlow } returns flowOf(emptyList())
        coEvery { grimmoryAppClient.getBookDetailFull(any(), any(), any(), any()) } answers {
            Result.success(
                GrimmoryFullBook(
                    id = thirdArg(),
                    title = "Dracula",
                    metadata = GrimmoryFullBookMetadata(seriesName = "Gothic Classics"),
                ),
            )
        }
        coEvery { grimmoryAppClient.getSeriesBooks(any(), any(), any(), any(), any()) } returns Result.success(
            GrimmoryAppPage(
                content = listOf(
                    GrimmoryAppBook(id = 3L, title = "Dracula"),
                    GrimmoryAppBook(id = 2L, title = "Frankenstein"),
                ),
            ),
        )
        // Upserting the series' other books writes the books table, so Room re-emits this
        // book unchanged. Capped so a regression fails the test instead of hanging it.
        var reEmissions = 0
        coEvery { bookRepository.upsertGrimmoryBooks(any(), any()) } answers {
            if (reEmissions++ < MAX_RE_EMISSIONS) bookEmissions.tryEmit(bookEmissions.replayCache.last())
            listOf("local-frankenstein")
        }
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = BookDetailViewModel(
        savedStateHandle = SavedStateHandle(mapOf("bookId" to dracula.id)),
        bookRepository = bookRepository,
        serverRepository = serverRepository,
        readingProgressRepository = readingProgressRepository,
        bookmarkRepository = bookmarkRepository,
        highlightRepository = highlightRepository,
        grimmoryClient = grimmoryClient,
        grimmoryAppClient = grimmoryAppClient,
        grimmoryTokenManager = grimmoryTokenManager,
        hardcoverClient = mockk(relaxed = true),
        hardcoverTokenManager = hardcoverTokenManager,
        organizeFilesViewModelFactory = mockk(relaxed = true),
        serverAppearanceResolver = serverAppearanceResolver,
        context = mockk(relaxed = true),
        appPreferencesRepository = appPreferencesRepository,
    )

    @Test
    fun `re-emissions of the same book do not reload it from the server`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        bookEmissions.emit(dracula)
        advanceUntilIdle()

        coVerify(exactly = 1) { grimmoryAppClient.getBookDetailFull(server.url, 1L, 3L, true) }
        coVerify(exactly = 1) { grimmoryAppClient.getSeriesBooks(server.url, 1L, "Gothic Classics", any(), any()) }
        assertEquals(listOf(2L), viewModel.seriesBooks.value.map { it.grimmoryBookId })
    }

    @Test
    fun `a book that changes its Grimmory book is loaded again`() = runTest(dispatcher) {
        createViewModel()
        bookEmissions.emit(dracula)
        advanceUntilIdle()

        bookEmissions.emit(dracula.copy(opdsEntryId = "urn:booklore:book:9"))
        advanceUntilIdle()

        coVerify(exactly = 1) { grimmoryAppClient.getBookDetailFull(server.url, 1L, 3L, true) }
        coVerify(exactly = 1) { grimmoryAppClient.getBookDetailFull(server.url, 1L, 9L, true) }
    }

    @Test
    fun `refreshFromServer reloads even when the book has not changed`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        bookEmissions.emit(dracula)
        advanceUntilIdle()

        viewModel.refreshFromServer()
        advanceUntilIdle()

        coVerify(exactly = 2) { grimmoryAppClient.getBookDetailFull(server.url, 1L, 3L, true) }
    }

    private companion object {
        const val MAX_RE_EMISSIONS = 20
    }
}
