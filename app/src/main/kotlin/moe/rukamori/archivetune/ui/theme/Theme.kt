/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.theme

import android.graphics.Bitmap
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.palette.graphics.Palette
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.VibraBlurStackContext
import app.vibra.ui.motion.LocalVibraMotionScheme
import app.vibra.ui.theme.*
import moe.rukamori.archivetune.constants.AppFontPreference
import moe.rukamori.archivetune.utils.rememberEnumPreference
import kotlin.math.abs
import kotlin.math.min

// Vibra: default seed sentinel for legacy helpers that fall back to the Vibra Noir scheme.
val DefaultThemeColor = app.vibra.ui.theme.VibraPalette.Seed
val LocalArchiveTuneFontPreference = staticCompositionLocalOf { AppFontPreference.DEFAULT }
val LocalArchiveTuneFontFamily = staticCompositionLocalOf { AppFontFamily }

@Composable
fun rememberArchiveTuneLyricsFontFamily(): FontFamily {
    val fontPreference = LocalArchiveTuneFontPreference.current
    val fontFamily = LocalArchiveTuneFontFamily.current
    return remember(fontPreference, fontFamily) {
        if (fontPreference == AppFontPreference.DEFAULT) LyricsFontFamily else fontFamily
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ArchiveTuneTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    pureBlack: Boolean = false,
    surfaceStrokeEnabled: Boolean = false,
    disableAnimations: Boolean = false,
    fontPreference: AppFontPreference = AppFontPreference.DEFAULT,
    customFontUri: String = "",
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val customFontFamily =
        produceState<FontFamily?>(
            initialValue = null,
            context,
            fontPreference,
            customFontUri,
        ) {
            value =
                if (fontPreference == AppFontPreference.CUSTOM && customFontUri.isNotBlank()) {
                    CustomFontLoader.loadFontFamily(context.applicationContext, customFontUri)
                } else {
                    null
                }
        }.value
    val resolvedFontFamily =
        remember(fontPreference, customFontFamily) {
            when (fontPreference) {
                AppFontPreference.DEFAULT -> AppFontFamily
                AppFontPreference.SYSTEM -> FontFamily.Default
                AppFontPreference.CUSTOM -> customFontFamily ?: AppFontFamily
            }
        }
    val currentDensity = LocalDensity.current
    val fontScale = currentDensity.fontScale
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val layoutMetrics =
        remember(screenWidthDp, fontScale) {
            resolveVibraLayoutMetrics(screenWidthDp, fontScale)
        }
    val typography =
        remember(resolvedFontFamily, fontScale) {
            val base =
                when (resolvedFontFamily) {
                    AppFontFamily -> AppTypography
                    FontFamily.Default -> SystemTypography
                    else -> typographyFor(resolvedFontFamily)
                }
            // Vibra: Apple Dynamic Type non-linear font scaling preserves body legibility
            // while preventing large Display/Hero/Headline roles from overflowing containers.
            VibraDynamicType.scaled(base, fontScale)
        }
    val motionScheme =
        remember(disableAnimations) {
            if (disableAnimations) DisabledMotionScheme else MotionScheme.expressive()
        }

    // Vibra: global chrome always uses Noir Moderno; Profile color stays local (DESIGN.md §9).
    val applyPureBlack = darkTheme && pureBlack
    val vibraColors =
        remember(applyPureBlack, surfaceStrokeEnabled) {
            VibraDarkColors.pureBlack(applyPureBlack).surfaceStroke(surfaceStrokeEnabled)
        }
    val colorScheme =
        remember(darkTheme, applyPureBlack) {
            vibraColorScheme(darkTheme).pureBlack(applyPureBlack)
        }
    val rootBlurStack =
        remember(vibraColors.back) {
            VibraBlurStackContext(backgroundColor = vibraColors.back)
        }

    // Vibra: one resolved style for Material and custom components; physical window corners stay separate.
    val roundingMode by rememberEnumPreference(RoundingModeKey, RoundingMode.AUTOMATIC)
    val deviceCorners = rememberDeviceCorners()
    val density = currentDensity.density
    val radii = remember(roundingMode, deviceCorners.displayRadiiPx, density) {
        resolveVibraRadii(roundingMode, deviceCorners.displayRadiiPx, density)
    }
    val vibraShapes = remember(radii) { radii.toShapeScheme() }
    val expressiveShapes = remember(radii) { radii.materialShapes() }

    CompositionLocalProvider(
        LocalArchiveTuneFontPreference provides fontPreference,
        LocalArchiveTuneFontFamily provides resolvedFontFamily,
        LocalVibraColors provides vibraColors,
        LocalVibraBlurStack provides rootBlurStack,
        LocalVibraRadii provides radii,
        LocalVibraShapes provides vibraShapes,
        LocalWindowCorners provides deviceCorners.window,
        LocalVibraLayoutMetrics provides layoutMetrics,
        LocalVibraMotionScheme provides motionScheme,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = motionScheme,
            typography = typography,
            shapes = expressiveShapes,
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private object DisabledMotionScheme : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

private fun Int.toComposeColor(): Color = Color(this.toLong() and 0xFFFFFFFFL)

fun Bitmap.extractThemeColor(): Color {
    val palette =
        Palette
            .from(this)
            .maximumColorCount(16)
            .generate()

    val swatch =
        palette.vibrantSwatch
            ?: palette.dominantSwatch
            ?: palette.mutedSwatch
            ?: palette.lightVibrantSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.lightMutedSwatch
            ?: palette.darkMutedSwatch

    return swatch?.rgb?.toComposeColor() ?: DefaultThemeColor
}

fun Bitmap.extractGradientColors(): List<Color> {
    val palette =
        Palette
            .from(this)
            .maximumColorCount(48)
            .generate()

    val swatches =
        palette.swatches
            .filter { it.population > 0 }
            .sortedByDescending { it.population }

    if (swatches.isEmpty()) {
        return listOf(Color(0xFF595959), Color(0xFF0D0D0D))
    }

    val first = swatches.first()
    val firstHsv = FloatArray(3)
    android.graphics.Color.colorToHSV(first.rgb, firstHsv)

    val second =
        swatches
            .drop(1)
            .maxByOrNull { candidate ->
                val hsv = FloatArray(3)
                android.graphics.Color.colorToHSV(candidate.rgb, hsv)

                val hueDiffRaw = abs(hsv[0] - firstHsv[0])
                val hueDiff = min(hueDiffRaw, 360f - hueDiffRaw) / 180f
                val satDiff = abs(hsv[1] - firstHsv[1])
                val valueDiff = abs(hsv[2] - firstHsv[2])

                hueDiff * 0.65f + satDiff * 0.2f + valueDiff * 0.15f
            }
            ?: first

    return listOf(first.rgb.toComposeColor(), second.rgb.toComposeColor())
        .sortedByDescending { it.luminance() }
}

fun ColorScheme.pureBlack(apply: Boolean) =
    if (apply) {
        copy(
            surface = Color.Black,
            background = Color.Black,
        )
    } else {
        this
    }

val ColorSaver =
    object : Saver<Color, Int> {
        override fun restore(value: Int): Color = value.toComposeColor()

        override fun SaverScope.save(value: Color): Int = value.toArgb()
    }
