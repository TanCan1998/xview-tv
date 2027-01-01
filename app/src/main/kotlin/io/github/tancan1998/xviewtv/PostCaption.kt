package io.github.tancan1998.xviewtv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.tancan1998.xviewtv.core.designsystem.XViewColors
import io.github.tancan1998.xviewtv.core.designsystem.XButton
import io.github.tancan1998.xviewtv.core.designsystem.rememberStrings
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR
import io.github.tancan1998.xviewtv.core.domain.PostTranslation
import io.github.tancan1998.xviewtv.core.domain.PostTranslator
import io.github.tancan1998.xviewtv.core.model.Post
import kotlinx.coroutines.CancellationException

/**
 * Post text with on-demand X translation and a one-tap original/translation switch.
 * Translation is requested once per post + language while this caption stays in composition.
 */
@Composable
internal fun PostCaption(post: Post, translator: PostTranslator?, language: String, maxLines: Int,
    modifier: Modifier = Modifier) {
    val ui = rememberStrings()
    var translation by remember(post.id, language) { mutableStateOf<PostTranslation?>(null) }
    var failed by remember(post.id, language) { mutableStateOf(false) }
    var showOriginal by remember(post.id) { mutableStateOf(false) }
    LaunchedEffect(post.id, language, translator) {
        if (translator == null || failed || translation != null || post.text.isBlank() ||
            post.language in setOf("zxx", "und") || post.language?.equals(language, true) == true) return@LaunchedEffect
        try { translation = translator.translate(post, language) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    val translated = translation != null && !showOriginal
    val shown = if (translated) translation!!.text else post.text
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(shown.ifBlank { ui(UiR.string.view_media) }, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = XViewColors.muted)
        if (translation != null) {
            XButton(onClick = { showOriginal = !showOriginal },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Text(ui(if (showOriginal) UiR.string.show_translation else UiR.string.show_original),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
