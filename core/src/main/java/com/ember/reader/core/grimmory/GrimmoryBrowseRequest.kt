package com.ember.reader.core.grimmory

import com.ember.reader.core.network.serverOrigin
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.isSuccess

/**
 * A query on `GET /api/v1/books/page` in browse mode (Grimmory 3.3.0+).
 *
 * [sort] is Grimmory's syntax: comma-separated keys, `-` for descending. The server
 * appends an `id` tie-breaker, so paging through a sort is stable.
 *
 * [facets] are `key:value` pairs, e.g. `library:2`, `read_status:READING`,
 * `shelf:magic:5`, `author:bram stoker`. They are always sent with `facet_logic=or`:
 * values of one key are ORed and different keys ANDed on 3.3 through 3.6 alike (3.3
 * ANDs within a key by default). That parameter also turns browse mode on when there
 * are no facets.
 */
internal data class GrimmoryBrowseQuery(
    val page: Int = 0,
    val size: Int = 50,
    val sort: String? = null,
    val facets: List<String> = emptyList(),
    val query: String? = null,
)

/** Grimmory clamps page sizes to this (`max-page-size`, the same on 3.0 through 3.6). */
internal const val GRIMMORY_MAX_PAGE_SIZE = 100

internal suspend fun HttpClient.getBrowseBooks(
    baseUrl: String,
    token: String,
    query: GrimmoryBrowseQuery,
): GrimmoryBrowsePage<GrimmoryFullBook> {
    val response = get("${serverOrigin(baseUrl)}/api/v1/books/page") {
        header("Authorization", "Bearer $token")
        parameter("page", query.page)
        parameter("size", query.size.coerceAtMost(GRIMMORY_MAX_PAGE_SIZE))
        query.sort?.let { parameter("sort", it) }
        parameter("facet_logic", "or")
        facetParameters(query.facets).forEach { parameter("facet", it) }
        query.query?.takeIf { it.isNotBlank() }?.let { parameter("query", it) }
    }
    if (!response.status.isSuccess()) {
        throw GrimmoryHttpException(response.status.value, "Browse books failed: ${response.status}")
    }
    requireApiResponse(response, "/api/v1/books/page")
    return response.body()
}

/**
 * The `facet` values to send. Spring splits a lone value on commas (`facet=series:Foo, Bar`
 * would become `series:Foo` and ` Bar`); it doesn't when the parameter repeats. So a lone
 * value with a comma is sent twice, which ORs it with itself.
 */
internal fun facetParameters(facets: List<String>): List<String> =
    if (facets.size == 1 && ',' in facets.single()) facets + facets else facets

/**
 * Grimmory's sort parameter for Ember's sort key ([GrimmorySortKey.apiValue]) and
 * direction ([SortDirection.apiValue]).
 */
internal fun grimmoryBrowseSort(sortKey: String, direction: String): String {
    val keys = when (sortKey) {
        GrimmorySortKey.SERIES.apiValue -> listOf("seriesName", "seriesNumber")
        else -> listOf(sortKey)
    }
    val prefix = if (direction.equals(SortDirection.DESC.apiValue, ignoreCase = true)) "-" else ""
    return keys.joinToString(",") { prefix + it }
}

/**
 * The facets for the book list's filters. Ratings are a range of the user's stored rating
 * (the old app filter compared the stored value the same way); `maxRating = 0` meant
 * "unrated", which no facet can say, so it adds no rating facet (see
 * [GrimmoryAppClient.getBooks]).
 * [authors] and [languages] are comma-separated, as the filter sheet keeps them. Authors
 * are matched by name, lower-cased on the server (3.6 compares `lower(name)` to the value
 * as sent).
 */
internal fun grimmoryBookFacets(
    libraryId: Long? = null,
    shelfId: Long? = null,
    status: String? = null,
    fileType: String? = null,
    minRating: Int? = null,
    maxRating: Int? = null,
    authors: String? = null,
    languages: String? = null,
): List<String> = buildList {
    libraryId?.let { add("library:$it") }
    shelfId?.let { add("shelf:$it") }
    status?.takeIf { it.isNotBlank() }?.let { add("read_status:$it") }
    fileType?.takeIf { it.isNotBlank() }?.let { add("file_type:$it") }
    if ((minRating != null || maxRating != null) && maxRating != UNRATED) {
        val from = (minRating ?: MIN_RATING).coerceIn(MIN_RATING, MAX_RATING)
        val to = (maxRating ?: MAX_RATING).coerceIn(MIN_RATING, MAX_RATING)
        (from..to).forEach { add("personal_rating:$it") }
    }
    splitList(authors).forEach { add("author:${it.lowercase()}") }
    splitList(languages).forEach { add("language:$it") }
}

/** Every file type but audiobooks, for lists that leave audiobooks out (Continue Reading). */
internal val GRIMMORY_READABLE_FILE_TYPES = listOf("EPUB", "PDF", "CBX", "FB2", "MOBI", "AZW3")

/** `maxRating` value the old app filter read as "books the user hasn't rated". */
internal const val UNRATED = 0

private const val MIN_RATING = 1
private const val MAX_RATING = 10

private fun splitList(value: String?): List<String> =
    value?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
