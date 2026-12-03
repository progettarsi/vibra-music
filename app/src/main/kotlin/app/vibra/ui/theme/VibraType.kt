/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import moe.rukamori.archivetune.R

/** Builds one static instance of a variable font file for a given weight/style. */
private fun variableFont(
    resId: Int,
    weight: FontWeight,
    style: FontStyle = FontStyle.Normal,
    vararg extraAxes: FontVariation.Setting,
) = Font(
    resId = resId,
    weight = weight,
    style = style,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight), *extraAxes),
)

/** Google Sans Flex — ultra-large Display/Hero optical cut (opsz=96, ROND=0, wdth=100). */
val VibraHeroDisplay: FontFamily =
    FontFamily(
        listOf(FontWeight.Bold, FontWeight.ExtraBold).map {
            variableFont(
                R.font.vibra_google_sans_flex,
                it,
                FontStyle.Normal,
                FontVariation.Setting("opsz", 96f),
            )
        },
    )

/** Google Sans Flex — heavy ultra-wide italic display cut matching Figma "Artist's Card" (wght=900, wdth=151, slnt=-10, opsz=96). */
val VibraEditorialWide: FontFamily =
    FontFamily(
        variableFont(
            R.font.vibra_google_sans_flex,
            FontWeight.Black,
            FontStyle.Italic,
            FontVariation.Setting("opsz", 96f),
            FontVariation.Setting("wdth", 151f),
            FontVariation.Setting("slnt", -10f),
        ),
    )

/** Google Sans Flex — heavy wide italic display cut for longer full-width editorial Home titles (wght=900, wdth=118, slnt=-10, opsz=96). */
val VibraEditorialCompact: FontFamily =
    FontFamily(
        variableFont(
            R.font.vibra_google_sans_flex,
            FontWeight.Black,
            FontStyle.Italic,
            FontVariation.Setting("opsz", 96f),
            FontVariation.Setting("wdth", 118f),
            FontVariation.Setting("slnt", -10f),
        ),
    )

/** Google Sans Flex — display optical cut (opsz=48, matching SF Pro Display >= 24 sp). */
val VibraDisplay: FontFamily =
    FontFamily(
        listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map {
            variableFont(
                R.font.vibra_google_sans_flex,
                it,
                FontStyle.Normal,
                FontVariation.Setting("opsz", 48f),
            )
        } +
            listOf(FontWeight.Bold, FontWeight.ExtraBold).map {
                variableFont(
                    R.font.vibra_google_sans_flex,
                    it,
                    FontStyle.Italic,
                    FontVariation.Setting("opsz", 48f),
                    FontVariation.Setting("slnt", -10f),
                )
            },
    )

private val SansWeights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)

/** Google Sans Flex — text optical cut (opsz=14, matching SF Pro Text <= 20 sp) for reading & UI labels. */
val VibraSans: FontFamily =
    FontFamily(
        SansWeights.map {
            variableFont(
                R.font.vibra_google_sans_flex,
                it,
                FontStyle.Normal,
                FontVariation.Setting("opsz", 14f),
            )
        } +
            SansWeights.map {
                variableFont(
                    R.font.vibra_google_sans_flex,
                    it,
                    FontStyle.Italic,
                    FontVariation.Setting("opsz", 14f),
                    FontVariation.Setting("slnt", -10f),
                )
            },
    )

/**
 * M3 type scale aligned to Figma 06 Tipografia with optional Apple-style Dynamic Type scaling.
 * Negative tracking is used ONLY for sizes >= 44 sp; body/meta/label stay neutral.
 */
fun vibraTypography(
    fontFamily: FontFamily = VibraSans,
    fontScale: Float = 1f,
): Typography {
    fun style(
        size: Int,
        lineHeight: Int,
        weight: FontWeight,
        tracking: Float = 0f,
        family: FontFamily = fontFamily,
    ) = TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = lineHeight.sp,
        letterSpacing = tracking.sp,
    )

    val base =
        Typography(
            displayLarge = style(56, 62, FontWeight.Bold, -0.84f, VibraDisplay),
            displayMedium = style(44, 52, FontWeight.Bold, -0.44f, VibraDisplay),
            displaySmall = style(36, 42, FontWeight.Bold, 0f, VibraDisplay),
            headlineLarge = style(32, 38, FontWeight.Bold, 0f, VibraDisplay),
            headlineMedium = style(28, 34, FontWeight.Bold, 0f, VibraDisplay),
            headlineSmall = style(24, 30, FontWeight.Bold, 0f, VibraDisplay),
            titleLarge = style(20, 26, FontWeight.Medium),
            // Keeps 16 sp so VibraPlayer's PlayerTitle(30) / titleMedium(16) scale stays intact.
            titleMedium = style(16, 22, FontWeight.SemiBold),
            titleSmall = style(14, 20, FontWeight.SemiBold),
            bodyLarge = style(16, 22, FontWeight.Medium),
            bodyMedium = style(14, 20, FontWeight.Medium),
            bodySmall = style(13, 18, FontWeight.Medium),
            labelLarge = style(14, 20, FontWeight.SemiBold),
            labelMedium = style(13, 18, FontWeight.SemiBold, 1.0f),
            labelSmall = style(11, 15, FontWeight.Medium),
        )
    return VibraDynamicType.scaled(base, fontScale)
}

/** Extra roles outside the standard M3 scale. */
object VibraTextStyles {
    val Display =
        TextStyle(
            fontFamily = VibraHeroDisplay,
            fontWeight = FontWeight.Bold,
            fontSize = 120.sp,
            lineHeight = 120.sp,
            letterSpacing = (-2.4).sp,
        )

    val Hero =
        TextStyle(
            fontFamily = VibraHeroDisplay,
            fontWeight = FontWeight.Bold,
            fontSize = 88.sp,
            lineHeight = 92.sp,
            letterSpacing = (-1.76).sp,
        )

    val Wordmark =
        TextStyle(
            fontFamily = VibraDisplay,
            fontWeight = FontWeight.ExtraBold,
            fontStyle = FontStyle.Italic,
            fontSize = 40.sp,
            lineHeight = 46.sp,
        )

    val StatNumber =
        TextStyle(
            fontFamily = VibraDisplay,
            fontWeight = FontWeight.Bold,
            fontStyle = FontStyle.Italic,
            fontSize = 36.sp,
            lineHeight = 40.sp,
            fontFeatureSettings = "tnum",
        )

    val Eyebrow =
        TextStyle(
            fontFamily = VibraSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            letterSpacing = 1.04.sp,
        )

    // Preserved for untouched VibraPlayer
    val PlayerTitle =
        TextStyle(
            fontFamily = VibraDisplay,
            fontWeight = FontWeight.Bold,
            fontSize = 30.sp,
            lineHeight = 36.sp,
            letterSpacing = (-0.2).sp,
        )

    val PlayerArtist =
        TextStyle(
            fontFamily = VibraSans,
            fontWeight = FontWeight.Medium,
            fontSize = 18.sp,
            lineHeight = 24.sp,
        )

    val Lyrics =
        TextStyle(
            fontFamily = VibraDisplay,
            fontWeight = FontWeight.Bold,
        )
}
