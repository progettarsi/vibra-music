/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath

private val MorphBoundsCache = LruCache<Morph, FloatArray>(32)

private val ReusableMorphMatrix =
    object : ThreadLocal<Matrix>() {
        override fun initialValue(): Matrix = Matrix()
    }

private fun floatBits(value: Float): Int = if (value == 0f) 0 else value.toBits()

/**
 * A [Shape] that is a snapshot of a [Morph] between two polygons at either a fixed progress or
 * dynamic [progressProvider], rotated by [rotationDegrees] around its centre. Bounds are cached
 * once per [Morph] and the transform matrix is reused per thread to avoid per-frame allocations.
 *
 * Fixed-progress instances implement value-based [equals]/[hashCode] so Compose's `OutlineResolver`
 * skips redundant `Path` creation and CPU `SWPathRenderer` uploads when endpoints stay constant.
 * Lambda-backed instances use reference equality (`this === other`) so callers like
 * `shapeTracingLoader` can read live progress without caching stale values.
 */
class LiquidMorphShape private constructor(
    private val morph: Morph,
    private val fixedProgress: Float?,
    private val progressProvider: (() -> Float)?,
    private val rotationDegrees: Float,
) : Shape {
    constructor(
        morph: Morph,
        progressProvider: () -> Float,
        rotationDegrees: Float = 0f,
    ) : this(
        morph = morph,
        fixedProgress = null,
        progressProvider = progressProvider,
        rotationDegrees = rotationDegrees,
    )

    constructor(
        morph: Morph,
        progress: Float,
        rotationDegrees: Float = 0f,
    ) : this(
        morph = morph,
        fixedProgress = progress,
        progressProvider = null,
        rotationDegrees = rotationDegrees,
    )

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val currentProgress = fixedProgress ?: progressProvider!!.invoke()
        val path = morph.toPath(currentProgress).asComposePath()
        val bounds = MorphBoundsCache.get(morph) ?: morph.calculateBounds().also { MorphBoundsCache.put(morph, it) }
        val boundsWidth = (bounds[2] - bounds[0]).coerceAtLeast(1e-3f)
        val boundsHeight = (bounds[3] - bounds[1]).coerceAtLeast(1e-3f)
        val matrix =
            ReusableMorphMatrix.get()!!.apply {
                reset()
                // Applied in reverse order: normalise → scale to size → rotate about centre.
                translate(size.width / 2f, size.height / 2f)
                if (rotationDegrees != 0f) rotateZ(rotationDegrees)
                translate(-size.width / 2f, -size.height / 2f)
                scale(size.width / boundsWidth, size.height / boundsHeight)
                translate(-bounds[0], -bounds[1])
            }
        path.transform(matrix)
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        val progress = fixedProgress ?: return false
        if (other !is LiquidMorphShape) return false
        val otherProgress = other.fixedProgress ?: return false
        return morph == other.morph &&
            floatBits(progress) == floatBits(otherProgress) &&
            floatBits(rotationDegrees) == floatBits(other.rotationDegrees)
    }

    override fun hashCode(): Int {
        val progress = fixedProgress ?: return super.hashCode()
        var result = morph.hashCode()
        result = 31 * result + floatBits(progress)
        result = 31 * result + floatBits(rotationDegrees)
        return result
    }
}

/**
 * Remembers a shape that morphs to [target] with a spatial spring whenever it changes.
 * Interrupting mid-morph starts from the current outline, so rapid toggles never jump.
 */
@Composable
fun rememberLiquidMorphShape(
    target: RoundedPolygon,
    rotationDegrees: Float = 0f,
    speed: LiquidSpeed = LiquidSpeed.Default,
): Shape {
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val progress = remember { Animatable(1f) }
    val spec = Liquid.spatial<Float>(speed)

    LaunchedEffect(target) {
        if (target !== to) {
            // Re-base the morph on the shape we are leaving so the animation is continuous.
            from = to
            to = target
            progress.snapTo(0f)
            progress.animateTo(1f, spec)
        }
    }
    val morph = remember(from, to) { Morph(from, to) }
    return remember(morph, progress, rotationDegrees) {
        LiquidMorphShape(
            morph = morph,
            progressProvider = { progress.value },
            rotationDegrees = rotationDegrees,
        )
    }
}
