package io.github.tancan1998.xviewtv.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource

/** Semantic tokens: palette, radii and spacing are resources, shared by every screen. */
object XViewColors {
    val background: Color @Composable get() = colorResource(R.color.xview_background)
    val surface: Color @Composable get() = colorResource(R.color.xview_surface)
    val primary: Color @Composable get() = colorResource(R.color.xview_primary)
    /** Tier 3: weak metadata (relative time, counters, queue numbers, hints, empty states). */
    val muted: Color @Composable get() = colorResource(R.color.xview_muted)
    /** Tier 2: regular reading text (captions, translations, setting labels, inactive nav). */
    val textSecondary: Color @Composable get() = colorResource(R.color.xview_text_secondary)
    /** Tier 1: primary text (page titles, author names, section titles, selected labels). */
    val text: Color @Composable get() = colorResource(R.color.xview_text)
    val focused: Color @Composable get() = colorResource(R.color.xview_surface_focused)
    val outline: Color @Composable get() = colorResource(R.color.xview_outline)
    val placeholder: Color @Composable get() = colorResource(R.color.xview_placeholder)
    val player: Color @Composable get() = colorResource(R.color.xview_player_background)
    val scrim: Color @Composable get() = colorResource(R.color.xview_scrim)
    val transparent: Color @Composable get() = colorResource(R.color.xview_transparent)
    val like: Color @Composable get() = colorResource(R.color.xview_like)
    val success: Color @Composable get() = colorResource(R.color.xview_success)
    val warning: Color @Composable get() = colorResource(R.color.xview_warning)
}

object XViewShapes {
    val small: RoundedCornerShape @Composable get() = RoundedCornerShape(dimensionResource(R.dimen.corner_small))
    val medium: RoundedCornerShape @Composable get() = RoundedCornerShape(dimensionResource(R.dimen.corner_medium))
    val card: RoundedCornerShape @Composable get() = RoundedCornerShape(dimensionResource(R.dimen.corner_card))
    val cardTop: RoundedCornerShape @Composable get() = RoundedCornerShape(topStart = dimensionResource(R.dimen.corner_card), topEnd = dimensionResource(R.dimen.corner_card))
    val section: RoundedCornerShape @Composable get() = RoundedCornerShape(dimensionResource(R.dimen.corner_section))
    val creator: RoundedCornerShape @Composable get() = RoundedCornerShape(dimensionResource(R.dimen.corner_creator))
    /** Capsule shape for chips, toggles, nav tabs and option buttons. */
    val pill: RoundedCornerShape @Composable get() = RoundedCornerShape(50)
}

/** Shared spacing scale: group members stay 4–10dp, separate groups 16–24dp. */
object XViewSpacing {
    val xs: androidx.compose.ui.unit.Dp @Composable get() = dimensionResource(R.dimen.space_xs)
    val sm: androidx.compose.ui.unit.Dp @Composable get() = dimensionResource(R.dimen.space_sm)
    val md: androidx.compose.ui.unit.Dp @Composable get() = dimensionResource(R.dimen.space_md)
    val lg: androidx.compose.ui.unit.Dp @Composable get() = dimensionResource(R.dimen.space_lg)
    val xl: androidx.compose.ui.unit.Dp @Composable get() = dimensionResource(R.dimen.space_xl)
    val xxl: androidx.compose.ui.unit.Dp @Composable get() = dimensionResource(R.dimen.space_xxl)
}

