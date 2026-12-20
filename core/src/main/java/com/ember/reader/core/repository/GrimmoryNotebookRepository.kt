package com.ember.reader.core.repository

import com.ember.reader.core.coroutine.runCatchingCancellable
import com.ember.reader.core.grimmory.GrimmoryAppClient
import com.ember.reader.core.grimmory.GrimmoryBookSummary
import com.ember.reader.core.grimmory.GrimmoryNotebookEntry
import com.ember.reader.core.grimmory.GrimmoryTokenManager
import com.ember.reader.core.grimmory.toBookSummary
import com.ember.reader.core.model.Server
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/** One book's entries in a Grimmory notebook, with the id Ember knows the book by. */
data class GrimmoryNotebook(
    val localBookId: String,
    val entries: List<GrimmoryNotebookEntry>
)

/**
 * What the signed-in Grimmory servers hold.
 *
 * @param failedServers the names of servers that could not be read; their books are missing.
 */
data class GrimmoryNotebooks(
    val notebooks: List<GrimmoryNotebook>,
    val failedServers: List<String>
)

/**
 * Reads the bookmarks, highlights and notes Grimmory keeps (its "notebook"), for showing
 * next to the ones on the device. Nothing read here is stored, except that a book Ember
 * has not seen before is added to its library, not downloaded, so it has a page to open.
 */
@Singleton
class GrimmoryNotebookRepository @Inject constructor(
    private val serverRepository: ServerRepository,
    private val bookRepository: BookRepository,
    private val grimmoryAppClient: GrimmoryAppClient,
    private val grimmoryTokenManager: GrimmoryTokenManager
) {

    /** Whether any server could be asked: a Grimmory server that is signed in. */
    suspend fun isAvailable(): Boolean = signedInServers().isNotEmpty()

    suspend fun fetch(): GrimmoryNotebooks {
        val notebooks = mutableListOf<GrimmoryNotebook>()
        val failed = mutableListOf<String>()
        for (server in signedInServers()) {
            runCatchingCancellable { fetchFrom(server) }
                .onSuccess { notebooks += it }
                .onFailure {
                    Timber.w(it, "Notebook: could not read server=${server.id}")
                    failed += server.name
                }
        }
        return GrimmoryNotebooks(notebooks, failed)
    }

    private suspend fun signedInServers(): List<Server> =
        serverRepository.getAll().filter { it.isGrimmory && grimmoryTokenManager.isLoggedIn(it.id) }

    /** Every entry on [server], in one request, grouped by book (newest first within each). */
    private suspend fun fetchFrom(server: Server): List<GrimmoryNotebook> {
        val entries = grimmoryAppClient.getNotebookEntries(server.url, server.id).getOrThrow()
        return entries
            .filter { it.bookId != null }
            .groupBy { it.bookId!! }
            .map { (grimmoryBookId, bookEntries) ->
                GrimmoryNotebook(
                    localBookId = localBookIdFor(server, grimmoryBookId, bookEntries.first().bookTitle),
                    entries = bookEntries
                )
            }
    }

    /**
     * The id of Ember's own record of the book. A book never seen before is added first, from
     * Grimmory's record of it, so it has its authors, cover and file type (for the right
     * reader once downloaded); if that can't be read, from the title the entries carry.
     */
    private suspend fun localBookIdFor(server: Server, grimmoryBookId: Long, title: String?): String {
        bookRepository.getByGrimmoryBookId(grimmoryBookId, server.id)?.let { return it.id }
        val summary = grimmoryAppClient.getBookDetailFull(server.url, server.id, grimmoryBookId)
            .map { it.toBookSummary() }
            .onFailure { Timber.w(it, "Notebook: could not read book $grimmoryBookId on server=${server.id}") }
            .getOrElse { GrimmoryBookSummary(id = grimmoryBookId, title = title.orEmpty()) }
        return bookRepository.upsertGrimmorySummaries(server, listOf(summary)).single()
    }
}
