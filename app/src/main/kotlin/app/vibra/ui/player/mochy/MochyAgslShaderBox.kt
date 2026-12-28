/*
 * Vibra (2026) — Sandboxed API 33+ AGSL RuntimeShader renderer for Mochy DSL shader blocks.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player.mochy

import android.graphics.Paint as AndroidPaint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import app.vibra.modules.mochy.skin.MochyAgslValidator
import app.vibra.modules.mochy.skin.MochyBlock
import app.vibra.modules.mochy.skin.MochySkinBundleStore
import app.vibra.ui.components.vibraDamageBoundary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val LAYOUT_COLOR_UNIFORM_REGEX =
    Regex("""layout\s*\(\s*color\s*\)\s+uniform\s+(?:float[34]|half[34]|vec[34])\s+([a-zA-Z_][a-zA-Z0-9_]*)\s*;""")

private data class CompiledMochyShader(
    val valid: MochyAgslValidator.ValidationResult.Valid,
    val uniformList: List<MochyAgslValidator.UniformSpec>,
    val colorUniformNames: Set<String>,
    val runtimeShader: Any?, // android.graphics.RuntimeShader on API 33+
)

/**
 * Renders a sandboxed Mochy `.agsl` shader block at 120 Hz on Android 13+ (API 33+) with:
 * - Off-Main-Thread file read + [MochyAgslValidator] static verification.
 * - Single `RuntimeShader` compilation cached per `(bundleDirPath, shaderPath)` inside `runCatching`.
 * - Direct zero-alloc `drawIntoCanvas` + pre-allocated `android.graphics.Paint` binding so HWUI
 *   re-snapshots mutated uniform bytes on every animated frame (bypassing `ShaderBrush` caching).
 * - Strict static & idle gating (0 redraws on static dot grids, paused audio visualizers, or idle).
 * - Isolated repaint boundary via [vibraDamageBoundary].
 */
@Composable
internal fun MochyAgslShaderBox(
    block: MochyBlock.ShaderBlock,
    bundleDirPath: String?,
    clock: MochySkinClock,
    scrubState: MochyScrubState,
    lyricClock: MochyLyricClock,
    isPlaying: Boolean,
    scaleFactor: Float,
    accentColor: Color,
    backgroundColor: Color,
    cornerDp: Dp,
    modifier: Modifier = Modifier,
    lyricsSyncOffsetMs: Int = 0,
) {
    val effectiveDensity = LocalDensity.current.density * scaleFactor
    val fallbackColor = Color(block.fallbackColorArgb)
    val shape = remember(cornerDp) { RoundedCornerShape(cornerDp) }
    val bandsBuffer = remember { FloatArray(4) }
    val nativePaint = remember { AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG) }
    val isPlayingState = rememberUpdatedState(isPlaying)
    val dotsModeVal = block.uniforms["dotsMode"]
    val isStaticDotsShader = dotsModeVal != null && dotsModeVal in 0.5f..1.5f

    var compiled by remember(bundleDirPath, block.shaderPath) {
        mutableStateOf<CompiledMochyShader?>(null)
    }

    LaunchedEffect(bundleDirPath, block.shaderPath) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || bundleDirPath.isNullOrBlank()) {
            compiled = null
            return@LaunchedEffect
        }
        val validated =
            withContext(Dispatchers.IO) {
                val file = MochySkinBundleStore.resolveAssetFile(File(bundleDirPath), block.shaderPath) ?: return@withContext null
                val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@withContext null
                MochyAgslValidator.validate(raw) as? MochyAgslValidator.ValidationResult.Valid
            }
        if (validated == null) {
            compiled = null
            return@LaunchedEffect
        }
        val shaderObj =
            runCatching {
                RuntimeShader(validated.sanitizedSource)
            }.getOrNull()
        compiled =
            if (shaderObj != null) {
                val colorUniforms =
                    LAYOUT_COLOR_UNIFORM_REGEX
                        .findAll(validated.sanitizedSource)
                        .map { it.groupValues[1] }
                        .toHashSet()
                CompiledMochyShader(
                    valid = validated,
                    uniformList = validated.uniforms.values.toList(),
                    colorUniformNames = colorUniforms,
                    runtimeShader = shaderObj,
                )
            } else {
                null
            }
    }

    val activeCompiled = compiled
    val isProgressFallback =
        activeCompiled == null &&
            (block.shaderPath.contains("progress", ignoreCase = true) || "metalMode" in block.uniforms)

    Box(
        modifier =
            modifier
                .vibraDamageBoundary()
                .then(if (cornerDp.value > 0f) Modifier.clip(shape) else Modifier)
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@drawBehind

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        activeCompiled != null &&
                        activeCompiled.runtimeShader is RuntimeShader
                    ) {
                        val shader = activeCompiled.runtimeShader
                        val valid = activeCompiled.valid
                        val uniformList = activeCompiled.uniformList
                        val playingNow = isPlayingState.value

                        // Static dot grids never subscribe to high-frequency clock states (0 redraws).
                        val env = if (!isStaticDotsShader && valid.usesAudio) clock.audioEnvelopeState.floatValue else 0f
                        val playingFloat = if (playingNow) 1f else env

                        // Audio-only shaders do not subscribe to timeSec while paused & settled,
                        // preventing full-screen dots-bg redraws during paused progress scrubbing.
                        val readTime =
                            !isStaticDotsShader &&
                                valid.usesTime &&
                                (!valid.usesAudio || valid.usesProgress || playingNow || env > 0.001f)
                        val timeSec = if (readTime) clock.timeSecState.floatValue else 0f

                        val bands =
                            if (!isStaticDotsShader && valid.usesAudio) {
                                sampleProceduralAudioBandsInto(timeSec, env, bandsBuffer)
                                bandsBuffer
                            } else {
                                null
                            }

                        val needsPos = valid.usesProgress || valid.usesPosition || valid.usesLyrics
                        val smoothPosMs = if (needsPos) scrubState.displayPositionMsSmooth(clock, playingNow) else 0L
                        val lyricsPosMs = if (valid.usesLyrics) (smoothPosMs + lyricsSyncOffsetMs).coerceAtLeast(0L) else 0L
                        val durationMs = if (needsPos) scrubState.durationMsState.longValue else 0L
                        val progress = if (valid.usesProgress) scrubState.displayFractionSmooth(clock, playingNow) else 0f
                        val lineIdx = if (valid.usesLyrics) lyricClock.lineIndex(lyricsPosMs) else -1
                        val lineProg = if (valid.usesLyrics) lyricClock.lineProgress(lyricsPosMs) else 0f
                        val wordProg = if (valid.usesLyrics) lyricClock.wordProgress(lyricsPosMs) else 0f
                        val singingFloat = if (valid.usesLyrics && lyricClock.isSinging(lyricsPosMs)) 1f else 0f

                        val ok =
                            runCatching {
                                val seekingFloat = if (scrubState.isScrubbingState.value) 1f else 0f
                                for (i in uniformList.indices) {
                                    bindUniformSafe(
                                        shader = shader,
                                        spec = uniformList[i],
                                        widthPx = w,
                                        heightPx = h,
                                        timeSec = timeSec,
                                        playingFloat = playingFloat,
                                        seekingFloat = seekingFloat,
                                        progress = progress,
                                        positionSec = smoothPosMs / 1000f,
                                        durationSec = durationMs / 1000f,
                                        lineIdx = lineIdx.toFloat(),
                                        lineCount = lyricClock.lines.size.toFloat(),
                                        lineProgress = lineProg,
                                        wordProgress = wordProg,
                                        singingFloat = singingFloat,
                                        density = effectiveDensity,
                                        bands = bands,
                                        accentColor = accentColor,
                                        backgroundColor = backgroundColor,
                                        blockUniforms = block.uniforms,
                                        blockColorUniforms = block.colorUniforms,
                                        isColorUniform = uniformList[i].name in activeCompiled.colorUniformNames,
                                    )
                                }
                                drawIntoCanvas { canvas ->
                                    // Direct native Paint.setShader forces RuntimeShader.getNativeInstance()
                                    // so HWUI records the updated uniform snapshot on every frame.
                                    nativePaint.shader = shader
                                    canvas.nativeCanvas.drawRect(0f, 0f, w, h, nativePaint)
                                }
                                true
                            }.getOrDefault(false)
                        if (ok) return@drawBehind
                    }

                    // Clean fallback: pre-API 33, rejected shader, or runtime failure.
                    if (fallbackColor.alpha > 0.004f) {
                        drawRect(color = fallbackColor)
                    }
                    if (isProgressFallback) {
                        val frac = scrubState.displayFractionSmooth(clock, isPlayingState.value).coerceIn(0f, 1f)
                        val fillW = (w * frac).coerceAtLeast(0f)
                        if (fillW > 0.5f) {
                            val r = h * 0.5f
                            drawRoundRect(
                                color = Color(0xFFB8B8B8),
                                topLeft = Offset.Zero,
                                size = Size(fillW, h),
                                cornerRadius = CornerRadius(r, r),
                            )
                        }
                    }
                },
    )
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun bindUniformSafe(
    shader: RuntimeShader,
    spec: MochyAgslValidator.UniformSpec,
    widthPx: Float,
    heightPx: Float,
    timeSec: Float,
    playingFloat: Float,
    seekingFloat: Float,
    progress: Float,
    positionSec: Float,
    durationSec: Float,
    lineIdx: Float,
    lineCount: Float,
    lineProgress: Float,
    wordProgress: Float,
    singingFloat: Float,
    density: Float,
    bands: FloatArray?,
    accentColor: Color,
    backgroundColor: Color,
    blockUniforms: Map<String, Float>,
    blockColorUniforms: Map<String, Long>,
    isColorUniform: Boolean,
) {
    val name = spec.name
    if (spec.kind == MochyAgslValidator.UniformKind.INT) {
        val v = blockUniforms[name]?.toInt() ?: 0
        when (spec.arity) {
            1 -> shader.setIntUniform(name, v)
            2 -> shader.setIntUniform(name, v, 0)
            3 -> shader.setIntUniform(name, v, 0, 0)
            4 -> shader.setIntUniform(name, v, 0, 0, 0)
        }
        return
    }

    when (spec.arity) {
        1 -> {
            val value: Float =
                blockUniforms[name]
                    ?: when (name) {
                        "time" -> timeSec
                        "playing" -> playingFloat
                        "seeking" -> seekingFloat
                        "progress" -> progress
                        "density" -> density
                        "level" -> bands?.get(0) ?: 0f
                        "bass" -> bands?.get(1) ?: 0f
                        "mid" -> bands?.get(2) ?: 0f
                        "treble" -> bands?.get(3) ?: 0f
                        "position" -> positionSec
                        "duration" -> durationSec
                        "line" -> lineIdx
                        "lineCount" -> lineCount
                        "lineProgress" -> lineProgress
                        "wordProgress" -> wordProgress
                        "singing" -> singingFloat
                        else -> 0f
                    }
            shader.setFloatUniform(name, if (value.isFinite()) value else 0f)
        }
        2 -> {
            when (name) {
                "size", "resolution" -> shader.setFloatUniform(name, widthPx, heightPx)
                else -> shader.setFloatUniform(name, blockUniforms[name] ?: 0f, 0f)
            }
        }
        3 -> {
            val col =
                blockColorUniforms[name]?.let { Color(it) }
                    ?: when (name) {
                        "accent", "color", "cover", "played", "glow" -> accentColor
                        "bg", "background", "remaining" -> backgroundColor
                        else -> null
                    }
            if (col != null) {
                if (isColorUniform) {
                    shader.setColorUniform(name, col.toArgb())
                } else {
                    shader.setFloatUniform(name, col.red, col.green, col.blue)
                }
            } else if (isColorUniform) {
                shader.setColorUniform(name, android.graphics.Color.BLACK)
            } else {
                shader.setFloatUniform(name, 0f, 0f, 0f)
            }
        }
        4 -> {
            val col =
                blockColorUniforms[name]?.let { Color(it) }
                    ?: when (name) {
                        "accent", "color", "cover", "played", "glow" -> accentColor
                        "bg", "background", "remaining" -> backgroundColor
                        else -> null
                    }
            if (col != null) {
                if (isColorUniform) {
                    shader.setColorUniform(name, col.toArgb())
                } else {
                    shader.setFloatUniform(name, col.red, col.green, col.blue, col.alpha)
                }
            } else if (isColorUniform) {
                shader.setColorUniform(name, android.graphics.Color.BLACK)
            } else {
                shader.setFloatUniform(name, 0f, 0f, 0f, 1f)
            }
        }
    }
}
