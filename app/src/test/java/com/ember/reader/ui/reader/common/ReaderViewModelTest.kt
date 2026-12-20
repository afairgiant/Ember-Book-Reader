package com.ember.reader.ui.reader.common

import androidx.lifecycle.SavedStateHandle
import com.ember.reader.core.grimmory.GrimmoryClient
import com.ember.reader.core.grimmory.GrimmoryTokenManager
import com.ember.reader.core.model.ReaderPreferences
import com.ember.reader.core.readium.BookOpener
import com.ember.reader.core.repository.AppPreferencesRepository
import com.ember.reader.core.repository.BookRepository
import com.ember.reader.core.repository.BookmarkRepository
import com.ember.reader.core.repository.HighlightRepository
import com.ember.reader.core.repository.ReaderPreferencesRepository
import com.ember.reader.core.repository.ReadingProgressRepository
import com.ember.reader.core.repository.ServerRepository
import com.ember.reader.core.repository.SyncPreferencesRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.readium.r2.shared.publication.Locator

@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MockKExtension::class)
class ReaderViewModelTest {

    @MockK
    private lateinit var bookRepository: BookRepository

    @MockK
    private lateinit var bookOpener: BookOpener

    @MockK
    private lateinit var readingProgressRepository: ReadingProgressRepository

    @MockK
    private lateinit var bookmarkRepository: BookmarkRepository

    @MockK
    private lateinit var highlightRepository: HighlightRepository

    @MockK
    private lateinit var readerPreferencesRepository: ReaderPreferencesRepository

    @MockK
    private lateinit var serverRepository: ServerRepository

    @MockK
    private lateinit var syncPreferencesRepository: SyncPreferencesRepository

    @MockK
    private lateinit var grimmoryClient: GrimmoryClient

    @MockK
    private lateinit var grimmoryTokenManager: GrimmoryTokenManager

    @MockK
    private lateinit var readingSessionRepository:
        com.ember.reader.core.repository.ReadingSessionRepository

    @MockK
    private lateinit var appPreferencesRepository: AppPreferencesRepository

    @MockK(relaxed = true)
    private lateinit var bookReaderPreferencesRepository:
        com.ember.reader.core.repository.BookReaderPreferencesRepository

    @MockK(relaxed = true)
    private lateinit var progressSyncManager: com.ember.reader.core.sync.ProgressSyncManager

    @MockK(relaxed = true)
    private lateinit var dictionaryRepository: com.ember.reader.core.dictionary.DictionaryRepository

    private val testDispatcher = StandardTestDispatcher()
    private val applicationScope = CoroutineScope(testDispatcher)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { readerPreferencesRepository.preferencesFlow } returns flowOf(ReaderPreferences())
        every { appPreferencesRepository.keepScreenOnFlow } returns flowOf(false)
        every { appPreferencesRepository.autoScrollSpeedFlow } returns flowOf(null)
        every { bookmarkRepository.observeByBookId(any()) } returns flowOf(emptyList())
        every { highlightRepository.observeByBookId(any()) } returns flowOf(emptyList())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(bookId: String = "test-book-1"): ReaderViewModel {
        val savedStateHandle = SavedStateHandle(mapOf("bookId" to bookId))
        return ReaderViewModel(
            savedStateHandle = savedStateHandle,
            bookRepository = bookRepository,
            bookOpener = bookOpener,
            readingProgressRepository = readingProgressRepository,
            bookmarkRepository = bookmarkRepository,
            highlightRepository = highlightRepository,
            readerPreferencesRepository = readerPreferencesRepository,
            bookReaderPreferencesRepository = bookReaderPreferencesRepository,
            serverRepository = serverRepository,
            syncPreferencesRepository = syncPreferencesRepository,
            grimmoryClient = grimmoryClient,
            grimmoryTokenManager = grimmoryTokenManager,
            readingSessionRepository = readingSessionRepository,
            appPreferencesRepository = appPreferencesRepository,
            progressSyncManager = progressSyncManager,
            highlightRepairer = io.mockk.mockk(relaxed = true),
            bookmarkRepairer = io.mockk.mockk(relaxed = true),
            customFontRepository = io.mockk.mockk(relaxed = true),
            dictionaryRepository = dictionaryRepository,
            applicationScope = applicationScope
        )
    }

    @Test
    fun `loadBook with null book sets Error state`() = runTest {
        coEvery { bookRepository.getById("missing-book") } returns null

        val viewModel = createViewModel(bookId = "missing-book")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is ReaderUiState.Error)
        assertEquals("Book not found", (state as ReaderUiState.Error).message)
    }

    @Test
    fun `toggleChrome flips boolean`() = runTest {
        coEvery { bookRepository.getById(any()) } returns null

        val viewModel = createViewModel()
        advanceUntilIdle()

        assertFalse(viewModel.chromeVisible.value)

        viewModel.toggleChrome()
        assertTrue(viewModel.chromeVisible.value)

        viewModel.toggleChrome()
        assertFalse(viewModel.chromeVisible.value)
    }

    @Test
    fun `dismissSyncConflict clears state`() = runTest {
        coEvery { bookRepository.getById(any()) } returns null

        val viewModel = createViewModel()
        advanceUntilIdle()

        // Initially null
        assertNull(viewModel.syncConflict.value)

        // Dismiss should keep it null (no-op if already null, but verifies the method works)
        viewModel.dismissSyncConflict()
        assertNull(viewModel.syncConflict.value)
    }

    @Test
    fun `readingPreferences keeps the load-time ones until reading begins, then the current ones`() = runTest {
        coEvery { bookRepository.getById(any()) } returns null
        val current = ReaderPreferences(fontSize = 24f)
        every { bookReaderPreferencesRepository.observeEffective(any()) } returns flowOf(current)
        // The position reported below is saved after a debounce.
        coEvery { readingProgressRepository.updateProgress(any(), any(), any(), any(), any()) } returns Unit
        val viewModel = createViewModel()
        backgroundScope.launch(testDispatcher) { viewModel.preferences.collect {} }
        advanceUntilIdle()
        val loadTime = ReaderPreferences(fontSize = 18f)
        val state = ReaderUiState.Ready(
            publication = mockk(),
            initialLocator = null,
            book = mockk(),
            preferences = loadTime,
        )

        assertEquals(loadTime, viewModel.readingPreferences(state))

        // A navigator rebuilt after a rotation, once the reader has reported a position.
        viewModel.onLocatorChanged(mockk(relaxed = true))
        assertEquals(current, viewModel.readingPreferences(state))
    }

    @Test
    fun `scheduleSaveProgress is suppressed for a window after updatePreferences`() = runTest {
        coEvery { bookRepository.getById(any()) } returns null

        val viewModel = createViewModel()
        advanceUntilIdle()

        // Kick off the suppression window, then simulate the reflow-induced
        // locator emission that Readium fires right after submitPreferences.
        viewModel.updatePreferences(ReaderPreferences())
        viewModel.onLocatorChanged(mockk(relaxed = true))

        // Push well past the 5s debounce — the scheduled save would fire here
        // if suppression weren't in effect.
        advanceTimeBy(6_000)
        advanceUntilIdle()

        coVerify(exactly = 0) {
            readingProgressRepository.updateProgress(any(), any(), any(), any())
        }
    }

    @Test
    @org.junit.jupiter.api.Disabled("Requires Android framework (org.json.JSONObject) — move to instrumented tests")
    fun `saveProgressLatest persists immediately and cancels pending debounced save`() = runTest {
        coEvery { bookRepository.getById(any()) } returns null
        coEvery {
            readingProgressRepository.updateProgress(any(), any(), any(), any())
        } returns Unit

        val viewModel = createViewModel(bookId = "book-123")
        advanceUntilIdle()

        val scheduledLocator = mockk<Locator>(relaxed = true)
        every { scheduledLocator.locations } returns mockk(relaxed = true) {
            every { totalProgression } returns 0.40
        }
        viewModel.onLocatorChanged(scheduledLocator)

        val latestLocator = mockk<Locator>(relaxed = true)
        every { latestLocator.locations } returns mockk(relaxed = true) {
            every { totalProgression } returns 0.42
        }
        viewModel.saveProgressLatest(latestLocator)
        advanceUntilIdle()

        // saveProgressLatest should have persisted at 0.42 and the scheduled
        // save (0.40) should not fire after the debounce expires.
        advanceTimeBy(6_000)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            readingProgressRepository.updateProgress("book-123", any(), 0.42f, any())
        }
        coVerify(exactly = 0) {
            readingProgressRepository.updateProgress("book-123", any(), 0.40f, any())
        }
    }

    @Test
    @org.junit.jupiter.api.Disabled("Requires Android framework (org.json.JSONObject) — move to instrumented tests")
    fun `addBookmark delegates to BookmarkRepository`() = runTest {
        coEvery { bookRepository.getById(any()) } returns null
        coEvery { bookmarkRepository.addBookmark(any(), any(), any()) } returns 1L

        val viewModel = createViewModel(bookId = "book-123")
        advanceUntilIdle()

        // Set a current locator; addBookmark returns early if currentLocator is null
        val testLocator = mockk<Locator>(relaxed = true)
        every { testLocator.title } returns "Chapter 1"
        every { testLocator.toJSON() } returns org.json.JSONObject(
            mapOf("href" to "/chapter1.xhtml", "type" to "application/xhtml+xml")
        )
        every { testLocator.locations } returns mockk(relaxed = true) {
            every { totalProgression } returns 0.1
        }

        // Mock the progress save that happens via scheduleSaveProgress
        coEvery {
            readingProgressRepository.updateProgress(any(), any(), any(), any())
        } returns Unit

        viewModel.onLocatorChanged(testLocator)
        viewModel.addBookmark("Chapter 1")
        advanceUntilIdle()

        coVerify {
            bookmarkRepository.addBookmark(
                bookId = "book-123",
                locatorJson = any(),
                title = "Chapter 1"
            )
        }
    }

    /**
     * A book of server 7 whose file fails to open: the view model still holds the book,
     * which is all the sync on stop and restart needs, without a real publication.
     */
    private fun stubSyncedBook(): com.ember.reader.core.model.Server {
        val book = com.ember.reader.core.model.Book(
            id = "book-123",
            serverId = 7L,
            title = "Dracula",
            localPath = "/missing/dracula.epub",
            format = com.ember.reader.core.model.BookFormat.EPUB,
        )
        val server = mockk<com.ember.reader.core.model.Server>(relaxed = true)
        coEvery { bookRepository.getById("book-123") } returns book
        coEvery { bookOpener.open(any()) } returns Result.failure(IllegalStateException("no file"))
        every { syncPreferencesRepository.syncFrequencyFlow } returns
            flowOf(com.ember.reader.core.model.SyncFrequency.ON_OPEN_CLOSE)
        coEvery { serverRepository.getById(7L) } returns server
        return server
    }

    @Test
    fun `leaving the reader without closing it pushes the position`() = runTest {
        val server = stubSyncedBook()
        val viewModel = createViewModel(bookId = "book-123")
        advanceUntilIdle()

        viewModel.onReaderStopped()
        advanceUntilIdle()

        coVerify(exactly = 1) { progressSyncManager.pushProgress(server, match { it.id == "book-123" }) }
    }

    @Test
    fun `coming back to the reader asks the server again and offers a position read further on`() = runTest {
        val server = stubSyncedBook()
        coEvery { readingProgressRepository.getByBookId("book-123") } returns
            com.ember.reader.core.model.ReadingProgress.fromRemote("book-123", 7L, 0.20f)
        val viewModel = createViewModel(bookId = "book-123")
        advanceUntilIdle()
        coEvery { progressSyncManager.pullBestProgress(server, any()) } returns
            com.ember.reader.core.sync.RemoteSyncResult(
                progress = com.ember.reader.core.model.ReadingProgress.fromRemote("book-123", 7L, 0.45f),
                source = "Tablet",
            )

        viewModel.onReaderStopped()
        viewModel.onReaderRestarted()
        advanceUntilIdle()

        assertEquals(0.45f, viewModel.syncConflict.value?.remotePercentage)
        assertEquals(0.20f, viewModel.syncConflict.value?.localPercentage)
    }

    @Test
    fun `the first start of the reader does not ask the server a second time`() = runTest {
        stubSyncedBook()
        val viewModel = createViewModel(bookId = "book-123")
        advanceUntilIdle()

        viewModel.onReaderRestarted()
        advanceUntilIdle()

        coVerify(exactly = 0) { progressSyncManager.pullBestProgress(any(), any()) }
    }

    @Test
    fun `sessionLocation is the page number for a PDF and the CFI for an EPUB`() {
        val locator = mockk<Locator>(relaxed = true)
        every { locator.locations } returns mockk(relaxed = true) {
            every { position } returns 12
        }

        assertEquals("12", sessionLocation(com.ember.reader.core.model.BookFormat.PDF, locator, null))
        assertEquals(
            "epubcfi(/6/4!/4/2/1:0)",
            sessionLocation(com.ember.reader.core.model.BookFormat.EPUB, locator, "epubcfi(/6/4!/4/2/1:0)")
        )
    }

    @Test
    fun `sessionLocation is null without a page or a CFI`() {
        val locator = mockk<Locator>(relaxed = true)
        every { locator.locations } returns mockk(relaxed = true) {
            every { position } returns null
        }

        assertEquals(null, sessionLocation(com.ember.reader.core.model.BookFormat.PDF, locator, "epubcfi(/6/4)"))
        assertEquals(null, sessionLocation(com.ember.reader.core.model.BookFormat.PDF, null, null))
        assertEquals(null, sessionLocation(com.ember.reader.core.model.BookFormat.EPUB, locator, null))
        assertEquals(
            null,
            sessionLocation(com.ember.reader.core.model.BookFormat.EPUB, locator, "epubcfi(" + "/2".repeat(250) + ")")
        )
    }
}
