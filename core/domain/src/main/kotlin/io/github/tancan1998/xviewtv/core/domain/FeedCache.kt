package io.github.tancan1998.xviewtv.core.domain

import io.github.tancan1998.xviewtv.core.model.Author
import io.github.tancan1998.xviewtv.core.model.Post
import java.time.Duration
import java.time.Instant

data class CacheEntry<T>(val value: T, val fetchedAt: Instant)

/** Snapshot of one paged feed page-window, enough to rebuild a screen without a request. */
data class FeedSnapshot(val posts: List<Post>, val cursor: String?, val hasMore: Boolean)
data class AuthorSnapshot(val authors: List<Author>, val cursor: String?, val hasMore: Boolean)

object FeedCachePolicy {
    const val DEFAULT_TTL_MS = 5 * 60 * 1000L
    fun isFresh(fetchedAt: Instant, now: Instant, ttlMs: Long = DEFAULT_TTL_MS): Boolean {
        val age = Duration.between(fetchedAt, now).toMillis()
        return age >= 0 && age < ttlMs
    }
}

/**
 * Account-scoped LRU cache for page snapshots. Re-entering a page inside the TTL restores the
 * snapshot without network work; stale entries trigger one refresh, manual refresh overwrites.
 */
class FeedCache<T>(private val capacity: Int = 16, private val ttlMs: Long = FeedCachePolicy.DEFAULT_TTL_MS) {
    init { require(capacity >= 1 && ttlMs > 0) }
    private val entries = object : LinkedHashMap<String, CacheEntry<T>>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry<T>>?) = size > capacity
    }
    @Synchronized fun get(key: String): CacheEntry<T>? = entries[key]
    @Synchronized fun fresh(key: String, now: Instant = Instant.now()): T? =
        entries[key]?.takeIf { FeedCachePolicy.isFresh(it.fetchedAt, now, ttlMs) }?.value
    @Synchronized fun put(key: String, value: T, now: Instant = Instant.now()) { entries[key] = CacheEntry(value, now) }
    @Synchronized fun clear() { entries.clear() }
    @Synchronized fun size(): Int = entries.size
}
