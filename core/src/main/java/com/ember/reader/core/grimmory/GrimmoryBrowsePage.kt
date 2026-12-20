package com.ember.reader.core.grimmory

import kotlinx.serialization.Serializable

/**
 * A page of `GET /api/v1/books/page` (Grimmory 3.3.0+): `{content, page:{…}, links:[…]}`.
 *
 * `links` is left out: each link's `rel` is a string or an array, and Ember pages by
 * number. There is no `hasNext`; see [GrimmoryBrowsePageMetadata.hasNext].
 */
@Serializable
data class GrimmoryBrowsePage<T>(
    val content: List<T> = emptyList(),
    val page: GrimmoryBrowsePageMetadata = GrimmoryBrowsePageMetadata(),
)

@Serializable
data class GrimmoryBrowsePageMetadata(
    /** Zero-based page number. */
    val number: Int = 0,
    val size: Int = 0,
    val totalElements: Long = 0,
    val totalPages: Int = 0,
) {
    val hasNext: Boolean get() = number + 1 < totalPages
}
