/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.PorterDuff
import android.graphics.RenderEffect as FrameworkRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.vibra.ui.tuner.PlayerUiTunerBridge
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  OKLCH BACKDROP TONE — Studio A+ perceptual tone mapping & quasi-flat bottom veil
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Tuned parameters (Studio A+):
 *    • Cover sharp integrity: 86% (EdgeFadeBottom = 0.86f)
 *    • OKLCH vibrance boost:  1.30x
 *    • Controls max OKLCH L:  0.28
 *    • Bottom-up veil:        64% max opacity, starts at 44% screen height, settles by 80%
 *    • Veil extra darkening:  -0.15 OKLCH L (from bottom-edge dominant hue, 85% chroma)
 *    • Veil curve exponent:   0.85 on smootherstep
 *
 *  On Android 13+ (API 33+) this runs in a single GPU pass via AGSL RuntimeShader
 *  (baked once per static cover into BackdropBaker's 1/4-res bitmap → 0 GPU cost/frame).
 *  On Android 12 (API 31-32) an OKLab-derived eased vertical veil reproduces the same
 *  chromatic anchoring without black mud.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

internal const val StudioAVibrance = 1.30f
internal const val StudioAMaxOklchL = 0.28f
internal const val StudioALightTargetL = 0.87f
internal const val StudioAVeilAlpha = 0.64f
internal const val StudioAVeilStartFraction = 0.44f
internal const val StudioAVeilEndFraction = 0.80f
internal const val StudioAVeilDarkDelta = 0.15f
internal const val StudioAVeilChroma = 0.85f
internal const val StudioAVeilCurve = 0.85f

/**
 * Calibrated peak opacity for the native-resolution bipolar TPDF micro-grain layered over the
 * player's lower scrimming zone (subtle tactile film texture that knits the cover's bottom
 * dissolve into the Studio A+ backdrop on both dark and light covers without lifting OLED blacks).
 */
internal const val PlayerScrimGrainAlpha = 0.036f
private const val PlayerScrimGrainCoverGuardOffset = 0.06f
private const val PlayerScrimGrainMaskSteps = 12

/** Exact OKLab coordinates of a colour. */
internal data class OkLab(
    val l: Float,
    val a: Float,
    val b: Float,
)

private fun srgbToLinear(c: Float): Float =
    if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()

private fun linearToSrgb(c: Float): Float =
    when {
        c <= 0f -> 0f
        c >= 1f -> 1f
        c <= 0.0031308f -> 12.92f * c
        else -> (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }

/** Converts an sRGB Compose [Color] into perceptual OKLab (Björn Ottosson). */
internal fun colorToOkLab(color: Color): OkLab {
    val lr = srgbToLinear(color.red)
    val lg = srgbToLinear(color.green)
    val lb = srgbToLinear(color.blue)
    val l = cbrt((0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb)).toFloat()
    val m = cbrt((0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb)).toFloat()
    val s = cbrt((0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb)).toFloat()
    return OkLab(
        l = (0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s),
        a = (1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s),
        b = (0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s),
    )
}

private fun isInLinearSrgbGamut(
    l: Float,
    a: Float,
    b: Float,
): Boolean {
    val l1 = l + 0.3963377774f * a + 0.2158037573f * b
    val m1 = l - 0.1055613458f * a - 0.0638541728f * b
    val s1 = l - 0.0894841775f * a - 1.2914855480f * b
    val lc = l1 * l1 * l1
    val mc = m1 * m1 * m1
    val sc = s1 * s1 * s1
    val lr = +4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc
    val lg = -1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc
    val lb = -0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc
    return lr in -0.001f..1.001f && lg in -0.001f..1.001f && lb in -0.001f..1.001f
}

/** Gamut-safe OKLab → sRGB conversion preserving lightness and hue via chroma bisection. */
internal fun okLabToColorSafe(
    l: Float,
    a: Float,
    b: Float,
): Color {
    var scale = 1f
    if (!isInLinearSrgbGamut(l, a, b)) {
        var lo = 0f
        var hi = 1f
        repeat(6) {
            val mid = (lo + hi) * 0.5f
            if (isInLinearSrgbGamut(l, a * mid, b * mid)) lo = mid else hi = mid
        }
        scale = lo
    }
    val sa = a * scale
    val sb = b * scale
    val l1 = l + 0.3963377774f * sa + 0.2158037573f * sb
    val m1 = l - 0.1055613458f * sa - 0.0638541728f * sb
    val s1 = l - 0.0894841775f * sa - 1.2914855480f * sb
    val lc = l1 * l1 * l1
    val mc = m1 * m1 * m1
    val sc = s1 * s1 * s1
    val lr = +4.0767416621f * lc - 3.3077115913f * mc + 0.2309699292f * sc
    val lg = -1.2684380046f * lc + 2.6097574011f * mc - 0.3413193965f * sc
    val lb = -0.0041960863f * lc - 0.7034186147f * mc + 1.7076147010f * sc
    return Color(linearToSrgb(lr), linearToSrgb(lg), linearToSrgb(lb), 1f)
}

/**
 * Computes the OKLab target of the Studio A+ bottom-up quasi-flat veil from the cover's
 * bottom-edge dominant colour [source]:
 *  - dark backdrop: deep rich chromatic tone (`L = max(0.11, 0.28 - 0.15) = 0.13`) retaining
 *    hue & chroma without muddy sRGB olive/black crushing;
 *  - light backdrop: clean pastel anchor (`L ≈ 0.94`) keeping dark ink crisp.
 */
internal fun studioAVeilOkLab(
    source: Color,
    lightBottom: Boolean,
): OkLab {
    val lab = colorToOkLab(source)
    return if (!lightBottom) {
        val vL = max(0.11f, StudioAMaxOklchL - StudioAVeilDarkDelta)
        val cScale = StudioAVeilChroma * (StudioAVibrance * 0.85f)
        OkLab(vL, lab.a * cScale, lab.b * cScale)
    } else {
        val vL = (0.88f + StudioAVeilDarkDelta * 0.45f).coerceAtMost(0.95f)
        val cScale = StudioAVeilChroma * 0.45f
        OkLab(vL, lab.a * cScale, lab.b * cScale)
    }
}

/**
 * Pure WCAG 2.1 relative luminance in `[0f, 1f]` (no Android framework dependencies; JVM-testable).
 */
internal fun wcagRelativeLuminance(color: Color): Float =
    (0.2126f * srgbToLinear(color.red) + 0.7152f * srgbToLinear(color.green) + 0.0722f * srgbToLinear(color.blue))
        .coerceIn(0f, 1f)

/** Pure Porter-Duff `SrcOver` compositing of [foreground] over an opaque [opaqueBackground]. */
internal fun compositeOverOpaque(
    foreground: Color,
    opaqueBackground: Color,
): Color {
    val a = foreground.alpha.coerceIn(0f, 1f)
    val inv = 1f - a
    return Color(
        red = (foreground.red * a + opaqueBackground.red * inv).coerceIn(0f, 1f),
        green = (foreground.green * a + opaqueBackground.green * inv).coerceIn(0f, 1f),
        blue = (foreground.blue * a + opaqueBackground.blue * inv).coerceIn(0f, 1f),
        alpha = 1f,
    )
}

/** Pure WCAG 2.1 contrast ratio (`1f..21f`) between [foreground] and opaque [background]. */
internal fun wcagContrastRatio(
    foreground: Color,
    background: Color,
): Float {
    val bgOpaque = background.copy(alpha = 1f)
    val fgOpaque = if (foreground.alpha < 0.999f) compositeOverOpaque(foreground, bgOpaque) else foreground
    val l1 = wcagRelativeLuminance(fgOpaque)
    val l2 = wcagRelativeLuminance(bgOpaque)
    val hi = maxOf(l1, l2)
    val lo = minOf(l1, l2)
    return (hi + 0.05f) / (lo + 0.05f)
}

/** Resolved high-contrast surface & icon colors for the Player's Favourite (heart) button. */
internal data class FavouriteButtonColors(
    val containerFill: Color,
    val iconTint: Color,
    val effectiveBackground: Color,
)

internal const val FAVOURITE_MIN_ICON_CONTRAST = 4.5f
private const val FAVOURITE_TARGET_ICON_CONTRAST = 4.8f

/**
 * Pure, OKLCH-aware WCAG AA (`>= 4.5:1`) color resolver for the Player Favourite button.
 *
 * Guarantees that both inactive (white outline heart) and active (accent-tinted filled heart)
 * achieve at least `4.5:1` contrast against the composited glass button fill over ANY track
 * backdrop (pure black, saturated red, neon yellow, bright cyan, pure white, mid-grey), while
 * preserving the cover's accent hue whenever possible via OKLab lightness adaptation.
 */
internal fun resolveFavouriteButtonColors(
    accentColor: Color,
    backdropColor: Color,
    liked: Boolean,
    baseSurface: Color = PlayerGlassTokens.Surface,
): FavouriteButtonColors {
    val opaqueBackdrop = backdropColor.copy(alpha = 1f)
    var containerFill = baseSurface
    var effectiveBg = compositeOverOpaque(containerFill, opaqueBackdrop)

    // Over bright/pastel/white backdrops, deepen the dark Noir glass backing slightly so the button
    // separates clearly from the backdrop and preserves high contrast for light & vivid icon tints.
    if (wcagRelativeLuminance(effectiveBg) > 0.075f) {
        val deepenedAlpha = maxOf(baseSurface.alpha, 0.84f)
        containerFill = baseSurface.copy(alpha = deepenedAlpha)
        effectiveBg = compositeOverOpaque(containerFill, opaqueBackdrop)
        if (wcagRelativeLuminance(effectiveBg) > 0.075f) {
            containerFill = Color(0xFF141418).copy(alpha = 0.88f)
            effectiveBg = compositeOverOpaque(containerFill, opaqueBackdrop)
        }
    }

    if (!liked) {
        val inactiveInk =
            if (wcagContrastRatio(Color.White, effectiveBg) >= FAVOURITE_MIN_ICON_CONTRAST) {
                Color.White
            } else {
                Color(0xFF14141A)
            }
        return FavouriteButtonColors(
            containerFill = containerFill,
            iconTint = inactiveInk,
            effectiveBackground = effectiveBg,
        )
    }

    val rawAccent = accentColor.copy(alpha = 1f)
    if (wcagContrastRatio(rawAccent, effectiveBg) >= FAVOURITE_MIN_ICON_CONTRAST) {
        return FavouriteButtonColors(
            containerFill = containerFill,
            iconTint = rawAccent,
            effectiveBackground = effectiveBg,
        )
    }

    // Preserve hue via OKLab lightness adaptation: lift toward a luminous tint on dark glass, or
    // deepen on an unusually bright surface, falling back to high-contrast ink if needed.
    val lab = colorToOkLab(rawAccent)
    val bgLum = wcagRelativeLuminance(effectiveBg)
    val searchUpward = bgLum < 0.35f
    var bestColor = rawAccent
    var bestContrast = wcagContrastRatio(rawAccent, effectiveBg)

    if (searchUpward) {
        var candidateL = maxOf(lab.l, 0.56f)
        while (candidateL <= 0.96f) {
            val probe = okLabToColorSafe(candidateL, lab.a, lab.b)
            val ratio = wcagContrastRatio(probe, effectiveBg)
            if (ratio > bestContrast) {
                bestContrast = ratio
                bestColor = probe
            }
            if (ratio >= FAVOURITE_TARGET_ICON_CONTRAST) break
            candidateL += 0.025f
        }
    } else {
        var candidateL = minOf(lab.l, 0.45f)
        while (candidateL >= 0.12f) {
            val probe = okLabToColorSafe(candidateL, lab.a, lab.b)
            val ratio = wcagContrastRatio(probe, effectiveBg)
            if (ratio > bestContrast) {
                bestContrast = ratio
                bestColor = probe
            }
            if (ratio >= FAVOURITE_TARGET_ICON_CONTRAST) break
            candidateL -= 0.025f
        }
    }

    if (bestContrast < FAVOURITE_MIN_ICON_CONTRAST) {
        val whiteRatio = wcagContrastRatio(Color.White, effectiveBg)
        val darkRatio = wcagContrastRatio(Color(0xFF14141A), effectiveBg)
        bestColor = if (whiteRatio >= darkRatio) Color.White else Color(0xFF14141A)
    }

    return FavouriteButtonColors(
        containerFill = containerFill,
        iconTint = bestColor,
        effectiveBackground = effectiveBg,
    )
}

/**
 * Picks high-contrast ink (`#14141A`, `Color.White`, or `Color.Black` in the narrow mid-luminance
 * band `L ∈ (0.183, 0.208)`) over any solid [fill] colour, mathematically guaranteeing WCAG AA
 * (`>= 4.5:1`, minimum `sqrt(21) ≈ 4.58:1`) for Mochy fixed-accent skins regardless of hue.
 */
internal fun resolveHighContrastOnColor(fill: Color): Color {
    val opaque = fill.copy(alpha = 1f)
    val darkInk = Color(0xFF14141A)
    val whiteRatio = wcagContrastRatio(Color.White, opaque)
    val darkRatio = wcagContrastRatio(darkInk, opaque)
    if (maxOf(darkRatio, whiteRatio) >= FAVOURITE_MIN_ICON_CONTRAST) {
        return if (darkRatio >= whiteRatio) darkInk else Color.White
    }
    val blackRatio = wcagContrastRatio(Color.Black, opaque)
    return if (blackRatio >= whiteRatio) Color.Black else Color.White
}

/**
 * Resolves a WCAG AA (`>= 4.5:1`) active icon tint (e.g. liked heart) rendered directly over
 * [backdropColor] with no circular container (`PlayerTransportButtonStyle.PLAIN_GLYPH`),
 * preserving accent hue via OKLab lightness adaptation.
 */
internal fun resolvePlainGlyphAccentTint(
    accentColor: Color,
    backdropColor: Color,
): Color {
    val bg = backdropColor.copy(alpha = 1f)
    val raw = accentColor.copy(alpha = 1f)
    if (wcagContrastRatio(raw, bg) >= FAVOURITE_MIN_ICON_CONTRAST) return raw

    val lab = colorToOkLab(raw)
    val searchUpward = wcagRelativeLuminance(bg) < 0.35f
    var bestColor = raw
    var bestContrast = wcagContrastRatio(raw, bg)

    if (searchUpward) {
        var candidateL = maxOf(lab.l, 0.56f)
        while (candidateL <= 0.96f) {
            val probe = okLabToColorSafe(candidateL, lab.a, lab.b)
            val ratio = wcagContrastRatio(probe, bg)
            if (ratio > bestContrast) {
                bestContrast = ratio
                bestColor = probe
            }
            if (ratio >= FAVOURITE_TARGET_ICON_CONTRAST) break
            candidateL += 0.025f
        }
    } else {
        var candidateL = minOf(lab.l, 0.45f)
        while (candidateL >= 0.12f) {
            val probe = okLabToColorSafe(candidateL, lab.a, lab.b)
            val ratio = wcagContrastRatio(probe, bg)
            if (ratio > bestContrast) {
                bestContrast = ratio
                bestColor = probe
            }
            if (ratio >= FAVOURITE_TARGET_ICON_CONTRAST) break
            candidateL -= 0.025f
        }
    }

    return if (bestContrast >= FAVOURITE_MIN_ICON_CONTRAST) {
        bestColor
    } else {
        resolveHighContrastOnColor(bg)
    }
}

/**
 * Unified adaptive tint + dark scrim parameters for the Player backdrop behind BOTH Queue and
 * Lyrics. Uses the track's dark OKLCH veil colour plus a calibrated black scrim so bright and
 * dark Canvases/covers both stay lush and effortlessly readable (and degrade safely without blur).
 */
internal data class OverlayBackdropScrim(
    val tintColor: Color,
    val darkAlpha: Float,
)

internal fun resolveOverlayBackdropScrim(
    sourceColor: Color,
    coverDim: Float,
    realBlurEnabled: Boolean,
): OverlayBackdropScrim {
    val dim = coverDim.coerceIn(0f, 1f)
    val deepTint = studioAVeilColor(sourceColor, lightBottom = false)
    return if (realBlurEnabled) {
        OverlayBackdropScrim(
            tintColor = deepTint.copy(alpha = 0.24f),
            darkAlpha = (0.24f + dim * 0.24f).coerceIn(0.24f, 0.44f),
        )
    } else {
        OverlayBackdropScrim(
            tintColor = deepTint.copy(alpha = 0.40f),
            darkAlpha = (0.48f + dim * 0.20f).coerceIn(0.48f, 0.68f),
        )
    }
}

/** sRGB preview of [studioAVeilOkLab], used for API 31–32 fallback and colour tests. */
internal fun studioAVeilColor(
    source: Color,
    lightBottom: Boolean,
): Color {
    val lab = studioAVeilOkLab(source, lightBottom)
    return okLabToColorSafe(lab.l, lab.a, lab.b)
}

/**
 * Evaluates the Studio A+ bottom veil opacity (0..[StudioAVeilAlpha]) at vertical screen
 * coordinate [y] over canvas [height]. Zero above [StudioAVeilStartFraction], rising smoothly
 * with `smootherstep^0.85` to settle by [StudioAVeilEndFraction].
 */
internal fun studioAVeilAlphaAt(
    y: Float,
    height: Float,
): Float {
    if (height <= 0f) return 0f
    val y0 = height * StudioAVeilStartFraction
    val y1 = height * StudioAVeilEndFraction
    if (y <= y0) return 0f
    val raw = ((y - y0) / (y1 - y0).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val eased = smootherstep(raw)
    return if (eased <= 0f) 0f else StudioAVeilAlpha * eased.toDouble().pow(StudioAVeilCurve.toDouble()).toFloat()
}

/**
 * Vertical ramp bounds `(startY, endY)` for the player's lower scrim micro-grain.
 * Anchors just above [EdgeFadeBottom] when [slot] is known so the sharp upper artwork stays
 * completely untouched on every aspect ratio, while rising smoothly across the cover dissolve
 * into the Studio A+ bottom scrim.
 */
internal fun playerScrimGrainRange(
    height: Float,
    slot: Rect?,
): Pair<Float, Float> {
    if (height <= 0f) return 0f to 0f
    val defaultStart = height * StudioAVeilStartFraction
    val startY =
        if (slot != null && slot.height > 0f) {
            max(defaultStart, slot.top + slot.height * (EdgeFadeBottom - PlayerScrimGrainCoverGuardOffset))
                .coerceIn(0f, height)
        } else {
            defaultStart.coerceIn(0f, height)
        }
    val endY = max(height * StudioAVeilEndFraction, startY + 1f).coerceAtMost(height)
    return startY to endY
}

/** Normalized `[0f, 1f]` vertical mask opacity for the player bottom scrim micro-grain at [y]. */
internal fun playerScrimGrainMaskAt(
    y: Float,
    height: Float,
    slot: Rect? = null,
): Float {
    if (height <= 0f) return 0f
    val (startY, endY) = playerScrimGrainRange(height, slot)
    if (y <= startY || endY <= startY) return 0f
    val raw = ((y - startY) / (endY - startY)).coerceIn(0f, 1f)
    val eased = smootherstep(raw)
    return if (eased <= 0f) 0f else eased.toDouble().pow(StudioAVeilCurve.toDouble()).toFloat().coerceIn(0f, 1f)
}

/**
 * Pre-baked 128x128 tileable bipolar TPDF monochrome micro-grain shader (64 KB VRAM, 0 AGSL,
 * 1:1 physical pixel crispness). Positive samples store white with triangular alpha; negative
 * samples store black with triangular alpha, so hardware `SrcOver` adds subtle analog texture
 * over both dark and light covers with negligible mean luminance shift.
 */
private object PlayerScrimGrainTexture {
    private const val TILE_SIZE = 128

    val shader: BitmapShader by lazy {
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        var state = 0x56494252_5343524DL
        fun nextByte(): Int {
            state += 0x9E3779B97F4A7C15UL.toLong()
            var z = state
            z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
            z = (z xor (z ushr 27)) * 0x94D049BB133111EBUL.toLong()
            z = z xor (z ushr 31)
            return (z ushr 56).toInt() and 0xFF
        }
        for (i in pixels.indices) {
            val tri = nextByte() + nextByte() - 255 // [-255..+255], zero-mean triangular PDF
            val mag = abs(tri).coerceIn(0, 255)
            val rgb = if (tri >= 0) 0xFF else 0x00
            pixels[i] = (mag shl 24) or (rgb shl 16) or (rgb shl 8) or rgb
        }
        val bitmap = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, TILE_SIZE, 0, 0, TILE_SIZE, TILE_SIZE)
        BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
}

/**
 * Native-resolution micro-grain overlay scoped strictly to the player's lower scrimming zone.
 * Uses a single cached GPU [ComposeShader] (`BitmapShader` × vertical `LinearGradient` via
 * `DST_IN`) with zero offscreen layers and zero per-frame allocations.
 */
@Composable
internal fun PlayerBottomScrimGrain(
    slot: Rect?,
    visibility: () -> Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .clearAndSetSemantics {}
                .drawWithCache {
                    val h = size.height
                    val (startY, endY) = playerScrimGrainRange(h, slot)
                    val span = endY - startY
                    if (size.width <= 0f || h <= 0f || startY >= h - 1f || span <= 0.5f) {
                        return@drawWithCache onDrawBehind {}
                    }
                    val stopCount = PlayerScrimGrainMaskSteps + 1
                    val maskColors = IntArray(stopCount)
                    val maskPositions = FloatArray(stopCount)
                    for (i in 0 until stopCount) {
                        val f = i / PlayerScrimGrainMaskSteps.toFloat()
                        val y = startY + span * f
                        val alphaInt = (playerScrimGrainMaskAt(y, h, slot) * 255f).roundToInt().coerceIn(0, 255)
                        maskColors[i] = alphaInt shl 24
                        maskPositions[i] = f
                    }
                    val maskGradient =
                        LinearGradient(
                            0f,
                            startY,
                            0f,
                            endY,
                            maskColors,
                            maskPositions,
                            Shader.TileMode.CLAMP,
                        )
                    val maskedBrush =
                        ShaderBrush(
                            ComposeShader(
                                PlayerScrimGrainTexture.shader,
                                maskGradient,
                                PorterDuff.Mode.DST_IN,
                            ),
                        )
                    val drawTopLeft = Offset(0f, startY)
                    val drawSize = Size(size.width, (h - startY).coerceAtLeast(0f))
                    onDrawBehind {
                        val alpha =
                            PlayerUiTunerBridge.effectiveScrimGrainAlpha(PlayerScrimGrainAlpha) *
                                visibility().coerceIn(0f, 1f)
                        if (alpha > 0.001f) {
                            drawRect(
                                brush = maskedBrush,
                                topLeft = drawTopLeft,
                                size = drawSize,
                                alpha = alpha,
                            )
                        }
                    }
                },
    )
}

/**
 * API 31–32 fallback for the Studio A+ tone field when AGSL [RuntimeShader] is unavailable:
 * draws the OKLab-derived quasi-flat bottom veil and a gentle chromatic contrast ramp so the
 * controls stay legible without turning the lower backdrop flat black.
 */
internal fun DrawScope.drawFallbackStudioAVeil(
    slot: Rect,
    canvas: Size,
    source: Color,
    lightBottom: Boolean,
    fullField: Boolean,
) {
    val veilColor = studioAVeilColor(source, lightBottom)
    if (fullField) {
        drawRect(veilColor.copy(alpha = if (lightBottom) 0.30f else 0.30f), size = canvas)
        return
    }
    val h = canvas.height.coerceAtLeast(1f)
    val y0 = h * StudioAVeilStartFraction
    val y1 = h * StudioAVeilEndFraction
    val midStops = 16
    val stops =
        Array(midStops + 3) { idx ->
            when (idx) {
                0 -> 0f to veilColor.copy(alpha = 0f)
                midStops + 2 -> 1f to veilColor.copy(alpha = StudioAVeilAlpha)
                else -> {
                    val f = (idx - 1) / midStops.toFloat()
                    val y = (y0 + (y1 - y0) * f).coerceIn(0f, h)
                    (y / h) to veilColor.copy(alpha = studioAVeilAlphaAt(y, h))
                }
            }
        }
    drawRect(
        brush = Brush.verticalGradient(colorStops = stops, startY = 0f, endY = h),
        size = canvas,
    )
    // Gentle chromatic darkening right behind the title zone (before the veil reaches full depth)
    if (!lightBottom) {
        val anchor = okLabToColorSafe(StudioAMaxOklchL, colorToOkLab(source).a * 0.8f, colorToOkLab(source).b * 0.8f)
        val tStart = (slot.top + slot.height * (EdgeFadeBottom - 0.04f)).coerceIn(0f, h)
        val tEnd = (slot.bottom + slot.height * 0.16f).coerceIn(tStart + 1f, h)
        drawRect(
            brush =
                Brush.verticalGradient(
                    0f to anchor.copy(alpha = 0f),
                    (tStart / h) to anchor.copy(alpha = 0f),
                    (tEnd / h) to anchor.copy(alpha = 0.34f),
                    1f to anchor.copy(alpha = 0.18f),
                    startY = 0f,
                    endY = h,
                ),
            size = canvas,
        )
    }
}

/**
 * Reusable holder for the Studio A+ AGSL [RuntimeShader] (API 33+), avoiding per-frame shader
 * compilation in [LiveCoverExtension] while staying lightweight in [BackdropBaker].
 */
internal class StudioAToneShader {
    private val shader: Any? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createShaderApi33()
        } else {
            null
        }

    fun buildRenderEffect(
        surfaceHeight: Float,
        slotTop: Float,
        slotHeight: Float,
        sourceColor: Color,
        lightBottom: Boolean,
        fullField: Boolean,
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val runtime = shader as? RuntimeShader ?: return null
        return buildRenderEffectApi33(
            shader = runtime,
            surfaceHeight = surfaceHeight,
            slotTop = slotTop,
            slotHeight = slotHeight,
            sourceColor = sourceColor,
            lightBottom = lightBottom,
            fullField = fullField,
        )
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createShaderApi33(): RuntimeShader = RuntimeShader(STUDIO_A_OKLCH_AGSL)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun buildRenderEffectApi33(
        shader: RuntimeShader,
        surfaceHeight: Float,
        slotTop: Float,
        slotHeight: Float,
        sourceColor: Color,
        lightBottom: Boolean,
        fullField: Boolean,
    ): RenderEffect {
        val effectiveLight = PlayerUiTunerBridge.effectiveLightBottom(lightBottom)
        val slotBottom = slotTop + slotHeight
        val fadeStartY = slotTop + slotHeight * (EdgeFadeBottom - 0.04f)
        val zoneEndY = slotBottom + slotHeight * 0.16f
        val bottomStartY = slotTop + slotHeight * 0.90f
        val bottomEndY = (surfaceHeight * 0.78f).coerceAtLeast(bottomStartY + 1f)
        val veilY0 = surfaceHeight * PlayerUiTunerBridge.effectiveVeilStartFraction(StudioAVeilStartFraction)
        val veilY1 = (surfaceHeight * PlayerUiTunerBridge.effectiveVeilEndFraction(StudioAVeilEndFraction)).coerceAtLeast(veilY0 + 1f)
        val veilLab = PlayerUiTunerBridge.effectiveVeilLab(studioAVeilOkLab(sourceColor, effectiveLight))

        shader.setFloatUniform("fadeStartY", fadeStartY)
        shader.setFloatUniform("zoneEndY", zoneEndY.coerceAtLeast(fadeStartY + 1f))
        shader.setFloatUniform("bottomStartY", bottomStartY)
        shader.setFloatUniform("bottomEndY", bottomEndY)
        shader.setFloatUniform("veilY0", veilY0)
        shader.setFloatUniform("veilY1", veilY1)
        if (!PlayerUiTunerBridge.applyStudioAUniforms(shader)) {
            shader.setFloatUniform("vibrance", StudioAVibrance)
            shader.setFloatUniform("maxL", StudioAMaxOklchL)
            shader.setFloatUniform("veilAlpha", StudioAVeilAlpha)
            shader.setFloatUniform("veilCurve", StudioAVeilCurve)
        }
        shader.setFloatUniform("veilLab", veilLab.l, veilLab.a, veilLab.b)
        shader.setFloatUniform("lightMode", if (effectiveLight) 1f else 0f)
        shader.setFloatUniform("fullField", if (fullField) 1f else 0f)

        return FrameworkRenderEffect
            .createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
    }
}

/**
 * Pure Kotlin mirror of the AGSL per-pixel OKLab tone-mapper, used in unit tests to verify
 * contrast, chroma preservation, and light/dark behaviour deterministically on JVM.
 */
internal fun toneMapPixelStudioA(
    pixel: Color,
    sourceColor: Color,
    zoneT: Float,
    bottomT: Float,
    veilMix: Float,
    lightBottom: Boolean,
): Color {
    if (zoneT <= 0.001f) return pixel
    val lab = colorToOkLab(pixel)
    var l = lab.l
    var a = lab.a
    var b = lab.b

    val c = hypot(a, b)
    val boost = 1f + (StudioAVibrance - 1f) * zoneT * (1f - (c / 0.32f).coerceIn(0f, 1f) * 0.35f)
    a *= boost
    b *= boost

    if (!lightBottom) {
        val ceiling = StudioAMaxOklchL + (1f - bottomT) * 0.08f
        val targetL =
            when {
                l > ceiling -> ceiling - 0.02f * (1f - exp(-(l - ceiling) * 3f))
                l < 0.14f && c > 0.05f -> l + (0.15f - l) * 0.45f
                else -> l
            }
        l += (targetL - l) * zoneT
        val chromaKeep = 1f + 0.18f * zoneT * ((pixel.red + pixel.green) * 0.5f).coerceIn(0f, 1f)
        a *= chromaKeep
        b *= chromaKeep
    } else {
        val targetL = if (l < StudioALightTargetL) StudioALightTargetL else l.coerceAtMost(0.95f)
        l += (targetL - l) * zoneT
        val damp = 1f - 0.28f * zoneT
        a *= damp
        b *= damp
    }

    if (veilMix > 0.001f) {
        val veilLab = studioAVeilOkLab(sourceColor, lightBottom)
        l += (veilLab.l - l) * veilMix
        a += (veilLab.a - a) * veilMix
        b += (veilLab.b - b) * veilMix
    }

    return okLabToColorSafe(l, a, b)
}

/**
 * Single-pass AGSL fragment shader (API 33+) executing:
 *  1. sRGB → linear → OKLab conversion
 *  2. Vibrance boost (+30% chroma)
 *  3. Perceptual OKLCH lightness ceiling/floor (no black mud, no crushed blues, no olive yellow)
 *  4. Bottom-up OKLab quasi-flat veil (64% opacity, -0.15 L, 85% chroma from bottom-edge hue)
 *  5. Gamut-safe OKLab → sRGB bisection + Jimenez interleaved gradient micro-dithering
 */
private const val STUDIO_A_OKLCH_AGSL = """
uniform shader content;
uniform float fadeStartY;
uniform float zoneEndY;
uniform float bottomStartY;
uniform float bottomEndY;
uniform float veilY0;
uniform float veilY1;
uniform float vibrance;
uniform float maxL;
uniform float veilAlpha;
uniform float veilCurve;
uniform float3 veilLab;
uniform float lightMode;
uniform float fullField;

float smootherstep(float x) {
    float t = clamp(x, 0.0, 1.0);
    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
}

float srgbToLin(float c) {
    return c <= 0.04045 ? c / 12.92 : pow(max((c + 0.055) / 1.055, 1e-6), 2.4);
}

float linToSrgb(float c) {
    if (c <= 0.0) return 0.0;
    if (c >= 1.0) return 1.0;
    return c <= 0.0031308 ? 12.92 * c : 1.055 * pow(max(c, 1e-6), 1.0 / 2.4) - 0.055;
}

float cbrtSafe(float v) {
    return v <= 0.0 ? -pow(max(-v, 1e-7), 1.0 / 3.0) : pow(max(v, 1e-7), 1.0 / 3.0);
}

float3 rgbToOklab(float3 rgb) {
    float lr = srgbToLin(rgb.r);
    float lg = srgbToLin(rgb.g);
    float lb = srgbToLin(rgb.b);
    float l = cbrtSafe(0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb);
    float m = cbrtSafe(0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb);
    float s = cbrtSafe(0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb);
    return float3(
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
    );
}

float3 oklabToLinRgb(float3 lab) {
    float l1 = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
    float m1 = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
    float s1 = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;
    float l = l1 * l1 * l1;
    float m = m1 * m1 * m1;
    float s = s1 * s1 * s1;
    return float3(
        +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    );
}

bool inGamut(float3 lin) {
    return lin.r >= -0.001 && lin.r <= 1.001 &&
           lin.g >= -0.001 && lin.g <= 1.001 &&
           lin.b >= -0.001 && lin.b <= 1.001;
}

float3 oklabToSrgbSafe(float3 lab) {
    float3 lin = oklabToLinRgb(lab);
    if (!inGamut(lin)) {
        float lo = 0.0;
        float hi = 1.0;
        for (int i = 0; i < 6; i++) {
            float mid = (lo + hi) * 0.5;
            float3 probe = oklabToLinRgb(float3(lab.x, lab.y * mid, lab.z * mid));
            if (inGamut(probe)) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        lin = oklabToLinRgb(float3(lab.x, lab.y * lo, lab.z * lo));
    }
    return float3(linToSrgb(lin.r), linToSrgb(lin.g), linToSrgb(lin.b));
}

half4 main(float2 coord) {
    half4 px = content.eval(coord);
    float alpha = max(float(px.a), 1e-4);
    float3 rgb = clamp(float3(px.rgb) / alpha, 0.0, 1.0);

    float zoneT = fullField > 0.5 ? 1.0 : smootherstep((coord.y - fadeStartY) / max(1.0, zoneEndY - fadeStartY));
    if (zoneT <= 0.001) {
        return half4(half3(rgb), 1.0);
    }

    float bottomT = fullField > 0.5 ? 1.0 : smootherstep((coord.y - bottomStartY) / max(1.0, bottomEndY - bottomStartY));
    float3 lab = rgbToOklab(rgb);

    // 1. Vibrance boost
    float C = length(lab.yz);
    float boost = 1.0 + (vibrance - 1.0) * zoneT * (1.0 - clamp(C / 0.32, 0.0, 1.0) * 0.35);
    lab.yz *= boost;

    // 2. Perceptual lightness control
    if (lightMode < 0.5) {
        float ceiling = maxL + (1.0 - bottomT) * 0.08;
        float targetL = lab.x;
        if (lab.x > ceiling) {
            targetL = ceiling - 0.02 * (1.0 - exp(-(lab.x - ceiling) * 3.0));
        } else if (lab.x < 0.14 && C > 0.05) {
            targetL = lab.x + (0.15 - lab.x) * 0.45;
        }
        lab.x = mix(lab.x, targetL, zoneT);
        float chromaKeep = 1.0 + 0.18 * zoneT * clamp((rgb.r + rgb.g) * 0.5, 0.0, 1.0);
        lab.yz *= chromaKeep;
    } else {
        float targetL = lab.x < 0.87 ? 0.87 : min(lab.x, 0.95);
        lab.x = mix(lab.x, targetL, zoneT);
        lab.yz *= (1.0 - 0.28 * zoneT);
    }

    // 3. Bottom-up quasi-flat OKLab veil
    float veilMix = 0.0;
    if (fullField > 0.5) {
        veilMix = veilAlpha * 0.30;
    } else if (veilAlpha > 0.001 && coord.y > veilY0) {
        float raw = clamp((coord.y - veilY0) / max(1.0, veilY1 - veilY0), 0.0, 1.0);
        float eased = smootherstep(raw);
        if (eased > 0.0) {
            veilMix = veilAlpha * pow(max(eased, 1e-6), veilCurve);
        }
    }
    if (veilMix > 0.001) {
        lab = mix(lab, veilLab, veilMix);
    }

    float3 outRgb = oklabToSrgbSafe(lab);

    // 4. Interleaved gradient noise micro-dithering (~1.5/255) for OLED gradient smoothness
    float n1 = fract(52.9829189 * fract(dot(coord, float2(0.06711056, 0.00583715))));
    float n2 = fract(52.9829189 * fract(dot(coord + float2(17.0, 31.0), float2(0.06711056, 0.00583715))));
    float dither = (n1 - n2) * (1.5 / 255.0) * zoneT;

    return half4(half3(clamp(outRgb + dither, 0.0, 1.0)), 1.0);
}
"""
