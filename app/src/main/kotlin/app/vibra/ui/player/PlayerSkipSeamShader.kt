/*
 * Vibra (2026) — API 33+ curved elastic seam AGSL shader and user preference for Player skip
 * cover transitions.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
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
 * Single-pass curved elastic transition seam shader with localized 7-tap IGN-jittered Gaussian
 * seam blur + fused 5-tap horizontal motion blur (eliminates a second full-screen blur FBO).
 *
 * - Supports both forward (`uDirection >= 0`, right -> left) and backward (`uDirection < 0`,
 *   left -> right) skips in identical viewport coordinates.
 * - On outgoing layers (`uApplyMask = 0.0`): early-outs pixels completely occluded by the opaque
 *   incoming layer above (`dist > halfFeather + 2.0`), cutting outgoing GPU fillrate ~50%.
 * - On incoming layers (`uApplyMask = 1.0`): early-outs transparent pixels behind the seam and
 *   outputs premultiplied `color * mask`.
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
uniform float uMotionBlurRadius;
uniform float uApplyMask;
uniform float uCullOccluded;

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

    if (uApplyMask < 0.5 && dist > halfFeather + 2.0) {
        if (uCullOccluded > 0.5) {
            return half4(0.0, 0.0, 0.0, 0.0);
        }
        return content.eval(clamp(coord, float2(0.0, 0.0), maxCoord));
    }

    float mask = smoothstep(-halfFeather, halfFeather, dist);

    if (uApplyMask > 0.5 && mask <= 0.0005) {
        return half4(0.0, 0.0, 0.0, 0.0);
    }

    float seamWeight = 1.0 - smoothstep(0.0, max(uSeamBlurWidth, 1.0), abs(dist));
    float seamRadius = uSeamBlurRadius * seamWeight;

    half4 result;
    if (seamWeight > 0.005 && seamRadius > 0.5) {
        float localRadius = max(seamRadius, uMotionBlurRadius);
        float ign = fract(52.9829189 * fract(dot(coord, float2(0.06711056, 0.00583715)))) - 0.5;
        float ignCross = fract(52.9829189 * fract(dot(coord + float2(17.0, 31.0), float2(0.06711056, 0.00583715)))) - 0.5;

        float dSeamDy = uBulge * (-dy / (sigma * sigma)) * gauss;
        float2 blurDir = normalize(float2(1.0, clamp(-dSeamDy * 0.45, -0.55, 0.55)));
        float2 orthoDir = float2(-blurDir.y, blurDir.x);

        float stepPx = localRadius / 3.0;
        float4 acc = float4(0.0, 0.0, 0.0, 0.0);
        float wSum = 0.0;

        for (int i = -3; i <= 3; i++) {
            float fi = float(i) + ign * 0.85;
            float t = fi / 3.0;
            float gw = exp(-0.5 * (t * 2.15) * (t * 2.15));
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
    } else if (uMotionBlurRadius > 0.6) {
        float ign = fract(52.9829189 * fract(dot(coord, float2(0.06711056, 0.00583715)))) - 0.5;
        float stepPx = uMotionBlurRadius * 0.5;
        float4 acc = float4(0.0, 0.0, 0.0, 0.0);
        float wSum = 0.0;

        for (int i = -2; i <= 2; i++) {
            float fi = float(i) + ign * 0.75;
            float t = fi * 0.5;
            float gw = exp(-0.5 * (t * 2.0) * (t * 2.0));
            float2 sampleCoord = clamp(
                coord + float2(fi * stepPx, 0.0),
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

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object SkipSeamShaderApi33 {
    fun createShader(): Any = RuntimeShader(CURVED_SEAM_WIPE_AGSL)

    fun buildEffect(
        shader: Any,
        effect: SkipSeamEffect,
        widthPx: Float,
        heightPx: Float,
    ): RenderEffect {
        val runtimeShader = shader as RuntimeShader
        runtimeShader.setFloatUniform("uResolution", widthPx, heightPx)
        runtimeShader.setFloatUniform("uFrac", effect.progress.coerceIn(0f, 1f))
        runtimeShader.setFloatUniform("uDirection", if (effect.direction >= 0) 1f else -1f)
        runtimeShader.setFloatUniform("uTouchY", (effect.touchYFraction * heightPx).coerceIn(0f, heightPx))
        runtimeShader.setFloatUniform("uBulge", effect.bulgePx)
        runtimeShader.setFloatUniform("uCurveSpread", effect.curveSpread.coerceIn(0.12f, 0.65f))
        runtimeShader.setFloatUniform("uFeather", effect.featherPx.coerceAtLeast(1f))
        runtimeShader.setFloatUniform("uSeamBlurWidth", effect.seamBlurWidthPx.coerceAtLeast(1f))
        runtimeShader.setFloatUniform("uSeamBlurRadius", effect.seamBlurRadiusPx.coerceAtLeast(0f))
        runtimeShader.setFloatUniform("uMotionBlurRadius", effect.motionBlurRadiusPx.coerceAtLeast(0f))
        runtimeShader.setFloatUniform("uApplyMask", if (effect.applyMask) 1f else 0f)
        runtimeShader.setFloatUniform("uCullOccluded", if (effect.cullOccludedOutgoing) 1f else 0f)
        return AndroidRenderEffect
            .createRuntimeShaderEffect(runtimeShader, "content")
            .asComposeRenderEffect()
    }
}

/**
 * Bounded pool of pre-compiled [RuntimeShader] instances so mounting Slot 0 / Slot 2 on Frame 0
 * of a skip or swipe never pays SkSL parse/compile cost on the main thread.
 */
internal object SkipSeamShaderPool {
    private const val MAX_POOLED = 4
    private val pool = ArrayDeque<Any>(MAX_POOLED)

    @Synchronized
    fun warmUp(count: Int = 2) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val target = count.coerceIn(0, MAX_POOLED)
        while (pool.size < target) {
            pool.addLast(SkipSeamShaderApi33.createShader())
        }
    }

    @Synchronized
    fun acquire(): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return pool.removeLastOrNull() ?: SkipSeamShaderApi33.createShader()
    }

    @Synchronized
    fun release(shader: Any) {
        if (pool.size < MAX_POOLED) {
            pool.addLast(shader)
        }
    }

    @Synchronized
    fun trim() {
        pool.clear()
    }
}

/**
 * Per-layer reusable AGSL [RuntimeShader] holder backed by [SkipSeamShaderPool].
 * Acquired lazily on first active seam frame (API 33+), bypassed (`null`) at rest, and recycled
 * back into the pool when the layer leaves composition.
 */
@Stable
internal class SkipSeamRenderEffectHolder {
    private var shader: Any? = null

    fun buildEffect(
        effect: SkipSeamEffect,
        widthPx: Float,
        heightPx: Float,
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (widthPx <= 2f || heightPx <= 2f) return null
        val runtimeShader = shader ?: SkipSeamShaderPool.acquire()?.also { shader = it } ?: return null
        return SkipSeamShaderApi33.buildEffect(runtimeShader, effect, widthPx, heightPx)
    }

    fun recycle() {
        val current = shader ?: return
        shader = null
        SkipSeamShaderPool.release(current)
    }
}
