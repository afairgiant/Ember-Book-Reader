package com.ember.reader.core.grimmory

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GrimmoryLoginRequest(
    val username: String,
    val password: String
)

@Serializable
data class GrimmoryTokens(
    val accessToken: String,
    val refreshToken: String,
    /** Access token lifetime in seconds. Absent on Grimmory v3.0.x. */
    val expires: Long? = null,
    /**
     * JSON boolean on Grimmory v3.5+, the string "true"/"false" on v3.0.x (lenient
     * decoding accepts both). Omitted on refresh.
     */
    val isDefaultPassword: Boolean? = null
)

@Serializable
data class PersonalRatingUpdateRequest(
    val ids: List<Long>,
    val rating: Int?
)

@Serializable
data class GrimmoryRefreshRequest(
    val refreshToken: String
)

@Serializable
enum class ReadStatus {
    UNREAD,
    READING,
    RE_READING,
    READ,
    PARTIALLY_READ,
    PAUSED,
    WONT_READ,
    ABANDONED,
    UNSET
}

@Serializable
data class GrimmoryBookSummary(
    val id: Long,
    val title: String,
    val readStatus: ReadStatus? = null,
    /** Overall progress from Grimmory — may reflect kosync/KOReader, not native Grimmory progress. */
    val readProgress: Float? = null,
    val authors: List<String> = emptyList(),
    val primaryFileType: String? = null,
    val coverUpdatedOn: String? = null,
    /** ISO-8601 timestamp of when the book was added to Grimmory — used to sort Recently Added. */
    val addedOn: String? = null
)

@Serializable
data class GrimmoryEpubProgress(
    val cfi: String? = null,
    val href: String? = null,
    val percentage: Float? = null,
    val ttsPositionCfi: String? = null
)

@Serializable
data class GrimmoryFileProgress(
    val bookFileId: Long? = null,
    val positionData: String? = null,
    val positionHref: String? = null,
    val progressPercent: Float? = null,
    /** How far into the chapter at [positionHref] the position is, 0-100. */
    val contentSourceProgressPercent: Float? = null
)

/**
 * One of the book's files: its primary file or one of its other formats. Built from the
 * native book's `primaryFile` and `alternativeFormats`; the deprecated
 * `GET /api/v1/app/books/{id}` sent these as `files[]`, with `"primary"` for its flag.
 */
@Serializable
data class GrimmoryAppBookFile(
    val id: Long,
    val fileName: String? = null,
    val bookType: String? = null,
    @SerialName("primary") val isPrimary: Boolean = false
)

@Serializable
data class GrimmoryBookDetail(
    val id: Long,
    val title: String,
    val subtitle: String? = null,
    val description: String? = null,
    val readStatus: ReadStatus? = null,
    val personalRating: Int? = null,
    val authors: List<String> = emptyList(),
    val categories: Set<String>? = null,
    val publisher: String? = null,
    val publishedDate: String? = null,
    val pageCount: Int? = null,
    val isbn13: String? = null,
    val language: String? = null,
    val goodreadsRating: Double? = null,
    val goodreadsReviewCount: Int? = null,
    val seriesName: String? = null,
    val seriesNumber: Float? = null,
    val libraryId: Long? = null,
    val libraryName: String? = null,
    val primaryFileType: String? = null,
    val fileTypes: List<String>? = null,
    val files: List<GrimmoryAppBookFile>? = null,
    val addedOn: String? = null,
    val lastReadTime: String? = null,
    val epubProgress: GrimmoryEpubProgress? = null,
    val koreaderProgress: GrimmoryKoreaderProgress? = null,
    val shelves: List<GrimmoryShelfSummary>? = null
) {
    /** ID of the book's primary file, needed for file-level progress pushes. */
    val primaryFileId: Long?
        get() = files?.firstOrNull { it.isPrimary }?.id

    /** The primary file's type as Grimmory names it ("EPUB", "PDF", ...), when it is known. */
    val primaryFileBookType: String?
        get() = files?.firstOrNull { it.isPrimary }?.bookType
}

@Serializable
data class GrimmoryKoreaderProgress(
    val percentage: Float? = null,
    val device: String? = null,
    val deviceId: String? = null,
    val lastSyncTime: String? = null
)

@Serializable
data class GrimmoryShelfSummary(
    val id: Long? = null,
    val name: String? = null
)

/**
 * The progress Ember pushes for one book. Per-format progress siblings (`epubProgress`,
 * `pdfProgress`, …) are accepted by the server but marked `@Deprecated` — Ember keeps
 * `epubProgress` populated as a backstop to cover the case where
 * `fileProgress.bookFileId` couldn't be resolved. When `fileProgress` is present the
 * server ignores the per-format siblings. Sent as [GrimmoryReadProgressRequest].
 */
@Serializable
data class GrimmoryUpdateProgressRequest(
    val fileProgress: GrimmoryFileProgress? = null,
    val epubProgress: GrimmoryEpubProgress? = null,
    val pdfProgress: GrimmoryPdfProgress? = null,
    val dateFinished: String? = null
)

/** Body for `POST /api/v1/books/progress` (all servers from 3.0.0): the book is in the body. */
@Serializable
data class GrimmoryReadProgressRequest(
    val bookId: Long,
    val fileProgress: GrimmoryFileProgress? = null,
    val epubProgress: GrimmoryEpubProgress? = null,
    val pdfProgress: GrimmoryPdfProgress? = null,
    val dateFinished: String? = null
) {
    companion object {
        fun of(bookId: Long, request: GrimmoryUpdateProgressRequest) = GrimmoryReadProgressRequest(
            bookId = bookId,
            fileProgress = request.fileProgress,
            epubProgress = request.epubProgress,
            pdfProgress = request.pdfProgress,
            dateFinished = request.dateFinished
        )
    }
}

/**
 * A book's progress as Grimmory holds it, read from the native book
 * (`GET /api/v1/books/{id}`). Per-format percentages are 0–100; [koreaderProgress]
 * is on the KOReader protocol's 0–1 scale.
 */
@Serializable
data class GrimmoryAppBookProgress(
    val readStatus: ReadStatus? = null,
    val lastReadTime: String? = null,
    val epubProgress: GrimmoryEpubProgress? = null,
    val pdfProgress: GrimmoryPdfProgress? = null,
    val cbxProgress: GrimmoryCbxProgress? = null,
    val audiobookProgress: GrimmoryAudiobookProgress? = null,
    val koreaderProgress: GrimmoryKoreaderProgress? = null
)

@Serializable
data class GrimmoryPdfProgress(
    val page: Int? = null,
    val percentage: Float? = null
)

@Serializable
data class GrimmoryCbxProgress(
    val page: Int? = null,
    val percentage: Float? = null
)

@Serializable
data class GrimmoryAudiobookProgress(
    val positionMs: Long? = null,
    val trackIndex: Int? = null,
    val percentage: Float? = null
)

/** Body for `POST /api/v1/books/status` (all servers from 3.0.0). */
@Serializable
data class GrimmoryReadStatusUpdateRequest(
    val bookIds: List<Long>,
    val status: ReadStatus
)

@Serializable
data class GrimmoryReadingSessionRequest(
    val bookId: Long,
    val bookType: String,
    val startTime: String,
    val endTime: String,
    val durationSeconds: Long,
    val startProgress: Float,
    val endProgress: Float,
    val progressDelta: Float,
    val startLocation: String? = null,
    val endLocation: String? = null
)

// Annotation/Highlight sync
@Serializable
data class GrimmoryAnnotation(
    val id: Long,
    val cfi: String? = null,
    val text: String? = null,
    val color: String? = null,
    val style: String? = null,
    val note: String? = null,
    val chapterTitle: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null
)

@Serializable
data class CreateAnnotationRequest(
    val bookId: Long,
    val cfi: String,
    val text: String? = null,
    val color: String? = null,
    val style: String = "highlight",
    val note: String? = null,
    val chapterTitle: String? = null
)

@Serializable
data class UpdateAnnotationRequest(
    val color: String? = null,
    val style: String? = null,
    val note: String? = null
)

// Bookmark sync
@Serializable
data class GrimmoryBookmark(
    val id: Long,
    val cfi: String? = null,
    /** An audiobook bookmark's place: this far into the track at [trackIndex]. */
    val positionMs: Long? = null,
    /** The track, for an audiobook made of several files. */
    val trackIndex: Int? = null,
    /** A PDF bookmark's page, counted from 1. */
    val pageNumber: Int? = null,
    val title: String? = null,
    val color: String? = null,
    val notes: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null
)

@Serializable
data class CreateBookmarkRequest(
    val bookId: Long,
    /** An EPUB bookmark's place. An audiobook's has [positionMs] instead. */
    val cfi: String? = null,
    val positionMs: Long? = null,
    val trackIndex: Int? = null,
    /** A PDF bookmark's place: its page, counted from 1. */
    val pageNumber: Int? = null,
    val title: String? = null
)

@Serializable
data class UpdateBookmarkRequest(
    val title: String? = null,
    val cfi: String? = null,
    val color: String? = null,
    val notes: String? = null
)

// Reading stats responses

@Serializable
data class GrimmoryStreakResponse(
    val currentStreak: Int,
    val longestStreak: Int,
    val totalReadingDays: Int,
    val last52Weeks: List<GrimmoryStreakDay>
)

@Serializable
data class GrimmoryStreakDay(
    val date: String,
    val active: Boolean
)

@Serializable
data class GrimmoryDateCount(
    val date: String,
    val count: Int
)

@Serializable
data class GrimmoryPeakHour(
    val hourOfDay: Int,
    val sessionCount: Int,
    val totalDurationSeconds: Long
)

@Serializable
data class GrimmoryFavoriteDay(
    val dayOfWeek: Int,
    val dayName: String,
    val sessionCount: Int,
    val totalDurationSeconds: Long
)

@Serializable
data class GrimmoryBookDistributions(
    val ratingDistribution: List<GrimmoryRatingEntry>,
    val progressDistribution: List<GrimmoryProgressEntry>,
    val statusDistribution: List<GrimmoryStatusEntry>
)

@Serializable
data class GrimmoryRatingEntry(
    val rating: Int,
    val count: Int
)

@Serializable
data class GrimmoryProgressEntry(
    val range: String,
    val min: Int,
    val max: Int,
    val count: Int
)

@Serializable
data class GrimmoryStatusEntry(
    val status: String,
    val count: Int
)

@Serializable
data class GrimmoryGenreStat(
    val genre: String,
    val bookCount: Int,
    val totalSessions: Int,
    val totalDurationSeconds: Long,
    val averageSessionsPerBook: Double
)

@Serializable
data class GrimmoryTimelineEntry(
    val bookId: Long,
    val bookTitle: String,
    val bookType: String,
    val startDate: String,
    val endDate: String,
    val totalSessions: Int,
    val totalDurationSeconds: Long
)

@Serializable
data class GrimmoryPageTurnerScore(
    val bookId: Long,
    val bookTitle: String,
    val categories: List<String> = emptyList(),
    /** Null when the book's metadata has no page count. */
    val pageCount: Int? = null,
    val personalRating: Int? = null,
    val gripScore: Int,
    val totalSessions: Int,
    val avgSessionDurationSeconds: Double,
    val sessionAcceleration: Double,
    val gapReduction: Double,
    val finishBurst: Boolean
)

@Serializable
data class GrimmorySessionScatter(
    val hourOfDay: Double,
    val durationMinutes: Double,
    val dayOfWeek: Int
)
