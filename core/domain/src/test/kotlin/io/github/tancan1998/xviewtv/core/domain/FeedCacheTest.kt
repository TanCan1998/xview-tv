package io.github.tancan1998.xviewtv.core.domain

import io.github.tancan1998.xviewtv.core.model.Author
import io.github.tancan1998.xviewtv.core.model.Post
import io.github.tancan1998.xviewtv.core.model.ProviderId
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class FeedCacheTest {
    private val t0 = Instant.parse("2026-01-01T00:00:00Z")

    @Test fun freshnessUsesTtlBoundaryAndRejectsFutureTimestamps() {
        assertTrue(FeedCachePolicy.isFresh(t0, t0))
        assertTrue(FeedCachePolicy.isFresh(t0, t0.plusMillis(FeedCachePolicy.DEFAULT_TTL_MS - 1)))
        assertFalse(FeedCachePolicy.isFresh(t0, t0.plusMillis(FeedCachePolicy.DEFAULT_TTL_MS)))
        assertFalse(FeedCachePolicy.isFresh(t0.plusSeconds(5), t0))
    }

    @Test fun freshReturnsValueOnlyInsideTtl() {
        val cache = FeedCache<String>(ttlMs = 60_000)
        cache.put("home", "page1", t0)
        assertEquals("page1", cache.fresh("home", t0.plusSeconds(30)))
        assertNull(cache.fresh("home", t0.plusSeconds(61)))
        assertNotNull(cache.get("home"))
    }

    @Test fun staleSnapshotStaysReadableForDisplayButIsNotFresh() {
        val cache = FeedCache<String>(ttlMs = 60_000)
        cache.put("home", "old-page", t0)
        val later = t0.plusSeconds(600)
        // Stale entries are still returned for instant display, but never count as fresh.
        assertNull(cache.fresh("home", later))
        assertEquals("old-page", cache.get("home")?.value)
    }

    @Test fun leastRecentlyUsedEntryIsEvicted() {
        val cache = FeedCache<String>(capacity = 2, ttlMs = 60_000)
        cache.put("a", "1", t0); cache.put("b", "2", t0)
        assertNotNull(cache.get("a"))
        cache.put("c", "3", t0)
        assertNull(cache.get("b"))
        assertEquals(2, cache.size())
    }

    @Test fun snapshotRestoresPagesAndCursor() {
        val posts = listOf("1", "2").map { id ->
            Post(id, ProviderId("x-web"), Author("u", "user", "User"), "", Instant.EPOCH, emptyList(), "https://x.com/user/status/$id")
        }
        val window = TimelineWindow()
        window.restore(posts, "cursor-2", more = true)
        assertEquals(posts, window.posts)
        assertEquals("cursor-2", window.cursor)
        assertTrue(window.hasMore)
        window.restore(posts, null, more = true)
        assertFalse(window.hasMore)
        assertNull(window.cursor)
    }
}
