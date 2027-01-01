package io.github.tancan1998.xviewtv.feature.home

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import io.github.tancan1998.xviewtv.core.designsystem.XButton
import io.github.tancan1998.xviewtv.core.designsystem.XViewColors
import io.github.tancan1998.xviewtv.core.designsystem.XViewShapes
import io.github.tancan1998.xviewtv.core.designsystem.XViewTypography
import io.github.tancan1998.xviewtv.core.designsystem.rememberStrings
import io.github.tancan1998.xviewtv.core.designsystem.R as UiR

/**
 * 36dp circular gear button used in phone title rows. It shares the row's vertical center so the
 * icon stays aligned with the XView brand, replacing the old floating overlay button.
 */
@Composable
internal fun SettingsIconButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ui = rememberStrings()
    val label = ui(UiR.string.settings)
    XButton(onClick = onClick,
        modifier = modifier.size(36.dp)
            .border(1.dp, XViewColors.outline, XViewShapes.pill)
            .semantics { contentDescription = label },
        shape = ButtonDefaults.shape(shape = XViewShapes.pill),
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.colors(
            containerColor = XViewColors.surface.copy(alpha = .65f), contentColor = XViewColors.textSecondary,
            focusedContainerColor = XViewColors.primary, focusedContentColor = XViewColors.background)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("\u2699", style = XViewTypography.sectionTitle)
        }
    }
}
