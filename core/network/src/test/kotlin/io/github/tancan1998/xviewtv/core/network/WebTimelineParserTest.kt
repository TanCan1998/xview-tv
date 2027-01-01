package io.github.tancan1998.xviewtv.core.network

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WebTimelineParserTest {
    private val tweet = """{"rest_id":"123","legacy":{"full_text":"Hello &amp; media","lang":"en","created_at":"Mon Nov 16 12:00:00 +0000 2026","extended_entities":{"media":[{"id_str":"1","type":"photo","media_url_https":"https://pbs.twimg.com/a.jpg","original_info":{"width":800,"height":600}},{"id_str":"2","type":"video","media_url_https":"https://pbs.twimg.com/b.jpg","video_info":{"duration_millis":2000,"variants":[{"url":"https://video.twimg.com/a.mp4","content_type":"video/mp4","bitrate":256000},{"url":"http://evil.test/a.mp4","content_type":"video/mp4"}]}}]}},"core":{"user_results":{"result":{"rest_id":"9","legacy":{"screen_name":"user","name":"Name"}}}}}"""
    @Test fun parsesPhotoVideoAndLanguage() {
        val post = WebTimelineParser.tweet(JSONObject(tweet))!!
        assertEquals("Hello & media",post.text); assertEquals("en",post.language)
        assertEquals(2,post.media.size)
        assertEquals(1,(post.media[1] as io.github.tancan1998.xviewtv.core.model.Video).variants.size)
    }
    @Test fun onlyInstructionEntriesAndBottomCursor() {
        val root = JSONObject("""{"data":{"home":{"home_timeline_urt":{"instructions":[{"type":"TimelineAddEntries","entries":[{"entryId":"tweet-123","content":{"itemContent":{"tweet_results":{"result":$tweet}}}},{"entryId":"cursor-bottom","content":{"cursorType":"Bottom","value":"opaque-next"}}]}]}}}}""")
        val page = WebTimelineParser.page(root)
        assertEquals(1,page.items.size); assertEquals("opaque-next",page.nextCursor); assertTrue(page.hasMore)
    }
    @Test fun parsesRelayVideoPostAndBottomCursor() {
        val post = JSONObject(tweet)
        val legacy = post.getJSONObject("legacy")
        post.put("media_entities2", legacy.getJSONObject("extended_entities").getJSONArray("media"))
        post.put("details", JSONObject().put("full_text", "Relay video").put("created_at_ms", 1700000000000L))
        legacy.remove("extended_entities")
        legacy.remove("full_text")
        val root = JSONObject("""{"instructions":[{"entries":[{"entry_id":"tweet-123","content":{"content":{"tweet_results":{"result":$post}}}},{"entry_id":"cursor-bottom","content":{"cursor_type":"Bottom","value":"opaque-next"}}]}]}""")
        val page = WebTimelineParser.page(root)
        assertEquals("opaque-next", page.nextCursor)
        assertEquals("Relay video", page.items.single().text)
        assertEquals(1700000000000L, page.items.single().createdAt.toEpochMilli())
        assertTrue(page.items.single().media.any { it is io.github.tancan1998.xviewtv.core.model.Video })
    }
    @Test fun repostKeepsOriginalVideoAuthorAndTranslationId() {
        val wrapper = JSONObject("""{"rest_id":"999","legacy":{"retweeted_status_result":{"result":$tweet}}}""")
        val parsed = WebTimelineParser.tweet(wrapper)!!
        assertEquals("123", parsed.id); assertEquals("123", parsed.repostedPostId)
        assertEquals("user", parsed.author.username)
        assertTrue(parsed.media.any { it is io.github.tancan1998.xviewtv.core.model.Video })
        assertEquals("https://x.com/user/status/123", parsed.canonicalUrl)
    }
    @Test fun unavailableRepostedVideoIsSkipped() {
        assertNull(WebTimelineParser.tweet(JSONObject("""{"rest_id":"999","legacy":{"retweeted_status_result":{"result":{"__typename":"TweetUnavailable"}}}}""")))
    }
    @Test fun restrictedOrUnavailableTweetDoesNotCrash() {
        assertNull(WebTimelineParser.tweet(JSONObject("""{"__typename":"TweetUnavailable"}""")))
    }
    @Test fun parsesEngagementCountersAndLikedFlag() {
        val withCounts = JSONObject(tweet)
        withCounts.getJSONObject("legacy").put("favorited", true).put("favorite_count", 1500)
            .put("retweet_count", 12).put("views", JSONObject().put("count", "34000"))
        withCounts.put("views", JSONObject().put("count", "34000"))
        val post = WebTimelineParser.tweet(withCounts)!!
        assertTrue(post.liked); assertEquals(1500L, post.likeCount)
        assertEquals(12L, post.repostCount); assertEquals(34000L, post.viewCount)
    }
    @Test fun missingOrMalformedEngagementFallsBackToNull() {
        val plain = WebTimelineParser.tweet(JSONObject(tweet))!!
        assertFalse(plain.liked); assertNull(plain.likeCount); assertNull(plain.repostCount); assertNull(plain.viewCount)
        val malformed = JSONObject(tweet)
        malformed.getJSONObject("legacy").put("favorite_count", -3).put("retweet_count", "unknown")
        malformed.put("views", JSONObject().put("count", "1.5"))
        val parsed = WebTimelineParser.tweet(malformed)!!
        assertNull(parsed.likeCount); assertNull(parsed.repostCount); assertNull(parsed.viewCount)
    }
    @Test fun relayDetailsSupplyEngagementWhenLegacyIsAbsent() {
        val relay = JSONObject(tweet)
        val legacy = relay.getJSONObject("legacy")
        relay.put("media_entities2", legacy.getJSONObject("extended_entities").getJSONArray("media"))
        relay.put("details", JSONObject().put("full_text", "Relay").put("created_at_ms", 1700000000000L)
            .put("favorited", true).put("favorite_count", 9).put("retweet_count", 2))
        legacy.remove("extended_entities"); legacy.remove("full_text")
        val post = WebTimelineParser.tweet(relay)!!
        assertTrue(post.liked); assertEquals(9L, post.likeCount); assertEquals(2L, post.repostCount)
    }
    @Test fun rejectsUntrustedMediaOrigins() {
        assertNull(WebTimelineParser.safeUrl("https://video.twimg.com.evil.test/a"))
        assertNull(WebTimelineParser.safeUrl("https://secret@pbs.twimg.com/a"))
        assertNull(WebTimelineParser.safeUrl("http://pbs.twimg.com/a"))
        assertNotNull(WebTimelineParser.safeUrl("https://video.twimg.com/a.mp4?tag=1"))
    }
}
