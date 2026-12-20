package com.ember.reader.core.grimmory

import com.ember.reader.core.network.CredentialEncryption
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class GrimmoryClientTest {

    private val credentialEncryption: CredentialEncryption = mockk()
    private val baseUrl = "http://grimmory.test"
    private val serverId = 1L

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    @BeforeEach
    fun setUp() {
        every { credentialEncryption.getPassword("grimmory_access_$serverId") } returns "test-token"
        every { credentialEncryption.getPassword("grimmory_refresh_$serverId") } returns "test-refresh"
    }

    private fun createClient(engine: MockEngine): GrimmoryClient {
        val httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json(json) }
            expectSuccess = false
        }
        val tokenManager = GrimmoryTokenManager(credentialEncryption, httpClient)
        return GrimmoryClient(httpClient, tokenManager, GrimmoryEndpointFallback())
    }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.jsonResponse(
        content: String,
        status: HttpStatusCode = HttpStatusCode.OK
    ) = respond(
        content = ByteReadChannel(content),
        status = status,
        headers = headersOf(HttpHeaders.ContentType, "application/json")
    )

    /** What Grimmory sends for a path it doesn't map, `/api/...` included: its web page. */
    private fun io.ktor.client.engine.mock.MockRequestHandleScope.webPageResponse() = respond(
        content = ByteReadChannel("<!doctype html><html><body>Grimmory</body></html>"),
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, "text/html;charset=UTF-8")
    )

    @Nested
    inner class HealthCheck {

        @Test
        fun `checkHealth returns true on 200`() = runTest {
            val engine = MockEngine { jsonResponse("{}") }
            val client = createClient(engine)

            assertTrue(client.checkHealth(baseUrl))
        }

        @Test
        fun `checkHealth returns false on server error`() = runTest {
            val engine = MockEngine { jsonResponse("{}", HttpStatusCode.InternalServerError) }
            val client = createClient(engine)

            assertTrue(!client.checkHealth(baseUrl))
        }
    }

    @Nested
    inner class Auth {

        @Test
        fun `login sends correct JSON body and deserializes tokens`() = runTest {
            var capturedBody: String? = null
            val engine = MockEngine { request ->
                capturedBody = (request.body as TextContent).text
                jsonResponse("""{"accessToken":"at","refreshToken":"rt","isDefaultPassword":null}""")
            }
            val client = createClient(engine)

            val result = client.login(baseUrl, "admin", "pass123")

            assertTrue(result.isSuccess)
            val tokens = result.getOrNull()!!
            assertEquals("at", tokens.accessToken)
            assertEquals("rt", tokens.refreshToken)

            val body = json.decodeFromString<JsonObject>(capturedBody!!)
            assertEquals("admin", body["username"]?.jsonPrimitive?.content)
            assertEquals("pass123", body["password"]?.jsonPrimitive?.content)
        }

        @Test
        fun `login decodes v3_5 token response with boolean isDefaultPassword and expires`() = runTest {
            val engine = MockEngine {
                jsonResponse(
                    """{"accessToken":"at","refreshToken":"rt","expires":7200,"isDefaultPassword":false}"""
                )
            }

            val tokens = createClient(engine).login(baseUrl, "admin", "pass123").getOrThrow()

            assertEquals(false, tokens.isDefaultPassword)
            assertEquals(7200L, tokens.expires)
        }

        @Test
        fun `login decodes v3_0 token response with string isDefaultPassword`() = runTest {
            val engine = MockEngine {
                jsonResponse("""{"accessToken":"at","refreshToken":"rt","isDefaultPassword":"true"}""")
            }

            val tokens = createClient(engine).login(baseUrl, "admin", "pass123").getOrThrow()

            assertEquals(true, tokens.isDefaultPassword)
            assertEquals(null, tokens.expires)
        }

        @Test
        fun `refresh decodes token response without isDefaultPassword`() = runTest {
            val engine = MockEngine {
                jsonResponse("""{"accessToken":"at2","refreshToken":"rt2","expires":7200}""")
            }

            val tokens = createClient(engine).refreshToken(baseUrl, "rt").getOrThrow()

            assertEquals("at2", tokens.accessToken)
            assertEquals(null, tokens.isDefaultPassword)
        }

        @Test
        fun `login returns failure on 401`() = runTest {
            val engine = MockEngine {
                jsonResponse("""{"error":"Invalid credentials"}""", HttpStatusCode.Unauthorized)
            }
            val client = createClient(engine)

            val result = client.login(baseUrl, "admin", "wrong")

            assertTrue(result.isFailure)
            val exception = result.exceptionOrNull()
            assertTrue(exception is GrimmoryHttpException)
            assertEquals(401, (exception as GrimmoryHttpException).statusCode)
        }
    }

    /** A native `Book` (v3.6.0 `GET /api/v1/books/{id}`), with an EPUB and a PDF file. */
    private val nativeBookJson = """
        {"id":101,"libraryId":1,"libraryName":"My Library","readStatus":"READING",
         "lastReadTime":"2026-04-22T10:00:00Z","addedOn":"2026-04-01T10:00:00Z",
         "metadata":{"title":"My Book","authors":["Author A"],"description":"About it.","seriesName":"S","seriesNumber":2.0,
           "categories":["Fantasy"],"goodreadsRating":4.1},
         "primaryFile":{"id":1,"bookId":101,"fileName":"book.epub","bookType":"EPUB","fileSizeKb":900},
         "alternativeFormats":[{"id":7,"bookId":101,"fileName":"book.pdf","bookType":"PDF"}],
         "epubProgress":{"cfi":"epubcfi(/6/4)","href":"ch1.xhtml","percentage":42.0},
         "pdfProgress":{"page":12,"percentage":40.0},
         "koreaderProgress":{"percentage":42.5},
         "shelves":[{"id":2,"name":"Kobo"}]}
    """.trimIndent()

    @Nested
    inner class Books {

        @Test
        fun `getBookDetail reads the native book with its description`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(nativeBookJson) })

            val detail = client.getBookDetail(baseUrl, serverId, 101L).getOrThrow()

            assertEquals("/api/v1/books/101", request!!.url.encodedPath)
            assertEquals("true", request!!.url.parameters["withDescription"])
            assertEquals("Bearer test-token", request!!.headers["Authorization"])
            assertEquals(101L, detail.id)
            assertEquals("My Book", detail.title)
            assertEquals("About it.", detail.description)
            assertEquals(listOf("Author A"), detail.authors)
            assertEquals(setOf("Fantasy"), detail.categories)
            assertEquals("S", detail.seriesName)
            assertEquals(ReadStatus.READING, detail.readStatus)
            assertEquals("My Library", detail.libraryName)
            assertEquals(listOf("Kobo"), detail.shelves!!.map { it.name })
            assertEquals(2, detail.files!!.size)
            assertEquals(1L, detail.primaryFileId)
            assertEquals("EPUB", detail.primaryFileBookType)
            assertEquals(listOf("EPUB", "PDF"), detail.fileTypes)
        }

        @Test
        fun `getContinueReading asks for books being read, not listened to, most recent first`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val noLastRead = nativeBookJson.replace(""""id":101""", """"id":102""").replace(""""lastReadTime":"2026-04-22T10:00:00Z",""", "")
            val client = createClient(
                MockEngine {
                    request = it
                    jsonResponse(
                        """{"content":[$nativeBookJson,$noLastRead],""" +
                            """"page":{"number":0,"size":5,"totalElements":2,"totalPages":1},"links":[]}"""
                    )
                }
            )

            val books = client.getContinueReading(baseUrl, serverId, limit = 5).getOrThrow()

            val url = request!!.url
            assertEquals("/api/v1/books/page", url.encodedPath)
            assertEquals("-lastReadTime", url.parameters["sort"])
            assertEquals("5", url.parameters["size"])
            assertEquals("or", url.parameters["facet_logic"])
            val facets = url.parameters.getAll("facet")!!
            assertTrue("read_status:READING" in facets && "read_status:RE_READING" in facets)
            assertTrue("file_type:EPUB" in facets && "file_type:AUDIOBOOK" !in facets)
            // A book with no last-read time is not one being read.
            assertEquals(listOf(101L), books.map { it.id })
            assertEquals("EPUB", books.single().primaryFileType)
        }

        @Test
        fun `getContinueReading falls back to the app endpoint before 3_3`() = runTest {
            val paths = mutableListOf<String>()
            val client = createClient(
                MockEngine { request ->
                    paths += request.url.encodedPath
                    if (request.url.encodedPath == "/api/v1/books/page") {
                        webPageResponse()
                    } else {
                        jsonResponse("""[{"id":1,"title":"Book 1","authors":[]}]""")
                    }
                }
            )

            val books = client.getContinueReading(baseUrl, serverId, limit = 5).getOrThrow()

            assertEquals(listOf("/api/v1/books/page", "/api/v1/app/books/continue-reading"), paths)
            assertEquals(listOf(1L), books.map { it.id })
        }

        @Test
        fun `updateReadStatus posts the book and status to the status endpoint`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse("[]") })

            val result = client.updateReadStatus(baseUrl, serverId, 101L, ReadStatus.READ)

            assertTrue(result.isSuccess)
            assertEquals(HttpMethod.Post, request!!.method)
            assertEquals("/api/v1/books/status", request!!.url.encodedPath)
            val body = json.decodeFromString<JsonObject>((request!!.body as TextContent).text)
            assertEquals("READ", body["status"]!!.jsonPrimitive.content)
            assertEquals("[101]", body["bookIds"].toString())
        }
    }

    @Nested
    inner class Progress {

        @Test
        fun `putAppBookProgress posts the book id with the progress`() = runTest {
            var capturedBody: String? = null
            var capturedPath: String? = null
            var capturedMethod: HttpMethod? = null
            val engine = MockEngine { request ->
                capturedPath = request.url.encodedPath
                capturedMethod = request.method
                capturedBody = (request.body as TextContent).text
                respond("", HttpStatusCode.NoContent)
            }
            val client = createClient(engine)

            val request = GrimmoryUpdateProgressRequest(
                fileProgress = GrimmoryFileProgress(bookFileId = 5L, progressPercent = 50.0f),
                epubProgress = GrimmoryEpubProgress(cfi = "epubcfi(/6/2)", percentage = 50.0f)
            )

            val result = client.putAppBookProgress(baseUrl, serverId, 101L, request)

            assertTrue(result.isSuccess)
            assertEquals(HttpMethod.Post, capturedMethod)
            assertEquals("/api/v1/books/progress", capturedPath)

            val body = json.decodeFromString<JsonObject>(capturedBody!!)
            assertEquals("101", body["bookId"]?.jsonPrimitive?.content)
            val fileProgress = body["fileProgress"] as JsonObject
            assertEquals("5", fileProgress["bookFileId"]?.jsonPrimitive?.content)
            assertEquals("epubcfi(/6/2)", (body["epubProgress"] as JsonObject)["cfi"]?.jsonPrimitive?.content)
        }

        @Test
        fun `putAppBookProgress keeps the status of a stale file id, for the retry`() = runTest {
            val client = createClient(MockEngine { jsonResponse("""{"message":"Book file not found"}""", HttpStatusCode.NotFound) })

            val result = client.putAppBookProgress(
                baseUrl, serverId, 101L,
                GrimmoryUpdateProgressRequest(fileProgress = GrimmoryFileProgress(bookFileId = 99L, progressPercent = 1f))
            )

            assertEquals(404, (result.exceptionOrNull() as GrimmoryHttpException).statusCode)
        }

        @Test
        fun `getAppBookProgress reads the native book, KOReader progress on a 0-1 scale`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(nativeBookJson) })

            val progress = client.getAppBookProgress(baseUrl, serverId, 101L).getOrThrow()

            assertEquals("/api/v1/books/101", request!!.url.encodedPath)
            assertEquals(null, request!!.url.parameters["withDescription"])
            assertEquals(ReadStatus.READING, progress.readStatus)
            assertEquals("2026-04-22T10:00:00Z", progress.lastReadTime)
            assertEquals(42.0f, progress.epubProgress!!.percentage)
            assertEquals("epubcfi(/6/4)", progress.epubProgress!!.cfi)
            assertEquals(12, progress.pdfProgress!!.page)
            assertEquals(0.425f, progress.koreaderProgress!!.percentage!!, 0.0001f)
            assertEquals(null, progress.koreaderProgress!!.device)
        }
    }

    @Nested
    inner class Annotations {

        @Test
        fun `getAnnotations deserializes list`() = runTest {
            val responseJson = """
                [{"id":1,"cfi":"/6/4","text":"hello","color":"FACC15","note":"a note","chapterTitle":"Ch 1","createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"},
                 {"id":2,"cfi":"/6/8","text":"world","color":"4ADE80"}]
            """.trimIndent()

            val engine = MockEngine { jsonResponse(responseJson) }
            val client = createClient(engine)

            val result = client.getAnnotations(baseUrl, serverId, 101L)

            assertTrue(result.isSuccess)
            val annotations = result.getOrNull()!!
            assertEquals(2, annotations.size)
            assertEquals("/6/4", annotations[0].cfi)
            assertEquals("hello", annotations[0].text)
            assertEquals("FACC15", annotations[0].color)
            assertEquals("a note", annotations[0].note)
        }

        @Test
        fun `createAnnotation sends correct request and returns created entity`() = runTest {
            var capturedBody: String? = null
            val engine = MockEngine { request ->
                capturedBody = (request.body as TextContent).text
                jsonResponse("""{"id":99,"cfi":"/6/4","text":"hello","color":"FACC15"}""")
            }
            val client = createClient(engine)

            val request = CreateAnnotationRequest(
                bookId = 101L, cfi = "/6/4", text = "hello",
                color = "#FFEB3B", note = "test note"
            )
            val result = client.createAnnotation(baseUrl, serverId, request)

            assertTrue(result.isSuccess)
            assertEquals(99L, result.getOrNull()!!.id)

            val body = json.decodeFromString<JsonObject>(capturedBody!!)
            assertEquals("/6/4", body["cfi"]?.jsonPrimitive?.content)
            assertEquals("hello", body["text"]?.jsonPrimitive?.content)
        }

        @Test
        fun `deleteAnnotation sends DELETE to correct URL`() = runTest {
            var capturedUrl: String? = null
            var capturedMethod: HttpMethod? = null
            val engine = MockEngine { request ->
                capturedUrl = request.url.toString()
                capturedMethod = request.method
                jsonResponse("{}")
            }
            val client = createClient(engine)

            val result = client.deleteAnnotation(baseUrl, serverId, 42L)

            assertTrue(result.isSuccess)
            assertTrue(capturedUrl!!.contains("/api/v1/annotations/42"))
            assertEquals(HttpMethod.Delete, capturedMethod)
        }
    }

    @Nested
    inner class Bookmarks {

        @Test
        fun `getBookmarks deserializes list`() = runTest {
            val responseJson = """
                [{"id":1,"cfi":"/6/4","title":"Ch 1"},
                 {"id":2,"cfi":"/6/8","title":"Ch 2"}]
            """.trimIndent()

            val engine = MockEngine { jsonResponse(responseJson) }
            val client = createClient(engine)

            val result = client.getBookmarks(baseUrl, serverId, 101L)

            assertTrue(result.isSuccess)
            val bookmarks = result.getOrNull()!!
            assertEquals(2, bookmarks.size)
            assertEquals("/6/4", bookmarks[0].cfi)
            assertEquals("Ch 1", bookmarks[0].title)
        }

        @Test
        fun `createBookmark sends correct request`() = runTest {
            var capturedBody: String? = null
            val engine = MockEngine { request ->
                capturedBody = (request.body as TextContent).text
                jsonResponse("""{"id":50,"cfi":"/6/4","title":"Ch 1"}""")
            }
            val client = createClient(engine)

            val request = CreateBookmarkRequest(bookId = 101L, cfi = "/6/4", title = "Ch 1")
            val result = client.createBookmark(baseUrl, serverId, request)

            assertTrue(result.isSuccess)
            assertEquals(50L, result.getOrNull()!!.id)

            val body = json.decodeFromString<JsonObject>(capturedBody!!)
            assertEquals("101", body["bookId"]?.jsonPrimitive?.content)
            assertEquals("/6/4", body["cfi"]?.jsonPrimitive?.content)
        }
    }

    @Nested
    inner class Stats {

        private val daysJson =
            """{"rows":[{"day":"2026-12-18","sessions":2},{"day":"2026-12-19","sessions":1}],""" +
                """"streaks":{"current":2,"longest":9,"readingDays":40}}"""

        @Test
        fun `getReadingStreak reads this year's and last year's days with the device's zone`() = runTest {
            val requests = mutableListOf<io.ktor.client.request.HttpRequestData>()
            val client = createClient(MockEngine { requests += it; jsonResponse(daysJson) })

            val streak = client.getReadingStreak(baseUrl, serverId).getOrThrow()

            val year = java.time.LocalDate.now().year
            assertEquals(listOf("/api/v1/stats/reading/days", "/api/v1/stats/reading/days"), requests.map { it.url.encodedPath })
            assertEquals(listOf("$year", "${year - 1}"), requests.map { it.url.parameters["year"] })
            assertEquals(java.time.ZoneId.systemDefault().id, requests.first().url.parameters["tz"])
            assertEquals(2, streak.currentStreak)
            assertEquals(9, streak.longestStreak)
            assertEquals(40, streak.totalReadingDays)
            assertEquals(365, streak.last52Weeks.size)
        }

        @Test
        fun `before 3_6 the stats fall back to user-stats, and stay there`() = runTest {
            val paths = mutableListOf<String>()
            val client = createClient(
                MockEngine { request ->
                    paths += request.url.encodedPath
                    when {
                        request.url.encodedPath.startsWith("/api/v1/stats/") -> webPageResponse()
                        request.url.encodedPath.endsWith("/streak") ->
                            jsonResponse("""{"currentStreak":5,"longestStreak":10,"totalReadingDays":42,"last52Weeks":[{"date":"2026-01-01","active":true}]}""")
                        else -> jsonResponse("""[{"hourOfDay":9,"sessionCount":1,"totalDurationSeconds":60}]""")
                    }
                }
            )

            val streak = client.getReadingStreak(baseUrl, serverId).getOrThrow()
            val hours = client.getPeakHours(baseUrl, serverId).getOrThrow()

            assertEquals(5, streak.currentStreak)
            assertEquals(1, streak.last52Weeks.size)
            assertEquals(9, hours.single().hourOfDay)
            assertEquals(
                listOf("/api/v1/stats/reading/days", "/api/v1/user-stats/reading/streak", "/api/v1/user-stats/reading/peak-hours"),
                paths,
            )
        }

        @Test
        fun `getReadingTimeline asks for the ISO week by its week-based year`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(
                MockEngine {
                    request = it
                    jsonResponse(
                        """{"rows":[{"bookId":3,"title":"Dracula","format":"EPUB",""" +
                            """"start":"2026-12-31T23:00:00Z","end":"2026-12-31T23:45:00Z"}],"truncated":false}"""
                    )
                }
            )

            val entries = client.getReadingTimeline(baseUrl, serverId, year = 2026, week = 3).getOrThrow()

            assertEquals("/api/v1/stats/reading/week", request!!.url.encodedPath)
            assertEquals("2026-W03", request!!.url.parameters["week"])
            assertEquals("Dracula", entries.single().bookTitle)
            assertEquals(45 * 60L, entries.single().totalDurationSeconds)
        }

        @Test
        fun `peak hours, favourite days and the scatter read the slots of a period`() = runTest {
            val requests = mutableListOf<io.ktor.client.request.HttpRequestData>()
            val client = createClient(
                MockEngine {
                    requests += it
                    jsonResponse("""{"rows":[{"weekday":3,"hour":9,"seconds":600}],"days":[52,52,53,52,52,52,52]}""")
                }
            )

            client.getPeakHours(baseUrl, serverId).getOrThrow()
            client.getFavoriteDays(baseUrl, serverId).getOrThrow()
            client.getSessionScatter(baseUrl, serverId, 2026).getOrThrow()

            assertEquals(setOf("/api/v1/stats/reading/slots"), requests.map { it.url.encodedPath }.toSet())
            assertEquals(listOf("all", "all", "2026"), requests.map { it.url.parameters["period"] })
        }

        @Test
        fun `distributions and genres read their endpoints`() = runTest {
            val client = createClient(
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/v1/stats/reading/distribution/status" ->
                            jsonResponse("""{"rows":[{"value":"READ","books":4},{"value":"UNSET","books":2}]}""")
                        "/api/v1/stats/reading/genres" -> jsonResponse("""{"rows":[{"genre":"Horror","seconds":3600}]}""")
                        else -> jsonResponse("{}", HttpStatusCode.BadRequest)
                    }
                }
            )

            val distributions = client.getBookDistributions(baseUrl, serverId).getOrThrow()
            val genres = client.getGenreStats(baseUrl, serverId).getOrThrow()

            assertEquals(listOf("READ" to 4, "UNSET" to 2), distributions.statusDistribution.map { it.status to it.count })
            assertEquals("Horror", genres.single().genre)
            assertEquals(3600L, genres.single().totalDurationSeconds)
            assertEquals(null, genres.single().bookCount)
        }
    }

    @Nested
    inner class ErrorHandling {

        @Test
        fun `non-2xx response wraps in GrimmoryHttpException`() = runTest {
            val engine = MockEngine {
                jsonResponse("""{"error":"forbidden"}""", HttpStatusCode.Forbidden)
            }
            val client = createClient(engine)

            val result = client.getBookDetail(baseUrl, serverId, 101L)

            assertTrue(result.isFailure)
            val exception = result.exceptionOrNull()
            assertTrue(exception is GrimmoryHttpException)
            assertEquals(403, (exception as GrimmoryHttpException).statusCode)
        }
    }

    @Nested
    inner class UrlBuilding {

        @Test
        fun `audiobookCoverUrl builds correct URL`() {
            val engine = MockEngine { error("unused") }
            val client = createClient(engine)

            val url = client.audiobookCoverUrl(baseUrl, 42L)
            assertEquals("http://grimmory.test/api/v1/media/book/42/audiobook-cover", url)
        }

        @Test
        fun `audiobookStreamUrl includes token as query param`() = runTest {
            val engine = MockEngine { error("unused") }
            val client = createClient(engine)

            val url = client.audiobookStreamUrl(baseUrl, serverId, 42L)

            assertNotNull(url)
            assertTrue(url!!.contains("/api/v1/audiobooks/42/stream"))
            assertTrue(url.contains("token=test-token"))
        }

        @Test
        fun `audiobookStreamUrl with trackIndex builds track URL`() = runTest {
            val engine = MockEngine { error("unused") }
            val client = createClient(engine)

            val url = client.audiobookStreamUrl(baseUrl, serverId, 42L, trackIndex = 3)

            assertNotNull(url)
            assertTrue(url!!.contains("/api/v1/audiobooks/42/track/3/stream"))
        }
    }

    @Nested
    inner class ReadContentRange {

        private val file = ByteArray(3000) { (it % 251).toByte() }

        /** Serves [file] the way a server that honours ranges does. */
        private fun rangedEngine(requests: MutableList<String?> = mutableListOf()) = MockEngine { request ->
            val range = request.headers[HttpHeaders.Range]
            requests += range
            val (start, end) = range!!.removePrefix("bytes=").split("-").map(String::toLong)
            if (start >= file.size) {
                respond(ByteReadChannel(""), HttpStatusCode.RequestedRangeNotSatisfiable)
            } else {
                respond(
                    ByteReadChannel(file.copyOfRange(start.toInt(), minOf(file.size, end.toInt() + 1))),
                    HttpStatusCode.PartialContent,
                )
            }
        }

        @Test
        fun `asks for the range with the token and gives its bytes`() = runTest {
            val requests = mutableListOf<String?>()
            val client = createClient(rangedEngine(requests))

            val bytes = client.readContentRange(baseUrl, serverId, 7L, offset = 1024, size = 1024).getOrThrow()

            assertEquals(listOf("bytes=1024-2047"), requests)
            assertTrue(file.copyOfRange(1024, 2048).contentEquals(bytes))
        }

        @Test
        fun `gives null past the end of the file`() = runTest {
            val client = createClient(rangedEngine())

            val bytes = client.readContentRange(baseUrl, serverId, 7L, offset = 4096, size = 1024).getOrThrow()

            assertEquals(null, bytes)
        }

        @Test
        fun `fails when the server sends the whole file`() = runTest {
            val client = createClient(MockEngine { respond(ByteReadChannel(file), HttpStatusCode.OK) })

            val result = client.readContentRange(baseUrl, serverId, 7L, offset = 0, size = 1024)

            assertTrue(result.isFailure)
        }

        @Test
        fun `gives the partial MD5 of the file`() = runTest {
            val client = createClient(rangedEngine())
            val local = java.io.File.createTempFile("ranged", ".bin").apply {
                writeBytes(file)
                deleteOnExit()
            }

            val hash = com.ember.reader.core.sync.PartialMd5.compute { offset, size ->
                client.readContentRange(baseUrl, serverId, 7L, offset, size).getOrThrow()
            }

            assertEquals(com.ember.reader.core.sync.PartialMd5.compute(local), hash)
        }
    }
}
