package io.github.tancan1998.xviewtv.core.domain

import io.github.tancan1998.xviewtv.core.model.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class PostEngagementTest {
    private fun post(liked: Boolean = false, count: Long? = 7L) = Post(
        "42", ProviderId("x-web"), Author("u", "user", "User"), "", Instant.EPOCH, emptyList(),
        "https://x.com/user/status/42", liked = liked, likeCount = count,
    )

    @Test fun parsedStateIsUsedWithoutOverride() {
        assertEquals(LikeState(false, 7L), LikePolicy.state(post(), emptyMap()))
        assertEquals(LikeState(true, 3L), LikePolicy.state(post(liked = true, count = 3L), emptyMap()))
    }

    @Test fun overrideFlipsIconAndMovesCounterByOneOnly() {
        assertEquals(LikeState(true, 8L), LikePolicy.state(post(), mapOf("42" to true)))
        assertEquals(LikeState(false, 6L), LikePolicy.state(post(liked = true), mapOf("42" to false)))
    }

    @Test fun unknownCountStaysUnknown() {
        assertEquals(LikeState(true, null), LikePolicy.state(post(count = null), mapOf("42" to true)))
    }

    @Test fun counterNeverGoesNegative() {
        assertEquals(LikeState(false, 0L), LikePolicy.state(post(liked = true, count = 0L), mapOf("42" to false)))
    }

    @Test fun overrideWinsSoRepeatedToggleCanBeRevertedExactly() {
        val base = emptyMap<String, Boolean>()
        val applied = LikePolicy.apply(base, "42", true)
        assertEquals(mapOf("42" to true), applied)
        assertEquals(base, LikePolicy.rollback(applied, "42", null))
        val previous = mapOf("42" to false)
        val next = LikePolicy.apply(previous, "42", true)
        assertEquals(previous, LikePolicy.rollback(next, "42", false))
    }
}
