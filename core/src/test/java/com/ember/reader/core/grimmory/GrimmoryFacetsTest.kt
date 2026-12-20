package com.ember.reader.core.grimmory

import java.util.Locale
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GrimmoryFacetsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `values skip sort links and number ranges, and rel can be a string or an array`() {
        val groups = json.decodeFromString<GrimmoryFacetGroups>(
            """
            {"links":[{"rel":["self"],"href":"a"},{"rel":"next","href":"b"}],
             "facets":[
               {"metadata":{"rel":"sort","key":"sort"},"links":[{"rel":"sort","href":"x","value":"title"}]},
               {"metadata":{"rel":"facet","key":"personal_rating"},"links":[
                 {"rel":"facet","href":"x","templated":true,"title":"Personal Rating","properties":{"min":1,"max":10}},
                 {"rel":"facet","href":"x","value":"8","properties":{"numberOfItems":3}}]},
               {"metadata":{"rel":"facet","key":"author"},"links":[
                 {"rel":["self","facet"],"href":"x","value":"Bram Stoker","properties":{"numberOfItems":2}},
                 {"rel":"facet","href":"x","title":"Mary Shelley"}]}
             ]}
            """.trimIndent(),
        )

        assertTrue(groups.hasNext)
        assertEquals(listOf(GrimmoryFacetValue("8", 3)), groups.valuesOf("personal_rating"))
        assertEquals(
            listOf(GrimmoryFacetValue("Bram Stoker", 2), GrimmoryFacetValue("Mary Shelley", 0)),
            groups.valuesOf("author"),
        )
        assertEquals(emptyList<GrimmoryFacetValue>(), groups.valuesOf("sort"))
    }

    @Test
    fun `no next link means no more values`() {
        assertFalse(GrimmoryFacetGroups(links = listOf(GrimmoryFacetLink(rel = null))).hasNext)
    }

    @Test
    fun `languages get a readable name, unknown codes none`() {
        assertEquals("English", languageLabel("en", Locale.ENGLISH))
        assertEquals("French", languageLabel("fr", Locale.ENGLISH))
        assertNull(languageLabel("zz", Locale.ENGLISH))
    }

    @Test
    fun `series from the facet are filtered by search and sorted by name or size`() {
        val values = listOf(GrimmoryFacetValue("witcher", 8), GrimmoryFacetValue("Dune", 6), GrimmoryFacetValue("Discworld", 41))

        assertEquals(listOf("Discworld", "Dune", "witcher"), seriesFromFacet(values, "name", null).map { it.seriesName })
        assertEquals(listOf("Discworld", "witcher", "Dune"), seriesFromFacet(values, "bookcount", null).map { it.seriesName })
        assertEquals(listOf("Discworld", "Dune"), seriesFromFacet(values, "readprogress", "D").map { it.seriesName })
    }
}
