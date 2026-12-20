package com.ember.reader.core.grimmory

import com.ember.reader.core.network.serverOrigin
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

@Singleton
class GrimmoryAppClient @Inject constructor(
    private val httpClient: HttpClient,
    private val tokenManager: GrimmoryTokenManager,
    private val endpointFallback: GrimmoryEndpointFallback
) {

    /**
     * A page of books from `GET /api/v1/books/page`, or on servers before 3.3.0 from
     * [legacyPath] (one of the deprecated `/api/v1/app/...` lists).
     */
    private suspend fun browseBooks(
        baseUrl: String,
        serverId: Long,
        query: GrimmoryBrowseQuery,
        legacyPath: String,
        keep: (GrimmoryAppBook) -> Boolean = { true },
        legacyParameters: io.ktor.client.request.HttpRequestBuilder.() -> Unit,
    ): Result<GrimmoryAppPage<GrimmoryAppBook>> = endpointFallback.run(
        serverId = serverId,
        feature = GrimmoryFeature.BROWSE_BOOKS,
        modern = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                val page = httpClient.getBrowseBooks(baseUrl, token, query).toAppPage { it.toAppBook() }
                page.copy(content = page.content.filter(keep))
            }
        },
        legacy = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                // legacy: Grimmory < 3.3.0
                val response = httpClient.get("${serverOrigin(baseUrl)}$legacyPath") {
                    header("Authorization", "Bearer $token")
                    legacyParameters()
                }
                if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get books failed: ${response.status}")
                response.body<GrimmoryAppPage<GrimmoryAppBook>>()
            }
        },
    )

    suspend fun getBooks(
        baseUrl: String,
        serverId: Long,
        page: Int = 0,
        size: Int = 50,
        sort: String = "addedOn",
        dir: String = "desc",
        libraryId: Long? = null,
        shelfId: Long? = null,
        status: String? = null,
        search: String? = null,
        fileType: String? = null,
        minRating: Int? = null,
        maxRating: Int? = null,
        authors: String? = null,
        language: String? = null
    ): Result<GrimmoryAppPage<GrimmoryAppBook>> = browseBooks(
        baseUrl = baseUrl,
        serverId = serverId,
        // "Unrated" (maxRating = 0) has no facet: those books are picked from each page here,
        // so such a page can hold fewer books than asked for.
        keep = if (maxRating == UNRATED) { book -> book.personalRating == null } else { _ -> true },
        query = GrimmoryBrowseQuery(
            page = page,
            size = size,
            sort = grimmoryBrowseSort(sort, dir),
            facets = grimmoryBookFacets(
                libraryId = libraryId,
                shelfId = shelfId,
                status = status,
                fileType = fileType,
                minRating = minRating,
                maxRating = maxRating,
                authors = authors,
                languages = language,
            ),
            query = search,
        ),
        legacyPath = "/api/v1/app/books",
    ) {
        parameter("page", page)
        parameter("size", size)
        parameter("sort", sort)
        parameter("dir", dir)
        libraryId?.let { parameter("libraryId", it) }
        shelfId?.let { parameter("shelfId", it) }
        status?.let { parameter("status", it) }
        search?.let { parameter("search", it) }
        fileType?.let { parameter("fileType", it) }
        minRating?.let { parameter("minRating", it) }
        maxRating?.let { parameter("maxRating", it) }
        authors?.takeIf { it.isNotBlank() }?.let { parameter("authors", it) }
        language?.takeIf { it.isNotBlank() }?.let { parameter("language", it) }
    }

    suspend fun searchBooks(
        baseUrl: String,
        serverId: Long,
        query: String,
        page: Int = 0,
        size: Int = 20
    ): Result<GrimmoryAppPage<GrimmoryAppBook>> = browseBooks(
        baseUrl = baseUrl,
        serverId = serverId,
        query = GrimmoryBrowseQuery(page = page, size = size, sort = "title", query = query),
        legacyPath = "/api/v1/app/books/search",
    ) {
        parameter("q", query)
        parameter("page", page)
        parameter("size", size)
    }

    /**
     * Every bookmark, highlight and note the user has on the server, newest first, from
     * `GET /api/v1/notebook/export` (all servers from 3.0.0).
     */
    suspend fun getNotebookEntries(
        baseUrl: String,
        serverId: Long
    ): Result<List<GrimmoryNotebookEntry>> =
        tokenManager.withAuth(baseUrl, serverId) { token ->
            val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/notebook/export") {
                header("Authorization", "Bearer $token")
            }
            if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get notebook failed: ${response.status}")
            response.body<List<GrimmoryNotebookEntry>>()
        }

    suspend fun getShelves(baseUrl: String, serverId: Long): Result<List<GrimmoryAppShelf>> =
        tokenManager.withAuth(baseUrl, serverId) { token ->
            val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/shelves") {
                header("Authorization", "Bearer $token")
            }
            if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get shelves failed: ${response.status}")
            response.body<List<GrimmoryAppShelf>>()
        }

    /**
     * Grimmory's native book from `/api/v1/books/{id}`, with [GrimmoryFullBook.primaryFile],
     * [GrimmoryFullBook.libraryPath] and the other fields the Organize Files preview needs
     * to render the current and new file paths. [GrimmoryClient.getBookDetail] reads the same
     * endpoint and converts it.
     */
    suspend fun getBookDetailFull(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        withDescription: Boolean = false
    ): Result<GrimmoryFullBook> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/books/$grimmoryBookId") {
            header("Authorization", "Bearer $token")
            if (withDescription) parameter("withDescription", true)
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get book detail failed: ${response.status}")
        response.body<GrimmoryFullBook>()
    }

    /**
     * Full Grimmory library list including [GrimmoryLibraryFull.paths] and
     * [GrimmoryLibraryFull.fileNamingPattern], via the regular (non-app) libraries
     * endpoint. Used by Organize Files to offer a destination picker and drive the
     * filename preview.
     */
    suspend fun getFullLibraries(
        baseUrl: String,
        serverId: Long
    ): Result<List<GrimmoryLibraryFull>> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/libraries") {
            header("Authorization", "Bearer $token")
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get full libraries failed: ${response.status}")
        response.body<List<GrimmoryLibraryFull>>()
    }

    /**
     * Posts a bulk file-move request to Grimmory. The server physically moves files
     * between library paths and updates DB foreign keys so the books appear under
     * their new libraries. Returns [Unit] on 2xx; wraps non-success status codes in
     * the [Result] failure with the status text in the exception message.
     */
    suspend fun moveFiles(baseUrl: String, serverId: Long, request: FileMoveRequest): Result<Unit> =
        tokenManager.withAuth(baseUrl, serverId) { token ->
            val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/files/move") {
                header("Authorization", "Bearer $token")
                header("Content-Type", "application/json")
                setBody(request)
            }
            if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Move files failed: ${response.status}")
        }

    /**
     * Fetches the currently-authenticated user's [GrimmoryUser] record, including the
     * nested [GrimmoryUserPermissions] used to gate admin-only actions like Organize
     * Files.
     */
    suspend fun getCurrentUser(baseUrl: String, serverId: Long): Result<GrimmoryUser> =
        tokenManager.withAuth(baseUrl, serverId) { token ->
            fetchCurrentUserWithToken(baseUrl, token)
        }

    /**
     * Fetches the current user with an already-obtained access token.
     * For flows that don't yet have a persisted [GrimmoryTokenManager] entry —
     * e.g. the pre-save Test button on the server form.
     */
    suspend fun fetchCurrentUser(baseUrl: String, accessToken: String): Result<GrimmoryUser> =
        runCatching { fetchCurrentUserWithToken(baseUrl, accessToken) }

    private suspend fun fetchCurrentUserWithToken(baseUrl: String, token: String): GrimmoryUser {
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/users/me") {
            header("Authorization", "Bearer $token")
        }
        if (!response.status.isSuccess()) {
            throw GrimmoryHttpException(response.status.value, "Get current user failed: ${response.status}")
        }
        return response.body<GrimmoryUser>()
    }

    suspend fun getMagicShelfBooks(
        baseUrl: String,
        serverId: Long,
        magicShelfId: Long,
        page: Int = 0,
        size: Int = 50
    ): Result<GrimmoryAppPage<GrimmoryAppBook>> = browseBooks(
        baseUrl = baseUrl,
        serverId = serverId,
        query = GrimmoryBrowseQuery(page = page, size = size, sort = "title", facets = listOf("shelf:magic:$magicShelfId")),
        legacyPath = "/api/v1/app/shelves/magic/$magicShelfId/books",
    ) {
        parameter("page", page)
        parameter("size", size)
    }

    suspend fun getMagicShelves(
        baseUrl: String,
        serverId: Long
    ): Result<List<GrimmoryAppMagicShelf>> = tokenManager.withAuth(baseUrl, serverId) { token ->
        // Not under /v1. Own and public shelves, as the app endpoint returned.
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/magic-shelves") {
            header("Authorization", "Bearer $token")
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get magic shelves failed: ${response.status}")
        response.body<List<GrimmoryAppMagicShelf>>()
    }

    /**
     * A page of series. The deprecated `app/series` is still the only source of a series'
     * read count, total and covers, so it is asked first; on a server without it, series
     * come from the series facet (3.6.0+), with names and book counts only.
     */
    suspend fun getSeries(
        baseUrl: String,
        serverId: Long,
        page: Int = 0,
        size: Int = 20,
        sort: String = "name",
        dir: String = "asc",
        libraryId: Long? = null,
        search: String? = null
    ): Result<GrimmoryAppPage<GrimmoryAppSeries>> = endpointFallback.run(
        serverId = serverId,
        feature = GrimmoryFeature.APP_SERIES,
        modern = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                val path = "/api/v1/app/series"
                val response = httpClient.get("${serverOrigin(baseUrl)}$path") {
                    header("Authorization", "Bearer $token")
                    parameter("page", page)
                    parameter("size", size)
                    parameter("sort", sort)
                    parameter("dir", dir)
                    libraryId?.let { parameter("libraryId", it) }
                    search?.let { parameter("search", it) }
                }
                if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get series failed: ${response.status}")
                requireApiResponse(response, path)
                response.body<GrimmoryAppPage<GrimmoryAppSeries>>()
            }
        },
        legacy = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                val scope = listOfNotNull(libraryId?.let { "library:$it" })
                val values = facetValues(baseUrl, token, "series", scope)
                pageOf(seriesFromFacet(values, sort, search), page, size)
            }
        },
    )

    suspend fun getSeriesBooks(
        baseUrl: String,
        serverId: Long,
        seriesName: String,
        page: Int = 0,
        size: Int = 50
    ): Result<GrimmoryAppPage<GrimmoryAppBook>> {
        // URLEncoder uses + for spaces (query string convention), but path segments need %20
        val encodedName = java.net.URLEncoder.encode(seriesName, "UTF-8").replace("+", "%20")
        return browseBooks(
            baseUrl = baseUrl,
            serverId = serverId,
            query = GrimmoryBrowseQuery(
                page = page,
                size = size,
                sort = "seriesNumber,title",
                facets = listOf("series:$seriesName"),
            ),
            legacyPath = "/api/v1/app/series/$encodedName/books",
        ) {
            parameter("page", page)
            parameter("size", size)
        }
    }

    /**
     * A page of the server's authors, from the full list at `GET /api/v1/authors` (all
     * servers from 3.0.0; the paged `/authors/page` is 3.6-only). Paged and filtered here so
     * callers keep paging through it.
     */
    suspend fun getAuthors(
        baseUrl: String,
        serverId: Long,
        page: Int = 0,
        size: Int = 30,
        search: String? = null
    ): Result<GrimmoryAppPage<GrimmoryAppAuthor>> =
        tokenManager.withAuth(baseUrl, serverId) { token ->
            val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/authors") {
                header("Authorization", "Bearer $token")
            }
            if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get authors failed: ${response.status}")
            val authors = response.body<List<GrimmoryAppAuthor>>()
                .filter { search.isNullOrBlank() || it.name.contains(search, ignoreCase = true) }
                .sortedBy { it.name.lowercase() }
            pageOf(authors, page, size)
        }

    /**
     * The newest books, added in the last [RECENTLY_ADDED_DAYS] days, newest first. The
     * deprecated `/app/books/recently-added` applied that window on the server.
     */
    suspend fun getRecentlyAdded(
        baseUrl: String,
        serverId: Long,
        limit: Int = 10
    ): Result<List<GrimmoryBookSummary>> = endpointFallback.run(
        serverId = serverId,
        feature = GrimmoryFeature.BROWSE_BOOKS,
        modern = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                val cutoff = java.time.Instant.now().minus(java.time.Duration.ofDays(RECENTLY_ADDED_DAYS))
                httpClient.getBrowseBooks(baseUrl, token, GrimmoryBrowseQuery(size = limit, sort = "-addedOn"))
                    .content
                    .filter { book -> book.addedOn?.let(::parseInstantOrNull)?.isAfter(cutoff) ?: true }
                    .map { it.toBookSummary() }
            }
        },
        legacy = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                // legacy: Grimmory < 3.3.0
                val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/app/books/recently-added") {
                    header("Authorization", "Bearer $token")
                    parameter("limit", limit)
                }
                if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get recently added failed: ${response.status}")
                response.body<List<GrimmoryBookSummary>>()
            }
        },
    )

    /**
     * Authors and languages to filter a book list by, with book counts, within the library,
     * shelf or magic shelf given:
     * - 3.6.0+: `GET /books/facets/{author,language}`, paged;
     * - 3.3.0–3.5.x: `GET /books/facets`, values inline (at most 100 per facet);
     * - older: the deprecated `GET /app/filter-options`.
     */
    suspend fun getFilterOptions(
        baseUrl: String,
        serverId: Long,
        libraryId: Long? = null,
        shelfId: Long? = null,
        magicShelfId: Long? = null
    ): Result<GrimmoryAppFilterOptions> {
        val scope = listOfNotNull(
            libraryId?.let { "library:$it" },
            shelfId?.let { "shelf:$it" },
            magicShelfId?.let { "shelf:magic:$it" },
        )
        return endpointFallback.run(
            serverId = serverId,
            feature = GrimmoryFeature.FACETS_BY_NAME,
            modern = {
                tokenManager.withAuth(baseUrl, serverId) { token ->
                    filterOptionsOf(
                        authors = facetValues(baseUrl, token, "author", scope),
                        languages = facetValues(baseUrl, token, "language", scope),
                    )
                }
            },
            legacy = {
                endpointFallback.run(
                    serverId = serverId,
                    feature = GrimmoryFeature.BROWSE_BOOKS,
                    modern = {
                        tokenManager.withAuth(baseUrl, serverId) { token ->
                            val groups = getFacetGroups(baseUrl, token, "/api/v1/books/facets", scope)
                            filterOptionsOf(authors = groups.valuesOf("author"), languages = groups.valuesOf("language"))
                        }
                    },
                    legacy = {
                        tokenManager.withAuth(baseUrl, serverId) { token ->
                            // legacy: Grimmory < 3.3.0
                            val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/app/filter-options") {
                                header("Authorization", "Bearer $token")
                                libraryId?.let { parameter("libraryId", it) }
                                shelfId?.let { parameter("shelfId", it) }
                                magicShelfId?.let { parameter("magicShelfId", it) }
                            }
                            if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get filter options failed: ${response.status}")
                            response.body<GrimmoryAppFilterOptions>()
                        }
                    },
                )
            },
        )
    }

    private suspend fun getFacetGroups(
        baseUrl: String,
        token: String,
        path: String,
        scope: List<String>,
        page: Int? = null,
    ): GrimmoryFacetGroups {
        val response = httpClient.get("${serverOrigin(baseUrl)}$path") {
            header("Authorization", "Bearer $token")
            parameter("facet_logic", "or")
            facetParameters(scope).forEach { parameter("facet", it) }
            page?.let {
                parameter("page", it)
                parameter("size", GRIMMORY_MAX_PAGE_SIZE)
            }
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get facets failed: ${response.status}")
        requireApiResponse(response, path)
        return response.body()
    }

    /** Every value of facet [name] (3.6.0+), a page at a time, up to [MAX_FACET_PAGES] pages. */
    private suspend fun facetValues(baseUrl: String, token: String, name: String, scope: List<String>): List<GrimmoryFacetValue> {
        val values = mutableListOf<GrimmoryFacetValue>()
        var page = 0
        do {
            val groups = getFacetGroups(baseUrl, token, "/api/v1/books/facets/$name", scope, page)
            values += groups.valuesOf(name)
            page++
        } while (groups.hasNext && page < MAX_FACET_PAGES)
        return values
    }

    /**
     * Set or clear the user's personal rating for a Grimmory book on the 1-10 scale
     * used by the web UI (`metadata-viewer` uses `stars="10"`). Pass a non-null
     * [rating] in [1, 10] to set it, or `null` to clear it. The set path hits
     * `PUT /api/v1/books/personal-rating` with `{ids:[bookId], rating}`; the clear
     * path hits `POST /api/v1/books/reset-personal-rating` with `[bookId]`, matching
     * the frontend's `book-patch.service.ts`.
     */
    suspend fun setPersonalRating(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        rating: Int?
    ): Result<Unit> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = if (rating == null) {
            httpClient.post("${serverOrigin(baseUrl)}/api/v1/books/reset-personal-rating") {
                header("Authorization", "Bearer $token")
                header("Content-Type", "application/json")
                setBody(listOf(grimmoryBookId))
            }
        } else {
            httpClient.put("${serverOrigin(baseUrl)}/api/v1/books/personal-rating") {
                header("Authorization", "Bearer $token")
                header("Content-Type", "application/json")
                setBody(PersonalRatingUpdateRequest(ids = listOf(grimmoryBookId), rating = rating))
            }
        }
        if (!response.status.isSuccess()) {
            throw GrimmoryHttpException(response.status.value, "Set personal rating failed: ${response.status}")
        }
    }

    private companion object {
        const val RECENTLY_ADDED_DAYS = 30L

        /** A stop for facet paging: 100 values a page, so up to 2,000 authors or series. */
        const val MAX_FACET_PAGES = 20

        fun parseInstantOrNull(value: String): java.time.Instant? =
            runCatching { java.time.Instant.parse(value) }.getOrNull()

        fun <T> pageOf(items: List<T>, page: Int, size: Int): GrimmoryAppPage<T> {
            val pageSize = size.coerceAtLeast(1)
            val totalPages = (items.size + pageSize - 1) / pageSize
            return GrimmoryAppPage(
                content = items.drop(page * pageSize).take(pageSize),
                page = page,
                size = pageSize,
                totalElements = items.size.toLong(),
                totalPages = totalPages,
                hasNext = page + 1 < totalPages,
                hasPrevious = page > 0,
            )
        }
    }

    fun coverUrl(baseUrl: String, grimmoryBookId: Long, coverUpdatedOn: String? = null): String =
        grimmoryCoverUrl(baseUrl, grimmoryBookId, coverUpdatedOn)

    fun audiobookCoverUrl(baseUrl: String, grimmoryBookId: Long, coverUpdatedOn: String? = null): String =
        grimmoryAudiobookCoverUrl(baseUrl, grimmoryBookId, coverUpdatedOn)

    /** [summary]'s cover, an audiobook's from where audiobook covers are stored. */
    fun coverUrlOf(baseUrl: String, summary: GrimmoryBookSummary): String =
        grimmoryCoverUrlFor(baseUrl, summary.id, summary.primaryFileType, summary.coverUpdatedOn)

    /** [book]'s cover, an audiobook's from where audiobook covers are stored. */
    fun coverUrlOf(baseUrl: String, book: GrimmoryAppBook): String =
        grimmoryCoverUrlFor(baseUrl, book.id, book.primaryFileType, book.coverUpdatedOn, book.audiobookCoverUpdatedOn)
}
