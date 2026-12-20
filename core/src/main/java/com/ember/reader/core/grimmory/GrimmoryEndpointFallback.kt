package com.ember.reader.core.grimmory

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import timber.log.Timber

/** A group of Grimmory endpoints that older servers lack. */
enum class GrimmoryFeature(val since: String) {
    /** `GET /api/v1/books/page` in browse mode (sort, facets, query). */
    BROWSE_BOOKS("3.3.0"),
}

/**
 * Picks between a newer Grimmory endpoint and the one older servers have.
 *
 * Ember tries the newer endpoint. A 404 means the server predates it: the server is
 * remembered (in memory, until the app restarts or [forget] is called) and the older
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
        if (error is GrimmoryHttpException && error.statusCode == 404) {
            Timber.i("Grimmory server $serverId lacks $feature (added in ${feature.since}); using the older endpoint")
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
