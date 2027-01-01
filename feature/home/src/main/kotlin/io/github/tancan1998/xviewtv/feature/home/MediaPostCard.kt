package io.github.tancan1998.xviewtv.feature.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import io.github.tancan1998.xviewtv.core.designsystem.*
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR
import io.github.tancan1998.xviewtv.core.domain.*
import io.github.tancan1998.xviewtv.core.model.*
import kotlinx.coroutines.CancellationException

internal val Canvas: Color @Composable get() = XViewColors.background
internal val Panel: Color @Composable get() = XViewColors.surface
internal val Accent: Color @Composable get() = XViewColors.primary
internal val Muted: Color @Composable get() = XViewColors.muted

/**
 * Video card built from three proximity groups: identity (avatar, name, time), content
 * (two-line caption/translation) and engagement (like, views, reposts).
 */
@Composable
internal fun MediaPostCard(post: Post, translator: PostTranslator, language: String, visible: Boolean,
    image: @Composable (String?, Modifier) -> Unit, modifier: Modifier, onClick: () -> Unit,
    likeState: LikeState = LikeState.of(post), likePending: Boolean = false, onToggleLike: (() -> Unit)? = null) {
    val ui = rememberStrings()
    val tv = isTelevision()
    var translation by remember(post.id, language) { mutableStateOf<PostTranslation?>(null) }
    var failed by remember(post.id, language) { mutableStateOf(false) }
    var showOriginal by remember(post.id) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(post.id, language, translator, visible) {
        if (!visible || failed || translation != null || post.text.isBlank() || post.language in setOf("zxx", "und") ||
            post.language?.equals(language, true) == true) return@LaunchedEffect
        try { translation = translator.translate(post, language) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    val scale by animateFloatAsState(if (focused) 1.03f else 1f, label = "card-scale")
    val borderColor by animateColorAsState(if (focused) Accent else XViewColors.outline, label = "card-border")
    val background by animateColorAsState(if (focused) XViewColors.focused else Panel, label = "card-bg")
    val shape = XViewShapes.card
    XButton(onClick = onClick,
        modifier = modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { focused = it.isFocused }
            .border(if (focused) 2.dp else 1.dp, borderColor, shape),
        shape = ButtonDefaults.shape(shape = shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = background, contentColor = XViewColors.text,
            focusedContainerColor = background, focusedContentColor = XViewColors.text),
        contentPadding = PaddingValues(0.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(XViewShapes.cardTop).background(XViewColors.placeholder)) {
                image(post.media.firstOrNull()?.previewUrl, Modifier.fillMaxSize())
                Box(Modifier.fillMaxWidth().height(66.dp).align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(XViewColors.transparent, XViewColors.scrim.copy(alpha = .7f)))))
                val video = post.media.any { it is Video || it is AnimatedGif }
                Row(Modifier.align(Alignment.BottomStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Badge(ui(if (video) UiR.string.video_badge else UiR.string.photo_badge))
                    if (post.media.size > 1) Badge(ui(UiR.string.item_count, post.media.size))
                }
                if (video) {
                    MediaFormat.duration(post.media.filterIsInstance<Video>().firstOrNull()?.durationMs)?.let { text ->
                        Text(text, modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)
                            .background(XViewColors.scrim.copy(alpha = .62f), XViewShapes.small)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                            style = XViewTypography.meta, color = XViewColors.text)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                // Group 1 — identity: avatar + (name over relative time, 2dp apart) + translation switch.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    image(post.author.avatarUrl, Modifier.size(32.dp).clip(CircleShape).background(XViewColors.placeholder))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(post.author.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = XViewTypography.authorName, color = XViewColors.text)
                        val age = relativeLabel(ui, post)
                        if (age.isNotEmpty()) Text(age, maxLines = 1, style = XViewTypography.meta, color = XViewColors.muted)
                    }
                    if (translation != null) {
                        val badge = ui(if (showOriginal) UiR.string.original_badge else UiR.string.translated)
                        if (tv) {
                            Text(badge, style = XViewTypography.meta, color = Accent)
                        } else {
                            // Phone only: inline switch, nested touch target never opens the player.
                            XButton(onClick = { showOriginal = !showOriginal },
                                shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                colors = ButtonDefaults.colors(containerColor = XViewColors.transparent, contentColor = Accent,
                                    focusedContainerColor = XViewColors.focused, focusedContentColor = Accent)) {
                                Text(badge, style = XViewTypography.meta)
                            }
                        }
                    }
                }
                // Group 2 — content: regular reading text in the secondary tier.
                Spacer(Modifier.height(10.dp))
                val caption = if (showOriginal) post.text else translation?.text ?: post.text
                Text(caption.ifBlank { ui(UiR.string.view_media) }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = XViewTypography.body, color = XViewColors.textSecondary)
                // Group 3 — engagement: quieter metadata row separated by a faint hairline.
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(XViewColors.outline.copy(alpha = .5f)))
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (tv || onToggleLike == null) {
                        MetaText(likeSummary(likeState), if (likeState.liked) XViewColors.like else XViewColors.muted)
                    } else {
                        XButton(onClick = { onToggleLike() }, enabled = !likePending,
                            shape = ButtonDefaults.shape(shape = XViewShapes.pill),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            colors = ButtonDefaults.colors(containerColor = XViewColors.transparent,
                                contentColor = if (likeState.liked) XViewColors.like else XViewColors.muted,
                                focusedContainerColor = XViewColors.focused, focusedContentColor = XViewColors.like,
                                disabledContainerColor = XViewColors.transparent, disabledContentColor = XViewColors.outline)) {
                            Text(likeSummary(likeState), style = XViewTypography.meta)
                        }
                    }
                    MediaFormat.compactCount(post.viewCount)?.let { MetaText("▷ $it") }
                    post.repostCount?.takeIf { it > 0 }?.let { MetaText("⇄ ${MediaFormat.compactCount(it) ?: it}") }
                }
            }
        }
    }
}

@Composable
private fun MetaText(text: String, color: Color = XViewColors.muted) {
    Text(text, maxLines = 1, style = XViewTypography.meta, color = color)
}

@Composable
private fun relativeLabel(ui: UiStrings, post: Post): String {
    val age = MediaFormat.relativeAge(post.createdAt, java.time.Instant.now()) ?: return ""
    return when (age.unit) {
        RelativeUnit.MINUTE -> if (age.amount == 0L) ui(UiR.string.time_just_now) else ui(UiR.string.time_minutes, age.amount)
        RelativeUnit.HOUR -> ui(UiR.string.time_hours, age.amount)
        RelativeUnit.DAY -> ui(UiR.string.time_days, age.amount)
    }
}

fun likeSummary(state: LikeState): String =
    "${if (state.liked) "\u2665" else "\u2661"}${state.likeCount?.let { " $it" } ?: ""}"

@Composable
private fun Badge(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.background(XViewColors.scrim.copy(alpha = .52f), XViewShapes.small).padding(horizontal = 8.dp, vertical = 4.dp),
        style = XViewTypography.meta, color = XViewColors.text)
}
