package io.github.tancan1998.xviewtv.core.domain

import io.github.tancan1998.xviewtv.core.model.Post

/** Account-scoped like mutation. Returns false when the remote did not confirm the change. */
interface PostEngagement {
    suspend fun setLiked(postId: String, liked: Boolean): Boolean
}

/** Resolved like state for one post: parsed value overridden by the account's live override table. */
data class LikeState(val liked: Boolean, val likeCount: Long?) {
    companion object {
        fun of(post: Post): LikeState = LikeState(post.liked, post.likeCount)
    }
}

/**
 * Optimistic like state. The override table wins over parsed values; the counter follows the
 * difference between parsed and effective state so repeated recompositions never double count.
 */
object LikePolicy {
    fun state(post: Post, overrides: Map<String, Boolean>): LikeState {
        val liked = overrides[post.id] ?: post.liked
        val delta = when {
            liked == post.liked -> 0L
            liked -> 1L
            else -> -1L
        }
        val count = post.likeCount?.let { (it + delta).coerceAtLeast(0) }
        return LikeState(liked, count)
    }

    /** Optimistic table update for a requested target state; previous value is returned for rollback. */
    fun apply(overrides: Map<String, Boolean>, postId: String, liked: Boolean): Map<String, Boolean> =
        overrides + (postId to liked)

    /** Restores the exact previous mapping, including removing a key that was never present. */
    fun rollback(overrides: Map<String, Boolean>, postId: String, previous: Boolean?): Map<String, Boolean> =
        if (previous == null) overrides - postId else overrides + (postId to previous)
}
