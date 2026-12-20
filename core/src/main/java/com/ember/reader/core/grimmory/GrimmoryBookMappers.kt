package com.ember.reader.core.grimmory

/*
 * Converts Grimmory's native `Book` ([GrimmoryFullBook]) into the smaller models Ember's
 * screens and sync were written against. Those models came from the `/api/v1/app/...`
 * endpoints, which Grimmory 3.6.0 deprecated; keeping them means callers don't change.
 */

/** The [ReadStatus] a server name stands for, or null for an unknown or missing one. */
internal fun readStatusOf(name: String?): ReadStatus? =
    name?.let { value -> ReadStatus.entries.firstOrNull { it.name == value } }

internal fun GrimmoryFullBook.toAppBook(): GrimmoryAppBook = GrimmoryAppBook(
    id = id,
    title = displayTitle,
    libraryId = libraryId,
    libraryName = libraryName,
    readStatus = readStatusOf(readStatus),
    personalRating = personalRating,
    authors = metadata?.authors.orEmpty(),
    primaryFileType = primaryFile?.bookType,
    coverUpdatedOn = metadata?.coverUpdatedOn,
    audiobookCoverUpdatedOn = metadata?.audiobookCoverUpdatedOn,
    addedOn = addedOn,
    lastReadTime = lastReadTime,
    seriesName = metadata?.seriesName,
    seriesNumber = metadata?.seriesNumber,
    publishedDate = metadata?.publishedDate,
    pageCount = metadata?.pageCount,
    ageRating = metadata?.ageRating,
    contentRating = metadata?.contentRating,
    metadataMatchScore = metadataMatchScore,
    fileSizeKb = primaryFile?.fileSizeKb,
    isPhysical = isPhysical,
)

internal fun GrimmoryFullBook.toBookSummary(): GrimmoryBookSummary = GrimmoryBookSummary(
    id = id,
    title = displayTitle,
    readStatus = readStatusOf(readStatus),
    authors = metadata?.authors.orEmpty(),
    primaryFileType = primaryFile?.bookType,
    coverUpdatedOn = metadata?.coverUpdatedOn,
    addedOn = addedOn,
)

fun GrimmoryFullBook.toBookDetail(): GrimmoryBookDetail {
    val files = listOfNotNull(primaryFile?.toAppBookFile(isPrimary = true)) +
        alternativeFormats.orEmpty().mapNotNull { it.toAppBookFile(isPrimary = false) }
    return GrimmoryBookDetail(
        id = id,
        title = displayTitle,
        subtitle = metadata?.subtitle,
        description = metadata?.description,
        readStatus = readStatusOf(readStatus),
        personalRating = personalRating,
        authors = metadata?.authors.orEmpty(),
        categories = metadata?.categories?.toSet(),
        publisher = metadata?.publisher,
        publishedDate = metadata?.publishedDate,
        pageCount = metadata?.pageCount,
        isbn13 = metadata?.isbn13,
        language = metadata?.language,
        goodreadsRating = metadata?.goodreadsRating,
        goodreadsReviewCount = metadata?.goodreadsReviewCount,
        seriesName = metadata?.seriesName,
        seriesNumber = metadata?.seriesNumber,
        libraryId = libraryId,
        libraryName = libraryName,
        primaryFileType = primaryFile?.bookType,
        fileTypes = files.mapNotNull { it.bookType }.distinct(),
        files = files,
        addedOn = addedOn,
        lastReadTime = lastReadTime,
        epubProgress = epubProgress,
        koreaderProgress = koreaderProgress?.toKoreaderProgress(),
        shelves = shelves,
    )
}

/**
 * The progress fields of the book. KOReader progress is put back on the KOReader
 * protocol's 0–1 scale, which is what `GrimmoryAppBookProgress` has always carried.
 */
internal fun GrimmoryFullBook.toAppBookProgress(): GrimmoryAppBookProgress = GrimmoryAppBookProgress(
    readStatus = readStatusOf(readStatus),
    lastReadTime = lastReadTime,
    epubProgress = epubProgress,
    pdfProgress = pdfProgress,
    cbxProgress = cbxProgress,
    audiobookProgress = audiobookProgress,
    koreaderProgress = koreaderProgress?.toKoreaderProgress(),
)

internal fun <T, R> GrimmoryBrowsePage<T>.toAppPage(transform: (T) -> R): GrimmoryAppPage<R> =
    GrimmoryAppPage(
        content = content.map(transform),
        page = page.number,
        size = page.size,
        totalElements = page.totalElements,
        totalPages = page.totalPages,
        hasNext = page.hasNext,
        hasPrevious = page.number > 0,
    )

private fun GrimmoryFullBookFile.toAppBookFile(isPrimary: Boolean): GrimmoryAppBookFile? =
    id?.let { GrimmoryAppBookFile(id = it, fileName = fileName, bookType = bookType, isPrimary = isPrimary) }

private fun GrimmoryKoProgress.toKoreaderProgress(): GrimmoryKoreaderProgress =
    GrimmoryKoreaderProgress(percentage = percentage?.div(100f))
