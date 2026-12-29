/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import app.vibra.ui.components.LocalVibraBlurStack
import app.vibra.ui.components.VibraBlurStackContext
import app.vibra.ui.motion.LocalVibraMotionScheme
import moe.rukamori.archivetune.constants.AppFontPreference
import moe.rukamori.archivetune.ui.theme.AppFontFamily
import moe.rukamori.archivetune.ui.theme.AppTypography
import moe.rukamori.archivetune.ui.theme.CustomFontLoader
import moe.rukamori.archivetune.ui.theme.LocalArchiveTuneFontFamily
import moe.rukamori.archivetune.ui.theme.LocalArchiveTuneFontPreference
import moe.rukamori.archivetune.ui.theme.SystemTypography
import moe.rukamori.archivetune.ui.theme.pureBlack
import moe.rukamori.archivetune.ui.theme.typographyFor
import moe.rukamori.archivetune.utils.rememberEnumPreference

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun VibraTheme(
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
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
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
