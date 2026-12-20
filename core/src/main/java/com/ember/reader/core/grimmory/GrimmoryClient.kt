package com.ember.reader.core.grimmory

import com.ember.reader.core.coroutine.runCatchingCancellable
import com.ember.reader.core.network.fileTransferTimeouts
import com.ember.reader.core.network.serverOrigin
import com.ember.reader.core.network.streamTo
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

@Singleton
class GrimmoryClient @Inject constructor(
    private val httpClient: HttpClient,
    private val tokenManager: GrimmoryTokenManager,
    private val endpointFallback: GrimmoryEndpointFallback
) {

    suspend fun checkHealth(baseUrl: String): Boolean = runCatching {
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/healthcheck")
        response.status.isSuccess()
    }.getOrDefault(false)

    suspend fun login(baseUrl: String, username: String, password: String): Result<GrimmoryTokens> =
        runCatching {
            val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(GrimmoryLoginRequest(username, password))
            }
            if (!response.status.isSuccess()) {
                throw GrimmoryHttpException(response.status.value, "Login failed: ${response.status}")
            }
            response.body<GrimmoryTokens>()
        }

    suspend fun refreshToken(baseUrl: String, refreshToken: String): Result<GrimmoryTokens> =
        runCatching {
            val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/auth/refresh") {
                contentType(ContentType.Application.Json)
                setBody(GrimmoryRefreshRequest(refreshToken))
            }
            if (!response.status.isSuccess()) {
                throw GrimmoryHttpException(response.status.value, "Token refresh failed: ${response.status}")
            }
            response.body<GrimmoryTokens>()
        }

    /**
     * Books the user is reading (not listening to), most recently read first: READING or
     * RE_READING, not audiobooks, with a last-read time, as the deprecated
     * `/app/books/continue-reading` chose them.
     */
    suspend fun getContinueReading(
        baseUrl: String,
        serverId: Long,
        limit: Int = 10
    ): Result<List<GrimmoryBookSummary>> = endpointFallback.run(
        serverId = serverId,
        feature = GrimmoryFeature.BROWSE_BOOKS,
        modern = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                val query = GrimmoryBrowseQuery(
                    size = limit,
                    sort = "-lastReadTime",
                    facets = listOf("read_status:READING", "read_status:RE_READING") +
                        GRIMMORY_READABLE_FILE_TYPES.map { "file_type:$it" },
                )
                httpClient.getBrowseBooks(baseUrl, token, query).content
                    .filter { it.lastReadTime != null }
                    .map { it.toBookSummary() }
            }
        },
        legacy = {
            tokenManager.withAuth(baseUrl, serverId) { token ->
                // legacy: Grimmory < 3.3.0
                val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/app/books/continue-reading") {
                    header("Authorization", "Bearer $token")
                    parameter("limit", limit)
                }
                if (!response.status.isSuccess()) {
                    throw GrimmoryHttpException(response.status.value, "Continue reading failed: ${response.status}")
                }
                response.body<List<GrimmoryBookSummary>>()
            }
        },
    )

    /** Grimmory's native book (`GET /api/v1/books/{id}`), description included. */
    private suspend fun getNativeBook(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        withDescription: Boolean
    ): Result<GrimmoryFullBook> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/books/$grimmoryBookId") {
            header("Authorization", "Bearer $token")
            if (withDescription) parameter("withDescription", true)
        }
        if (!response.status.isSuccess()) {
            throw GrimmoryHttpException(response.status.value, "Book detail failed: ${response.status}")
        }
        response.body<GrimmoryFullBook>()
    }

    suspend fun getBookDetail(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long
    ): Result<GrimmoryBookDetail> =
        getNativeBook(baseUrl, serverId, grimmoryBookId, withDescription = true).map { it.toBookDetail() }

    /** The book's progress as Grimmory holds it, KOReader's on its 0–1 scale. */
    suspend fun getAppBookProgress(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long
    ): Result<GrimmoryAppBookProgress> =
        getNativeBook(baseUrl, serverId, grimmoryBookId, withDescription = false).map { it.toAppBookProgress() }

    suspend fun putAppBookProgress(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        request: GrimmoryUpdateProgressRequest
    ): Result<Unit> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/books/progress") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(GrimmoryReadProgressRequest.of(grimmoryBookId, request))
        }
        if (!response.status.isSuccess()) {
            throw GrimmoryHttpException(response.status.value, "Put progress failed: ${response.status}")
        }
    }

    /**
     * Sets the user's read status for one book. The server sets the finish date to now for
     * READ and clears it for every other status.
     */
    suspend fun updateReadStatus(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        status: ReadStatus
    ): Result<Unit> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/books/status") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(GrimmoryReadStatusUpdateRequest(bookIds = listOf(grimmoryBookId), status = status))
        }
        if (!response.status.isSuccess()) {
            throw GrimmoryHttpException(response.status.value, "Status update failed: ${response.status}")
        }
    }

    /**
     * Full URL for streaming an EPUB/PDF book from Grimmory without requiring
     * download permission. Backed by `/api/v1/books/{id}/content`, which is
     * gated only on library access — the same endpoint Grimmory's web reader
     * uses. Readium opens this as a remote archive via range requests.
     */
    fun bookContentUrl(baseUrl: String, grimmoryBookId: Long): String =
        "${serverOrigin(baseUrl)}/api/v1/books/$grimmoryBookId/content"

    /**
     * Reads up to [size] bytes of a book's file from [offset], by a range request on the URL
     * the reader streams from. Null when [offset] is at or past the end of the file. Fails,
     * without reading the body, when the server answers with something other than the range.
     */
    suspend fun readContentRange(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        offset: Long,
        size: Int,
    ): Result<ByteArray?> = tokenManager.withAuth(baseUrl, serverId) { token ->
        httpClient.prepareGet(bookContentUrl(baseUrl, grimmoryBookId)) {
            header("Authorization", "Bearer $token")
            header(HttpHeaders.Range, "bytes=$offset-${offset + size - 1}")
        }.execute { response ->
            when (response.status) {
                HttpStatusCode.PartialContent -> response.body<ByteArray>()
                HttpStatusCode.RequestedRangeNotSatisfiable -> null
                else -> throw GrimmoryHttpException(response.status.value, "Range read failed: ${response.status}")
            }
        }
    }

    suspend fun downloadBook(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        destination: File,
        onProgress: ((bytesRead: Long, totalBytes: Long?) -> Unit)? = null,
        validate: (File) -> Unit = {},
    ): Result<Unit> = tokenManager.withAuth(baseUrl, serverId) { token ->
        httpClient.prepareGet("${serverOrigin(baseUrl)}/api/v1/books/$grimmoryBookId/download") {
            header("Authorization", "Bearer $token")
            fileTransferTimeouts()
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw GrimmoryHttpException(response.status.value, "Download failed: ${response.status}")
            }
            response.streamTo(destination, onProgress, validate)
        }
    }

    suspend fun recordReadingSession(
        baseUrl: String,
        serverId: Long,
        request: GrimmoryReadingSessionRequest
    ): Result<Unit> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/reading-sessions") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (!response.status.isSuccess()) {
            throw GrimmoryHttpException(response.status.value, "Reading session failed: ${response.status}")
        }
    }

    suspend fun getAudiobookInfo(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long
    ): Result<AudiobookInfo> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/audiobooks/$grimmoryBookId/info") {
            header("Authorization", "Bearer $token")
        }
        if (!response.status.isSuccess()) {
            throw GrimmoryHttpException(response.status.value, "Audiobook info failed: ${response.status}")
        }
        response.body<AudiobookInfo>()
    }

    // --- Annotation/Highlight sync ---

    suspend fun getAnnotations(
        baseUrl: String,
        serverId: Long,
        bookId: Long
    ): Result<List<GrimmoryAnnotation>> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/annotations/book/$bookId") {
            header("Authorization", "Bearer $token")
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get annotations failed: ${response.status}")
        response.body<List<GrimmoryAnnotation>>()
    }

    suspend fun createAnnotation(
        baseUrl: String,
        serverId: Long,
        request: CreateAnnotationRequest
    ): Result<GrimmoryAnnotation> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/annotations") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Create annotation failed: ${response.status}")
        response.body<GrimmoryAnnotation>()
    }

    suspend fun updateAnnotation(
        baseUrl: String,
        serverId: Long,
        annotationId: Long,
        request: UpdateAnnotationRequest
    ): Result<GrimmoryAnnotation> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.put("${serverOrigin(baseUrl)}/api/v1/annotations/$annotationId") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Update annotation failed: ${response.status}")
        response.body<GrimmoryAnnotation>()
    }

    suspend fun deleteAnnotation(
        baseUrl: String,
        serverId: Long,
        annotationId: Long
    ): Result<Unit> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.delete("${serverOrigin(baseUrl)}/api/v1/annotations/$annotationId") {
            header("Authorization", "Bearer $token")
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Delete annotation failed: ${response.status}")
    }

    // --- Bookmark sync ---

    suspend fun getBookmarks(
        baseUrl: String,
        serverId: Long,
        bookId: Long
    ): Result<List<GrimmoryBookmark>> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/bookmarks/book/$bookId") {
            header("Authorization", "Bearer $token")
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Get bookmarks failed: ${response.status}")
        response.body<List<GrimmoryBookmark>>()
    }

    suspend fun createBookmark(
        baseUrl: String,
        serverId: Long,
        request: CreateBookmarkRequest
    ): Result<GrimmoryBookmark> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.post("${serverOrigin(baseUrl)}/api/v1/bookmarks") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Create bookmark failed: ${response.status}")
        response.body<GrimmoryBookmark>()
    }

    suspend fun updateBookmark(
        baseUrl: String,
        serverId: Long,
        bookmarkId: Long,
        request: UpdateBookmarkRequest
    ): Result<GrimmoryBookmark> = tokenManager.withAuth(baseUrl, serverId) { token ->
        val response = httpClient.put("${serverOrigin(baseUrl)}/api/v1/bookmarks/$bookmarkId") {
            header("Authorization", "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Update bookmark failed: ${response.status}")
        response.body<GrimmoryBookmark>()
    }

    suspend fun deleteBookmark(baseUrl: String, serverId: Long, bookmarkId: Long): Result<Unit> =
        tokenManager.withAuth(baseUrl, serverId) { token ->
            val response = httpClient.delete("${serverOrigin(baseUrl)}/api/v1/bookmarks/$bookmarkId") {
                header("Authorization", "Bearer $token")
            }
            if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Delete bookmark failed: ${response.status}")
        }

    // --- Reading stats ---
    //
    // Each call reads `/api/v1/stats/reading/...` (Grimmory 3.6.0+) and converts it into the
    // model the stats screen uses (GrimmoryReadingStats.kt); older servers answer with their
    // web page and get the deprecated `/api/v1/user-stats/...` (legacy: Grimmory < 3.6.0).

    private val statsZone: ZoneId get() = ZoneId.systemDefault()

    private suspend inline fun <reified T> getStats(
        baseUrl: String,
        token: String,
        path: String,
        crossinline parameters: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {},
    ): T {
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/stats/reading/$path") {
            header("Authorization", "Bearer $token")
            parameter("tz", statsZone.id)
            parameters()
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Stats $path failed: ${response.status}")
        requireApiResponse(response, "/api/v1/stats/reading/$path")
        return response.body()
    }

    private suspend inline fun <reified T> getLegacyStats(
        baseUrl: String,
        token: String,
        path: String,
        crossinline parameters: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {},
    ): T {
        val response = httpClient.get("${serverOrigin(baseUrl)}/api/v1/user-stats/reading/$path") {
            header("Authorization", "Bearer $token")
            parameters()
        }
        if (!response.status.isSuccess()) throw GrimmoryHttpException(response.status.value, "Stats $path failed: ${response.status}")
        return response.body()
    }

    private suspend fun <T> stats(
        baseUrl: String,
        serverId: Long,
        modern: suspend (token: String) -> T,
        legacy: suspend (token: String) -> T,
    ): Result<T> = endpointFallback.run(
        serverId = serverId,
        feature = GrimmoryFeature.STATS_V2,
        modern = { tokenManager.withAuth(baseUrl, serverId) { token -> modern(token) } },
        legacy = { tokenManager.withAuth(baseUrl, serverId) { token -> legacy(token) } },
    ).onFailure { Timber.w(it, "Grimmory: reading stats failed for server $serverId") }

    /** The streak numbers and the last 52 weeks of reading days. */
    suspend fun getReadingStreak(baseUrl: String, serverId: Long): Result<GrimmoryStreakResponse> = stats(
        baseUrl, serverId,
        modern = { token ->
            val today = LocalDate.now(statsZone)
            val thisYear = getStats<StatsDays>(baseUrl, token, "days") { parameter("year", today.year) }
            val lastYear = getStats<StatsDays>(baseUrl, token, "days") { parameter("year", today.year - 1) }
            streakOf(thisYear, lastYear, today)
        },
        legacy = { token -> getLegacyStats(baseUrl, token, "streak") },
    )

    suspend fun getPeakHours(baseUrl: String, serverId: Long): Result<List<GrimmoryPeakHour>> = stats(
        baseUrl, serverId,
        modern = { token -> peakHoursOf(getStats(baseUrl, token, "slots") { parameter("period", "all") }) },
        legacy = { token -> getLegacyStats(baseUrl, token, "peak-hours") },
    )

    suspend fun getFavoriteDays(baseUrl: String, serverId: Long): Result<List<GrimmoryFavoriteDay>> = stats(
        baseUrl, serverId,
        modern = { token -> favoriteDaysOf(getStats(baseUrl, token, "slots") { parameter("period", "all") }) },
        legacy = { token -> getLegacyStats(baseUrl, token, "favorite-days") },
    )

    /** How many books have each read status; the rating and progress lists are empty on 3.6+. */
    suspend fun getBookDistributions(baseUrl: String, serverId: Long): Result<GrimmoryBookDistributions> = stats(
        baseUrl, serverId,
        modern = { token -> distributionsOf(getStats(baseUrl, token, "distribution/status")) },
        legacy = { token -> getLegacyStats(baseUrl, token, "book-distributions") },
    )

    /** Reading time per genre; on 3.6+ without book or session counts. */
    suspend fun getGenreStats(baseUrl: String, serverId: Long): Result<List<GrimmoryGenreStat>> = stats(
        baseUrl, serverId,
        modern = { token -> genresOf(getStats<StatsRows<StatsGenreTime>>(baseUrl, token, "genres")) },
        legacy = { token -> getLegacyStats(baseUrl, token, "genres") },
    )

    /**
     * The reading sessions of ISO week [week] of week-based year [year] (which can differ from
     * the calendar year around New Year).
     */
    suspend fun getReadingTimeline(
        baseUrl: String,
        serverId: Long,
        year: Int,
        week: Int
    ): Result<List<GrimmoryTimelineEntry>> = stats(
        baseUrl, serverId,
        modern = { token ->
            val stats = getStats<StatsWeek>(baseUrl, token, "week") { parameter("week", "%04d-W%02d".format(year, week)) }
            if (stats.truncated) Timber.w("Grimmory: timeline for $year-W$week was cut short by the server")
            timelineOf(stats, statsZone)
        },
        legacy = { token ->
            getLegacyStats(baseUrl, token, "timeline") {
                parameter("year", year)
                parameter("week", week)
            }
        },
    )

    /** Reading time by weekday and hour in [year], for the grid of when the user reads. */
    suspend fun getSessionScatter(
        baseUrl: String,
        serverId: Long,
        year: Int
    ): Result<List<GrimmorySessionScatter>> = stats(
        baseUrl, serverId,
        modern = { token -> sessionScatterOf(getStats(baseUrl, token, "slots") { parameter("period", year.toString()) }) },
        legacy = { token -> getLegacyStats(baseUrl, token, "session-scatter") { parameter("year", year) } },
    )

    /**
     * Builds a streaming URL for an audiobook with JWT auth query param.
     * ExoPlayer will use this URL directly for HTTP streaming with Range support.
     */
    suspend fun audiobookStreamUrl(
        baseUrl: String,
        serverId: Long,
        grimmoryBookId: Long,
        trackIndex: Int? = null
    ): String? {
        val token = tokenManager.getAccessToken(serverId) ?: return null
        val origin = serverOrigin(baseUrl)
        return if (trackIndex != null) {
            "$origin/api/v1/audiobooks/$grimmoryBookId/track/$trackIndex/stream?token=$token"
        } else {
            "$origin/api/v1/audiobooks/$grimmoryBookId/stream?token=$token"
        }
    }

    suspend fun downloadFromUrl(
        url: String,
        destination: File,
        onProgress: ((bytesRead: Long, totalBytes: Long?) -> Unit)? = null,
        validate: (File) -> Unit = {},
    ): Result<Unit> = runCatchingCancellable {
        httpClient.prepareGet(url) {
            fileTransferTimeouts()
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw GrimmoryHttpException(response.status.value, "Download failed: ${response.status}")
            }
            response.streamTo(destination, onProgress, validate)
        }
    }

    fun audiobookCoverUrl(baseUrl: String, grimmoryBookId: Long): String =
        grimmoryAudiobookCoverUrl(baseUrl, grimmoryBookId)
}
