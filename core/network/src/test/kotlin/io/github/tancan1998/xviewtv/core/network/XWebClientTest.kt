package io.github.tancan1998.xviewtv.core.network

import io.github.tancan1998.xviewtv.core.model.TimelineRequest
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
