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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class GrimmoryAppClientTest {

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

    private fun createClient(engine: MockEngine): GrimmoryAppClient {
        val httpClient = HttpClient(engine) {
            install(ContentNegotiation) { json(json) }
            expectSuccess = false
        }
        val tokenManager = GrimmoryTokenManager(credentialEncryption, httpClient)
        return GrimmoryAppClient(httpClient, tokenManager, GrimmoryEndpointFallback())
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

    /** An empty `GET /api/v1/books/page` response. */
    private val emptyBrowseJson =
        """{"content":[],"page":{"number":0,"size":50,"totalElements":0,"totalPages":0},"links":[]}"""

    /** An empty page of the deprecated app endpoints. */
    private val emptyAppPageJson = """{"content":[],"totalElements":0,"totalPages":0,"page":0}"""

    /** One native `Book` as `/api/v1/books/page` and `/api/v1/books/{id}` return it (v3.6.0). */
    private fun nativeBookJson(id: Long, title: String, addedOn: String = "2026-12-01T10:00:00Z") = """
        {"id":$id,"libraryId":1,"libraryName":"My Library",
         "addedOn":"$addedOn","lastReadTime":"2026-12-10T09:00:00Z","readStatus":"READING",
         "personalRating":8,"isPhysical":false,
         "primaryFile":{"id":${id * 10},"bookId":$id,"fileName":"$title.epub","bookType":"EPUB","fileSizeKb":512},
         "alternativeFormats":[{"id":${id * 10 + 1},"bookId":$id,"fileName":"$title.pdf","bookType":"PDF"}],
         "metadata":{"title":"$title","authors":["Bram Stoker"],"seriesName":"Gothic Classics","seriesNumber":1.0,
           "pageCount":418,"publishedDate":"1897-05-26","coverUpdatedOn":"2026-11-01T08:00:00Z",
           "language":"en","description":"A count.","categories":["Horror"]},
         "epubProgress":{"cfi":"epubcfi(/6/16!/4/2/78/1:210)","percentage":13.1},
         "koreaderProgress":{"percentage":42.5},
         "shelves":[{"id":2,"name":"Kobo","publicShelf":false,"bookCount":6}]}
    """.trimIndent()

    private fun browseJson(vararg books: String, number: Int = 0, totalPages: Int = 1) =
        """{"content":[${books.joinToString(",")}],"page":{"number":$number,"size":50,""" +
            """"totalElements":${books.size},"totalPages":$totalPages},"links":[{"rel":"self","href":"x"}]}"""

    @Nested
    inner class GetBooks {

        @Test
        fun `asks the paged books endpoint with filters as facets`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(emptyBrowseJson) })

            client.getBooks(
                baseUrl, serverId,
                page = 2, size = 25, sort = "title", dir = "asc",
                libraryId = 5L, shelfId = 3L, status = "READING",
                search = "test", fileType = "EPUB",
                minRating = 3, maxRating = 5,
                authors = "Author A, Author B", language = "en"
            )

            val url = request!!.url
            assertEquals("/api/v1/books/page", url.encodedPath)
            assertEquals("2", url.parameters["page"])
            assertEquals("25", url.parameters["size"])
            assertEquals("title", url.parameters["sort"])
            assertEquals("or", url.parameters["facet_logic"])
            assertEquals("test", url.parameters["query"])
            assertEquals(
                listOf(
                    "library:5", "shelf:3", "read_status:READING", "file_type:EPUB",
                    "personal_rating:3", "personal_rating:4", "personal_rating:5",
                    "author:author a", "author:author b", "language:en",
                ),
                url.parameters.getAll("facet"),
            )
        }

        @Test
        fun `with no filters still turns browse mode on, newest first`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(emptyBrowseJson) })

            client.getBooks(baseUrl, serverId)

            val url = request!!.url
            assertEquals("-addedOn", url.parameters["sort"])
            assertEquals("or", url.parameters["facet_logic"])
            assertEquals(null, url.parameters.getAll("facet"))
            assertEquals(null, url.parameters["query"])
        }

        @Test
        fun `a maximum rating of 0 keeps only unrated books, with no rating facet`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val rated = nativeBookJson(3, "Rated")
            val unrated = nativeBookJson(4, "Unrated").replace(""""personalRating":8,""", "")
            val client = createClient(MockEngine { request = it; jsonResponse(browseJson(rated, unrated)) })

            val page = client.getBooks(baseUrl, serverId, maxRating = 0).getOrThrow()

            assertEquals(null, request!!.url.parameters.getAll("facet"))
            assertEquals(listOf(4L), page.content.map { it.id })
        }

        @Test
        fun `caps the page size at the server's maximum`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(emptyBrowseJson) })

            client.getBooks(baseUrl, serverId, size = 200)

            assertEquals("100", request!!.url.parameters["size"])
        }

        @Test
        fun `converts native books and works out whether there is a next page`() = runTest {
            val client = createClient(
                MockEngine { jsonResponse(browseJson(nativeBookJson(3, "Dracula"), number = 0, totalPages = 2)) }
            )

            val page = client.getBooks(baseUrl, serverId).getOrThrow()

            assertTrue(page.hasNext)
            assertEquals(1L, page.totalElements)
            val book = page.content.single()
            assertEquals(3L, book.id)
            assertEquals("Dracula", book.title)
            assertEquals(listOf("Bram Stoker"), book.authors)
            assertEquals("EPUB", book.primaryFileType)
            assertEquals(512L, book.fileSizeKb)
            assertEquals("Gothic Classics", book.seriesName)
            assertEquals(1.0f, book.seriesNumber)
            assertEquals(418, book.pageCount)
            assertEquals("2026-11-01T08:00:00Z", book.coverUpdatedOn)
            assertEquals(ReadStatus.READING, book.readStatus)
        }

        @Test
        fun `falls back to the app endpoint on a server without the paged one`() = runTest {
            val paths = mutableListOf<String>()
            val client = createClient(
                MockEngine { request ->
                    paths += request.url.encodedPath
                    if (request.url.encodedPath == "/api/v1/books/page") {
                        webPageResponse()
                    } else {
                        jsonResponse(emptyAppPageJson)
                    }
                }
            )

            assertTrue(client.getBooks(baseUrl, serverId, libraryId = 5L).isSuccess)
            assertTrue(client.getBooks(baseUrl, serverId, libraryId = 5L).isSuccess)

            assertEquals(listOf("/api/v1/books/page", "/api/v1/app/books", "/api/v1/app/books"), paths)
        }

        @Test
        fun `sorts series by name then number`() {
            assertEquals("seriesName,seriesNumber", grimmoryBrowseSort("series", "asc"))
            assertEquals("-seriesName,-seriesNumber", grimmoryBrowseSort("series", "desc"))
            assertEquals("-addedOn", grimmoryBrowseSort("addedOn", "desc"))
        }
    }

    @Nested
    inner class Search {

        @Test
        fun `searchBooks sends the text as the browse query`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(emptyBrowseJson) })

            client.searchBooks(baseUrl, serverId, query = "Dune")

            assertEquals("/api/v1/books/page", request!!.url.encodedPath)
            assertEquals("Dune", request!!.url.parameters["query"])
        }
    }

    @Nested
    inner class SeriesBooks {

        @Test
        fun `getSeriesBooks filters by the series facet in series order`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(emptyBrowseJson) })

            client.getSeriesBooks(baseUrl, serverId, "The Lord of the Rings")

            assertEquals(listOf("series:The Lord of the Rings"), request!!.url.parameters.getAll("facet"))
            assertEquals("seriesNumber,title", request!!.url.parameters["sort"])
        }

        @Test
        fun `a lone facet with a comma is sent twice so Spring does not split it`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(emptyBrowseJson) })

            client.getSeriesBooks(baseUrl, serverId, "Sword, Sorcery")

            assertEquals(listOf("series:Sword, Sorcery", "series:Sword, Sorcery"), request!!.url.parameters.getAll("facet"))
        }

        @Test
        fun `the legacy path keeps percent-20 encoding of the series name`() = runTest {
            val paths = mutableListOf<String>()
            val client = createClient(
                MockEngine { request ->
                    paths += request.url.encodedPath
                    if (request.url.encodedPath == "/api/v1/books/page") {
                        webPageResponse()
                    } else {
                        jsonResponse(emptyAppPageJson)
                    }
                }
            )

            client.getSeriesBooks(baseUrl, serverId, "The Lord of the Rings")

            assertTrue(paths.last().contains("The%20Lord%20of%20the%20Rings"))
        }
    }

    @Nested
    inner class Shelves {

        @Test
        fun `getShelves reads the shelves endpoint`() = runTest {
            var path: String? = null
            val client = createClient(
                MockEngine { request ->
                    path = request.url.encodedPath
                    jsonResponse("""[{"id":2,"name":"Kobo","icon":"pi-tablet","iconType":"PRIME_NG","userId":1,"publicShelf":true,"bookCount":6}]""")
                }
            )

            val shelf = client.getShelves(baseUrl, serverId).getOrThrow().single()

            assertEquals("/api/v1/shelves", path)
            assertEquals(6, shelf.bookCount)
            assertTrue(shelf.publicShelf)
        }

        @Test
        fun `getMagicShelves reads isPublic from the magic shelves endpoint`() = runTest {
            var path: String? = null
            val client = createClient(
                MockEngine { request ->
                    path = request.url.encodedPath
                    jsonResponse(
                        """[{"id":5,"name":"Unread","icon":"pi-star","iconType":"PRIME_NG","filterJson":"{}","isPublic":true},
                           {"id":6,"name":"Mine","filterJson":"{}","isPublic":null}]"""
                    )
                }
            )

            val shelves = client.getMagicShelves(baseUrl, serverId).getOrThrow()

            assertEquals("/api/magic-shelves", path)
            assertEquals(listOf(true, false), shelves.map { it.publicShelf })
        }

        @Test
        fun `getMagicShelfBooks filters by the magic shelf facet`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val client = createClient(MockEngine { request = it; jsonResponse(emptyBrowseJson) })

            client.getMagicShelfBooks(baseUrl, serverId, magicShelfId = 5L)

            assertEquals(listOf("shelf:magic:5"), request!!.url.parameters.getAll("facet"))
        }
    }

    @Nested
    inner class Authors {

        private val authorsJson = """[
            {"id":1,"name":"Mary Shelley","bookCount":1,"hasPhoto":false},
            {"id":2,"name":"bram Stoker","bookCount":2,"hasPhoto":true},
            {"id":3,"name":"Arthur Conan Doyle","bookCount":1,"hasPhoto":false}
        ]"""

        @Test
        fun `pages through the full author list by name`() = runTest {
            var path: String? = null
            val client = createClient(MockEngine { request -> path = request.url.encodedPath; jsonResponse(authorsJson) })

            val first = client.getAuthors(baseUrl, serverId, page = 0, size = 2).getOrThrow()
            val second = client.getAuthors(baseUrl, serverId, page = 1, size = 2).getOrThrow()

            assertEquals("/api/v1/authors", path)
            assertEquals(listOf("Arthur Conan Doyle", "bram Stoker"), first.content.map { it.name })
            assertTrue(first.hasNext)
            assertEquals(listOf("Mary Shelley"), second.content.map { it.name })
            assertTrue(!second.hasNext)
            assertEquals(3L, second.totalElements)
        }

        @Test
        fun `filters by search text, ignoring case`() = runTest {
            val client = createClient(MockEngine { jsonResponse(authorsJson) })

            val page = client.getAuthors(baseUrl, serverId, search = "STOKER").getOrThrow()

            assertEquals(listOf(2L), page.content.map { it.id })
        }
    }

    @Nested
    inner class RecentlyAdded {

        @Test
        fun `asks for the newest books and keeps those of the last 30 days`() = runTest {
            var request: io.ktor.client.request.HttpRequestData? = null
            val recent = java.time.Instant.now().minus(java.time.Duration.ofDays(2)).toString()
            val old = java.time.Instant.now().minus(java.time.Duration.ofDays(40)).toString()
            val client = createClient(
                MockEngine {
                    request = it
                    jsonResponse(browseJson(nativeBookJson(3, "New", addedOn = recent), nativeBookJson(4, "Old", addedOn = old)))
                }
            )

            val books = client.getRecentlyAdded(baseUrl, serverId, limit = 10).getOrThrow()

            assertEquals("-addedOn", request!!.url.parameters["sort"])
            assertEquals("10", request!!.url.parameters["size"])
            assertEquals(listOf(3L), books.map { it.id })
            assertEquals("EPUB", books.single().primaryFileType)
        }
    }

    @Nested
    inner class Notebook {

        @Test
        fun `reads every entry from the export endpoint`() = runTest {
            var path: String? = null
            val client = createClient(
                MockEngine { request ->
                    path = request.url.encodedPath
                    jsonResponse(
                        """[{"id":7,"type":"HIGHLIGHT","bookId":2,"bookTitle":"Pride and Prejudice","text":"single man",
                            "note":null,"color":"#FFC107","style":"highlight","chapterTitle":"Chapter 1",
                            "primaryBookType":"EPUB","createdAt":"2026-11-04T10:00:00","updatedAt":"2026-11-04T10:00:00"}]"""
                    )
                }
            )

            val entry = client.getNotebookEntries(baseUrl, serverId).getOrThrow().single()

            assertEquals("/api/v1/notebook/export", path)
            assertEquals(2L, entry.bookId)
            assertEquals("Pride and Prejudice", entry.bookTitle)
            assertEquals("single man", entry.text)
        }
    }

    @Nested
    inner class FilterOptions {

        /** A 3.6 `/books/facets/{name}` page: [values] as (value, count), a `next` link if [next]. */
        private fun facetPage(key: String, values: List<Pair<String, Int>>, next: Boolean = false): String {
            val links = values.joinToString(",") { (v, n) ->
                """{"rel":"facet","href":"x","type":"application/json","title":"$v","value":"$v","properties":{"numberOfItems":$n}}"""
            }
            val top = if (next) """[{"rel":"self","href":"x"},{"rel":"next","href":"y"}]""" else """[{"rel":"self","href":"x"}]"""
            return """{"links":$top,"facets":[{"metadata":{"rel":"facet","key":"$key","title":"T"},"links":[$links]}]}"""
        }

        @Test
        fun `on 3_6 pages through the author and language facets, scoped to the library`() = runTest {
            val requests = mutableListOf<io.ktor.client.request.HttpRequestData>()
            val client = createClient(
                MockEngine { request ->
                    requests += request
                    when (request.url.encodedPath) {
                        "/api/v1/books/facets/author" ->
                            if (request.url.parameters["page"] == "0") {
                                jsonResponse(facetPage("author", listOf("Bram Stoker" to 2), next = true))
                            } else {
                                jsonResponse(facetPage("author", listOf("Mary Shelley" to 1)))
                            }
                        "/api/v1/books/facets/language" -> jsonResponse(facetPage("language", listOf("en" to 3)))
                        else -> webPageResponse()
                    }
                }
            )

            val options = client.getFilterOptions(baseUrl, serverId, libraryId = 1L).getOrThrow()

            assertEquals(listOf("Bram Stoker" to 2, "Mary Shelley" to 1), options.authors.map { it.name to it.count })
            assertEquals("en", options.languages.single().code)
            assertEquals(java.util.Locale("en").getDisplayLanguage(java.util.Locale.getDefault()), options.languages.single().label)
            assertEquals(listOf("0", "1", "0"), requests.map { it.url.parameters["page"] })
            assertTrue(requests.all { it.url.parameters.getAll("facet") == listOf("library:1") })
        }

        @Test
        fun `on 3_3 to 3_5 reads the inline values of the facets endpoint`() = runTest {
            val paths = mutableListOf<String>()
            val client = createClient(
                MockEngine { request ->
                    paths += request.url.encodedPath
                    if (request.url.encodedPath == "/api/v1/books/facets") {
                        jsonResponse(
                            """{"links":[{"rel":"self","href":"x"}],"facets":[""" +
                                """{"metadata":{"rel":"sort","key":"sort","title":"Sort"},"links":[{"rel":"sort","href":"x","title":"title ascending","value":"title"}]},""" +
                                """{"metadata":{"rel":"facet","key":"author","title":"Author"},"links":[{"rel":["self","facet"],"href":"x","title":"Jane Austen","value":"Jane Austen","properties":{"numberOfItems":1}}]},""" +
                                """{"metadata":{"rel":"facet","key":"language","title":"Language"},"links":[{"rel":"facet","href":"x","title":"en","value":"en","properties":{"numberOfItems":4}}]}]}"""
                        )
                    } else {
                        webPageResponse()
                    }
                }
            )

            val options = client.getFilterOptions(baseUrl, serverId, magicShelfId = 5L).getOrThrow()

            assertEquals(listOf("Jane Austen"), options.authors.map { it.name })
            assertEquals(listOf("en" to 4), options.languages.map { it.code to it.count })
            assertEquals(listOf("/api/v1/books/facets/author", "/api/v1/books/facets"), paths)
        }

        @Test
        fun `before 3_3 asks the app endpoint`() = runTest {
            val paths = mutableListOf<String>()
            val client = createClient(
                MockEngine { request ->
                    paths += request.url.encodedPath
                    if (request.url.encodedPath == "/api/v1/app/filter-options") {
                        jsonResponse("""{"authors":[{"name":"A","count":1}],"languages":[{"code":"en","label":"English","count":1}]}""")
                    } else {
                        webPageResponse()
                    }
                }
            )

            val options = client.getFilterOptions(baseUrl, serverId, shelfId = 2L).getOrThrow()

            assertEquals("English", options.languages.single().label)
            assertEquals(listOf("/api/v1/books/facets/author", "/api/v1/books/facets", "/api/v1/app/filter-options"), paths)
        }
    }

    @Nested
    inner class Series {

        @Test
        fun `asks the app series endpoint first`() = runTest {
            var path: String? = null
            val client = createClient(
                MockEngine { request ->
                    path = request.url.encodedPath
                    jsonResponse("""{"content":[{"seriesName":"Gothic Classics","bookCount":2,"booksRead":1}],"totalElements":1,"totalPages":1,"page":0}""")
                }
            )

            val page = client.getSeries(baseUrl, serverId).getOrThrow()

            assertEquals("/api/v1/app/series", path)
            assertEquals(1, page.content.single().booksRead)
        }

        @Test
        fun `once the app endpoint is gone, lists series from the series facet`() = runTest {
            val client = createClient(
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/v1/books/facets/series" -> jsonResponse(
                            """{"links":[{"rel":"self","href":"x"}],"facets":[{"metadata":{"key":"series"},"links":[""" +
                                """{"rel":"facet","value":"Witcher","properties":{"numberOfItems":2}},""" +
                                """{"rel":"facet","value":"Gothic Classics","properties":{"numberOfItems":5}}]}]}"""
                        )
                        else -> webPageResponse()
                    }
                }
            )

            val byName = client.getSeries(baseUrl, serverId, sort = "name").getOrThrow()
            val bySize = client.getSeries(baseUrl, serverId, sort = "bookcount").getOrThrow()

            assertEquals(listOf("Gothic Classics", "Witcher"), byName.content.map { it.seriesName })
            assertEquals(listOf(5, 2), bySize.content.map { it.bookCount })
            assertEquals(0, byName.content.first().booksRead)
            assertTrue(byName.content.first().coverBooks.isEmpty())
        }
    }

    @Nested
    inner class CoverUrls {

        @Test
        fun `coverUrl includes version when coverUpdatedOn provided`() {
            val engine = MockEngine { error("unused") }
            val client = createClient(engine)

            val url = client.coverUrl(baseUrl, 42L, coverUpdatedOn = "2026-01-01T12:00:00Z")

            assertTrue(url.contains("/api/v1/media/book/42/cover"))
            assertTrue(url.contains("?v="))
        }

        @Test
        fun `coverUrl omits version when coverUpdatedOn is null`() {
            val engine = MockEngine { error("unused") }
            val client = createClient(engine)

            val url = client.coverUrl(baseUrl, 42L, coverUpdatedOn = null)

            assertTrue(url.contains("/api/v1/media/book/42/cover"))
            assertTrue(!url.contains("?v="))
        }

        @Test
        fun `audiobookCoverUrl uses audiobook endpoint`() {
            val engine = MockEngine { error("unused") }
            val client = createClient(engine)

            val url = client.audiobookCoverUrl(baseUrl, 42L)

            assertEquals("http://grimmory.test/api/v1/media/book/42/audiobook-cover", url)
        }

        @Test
        fun `coverUrlOf takes an audiobook's cover from where audiobook covers are stored`() {
            val client = createClient(MockEngine { error("unused") })

            val audiobook = client.coverUrlOf(baseUrl, GrimmoryBookSummary(id = 42, title = "A", primaryFileType = "AUDIOBOOK"))
            val epub = client.coverUrlOf(baseUrl, GrimmoryBookSummary(id = 43, title = "B", primaryFileType = "EPUB"))
            val unknown = client.coverUrlOf(baseUrl, GrimmoryBookSummary(id = 44, title = "C"))

            assertEquals("http://grimmory.test/api/v1/media/book/42/audiobook-cover", audiobook)
            assertEquals("http://grimmory.test/api/v1/media/book/43/cover", epub)
            assertEquals("http://grimmory.test/api/v1/media/book/44/cover", unknown)
        }

        @Test
        fun `coverUrlOf versions an audiobook's cover by when that cover changed`() {
            val client = createClient(MockEngine { error("unused") })

            val url = client.coverUrlOf(
                baseUrl,
                GrimmoryAppBook(
                    id = 42,
                    title = "A",
                    primaryFileType = "AUDIOBOOK",
                    coverUpdatedOn = "book",
                    audiobookCoverUpdatedOn = "audio",
                ),
            )

            assertEquals("http://grimmory.test/api/v1/media/book/42/audiobook-cover?v=audio", url)
        }
    }

    @Nested
    inner class PersonalRating {

        @Test
        fun `setPersonalRating with value PUTs to personal-rating with ids and rating`() = runTest {
            var capturedMethod: HttpMethod? = null
            var capturedPath: String? = null
            var capturedBody: String? = null
            val engine = MockEngine { request ->
                capturedMethod = request.method
                capturedPath = request.url.encodedPath
                capturedBody = (request.body as TextContent).text
                jsonResponse("[]")
            }
            val client = createClient(engine)

            val result = client.setPersonalRating(baseUrl, serverId, grimmoryBookId = 42L, rating = 7)

            assertTrue(result.isSuccess)
            assertEquals(HttpMethod.Put, capturedMethod)
            assertEquals("/api/v1/books/personal-rating", capturedPath)
            val body = json.decodeFromString<JsonObject>(capturedBody!!)
            assertEquals(7, body["rating"]!!.jsonPrimitive.content.toInt())
            val ids = body["ids"] as JsonArray
            assertEquals(1, ids.size)
            assertEquals(42L, ids[0].jsonPrimitive.content.toLong())
        }

        @Test
        fun `setPersonalRating with null POSTs to reset-personal-rating with id list`() = runTest {
            var capturedMethod: HttpMethod? = null
            var capturedPath: String? = null
            var capturedBody: String? = null
            val engine = MockEngine { request ->
                capturedMethod = request.method
                capturedPath = request.url.encodedPath
                capturedBody = (request.body as TextContent).text
                jsonResponse("[]")
            }
            val client = createClient(engine)

            val result = client.setPersonalRating(baseUrl, serverId, grimmoryBookId = 42L, rating = null)

            assertTrue(result.isSuccess)
            assertEquals(HttpMethod.Post, capturedMethod)
            assertEquals("/api/v1/books/reset-personal-rating", capturedPath)
            val ids = json.decodeFromString<JsonArray>(capturedBody!!)
            assertEquals(1, ids.size)
            assertEquals(42L, ids[0].jsonPrimitive.content.toLong())
        }

        @Test
        fun `setPersonalRating returns failure on non-success status`() = runTest {
            val engine = MockEngine { jsonResponse("{}", HttpStatusCode.InternalServerError) }
            val client = createClient(engine)

            val result = client.setPersonalRating(baseUrl, serverId, grimmoryBookId = 42L, rating = 5)

            assertTrue(result.isFailure)
            val ex = result.exceptionOrNull()
            assertTrue(ex is GrimmoryHttpException)
            assertEquals(500, (ex as GrimmoryHttpException).statusCode)
        }
    }

}
