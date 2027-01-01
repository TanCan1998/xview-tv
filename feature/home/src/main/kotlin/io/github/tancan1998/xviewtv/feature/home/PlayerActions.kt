package io.github.tancan1998.xviewtv.feature.home

import androidx.compose.runtime.Immutable
import io.github.tancan1998.xviewtv.core.model.Author
import io.github.tancan1998.xviewtv.core.model.Post

/**
 * Account-scoped player/card callbacks handed to the host application. The host owns the like
 * override table, so cards, search results, creator pages and "My likes" share one live state.
 */
@Immutable
class PlayerActions(
    val likeStates: Map<String, Boolean> = emptyMap(),
    val likePending: Set<String> = emptySet(),
    val toggleLike: (Post) -> Unit = {},
    val openAuthor: (Author) -> Unit = {},
)
