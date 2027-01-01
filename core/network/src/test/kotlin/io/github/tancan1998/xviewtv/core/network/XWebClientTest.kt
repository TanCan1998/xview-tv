package io.github.tancan1998.xviewtv.core.network

import io.github.tancan1998.xviewtv.core.domain.SearchSort
import io.github.tancan1998.xviewtv.core.model.Author
import io.github.tancan1998.xviewtv.core.model.Post
import io.github.tancan1998.xviewtv.core.model.ProviderId
import io.github.tancan1998.xviewtv.core.model.TimelineRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XWebClientTest {
    @Test fun refreshesExpiredQueryAndSkipsMissingScriptWithoutLeakingSession() = runBlocking {
        val scenario = Scenario(404, 200)
        scenario.client.use { client ->
            assertTrue(client.getTimeline(TimelineRequest(cursor = "next", limit = 10)).items.isEmpty())
        }
        assertEquals(2, scenario.homeLoads)
        assertEquals(listOf("old", "fresh"), scenario.queries)
        assertTrue(scenario.refreshedWithoutCache)
        assertTrue(scenario.skippedMissingScript)
    }

    @Test fun staleQueryRetriesOnlyOnce() = runBlocking {
        val scenario = Scenario(410, 404)
        val failure = scenario.client.use { client ->
            runCatching { client.getTimeline(TimelineRequest(cursor = "next", limit = 10)) }.exceptionOrNull()
        }
        assertTrue(failure is WebSessionFailure)
        assertEquals(2, scenario.homeLoads)
        assertEquals(listOf("old", "fresh"), scenario.queries)
    }

    @Test fun accountRejectionAndRateLimitDoNotRefreshProtocol() = runBlocking {
        for (status in listOf(401, 403, 429)) {
            val scenario = Scenario(status, 200)
            val failure = scenario.client.use { client ->
                runCatching { client.getTimeline(TimelineRequest(cursor = "next", limit = 10)) }.exceptionOrNull()
            }
            assertEquals(status, (failure as WebHttpFailure).status)
            assertEquals(1, scenario.homeLoads)
            assertEquals(listOf("old"), scenario.queries)
            assertFalse(scenario.refreshedWithoutCache)
        }
    }

    @Test fun likedVideosKeepGetAndCursorAfterProtocolRefresh() = runBlocking {
        val scenario = Scenario(405, 200, operation = "Likes")
        scenario.client.use { client ->
            assertTrue(client.likedVideos(TimelineRequest(cursor = "next", limit = 10)).items.isEmpty())
        }
        assertEquals(2, scenario.homeLoads)
        assertEquals(listOf("old", "fresh"), scenario.queries)
    }

    @Test fun likeMutationPostsDiscoveredQueryIdToSameOriginWithSessionHeaders() = runBlocking {
        val scenario = EngagementScenario(200)
        scenario.client.use { client -> assertTrue(client.setLiked("12345", true)) }
        assertEquals(listOf("old"), scenario.queries)
        assertEquals("12345", scenario.tweetId)
        assertTrue(scenario.authenticated)
    }

    @Test fun unlikeMutationUsesUnfavoriteOperation() = runBlocking {
        val scenario = EngagementScenario(200, operator = "UnfavoriteTweet")
        scenario.client.use { client -> assertTrue(client.setLiked("12345", false)) }
        assertEquals(listOf("old"), scenario.queries)
        assertEquals("UnfavoriteTweet", scenario.lastOperation)
    }

    @Test fun likeMutationRefreshesExpiredQueryIdOnce() = runBlocking {
        val scenario = EngagementScenario(404, 200)
        scenario.client.use { client -> assertTrue(client.setLiked("12345", true)) }
        assertEquals(2, scenario.homeLoads)
        assertEquals(listOf("old", "fresh"), scenario.queries)
    }

    @Test fun likeMutationReportsSessionRejectionWithoutRefreshingProtocol() = runBlocking {
        val scenario = EngagementScenario(403, 200)
        val failure = scenario.client.use { client -> runCatching { client.setLiked("12345", true) }.exceptionOrNull() }
        assertEquals(403, (failure as WebHttpFailure).status)
        assertEquals(1, scenario.homeLoads)
    }

    @Test fun likeMutationReturnsFalseWhenRemoteDoesNotConfirm() = runBlocking {
        val scenario = EngagementScenario(200, confirm = false)
        scenario.client.use { client -> assertFalse(client.setLiked("12345", true)) }
    }

    @Test fun searchPassesRequestedSortProductToTheSameOriginPost() = runBlocking {
        for ((sort, expected) in listOf(SearchSort.LATEST to "Latest", SearchSort.TOP to "Top")) {
            val products = mutableListOf<String>()
            val client = XWebClient(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val (status, body) = when {
                    path == "/home" -> 200 to "<script src=\"https://abs.twimg.com/responsive-web/client-web/main.abc.js\"></script>"
                    request.url.host == "abs.twimg.com" -> {
                        val id = path.substringAfter("main.").substringBefore('.')
                        val bearer = "A".repeat(65)
                        200 to "\"$bearer\";{queryId:\"$id\",operationName:\"SearchTimeline\",metadata:{featureSwitches:[],fieldToggles:[]}}"
                    }
                    path.endsWith("/SearchTimeline") -> {
                        val buffer = Buffer()
                        requireNotNull(request.body).writeTo(buffer)
                        val variables = JSONObject(buffer.readUtf8()).getJSONObject("variables")
                        products += variables.getString("product")
                        assertEquals("(cats) filter:videos", variables.getString("rawQuery"))
                        200 to "{\"data\":{\"instructions\":[]}}"
                    }
                    else -> error("Unexpected test path: $path")
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                    .message("Test response").body(body.toResponseBody()).build()
            }.build(), WebSession.parse("auth_token=synthetic; ct0=synthetic"), "123", null)
            client.use { it.searchVideos("cats", TimelineRequest(limit = 20, cursor = "next"), sort) }
            assertEquals(listOf(expected), products)
        }
    }

    @Test fun coldStartUsesProtocolSnapshotWithoutHomeDiscovery() = runBlocking {
        val bearer = "A".repeat(65)
        val store = RecordingStore(listOf(ProtocolSnapshot("HomeLatestTimeline", "snapQuery", bearer, "{}", "{}", null, 1L)))
        val paths = mutableListOf<String>()
        val client = XWebClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            check(path == "/i/api/graphql/snapQuery/HomeLatestTimeline") { "unexpected request $path" }
            paths += path
            assertEquals("Bearer $bearer", request.header("Authorization"))
            assertNotNull(request.header("Cookie"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"data":{"timeline":{"instructions":[]}}}""".toResponseBody()).build()
        }.build(), WebSession.parse("auth_token=synthetic; ct0=synthetic"), "123", null, null, store)
        client.use { it.getTimeline(TimelineRequest(limit = 10)) }
        assertEquals(listOf("/i/api/graphql/snapQuery/HomeLatestTimeline"), paths)
    }

    @Test fun staleSnapshotIsInvalidatedAfter404AndRefreshedProtocolIsSaved() = runBlocking {
        val bearer = "A".repeat(65)
        val store = RecordingStore(listOf(ProtocolSnapshot("HomeLatestTimeline", "stale", bearer, "{}", "{}", null, 1L)))
        var homeLoads = 0
        val seen = mutableListOf<String>()
        val client = XWebClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val (code, body) = when {
                path == "/home" -> {
                    homeLoads++
                    200 to "<script src=\"https://abs.twimg.com/responsive-web/client-web/main.fresh.js\"></script>"
                }
                request.url.host == "abs.twimg.com" -> {
                    val id = path.substringAfter("main.").substringBefore('.')
                    200 to "\"$bearer\";{queryId:\"$id\",operationName:\"HomeLatestTimeline\",metadata:{featureSwitches:[],fieldToggles:[]}}"
                }
                path.startsWith("/i/api/graphql/") -> {
                    seen += path
                    if (path.contains("/stale/")) 404 to "" else 200 to """{"data":{"timeline":{"instructions":[]}}}"""
                }
                else -> error("Unexpected test path: $path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("t")
                .body(body.toResponseBody()).build()
        }.build(), WebSession.parse("auth_token=synthetic; ct0=synthetic"), "123", null, null, store)
        client.use { it.getTimeline(TimelineRequest(limit = 10)) }
        assertEquals(1, homeLoads)
        assertEquals(listOf("/i/api/graphql/stale/HomeLatestTimeline", "/i/api/graphql/fresh/HomeLatestTimeline"), seen)
        assertTrue(store.cleared)
        assertEquals("fresh", store.saved.last().query)
    }

    @Test fun concurrentSamePostTranslationSharesOneRequest() = runBlocking {
        var calls = 0
        val bearer = "A".repeat(65)
        val client = XWebClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val body = when {
                path == "/home" -> "<script src=\"https://abs.twimg.com/responsive-web/client-web/main.abc.js\"></script>"
                request.url.host == "abs.twimg.com" ->
                    "\"$bearer\";{queryId:\"homeid\",operationName:\"HomeLatestTimeline\",metadata:{featureSwitches:[],fieldToggles:[]}}"
                path.endsWith("/translation.json") -> {
                    synchronized(this) { calls++ }
                    Thread.sleep(200)
                    """{"result":{"text":"完整译文"}}"""
                }
                else -> error("Unexpected test path: $path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(body.toResponseBody()).build()
        }.build(), WebSession.parse("auth_token=synthetic; ct0=synthetic"), "123", null)
        val post = Post("123", ProviderId("x-web"), Author("u", "user", "User"), "hello", Instant.EPOCH,
            emptyList(), "https://x.com/user/status/123")
        client.use { web ->
            val results = coroutineScope {
                val first = async(Dispatchers.Default) { web.translate(post, "zh") }
                val second = async(Dispatchers.Default) { web.translate(post, "zh") }
                awaitAll(first, second)
            }
            assertEquals(2, results.size)
            assertEquals("完整译文", results.first().text)
            assertEquals(1, calls)
        }
    }

    private class RecordingStore(initial: List<ProtocolSnapshot>) : ProtocolSnapshotStore {
        var cleared = false
        val saved = mutableListOf<ProtocolSnapshot>()
        private var entries = initial
        override fun load(): List<ProtocolSnapshot> = entries
        override fun save(snapshots: List<ProtocolSnapshot>) { saved.clear(); saved += snapshots; entries = snapshots }
        override fun clear() { cleared = true; entries = emptyList() }
    }

    private class EngagementScenario(private vararg val statuses: Int, private val operator: String = "FavoriteTweet",
        private val confirm: Boolean = true) {
        var homeLoads = 0
        var tweetId: String? = null
        var authenticated = false
        var lastOperation: String? = null
        val queries = mutableListOf<String>()
        val client = XWebClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val (status, body) = when {
                path == "/home" -> {
                    homeLoads++
                    200 to script(if (homeLoads == 1) "old" else "fresh")
                }
                request.url.host == "abs.twimg.com" -> {
                    assertEquals(null, request.header("Cookie"))
                    assertEquals(null, request.header("Authorization"))
                    val id = path.substringAfter("main.").substringBefore('.')
                    val bearer = "A".repeat(65)
                    val descriptor = "{queryId:\"$id\",operationName:\"$operator\",metadata:{featureSwitches:[],fieldToggles:[]}}"
                    200 to "\"$bearer\";$descriptor"
                }
                path.endsWith("/$operator") -> {
                    val id = path.substringBeforeLast('/').substringAfterLast('/')
                    assertEquals("x.com", request.url.host)
                    assertEquals("POST", request.method)
                    authenticated = request.header("Cookie") != null && request.header("x-csrf-token") != null &&
                        request.header("Authorization") != null
                    val buffer = Buffer()
                    requireNotNull(request.body).writeTo(buffer)
                    val payload = JSONObject(buffer.readUtf8())
                    assertEquals(id, payload.getString("queryId"))
                    tweetId = payload.getJSONObject("variables").getString("tweet_id")
                    queries += id
                    lastOperation = operator
                    val code = statuses[minOf(queries.size - 1, statuses.size - 1)]
                    val key = if (operator == "FavoriteTweet") "favorite_tweet" else "unfavorite_tweet"
                    val result = if (confirm) "Done" else "NotFound"
                    val body = if (code == 200) "{\"data\":{\"$key\":\"$result\"}}" else ""
                    code to body
                }
                else -> error("Unexpected test path: $path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("Test response").body(body.toResponseBody()).build()
        }.build(), WebSession.parse("auth_token=synthetic; ct0=synthetic"), "123", null)
        private fun script(id: String) = "<script src=\"https://abs.twimg.com/responsive-web/client-web/main.$id.js\"></script>"
    }

    private class Scenario(firstStatus: Int, secondStatus: Int, operation: String = "HomeLatestTimeline") {
        var homeLoads = 0
        var refreshedWithoutCache = false
        var skippedMissingScript = false
        val queries = mutableListOf<String>()
        val client = XWebClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val (status, body) = when {
                path == "/home" -> {
                    homeLoads++
                    if (homeLoads == 1) 200 to script("old") else {
                        refreshedWithoutCache = request.cacheControl.noCache
                        200 to (script("missing") + script("fresh"))
                    }
                }
                request.url.host == "abs.twimg.com" -> {
                    assertEquals(null, request.header("Cookie"))
                    assertEquals(null, request.header("Authorization"))
                    assertEquals(null, request.header("x-csrf-token"))
                    val id = path.substringAfter("main.").substringBefore('.')
                    if (id == "missing") {
                        skippedMissingScript = true
                        404 to ""
                    } else {
                        val bearer = "A".repeat(65)
                        200 to """"$bearer";{queryId:"$id",operationName:"$operation",metadata:{featureSwitches:[],fieldToggles:[]}}"""
                    }
                }
                path.endsWith("/$operation") -> {
                    assertNotNull(request.header("Cookie"))
                    assertNotNull(request.header("Authorization"))
                    val id = path.substringBeforeLast('/').substringAfterLast('/')
                    val variables = if (operation == "Likes") {
                        assertEquals("GET", request.method)
                        JSONObject(requireNotNull(request.url.queryParameter("variables"))).also {
                            assertEquals("123", it.getString("userId"))
                        }
                    } else {
                        assertEquals("POST", request.method)
                        val buffer = Buffer()
                        requireNotNull(request.body).writeTo(buffer)
                        val payload = JSONObject(buffer.readUtf8())
                        assertEquals(id, payload.getString("queryId"))
                        payload.getJSONObject("variables")
                    }
                    assertEquals("next", variables.getString("cursor"))
                    queries += id
                    (if (queries.size == 1) firstStatus else secondStatus) to """{"data":{"timeline":{"instructions":[]}}}"""
                }
                else -> error("Unexpected test path: $path")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status)
                .message("Test response").body(body.toResponseBody()).build()
        }.build(), WebSession.parse("auth_token=synthetic; ct0=synthetic"), "123", null)

        private fun script(id: String) = """<script src="https://abs.twimg.com/responsive-web/client-web/main.$id.js"></script>"""
    }
}
