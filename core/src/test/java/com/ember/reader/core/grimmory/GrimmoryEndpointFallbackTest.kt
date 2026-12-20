package com.ember.reader.core.grimmory

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class GrimmoryEndpointFallbackTest {

    private val fallback = GrimmoryEndpointFallback()
    private var modernCalls = 0
    private var legacyCalls = 0

    private suspend fun call(serverId: Long = 1L, modernResult: Result<String>): Result<String> =
        fallback.run(
            serverId = serverId,
            feature = GrimmoryFeature.BROWSE_BOOKS,
            modern = { modernCalls++; modernResult },
            legacy = { legacyCalls++; Result.success("legacy") },
        )

    @Test
    fun `uses the newer endpoint when it answers`() = runTest {
        assertEquals("modern", call(modernResult = Result.success("modern")).getOrThrow())
        assertEquals(0, legacyCalls)
    }

    @Test
    fun `a 404 falls back, and the server then skips the newer endpoint`() = runTest {
        val notFound = Result.failure<String>(GrimmoryHttpException(404, "Not Found"))

        assertEquals("legacy", call(modernResult = notFound).getOrThrow())
        assertEquals("legacy", call(modernResult = notFound).getOrThrow())

        assertEquals(1, modernCalls)
        assertEquals(2, legacyCalls)
    }

    @Test
    fun `the web page Grimmory serves for an unknown path also falls back`() = runTest {
        val missing = Result.failure<String>(GrimmoryEndpointMissingException("/api/v1/books/page"))

        assertEquals("legacy", call(modernResult = missing).getOrThrow())
        assertEquals("legacy", call(modernResult = Result.success("modern")).getOrThrow())

        assertEquals(1, modernCalls)
    }

    @Test
    fun `other failures are returned without falling back`() = runTest {
        val serverError = GrimmoryHttpException(500, "boom")

        val result = call(modernResult = Result.failure(serverError))

        assertEquals(serverError, result.exceptionOrNull())
        assertEquals(0, legacyCalls)
    }

    @Test
    fun `servers are remembered separately`() = runTest {
        call(serverId = 1L, modernResult = Result.failure(GrimmoryHttpException(404, "Not Found")))

        assertEquals("modern", call(serverId = 2L, modernResult = Result.success("modern")).getOrThrow())
    }

    @Test
    fun `forget makes the server try the newer endpoint again`() = runTest {
        call(modernResult = Result.failure(GrimmoryHttpException(404, "Not Found")))

        fallback.forget(1L)

        assertEquals("modern", call(modernResult = Result.success("modern")).getOrThrow())
        assertEquals(2, modernCalls)
    }
}
