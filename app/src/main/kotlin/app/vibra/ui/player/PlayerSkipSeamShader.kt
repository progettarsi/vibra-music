/*
 * Vibra (2026) — API 33+ curved elastic seam AGSL shader and user preference for Player skip
 * cover transitions.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.datastore.preferences.core.stringPreferencesKey

/** DataStore preference storing the user's chosen cover skip animation id (`PlayerSkipTransition.id`). */
val PlayerSkipAnimationKey = stringPreferencesKey("vibraPlayerSkipAnimation")

/** User-selectable cover skip animation modes exposed in Appearance -> Player. */
enum class PlayerSkipAnimationMode(
    val transitionId: String,
) {
    ELASTIC_SEAM("elastic_seam_wipe"),
    PARALLAX("parallax"),
    ;

    companion object {
        fun fromStoredValue(raw: String?): PlayerSkipAnimationMode =
            entries.firstOrNull { it.transitionId == raw || it.name.equals(raw, ignoreCase = true) }
                ?: ELASTIC_SEAM
    }
}

/**
 * Curved elastic transition seam shader with localized 11-tap IGN-jittered Gaussian micro-blur
 * along `seamX(y)` and zero geometric distortion of the cover art.
 *
 * - Supports both forward (`uDirection >= 0`, right -> left) and backward (`uDirection < 0`,
 *   left -> right) skips in identical viewport coordinates.
 * - On outgoing layers (`uApplyMask = 0.0`): softens only along `seamX(y)`.
 * - On incoming layers (`uApplyMask = 1.0`): softens along `seamX(y)` and outputs premultiplied
 *   `color * mask` with early-out for transparent pixels.
 */
private const val CURVED_SEAM_WIPE_AGSL = """
uniform shader content;
uniform float2 uResolution;
uniform float uFrac;
uniform float uDirection;
uniform float uTouchY;
uniform float uBulge;
uniform float uCurveSpread;
uniform float uFeather;
uniform float uSeamBlurWidth;
uniform float uSeamBlurRadius;
uniform float uApplyMask;

half4 main(float2 coord) {
    float2 safeRes = max(uResolution, float2(2.0, 2.0));
    float2 maxCoord = safeRes - float2(1.0, 1.0);

    float margin = uFeather * 0.55 + uSeamBlurWidth + abs(uBulge) + 4.0;
    float baseSeamX = uDirection >= 0.0
        ? mix(safeRes.x + margin, -margin, uFrac)
        : mix(-margin, safeRes.x + margin, uFrac);
    float dy = coord.y - uTouchY;
    float sigma = max(uCurveSpread * safeRes.y, 1.0);
    float gauss = exp(-(dy * dy) / (2.0 * sigma * sigma));
    float seamX = baseSeamX + uBulge * gauss;
    float dist = (coord.x - seamX) * (uDirection >= 0.0 ? 1.0 : -1.0);

    float halfFeather = max(uFeather * 0.5, 1.0);
    float mask = smoothstep(-halfFeather, halfFeather, dist);

    if (uApplyMask > 0.5 && mask <= 0.0005) {
        return half4(0.0, 0.0, 0.0, 0.0);
    }

    float seamWeight = 1.0 - smoothstep(0.0, max(uSeamBlurWidth, 1.0), abs(dist));
    float localRadius = uSeamBlurRadius * seamWeight;

    half4 result;
    if (seamWeight > 0.005 && localRadius > 0.5) {
        float ign = fract(52.9829189 * fract(dot(coord, float2(0.06711056, 0.00583715)))) - 0.5;
        float ignCross = fract(52.9829189 * fract(dot(coord + float2(17.0, 31.0), float2(0.06711056, 0.00583715)))) - 0.5;

        float dSeamDy = uBulge * (-dy / (sigma * sigma)) * gauss;
        float2 blurDir = normalize(float2(1.0, clamp(-dSeamDy * 0.45, -0.55, 0.55)));
        float2 orthoDir = float2(-blurDir.y, blurDir.x);

        float stepPx = localRadius / 5.0;
        float4 acc = float4(0.0, 0.0, 0.0, 0.0);
        float wSum = 0.0;

        for (int i = -5; i <= 5; i++) {
            float fi = float(i) + ign * 0.85;
            float t = fi / 5.0;
            float gw = exp(-0.5 * (t * 2.2) * (t * 2.2));
            float crossOffset = (ignCross * 0.42 * localRadius) * (1.0 - abs(t) * 0.5);
            float2 sampleCoord = clamp(
                coord + blurDir * (fi * stepPx) + orthoDir * crossOffset,
                float2(0.0, 0.0),
                maxCoord
            );
            acc += float4(content.eval(sampleCoord)) * gw;
            wSum += gw;
        }
        result = half4(acc / max(wSum, 0.0001));
    } else {
        result = content.eval(clamp(coord, float2(0.0, 0.0), maxCoord));
    }

    if (uApplyMask > 0.5) {
        return half4(result.rgb * half(mask), result.a * half(mask));
    }
    return result;
}
"""

/**
 * Per-layer reusable AGSL [RuntimeShader] holder for [SkipSeamEffect].
 * Compiled lazily once on first active seam frame (API 33+) and bypassed (`null`) at rest.
 */
@Stable
internal class SkipSeamRenderEffectHolder {
    private var shader: RuntimeShader? = null

    fun buildEffect(
        effect: SkipSeamEffect,
        widthPx: Float,
        heightPx: Float,
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (widthPx <= 2f || heightPx <= 2f) return null
        val runtimeShader = shader ?: RuntimeShader(CURVED_SEAM_WIPE_AGSL).also { shader = it }
        runtimeShader.setFloatUniform("uResolution", widthPx, heightPx)
        runtimeShader.setFloatUniform("uFrac", effect.progress.coerceIn(0f, 1f))
        runtimeShader.setFloatUniform("uDirection", if (effect.direction >= 0) 1f else -1f)
        runtimeShader.setFloatUniform("uTouchY", (effect.touchYFraction * heightPx).coerceIn(0f, heightPx))
        runtimeShader.setFloatUniform("uBulge", effect.bulgePx)
        runtimeShader.setFloatUniform("uCurveSpread", effect.curveSpread.coerceIn(0.12f, 0.65f))
        runtimeShader.setFloatUniform("uFeather", effect.featherPx.coerceAtLeast(1f))
        runtimeShader.setFloatUniform("uSeamBlurWidth", effect.seamBlurWidthPx.coerceAtLeast(1f))
        runtimeShader.setFloatUniform("uSeamBlurRadius", effect.seamBlurRadiusPx.coerceAtLeast(0f))
        runtimeShader.setFloatUniform("uApplyMask", if (effect.applyMask) 1f else 0f)
        return AndroidRenderEffect
            .createRuntimeShaderEffect(runtimeShader, "content")
            .asComposeRenderEffect()
    }
}
