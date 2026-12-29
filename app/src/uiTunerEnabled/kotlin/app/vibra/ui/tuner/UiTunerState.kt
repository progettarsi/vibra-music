/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.tuner

import android.graphics.RenderEffect as FrameworkRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.roundToInt

enum class UiTunerSection(val title: String) {
    AGSL("AGSL"),
    BLUR("Blur"),
    SPRING("Spring"),
    LAYOUT("Layout"),
}

@Stable
class FloatParam(
    val name: String,
    val initial: Float,
    val range: ClosedFloatingPointRange<Float>,
    val step: Float = 0f,
    val section: UiTunerSection = UiTunerSection.LAYOUT,
    val exportComment: String? = null,
) {
    var value by mutableFloatStateOf(initial.coerceIn(range.start, range.endInclusive))

    fun effective(bypass: Boolean): Float = if (bypass) initial else value

    fun setSnapped(raw: Float) {
        val clamped = raw.coerceIn(range.start, range.endInclusive)
        value =
            if (step > 0f) {
                val steps = ((clamped - range.start) / step).roundToInt()
                (range.start + steps * step).coerceIn(range.start, range.endInclusive)
            } else {
                clamped
            }
    }

    fun reset() {
        value = initial.coerceIn(range.start, range.endInclusive)
    }

    val isModified: Boolean get() = value != initial
}

@Stable
class DpParam(
    val name: String,
    val initial: Dp,
    val range: ClosedFloatingPointRange<Float>,
    val section: UiTunerSection = UiTunerSection.LAYOUT,
    val exportComment: String? = null,
) {
    var value by mutableStateOf(initial.value.coerceIn(range.start, range.endInclusive).dp)

    fun effective(bypass: Boolean): Dp = if (bypass) initial else value

    fun reset() {
        value = initial.value.coerceIn(range.start, range.endInclusive).dp
    }

    val isModified: Boolean get() = value != initial
}

@Stable
class IntParam(
    val name: String,
    val initial: Int,
    val range: IntRange,
    val section: UiTunerSection = UiTunerSection.LAYOUT,
) {
    var value by mutableIntStateOf(initial.coerceIn(range.first, range.last))

    fun effective(bypass: Boolean): Int = if (bypass) initial else value

    fun reset() {
        value = initial.coerceIn(range.first, range.last)
    }

    val isModified: Boolean get() = value != initial
}

@Stable
class BoolParam(
    val name: String,
    val initial: Boolean,
    val section: UiTunerSection = UiTunerSection.LAYOUT,
) {
    var value by mutableStateOf(initial)

    fun effective(bypass: Boolean): Boolean = if (bypass) initial else value

    fun reset() {
        value = initial
    }

    val isModified: Boolean get() = value != initial
}

@Stable
class ShaderFloat(
    val uniformName: String,
    val initial: Float,
    val range: ClosedFloatingPointRange<Float>,
    val step: Float = 0f,
    val label: String = uniformName,
) {
    var value by mutableFloatStateOf(initial.coerceIn(range.start, range.endInclusive))

    fun effective(bypass: Boolean): Float = if (bypass) initial else value

    fun setSnapped(raw: Float) {
        val clamped = raw.coerceIn(range.start, range.endInclusive)
        value =
            if (step > 0f) {
                val steps = ((clamped - range.start) / step).roundToInt()
                (range.start + steps * step).coerceIn(range.start, range.endInclusive)
            } else {
                clamped
            }
    }

    fun reset() {
        value = initial.coerceIn(range.start, range.endInclusive)
    }

    val isModified: Boolean get() = value != initial
}

@Stable
class ShaderVec2(
    val uniformName: String,
    val initialX: Float,
    val initialY: Float,
    val xRange: ClosedFloatingPointRange<Float>,
    val yRange: ClosedFloatingPointRange<Float>,
    val label: String = uniformName,
    /**
     * When non-null, writes two scalar float uniforms (`uniformName` and `uniformNameY`) instead
     * of a single `float2` uniform. Useful for shaders declaring `veilY0` / `veilY1` separately.
     */
    val uniformNameY: String? = null,
    /** When false, caller reads x/y directly (e.g. normalized fractions scaled by surface height). */
    val directApply: Boolean = true,
    val exportCommentX: String? = null,
    val exportCommentY: String? = null,
) {
    var x by mutableFloatStateOf(initialX.coerceIn(xRange.start, xRange.endInclusive))
    var y by mutableFloatStateOf(initialY.coerceIn(yRange.start, yRange.endInclusive))

    fun effectiveX(bypass: Boolean): Float = if (bypass) initialX else x

    fun effectiveY(bypass: Boolean): Float = if (bypass) initialY else y

    fun reset() {
        x = initialX.coerceIn(xRange.start, xRange.endInclusive)
        y = initialY.coerceIn(yRange.start, yRange.endInclusive)
    }

    val isModified: Boolean get() = x != initialX || y != initialY
}

@Stable
class ShaderColor(
    val uniformName: String,
    val initialColor: Color,
    val includeAlpha: Boolean = true,
    val label: String = uniformName,
    /** When false, caller reads color directly (e.g. converted into OKLab before uniform upload). */
    val directApply: Boolean = true,
) {
    var color by mutableStateOf(initialColor)

    fun effective(bypass: Boolean): Color = if (bypass) initialColor else color

    fun reset() {
        color = initialColor
    }

    val isModified: Boolean get() = color != initialColor
}

enum class BlurTileMode(val label: String) {
    CLAMP("Clamp"),
    DECAL("Decal"),
    MIRROR("Mirror"),
    REPEAT("Repeat"),
    ;

    @RequiresApi(Build.VERSION_CODES.S)
    fun toFrameworkTileMode(): Shader.TileMode =
        when (this) {
            CLAMP -> Shader.TileMode.CLAMP
            DECAL -> Shader.TileMode.DECAL
            MIRROR -> Shader.TileMode.MIRROR
            REPEAT -> Shader.TileMode.REPEAT
        }

    fun toComposeTileMode(): androidx.compose.ui.graphics.TileMode =
        when (this) {
            CLAMP -> androidx.compose.ui.graphics.TileMode.Clamp
            DECAL -> androidx.compose.ui.graphics.TileMode.Decal
            MIRROR -> androidx.compose.ui.graphics.TileMode.Mirror
            REPEAT -> androidx.compose.ui.graphics.TileMode.Repeated
        }
}

@Stable
class BlurPreset(
    val name: String,
    val initialRadiusDp: Dp,
    val radiusRange: ClosedFloatingPointRange<Float> = 0f..160f,
    val initialAlpha: Float = 1f,
    val initialTintColor: Color = Color.Transparent,
    val initialTileMode: BlurTileMode = BlurTileMode.CLAMP,
    val exportComment: String? = null,
) {
    var radiusDp by mutableStateOf(initialRadiusDp.value.coerceIn(radiusRange.start, radiusRange.endInclusive).dp)
    var alpha by mutableFloatStateOf(initialAlpha.coerceIn(0f, 1f))
    var tintColor by mutableStateOf(initialTintColor)
    var tileMode by mutableStateOf(initialTileMode)

    private var cachedKey: Long = Long.MIN_VALUE
    private var cachedEffect: RenderEffect? = null

    fun effectiveRadiusDp(bypass: Boolean): Dp = if (bypass) initialRadiusDp else radiusDp

    fun effectiveAlpha(bypass: Boolean): Float = if (bypass) initialAlpha else alpha

    fun effectiveTintColor(bypass: Boolean): Color = if (bypass) initialTintColor else tintColor

    fun effectiveTileMode(bypass: Boolean): BlurTileMode = if (bypass) initialTileMode else tileMode

    /**
     * Returns a cached [RenderEffect] blur on API 31+ (quantized to 0.5 px steps to prevent
     * per-frame FBO/object churn), or `null` under API 31 so callers fall back cleanly to alpha/tint scrim.
     */
    fun cachedRenderEffect(
        density: Density,
        bypass: Boolean,
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val rDp = effectiveRadiusDp(bypass)
        val radiusPx = with(density) { rDp.toPx() }
        if (radiusPx <= 0.5f) return null
        val quantizedHalfPx = (radiusPx * 2f).roundToInt()
        val mode = effectiveTileMode(bypass)
        val key = (quantizedHalfPx.toLong() shl 4) or mode.ordinal.toLong()
        if (key == cachedKey) return cachedEffect
        val built = createBlurEffectApi31(quantizedHalfPx / 2f, mode)
        cachedKey = key
        cachedEffect = built
        return built
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun createBlurEffectApi31(
        radiusPx: Float,
        mode: BlurTileMode,
    ): RenderEffect =
        FrameworkRenderEffect
            .createBlurEffect(radiusPx, radiusPx, mode.toFrameworkTileMode())
            .asComposeRenderEffect()

    fun reset() {
        radiusDp = initialRadiusDp.value.coerceIn(radiusRange.start, radiusRange.endInclusive).dp
        alpha = initialAlpha.coerceIn(0f, 1f)
        tintColor = initialTintColor
        tileMode = initialTileMode
    }

    val isModified: Boolean
        get() =
            radiusDp != initialRadiusDp ||
                alpha != initialAlpha ||
                tintColor != initialTintColor ||
                tileMode != initialTileMode
}

@Stable
class SpringParam(
    val name: String,
    val initialDampingRatio: Float,
    val initialStiffness: Float,
    val visibilityThreshold: Float? = null,
    var onReplay: (() -> Unit)? = null,
    val exportComment: String? = null,
) {
    var dampingRatio by mutableFloatStateOf(initialDampingRatio.coerceIn(DampingRange.start, DampingRange.endInclusive))
    var stiffness by mutableFloatStateOf(initialStiffness.coerceIn(StiffnessRange.start, StiffnessRange.endInclusive))

    fun effectiveDampingRatio(bypass: Boolean): Float = if (bypass) initialDampingRatio else dampingRatio

    fun effectiveStiffness(bypass: Boolean): Float = if (bypass) initialStiffness else stiffness

    fun <T> toSpringSpec(
        bypass: Boolean = false,
        threshold: T? = null,
    ): SpringSpec<T> =
        spring(
            dampingRatio = effectiveDampingRatio(bypass),
            stiffness = effectiveStiffness(bypass),
            visibilityThreshold = threshold,
        )

    fun replay() {
        onReplay?.invoke()
    }

    fun reset() {
        dampingRatio = initialDampingRatio.coerceIn(DampingRange.start, DampingRange.endInclusive)
        stiffness = initialStiffness.coerceIn(StiffnessRange.start, StiffnessRange.endInclusive)
    }

    val isModified: Boolean get() = dampingRatio != initialDampingRatio || stiffness != initialStiffness

    companion object {
        val DampingRange: ClosedFloatingPointRange<Float> = 0.2f..1.2f
        val StiffnessRange: ClosedFloatingPointRange<Float> = 50f..2000f
    }
}

@Stable
class UiTunerState(
    val title: String = "UI Tuner",
    val shaderName: String? = null,
    val floatParams: List<FloatParam> = emptyList(),
    val dpParams: List<DpParam> = emptyList(),
    val intParams: List<IntParam> = emptyList(),
    val boolParams: List<BoolParam> = emptyList(),
    val shaderFloats: List<ShaderFloat> = emptyList(),
    val shaderVec2s: List<ShaderVec2> = emptyList(),
    val shaderColors: List<ShaderColor> = emptyList(),
    val blurPresets: List<BlurPreset> = emptyList(),
    val springParams: List<SpringParam> = emptyList(),
) {
    var bypass by mutableStateOf(false)

    private val appliedUniformCache = IdentityHashMap<RuntimeShader, HashMap<String, Long>>()

    val hasAnyModification: Boolean
        get() =
            floatParams.any { it.isModified } ||
                dpParams.any { it.isModified } ||
                intParams.any { it.isModified } ||
                boolParams.any { it.isModified } ||
                shaderFloats.any { it.isModified } ||
                shaderVec2s.any { it.isModified } ||
                shaderColors.any { it.isModified } ||
                blurPresets.any { it.isModified } ||
                springParams.any { it.isModified }

    /**
     * Reads all reactive shader & blur parameters so callers inside `snapshotFlow` or Compose
     * cache keys can react cleanly without allocating.
     */
    fun agslAndBlurFingerprint(): Long {
        var h = if (bypass) 1L else 0L
        shaderFloats.forEach { h = h * 31L + it.effective(bypass).toRawBits().toLong() }
        shaderVec2s.forEach {
            h = h * 31L + it.effectiveX(bypass).toRawBits().toLong()
            h = h * 31L + it.effectiveY(bypass).toRawBits().toLong()
        }
        shaderColors.forEach { h = h * 31L + it.effective(bypass).toArgb().toLong() }
        blurPresets.forEach {
            h = h * 31L + it.effectiveRadiusDp(bypass).value.toRawBits().toLong()
            h = h * 31L + it.effectiveAlpha(bypass).toRawBits().toLong()
            h = h * 31L + it.effectiveTintColor(bypass).toArgb().toLong()
            h = h * 31L + it.effectiveTileMode(bypass).ordinal.toLong()
        }
        boolParams.forEach { h = h * 31L + if (it.effective(bypass)) 1L else 0L }
        return h
    }

    /**
     * Applies only modified AGSL uniforms to an existing [RuntimeShader] instance without
     * recompiling or recreating the shader.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun applyTo(shader: RuntimeShader) {
        val cache = appliedUniformCache.getOrPut(shader) { HashMap() }
        val isBypassed = bypass

        for (param in shaderFloats) {
            val v = param.effective(isBypassed)
            val bits = v.toRawBits().toLong()
            if (cache[param.uniformName] != bits) {
                shader.setFloatUniform(param.uniformName, v)
                cache[param.uniformName] = bits
            }
        }

        for (param in shaderVec2s) {
            if (!param.directApply) continue
            val x = param.effectiveX(isBypassed)
            val y = param.effectiveY(isBypassed)
            val packed = (x.toRawBits().toLong() shl 32) or (y.toRawBits().toLong() and 0xFFFF_FFFFL)
            if (cache[param.uniformName] != packed) {
                val nameY = param.uniformNameY
                if (nameY != null) {
                    shader.setFloatUniform(param.uniformName, x)
                    shader.setFloatUniform(nameY, y)
                } else {
                    shader.setFloatUniform(param.uniformName, x, y)
                }
                cache[param.uniformName] = packed
            }
        }

        for (param in shaderColors) {
            if (!param.directApply) continue
            val c = param.effective(isBypassed)
            val argb = c.toArgb().toLong()
            if (cache[param.uniformName] != argb) {
                if (param.includeAlpha) {
                    shader.setColorUniform(param.uniformName, c.toArgb())
                } else {
                    shader.setFloatUniform(param.uniformName, c.red, c.green, c.blue)
                }
                cache[param.uniformName] = argb
            }
        }
    }

    fun resetSection(section: UiTunerSection) {
        when (section) {
            UiTunerSection.AGSL -> {
                shaderFloats.forEach { it.reset() }
                shaderVec2s.forEach { it.reset() }
                shaderColors.forEach { it.reset() }
            }
            UiTunerSection.BLUR -> {
                blurPresets.forEach { it.reset() }
            }
            UiTunerSection.SPRING -> {
                springParams.forEach { it.reset() }
            }
            UiTunerSection.LAYOUT -> {
                floatParams.forEach { it.reset() }
                dpParams.forEach { it.reset() }
                intParams.forEach { it.reset() }
                boolParams.forEach { it.reset() }
            }
        }
    }

    fun resetAll() {
        bypass = false
        UiTunerSection.entries.forEach(::resetSection)
    }

    /**
     * Generates a ready-to-paste Kotlin snippet split into:
     * 1. Compose / Dp constants
     * 2. `spring<Float>(dampingRatio = ..., stiffness = ...)` specs
     * 3. `setFloatUniform` / `setColorUniform` AGSL calls with exact uniform names
     */
    fun exportKotlinSnippet(): String =
        buildString {
            appendLine("// 1. Compose / Dp constants")
            dpParams.forEach { p ->
                val note = p.exportComment?.let { " // $it" }.orEmpty()
                appendLine("val ${p.name} = ${fmt1(p.effective(bypass).value)}.dp$note")
            }
            floatParams.forEach { p ->
                val note = p.exportComment?.let { " // $it" }.orEmpty()
                appendLine("const val ${p.name} = ${fmt3(p.effective(bypass))}f$note")
            }
            intParams.forEach { p ->
                appendLine("const val ${p.name} = ${p.effective(bypass)}")
            }
            boolParams.forEach { p ->
                appendLine("const val ${p.name} = ${p.effective(bypass)}")
            }
            blurPresets.forEach { b ->
                val note = b.exportComment?.let { " // $it" }.orEmpty()
                appendLine("val ${b.name}Radius = ${fmt1(b.effectiveRadiusDp(bypass).value)}.dp$note")
                appendLine("const val ${b.name}Alpha = ${fmt3(b.effectiveAlpha(bypass))}f")
                val tint = b.effectiveTintColor(bypass)
                if (tint != Color.Transparent) {
                    appendLine("val ${b.name}Tint = Color(0x${String.format(Locale.US, "%08X", tint.toArgb())})")
                }
                val composeTile =
                    when (b.effectiveTileMode(bypass)) {
                        BlurTileMode.CLAMP -> "TileMode.Clamp"
                        BlurTileMode.DECAL -> "TileMode.Decal"
                        BlurTileMode.MIRROR -> "TileMode.Mirror"
                        BlurTileMode.REPEAT -> "TileMode.Repeated"
                    }
                appendLine("val ${b.name}TileMode = $composeTile")
            }

            if (springParams.isNotEmpty()) {
                appendLine()
                appendLine("// 2. Spring specs")
                springParams.forEach { s ->
                    val thresholdPart = s.visibilityThreshold?.let { ", visibilityThreshold = ${fmt3(it)}f" }.orEmpty()
                    val note = s.exportComment?.let { " // $it" }.orEmpty()
                    appendLine(
                        "val ${s.name} = spring<Float>(dampingRatio = ${fmt3(s.effectiveDampingRatio(bypass))}f, " +
                            "stiffness = ${fmt1(s.effectiveStiffness(bypass))}f$thresholdPart)$note",
                    )
                }
            }

            if (shaderFloats.isNotEmpty() || shaderVec2s.isNotEmpty() || shaderColors.isNotEmpty()) {
                appendLine()
                val shaderSuffix = shaderName?.let { " ($it)" }.orEmpty()
                appendLine("// 3. AGSL RuntimeShader uniforms$shaderSuffix")
                shaderFloats.forEach { u ->
                    appendLine("shader.setFloatUniform(\"${u.uniformName}\", ${fmt3(u.effective(bypass))}f)")
                }
                shaderVec2s.forEach { u ->
                    val x = fmt3(u.effectiveX(bypass))
                    val y = fmt3(u.effectiveY(bypass))
                    val nameY = u.uniformNameY
                    if (nameY != null) {
                        val exprX = if (u.directApply) "${x}f" else "surfaceHeight * ${x}f"
                        val exprY = if (u.directApply) "${y}f" else "surfaceHeight * ${y}f"
                        val noteX = u.exportCommentX?.let { " // $it" }.orEmpty()
                        val noteY = u.exportCommentY?.let { " // $it" }.orEmpty()
                        appendLine("shader.setFloatUniform(\"${u.uniformName}\", $exprX)$noteX")
                        appendLine("shader.setFloatUniform(\"$nameY\", $exprY)$noteY")
                    } else {
                        appendLine("shader.setFloatUniform(\"${u.uniformName}\", ${x}f, ${y}f)")
                    }
                }
                shaderColors.forEach { u ->
                    val c = u.effective(bypass)
                    if (!u.directApply) {
                        if (c.alpha <= 0.001f) {
                            appendLine("// ${u.label}: Color.Transparent (default studioAVeilOkLab)")
                        } else {
                            appendLine(
                                "val ${u.uniformName}Tint = Color(0x${String.format(Locale.US, "%08X", c.toArgb())}) " +
                                    "// blended into OKLab float3 uniform \"${u.uniformName}\"",
                            )
                        }
                    } else if (u.includeAlpha) {
                        appendLine("shader.setColorUniform(\"${u.uniformName}\", 0x${String.format(Locale.US, "%08X", c.toArgb())}.toInt())")
                    } else {
                        appendLine(
                            "shader.setFloatUniform(\"${u.uniformName}\", ${fmt3(c.red)}f, ${fmt3(c.green)}f, ${fmt3(c.blue)}f)",
                        )
                    }
                }
            }
        }.trimEnd()

    private fun fmt1(v: Float): String = String.format(Locale.US, "%.1f", v)

    private fun fmt3(v: Float): String = String.format(Locale.US, "%.3f", v)
}

@Composable
fun rememberUiTunerState(
    key: Any = Unit,
    factory: () -> UiTunerState,
): UiTunerState = remember(key) { factory() }
