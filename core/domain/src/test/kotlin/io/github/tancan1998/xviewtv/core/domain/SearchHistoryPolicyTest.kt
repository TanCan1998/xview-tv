package io.github.tancan1998.xviewtv.core.domain

import org.junit.Assert.*
import org.junit.Test

class SearchHistoryPolicyTest {
    @Test fun newestQueryComesFirstAndDuplicatesCollapseCaseInsensitively() {
        val first = SearchHistoryPolicy.record(emptyList(), "cats")
        assertTrue(first.contains("cats"))
        val bumped = SearchHistoryPolicy.record(first, "CATS")
        assertEquals(listOf("CATS"), bumped)
        val added = SearchHistoryPolicy.record(bumped, "  dogs  ")
        assertEquals(listOf("dogs", "CATS"), added)
    }

    @Test fun historyNeverExceedsTenEntries() {
        var history = emptyList<String>()
        repeat(15) { history = SearchHistoryPolicy.record(history, "q$it") }
        assertEquals(10, history.size)
        assertEquals("q14", history.first())
        assertEquals("q5", history.last())
    }

    @Test fun blankQueriesDoNotPolluteHistory() {
        val history = SearchHistoryPolicy.record(listOf("cats"), "   ")
        assertEquals(listOf("cats"), history)
        assertTrue(SearchHistoryPolicy.record(emptyList(), "\n").isEmpty())
    }

    @Test fun encodeDecodeRoundTripsAndDropsControlCharacters() {
        val history = listOf("cats", "a\u0000b", "dogs")
        val encoded = SearchHistoryPolicy.encode(history)
        assertEquals(listOf("cats", "ab", "dogs"), SearchHistoryPolicy.decode(encoded))
        assertTrue(SearchHistoryPolicy.decode(null).isEmpty())
        assertEquals(500, SearchHistoryPolicy.sanitize("x".repeat(600)).length)
    }
}
