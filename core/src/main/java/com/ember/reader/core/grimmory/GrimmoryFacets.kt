package com.ember.reader.core.grimmory

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/*
 * `GET /api/v1/books/facets` and `GET /api/v1/books/facets/{name}` (FacetGroupsResponse):
 * the values of the book list's filters, with how many books each has.
 *
 * 3.3.0–3.5.x: `/facets` returns every group with its values inline, at most 100 each.
 * 3.6.0+: `/facets` returns the groups without values; `/facets/{name}` pages one group's
 * values (a `next` link when there are more) and can search them.
 *
 * Each value's link carries it as `value` (and `title`) with `properties.numberOfItems`.
 * Each link's `rel` is a string or an array, so links are read loosely.
 */

@Serializable
internal data class GrimmoryFacetGroups(
    val links: List<GrimmoryFacetLink> = emptyList(),
    val facets: List<GrimmoryFacetGroup> = emptyList(),
) {
    /** Whether a `next` link says there are more values (3.6's paged `/facets/{name}`). */
    val hasNext: Boolean get() = links.any { "next" in it.rels }

    /** The values of facet [key] (e.g. `author`), leaving out sort options and ranges. */
    fun valuesOf(key: String): List<GrimmoryFacetValue> =
        facets.filter { it.metadata.key == key }.flatMap { group ->
            group.links.mapNotNull { link ->
                val value = link.value ?: link.title ?: return@mapNotNull null
                if ("facet" !in link.rels || link.templated == true) return@mapNotNull null
                GrimmoryFacetValue(value = value, count = link.properties?.numberOfItems ?: 0L)
            }
        }
}

@Serializable
internal data class GrimmoryFacetGroup(
    val metadata: GrimmoryFacetMetadata,
    val links: List<GrimmoryFacetLink> = emptyList(),
)

@Serializable
internal data class GrimmoryFacetMetadata(val key: String = "", val title: String? = null)

@Serializable
internal data class GrimmoryFacetLink(
    val rel: JsonElement? = null,
    val title: String? = null,
    val value: String? = null,
    val templated: Boolean? = null,
    val properties: GrimmoryFacetProperties? = null,
) {
    val rels: List<String>
        get() = when (rel) {
            is JsonArray -> rel.mapNotNull { (it as? JsonPrimitive)?.content }
            is JsonPrimitive -> listOf(rel.jsonPrimitive.content)
            else -> emptyList()
        }
}

@Serializable
internal data class GrimmoryFacetProperties(val numberOfItems: Long? = null)

/** One filter value and how many books have it. */
internal data class GrimmoryFacetValue(val value: String, val count: Long)

/** Authors and languages for the filter sheet, from facet values. */
internal fun filterOptionsOf(
    authors: List<GrimmoryFacetValue>,
    languages: List<GrimmoryFacetValue>,
    locale: Locale = Locale.getDefault(),
): GrimmoryAppFilterOptions = GrimmoryAppFilterOptions(
    authors = authors.map { GrimmoryFilterItem(name = it.value, count = it.count.toInt()) },
    languages = languages.map {
        GrimmoryLanguageItem(code = it.value, label = languageLabel(it.value, locale), count = it.count.toInt())
    },
)

/**
 * A language's name for [code] (`en` → English). Facets carry only the code; the old
 * filter-options endpoint carried a label. Null when the code isn't one Java knows.
 */
internal fun languageLabel(code: String, locale: Locale = Locale.getDefault()): String? {
    val name = Locale.forLanguageTag(code).getDisplayLanguage(locale)
    return name.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
}

/**
 * Series from the series facet, for when the deprecated `app/series` is gone: names and
 * book counts only (no read count, total, authors or covers). Sorted here by [sort]
 * (`bookcount` most first, anything else by name), as the facet can't sort by progress.
 */
internal fun seriesFromFacet(values: List<GrimmoryFacetValue>, sort: String, search: String?): List<GrimmoryAppSeries> {
    val series = values
        .filter { search.isNullOrBlank() || it.value.contains(search, ignoreCase = true) }
        .map { GrimmoryAppSeries(seriesName = it.value, bookCount = it.count.toInt()) }
    return if (sort.equals("bookcount", ignoreCase = true)) {
        series.sortedWith(compareByDescending<GrimmoryAppSeries> { it.bookCount }.thenBy { it.seriesName.lowercase() })
    } else {
        series.sortedBy { it.seriesName.lowercase() }
    }
}
