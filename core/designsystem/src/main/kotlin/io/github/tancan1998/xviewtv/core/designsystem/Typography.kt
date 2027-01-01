package io.github.tancan1998.xviewtv.core.designsystem

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Typography

/**
 * Three-step type scale:
 *  - large: page title 24sp SemiBold / section title 17sp SemiBold
 *  - medium: author & nav 15sp Medium, body 14sp Normal with 1.5 line height, chips 13sp Medium
 *  - small: metadata 12sp Normal, tabular numbers for every counter
 */
object XViewTypography {
    val pageTitle = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 32.sp)
    val screenBrand = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp)
    val sectionTitle = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp)
    val authorName = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 21.sp)
    val navLabel = authorName
    val body = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp)
    val bio = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp)
    val input = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp)
    val chip = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
    val meta = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp, fontFeatureSettings = "tnum")
    val hint = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp)
    // Compact two-column phone card scale.
    val compactAuthor = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
    val compactBody = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Normal, lineHeight = 17.sp)
    val compactMeta = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal, lineHeight = 15.sp, fontFeatureSettings = "tnum")
}

/** Maps the shared scale onto MaterialTheme so untouched screens inherit the same hierarchy. */
internal val XViewMaterialTypography = Typography(
    headlineLarge = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, lineHeight = 36.sp),
    headlineMedium = XViewTypography.pageTitle,
    titleLarge = XViewTypography.screenBrand,
    titleMedium = XViewTypography.sectionTitle,
    titleSmall = XViewTypography.authorName,
    bodyLarge = XViewTypography.input,
    bodyMedium = XViewTypography.body,
    bodySmall = XViewTypography.body,
    labelLarge = XViewTypography.authorName,
    labelMedium = XViewTypography.chip,
    labelSmall = XViewTypography.meta,
)
