package io.github.tancan1998.xviewtv.core.designsystem

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** Flat placeholder block: cheap to draw, no per-frame gradients or animation of its own. */
@Composable
fun SkeletonBlock(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.surface
    Box(modifier.clip(XViewShapes.medium).background(color).clearAndSetSemantics { })
}

/**
 * Matches the final card geometry (16:9 cover, author row, caption lines, meta row). One shared
 * alpha breathing animation (0.55f..0.95f) drives every plain block, keeping first screens smooth.
 */
@Composable
fun MediaSkeleton(modifier: Modifier = Modifier, compact: Boolean = false) {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val pulse by transition.animateFloat(.55f, .95f,
        infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    val contentPadding = if (compact) PaddingValues(horizontal = 10.dp, vertical = 8.dp) else PaddingValues(horizontal = 16.dp, vertical = 14.dp)
    Column(modifier.fillMaxWidth().graphicsLayer { alpha = pulse }.clip(XViewShapes.card)) {
        SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Column(Modifier.fillMaxWidth().padding(contentPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
                SkeletonBlock(if (compact) Modifier.size(22.dp) else Modifier.size(32.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
                    SkeletonBlock(Modifier.fillMaxWidth(if (compact) .55f else .4f).height(if (compact) 12.dp else 14.dp))
                    SkeletonBlock(Modifier.fillMaxWidth(if (compact) .3f else .25f).height(if (compact) 9.dp else 10.dp))
                }
            }
            Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
            SkeletonBlock(Modifier.fillMaxWidth(.92f).height(if (compact) 11.dp else 12.dp))
            Spacer(Modifier.height(if (compact) 5.dp else 6.dp))
            SkeletonBlock(Modifier.fillMaxWidth(.7f).height(if (compact) 11.dp else 12.dp))
            Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)) {
                SkeletonBlock(Modifier.width(if (compact) 34.dp else 48.dp).height(if (compact) 9.dp else 10.dp))
                SkeletonBlock(Modifier.width(if (compact) 34.dp else 44.dp).height(if (compact) 9.dp else 10.dp))
            }
        }
    }
}

@Composable
fun LoadingIndicator(modifier: Modifier = Modifier, label: String? = null) {
    val text = label ?: rememberStrings()(R.string.loading)
    val transition = rememberInfiniteTransition(label = "loading")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "spin")
    val color = MaterialTheme.colorScheme.primary
    Row(modifier.semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate; contentDescription = text },
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(22.dp)) {
            val stroke = 2.5.dp.toPx()
            drawArc(color.copy(alpha = .15f), 0f, 360f, false, Offset(stroke / 2, stroke / 2), Size(size.width-stroke,size.height-stroke), style = Stroke(stroke))
            drawArc(color, angle, 250f, false, Offset(stroke / 2, stroke / 2), Size(size.width-stroke,size.height-stroke), style = Stroke(stroke))
        }
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}
