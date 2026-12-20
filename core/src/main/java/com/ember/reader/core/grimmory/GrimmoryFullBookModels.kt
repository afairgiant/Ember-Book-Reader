package com.ember.reader.core.grimmory

import kotlinx.serialization.Serializable

/**
 * Grimmory's native `Book`: what `GET /api/v1/books/{id}` returns, and each item of
 * `GET /api/v1/books/page`. Descriptive fields live in [metadata], file info on
 * [primaryFile] and [alternativeFormats]. The same shape on every server from 3.0.0.
 *
 * Ember's screens use the smaller models (`GrimmoryAppBook`, `GrimmoryBookDetail`, …);
 * `GrimmoryBookMappers.kt` converts. Fields Ember doesn't use are ignored via
 * `ignoreUnknownKeys = true` on the JSON config.
 */
@Serializable
data class GrimmoryFullBook(
    val id: Long,
    val title: String = "",
    val libraryId: Long? = null,
    val libraryName: String? = null,
    val libraryPath: GrimmoryFullBookLibraryPath? = null,
    val primaryFile: GrimmoryFullBookFile? = null,
    val alternativeFormats: List<GrimmoryFullBookFile>? = null,
    val metadata: GrimmoryFullBookMetadata? = null,
    val metadataMatchScore: Float? = null,
    val addedOn: String? = null,
    val lastReadTime: String? = null,
    /** A [ReadStatus] name; `"UNSET"` when the user has none. */
    val readStatus: String? = null,
    val dateFinished: String? = null,
    val personalRating: Int? = null,
    val isPhysical: Boolean? = null,
    val shelves: List<GrimmoryShelfSummary>? = null,
    val epubProgress: GrimmoryEpubProgress? = null,
    val pdfProgress: GrimmoryPdfProgress? = null,
    val cbxProgress: GrimmoryCbxProgress? = null,
    val audiobookProgress: GrimmoryAudiobookProgress? = null,
    val koreaderProgress: GrimmoryKoProgress? = null
) {
    /**
     * The book's title. Grimmory leaves the top-level `title` empty (checked on 3.6.0: no
     * mapper sets it); the real one is `metadata.title`.
     */
    val displayTitle: String
        get() = metadata?.title?.takeIf { it.isNotBlank() } ?: title
}

/**
 * KOReader progress as `Book` reports it: a percentage on a **0–100** scale, rounded to one
 * decimal (the KOReader protocol's 0–1 value × 100). There is no device.
 */
@Serializable
data class GrimmoryKoProgress(
    val percentage: Float? = null
)

@Serializable
data class GrimmoryFullBookLibraryPath(
    val id: Long? = null,
    val libraryId: Long? = null,
    val path: String? = null
)

@Serializable
data class GrimmoryFullBookFile(
    val id: Long? = null,
    val fileName: String? = null,
    val fileSubPath: String? = null,
    val filePath: String? = null,
    /** A `BookFileType` name: EPUB, PDF, CBX, FB2, MOBI, AZW3 or AUDIOBOOK. */
    val bookType: String? = null,
    val fileSizeKb: Long? = null
)

@Serializable
data class GrimmoryFullBookMetadata(
    val title: String? = null,
    val subtitle: String? = null,
    val authors: List<String>? = null,
    val publisher: String? = null,
    val publishedDate: String? = null,
    val seriesName: String? = null,
    val seriesNumber: Float? = null,
    val isbn13: String? = null,
    val isbn10: String? = null,
    val language: String? = null,
    val categories: List<String>? = null,
    val moods: List<String>? = null,
    val tags: List<String>? = null,
    val amazonRating: Double? = null,
    val amazonReviewCount: Int? = null,
    val goodreadsRating: Double? = null,
    val goodreadsReviewCount: Int? = null,
    val hardcoverRating: Double? = null,
    val hardcoverReviewCount: Int? = null,
    val hardcoverBookId: String? = null,
    val description: String? = null,
    val pageCount: Int? = null,
    val coverUpdatedOn: String? = null,
    val audiobookCoverUpdatedOn: String? = null,
    val ageRating: Int? = null,
    val contentRating: String? = null
) {
    val categoryNames: Set<String>
        get() = categories?.toSet() ?: emptySet()
    val moodNames: Set<String>
        get() = moods?.toSet() ?: emptySet()
    val tagNames: Set<String>
        get() = tags?.toSet() ?: emptySet()
}
