package com.ember.reader.core.grimmory

import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/** A group of Grimmory endpoints that some servers lack; [availability] is for the log. */
enum class GrimmoryFeature(val availability: String) {
    /** `GET /api/v1/books/page` in browse mode (sort, facets, query). */
    BROWSE_BOOKS("added in 3.3.0"),

    /** `GET /api/v1/stats/reading/...`, which replaces the deprecated `/user-stats`. */
    STATS_V2("added in 3.6.0"),

    /** `GET /api/v1/books/facets/{name}`: one facet's values, paged and searchable. */
    FACETS_BY_NAME("added in 3.6.0"),

    /**
     * The deprecated `GET /api/v1/app/series`, the only source of a series' read count,
     * total and covers. Used first, with the series facet as the fallback once it's gone.
     */
    APP_SERIES("deprecated in 3.6.0, to be removed"),
}

/**
 * A Grimmory server answered an API call with its web page: it has no such endpoint.
 * Grimmory serves `index.html` (200, `text/html`) for any path it doesn't map, `/api/...`
 * included (`WebMvcConfig`, every version from 3.0.0), rather than a 404.
 */
class GrimmoryEndpointMissingException(path: String) : Exception("Grimmory has no endpoint $path")

/**
 * Throws [GrimmoryEndpointMissingException] when [response] is the web page Grimmory serves
 * for an unmapped path, so the caller can tell "no such endpoint" from a bad reply.
 */
internal fun requireApiResponse(response: HttpResponse, path: String) {
    if (response.contentType()?.match(ContentType.Text.Html) == true) {
        throw GrimmoryEndpointMissingException(path)
    }
}

/**
 * Picks between a newer Grimmory endpoint and the one older servers have.
 *
 * Ember tries the newer endpoint. If the server predates it, the reply is the web page
 * Grimmory serves for unknown paths ([GrimmoryEndpointMissingException]), or a 404 from a
 * proxy or a build without the web app: the server is remembered (in memory, until the app restarts or [forget] is called) and the older
 * endpoint is used from then on. Any other failure is returned as is. The server's
 * version is not asked for: `/api/v1/version` contacts GitHub on every call.
 *
 * Only use this for endpoints that answer 404 solely when they don't exist, such as
 * collection endpoints, never for one that 404s for a missing item.
 */
@Singleton
class GrimmoryEndpointFallback @Inject constructor() {

    private val unsupported = ConcurrentHashMap.newKeySet<Pair<Long, GrimmoryFeature>>()

    suspend fun <T> run(
        serverId: Long,
        feature: GrimmoryFeature,
        modern: suspend () -> Result<T>,
        legacy: suspend () -> Result<T>,
    ): Result<T> {
        if ((serverId to feature) in unsupported) return legacy()
        val result = modern()
        val error = result.exceptionOrNull()
        if (error is GrimmoryEndpointMissingException || (error is GrimmoryHttpException && error.statusCode == 404)) {
            Timber.i("Grimmory server $serverId lacks $feature (${feature.availability}); using the other endpoint")
            unsupported += serverId to feature
            return legacy()
        }
        return result
    }

    /** Try the newer endpoints again for [serverId], e.g. after it is edited or signed in to again. */
    fun forget(serverId: Long) {
        unsupported.removeAll { it.first == serverId }
    }
}
