/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.tuner

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.SpringSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.LiquidSheetState
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.player.BackdropBlur
import app.vibra.ui.player.OkLab
import app.vibra.ui.player.PlayerScrimGrainAlpha
import app.vibra.ui.player.StudioAMaxOklchL
import app.vibra.ui.player.StudioAVeilAlpha
import app.vibra.ui.player.StudioAVeilCurve
import app.vibra.ui.player.StudioAVeilEndFraction
import app.vibra.ui.player.StudioAVeilStartFraction
import app.vibra.ui.player.StudioAVibrance
import app.vibra.ui.player.colorToOkLab
import app.vibra.ui.theme.VibraDimens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

/**
 * Strongly-typed parameter handle for VibraPlayer + `OklchBackdropTone.kt` (`STUDIO_A_OKLCH_AGSL`).
 * Compiled strictly in `debug` and `uiFast` builds; `release` uses zero-overhead inline stubs.
 */
@Stable
class PlayerTunerParams(
    val state: UiTunerState,
    val vibrance: ShaderFloat,
    val maxL: ShaderFloat,
    val veilAlpha: ShaderFloat,
    val veilCurve: ShaderFloat,
    val veilBounds: ShaderVec2,
    val veilTint: ShaderColor,
    val backdropBlur: BlurPreset,
    val expandSpring: SpringParam,
    val scrimGrainAlpha: FloatParam,
    val coverCornerDp: DpParam,
    val controlsPaddingDp: DpParam,
    val forceLightBottom: BoolParam,
) {
    val bypass: Boolean get() = state.bypass
}

internal fun createPlayerTunerParams(
    onReplay: (() -> Unit)? = null,
    includePreviewOnlyLayout: Boolean = false,
): PlayerTunerParams {
    val vibrance = ShaderFloat("vibrance", StudioAVibrance, 0.80f..2.00f, step = 0.01f)
    val maxL = ShaderFloat("maxL", StudioAMaxOklchL, 0.12f..0.55f, step = 0.005f)
    val veilAlpha = ShaderFloat("veilAlpha", StudioAVeilAlpha, 0.00f..1.00f, step = 0.01f)
    val veilCurve = ShaderFloat("veilCurve", StudioAVeilCurve, 0.30f..2.50f, step = 0.01f)
    val veilBounds =
        ShaderVec2(
            uniformName = "veilY0",
            initialX = StudioAVeilStartFraction,
            initialY = StudioAVeilEndFraction,
            xRange = 0.15f..0.75f,
            yRange = 0.45f..1.00f,
            label = "veilY0 / veilY1 (norm)",
            uniformNameY = "veilY1",
            directApply = false,
            exportCommentX = "StudioAVeilStartFraction",
            exportCommentY = "StudioAVeilEndFraction",
        )
    val veilTint =
        ShaderColor(
            uniformName = "veilLab",
            initialColor = Color.Transparent,
            includeAlpha = true,
            label = "veilLab tint",
            directApply = false,
        )
    val backdropBlur =
        BlurPreset(
            name = "BackdropBlur",
            initialRadiusDp = BackdropBlur,
            radiusRange = 0f..160f,
            initialAlpha = 1f,
            initialTintColor = Color.Transparent,
            initialTileMode = BlurTileMode.CLAMP,
            exportComment = "BackdropBlur",
        )
    val expandSpring =
        SpringParam(
            name = "PlayerExpandSpring",
            initialDampingRatio = 1.0f,
            initialStiffness = 300f,
            onReplay = onReplay,
            exportComment = "Liquid.container()",
        )
    val scrimGrainAlpha =
        FloatParam(
            name = "PlayerScrimGrainAlpha",
            initial = PlayerScrimGrainAlpha,
            range = 0.00f..0.12f,
            step = 0.002f,
            exportComment = "PlayerScrimGrainAlpha",
        )
    val coverCornerDp =
        DpParam(
            name = "PlayerCoverCorner",
            initial = 20.dp,
            range = 0f..40f,
        )
    val controlsPaddingDp =
        DpParam(
            name = "PlayerControlsPaddingH",
            initial = VibraDimens.Gutter,
            range = 8f..40f,
            exportComment = "VibraDimens.Gutter",
        )
    val forceLightBottom =
        BoolParam(
            name = "ForceLightBottomTone",
            initial = false,
        )

    val dpParams =
        if (includePreviewOnlyLayout) {
            listOf(coverCornerDp, controlsPaddingDp)
        } else {
            listOf(controlsPaddingDp)
        }

    val state =
        UiTunerState(
            title = "VibraPlayer · OKLCH",
            shaderName = "STUDIO_A_OKLCH_AGSL",
            floatParams = listOf(scrimGrainAlpha),
            dpParams = dpParams,
            boolParams = listOf(forceLightBottom),
            shaderFloats = listOf(vibrance, maxL, veilAlpha, veilCurve),
            shaderVec2s = listOf(veilBounds),
            shaderColors = listOf(veilTint),
            blurPresets = listOf(backdropBlur),
            springParams = listOf(expandSpring),
        )

    return PlayerTunerParams(
        state = state,
        vibrance = vibrance,
        maxL = maxL,
        veilAlpha = veilAlpha,
        veilCurve = veilCurve,
        veilBounds = veilBounds,
        veilTint = veilTint,
        backdropBlur = backdropBlur,
        expandSpring = expandSpring,
        scrimGrainAlpha = scrimGrainAlpha,
        coverCornerDp = coverCornerDp,
        controlsPaddingDp = controlsPaddingDp,
        forceLightBottom = forceLightBottom,
    )
}

/**
 * Bridge consumed by `OklchBackdropTone.kt`, `CoverStage.kt`, `LiveBackdrop.kt`, and `VibraPlayer.kt`.
 * In `release` builds, replaced at compile time by a zero-allocation no-op stub.
 */
object PlayerUiTunerBridge {
    private var active by mutableStateOf<PlayerTunerParams?>(null)

    fun attach(params: PlayerTunerParams) {
        active = params
    }

    fun detach(params: PlayerTunerParams) {
        if (active === params) active = null
    }

    fun fingerprint(): Long = active?.state?.agslAndBlurFingerprint() ?: 0L

    fun backdropBlurDp(default: Dp): Dp {
        val p = active ?: return default
        return p.backdropBlur.effectiveRadiusDp(p.bypass)
    }

    fun backdropBlurAlpha(default: Float): Float {
        val p = active ?: return default
        return p.backdropBlur.effectiveAlpha(p.bypass)
    }

    fun backdropBlurTint(default: Color): Color {
        val p = active ?: return default
        return p.backdropBlur.effectiveTintColor(p.bypass)
    }

    fun backdropBlurTileMode(default: TileMode): TileMode {
        val p = active ?: return default
        return p.backdropBlur.effectiveTileMode(p.bypass).toComposeTileMode()
    }

    fun effectiveControlsPaddingH(default: Dp): Dp {
        val p = active ?: return default
        return p.controlsPaddingDp.effective(p.bypass)
    }

    fun effectiveLightBottom(default: Boolean): Boolean {
        val p = active ?: return default
        return if (p.forceLightBottom.effective(p.bypass)) true else default
    }

    fun effectiveVeilStartFraction(default: Float): Float {
        val p = active ?: return default
        return p.veilBounds.effectiveX(p.bypass)
    }

    fun effectiveVeilEndFraction(default: Float): Float {
        val p = active ?: return default
        return p.veilBounds.effectiveY(p.bypass)
    }

    internal fun effectiveVeilLab(defaultLab: OkLab): OkLab {
        val p = active ?: return defaultLab
        val tint = p.veilTint.effective(p.bypass)
        if (tint.alpha <= 0.001f) return defaultLab
        val tintLab = colorToOkLab(tint)
        val t = tint.alpha.coerceIn(0f, 1f)
        return OkLab(
            l = defaultLab.l + (tintLab.l - defaultLab.l) * t,
            a = defaultLab.a + (tintLab.a - defaultLab.a) * t,
            b = defaultLab.b + (tintLab.b - defaultLab.b) * t,
        )
    }

    fun effectiveScrimGrainAlpha(default: Float): Float {
        val p = active ?: return default
        return p.scrimGrainAlpha.effective(p.bypass)
    }

    fun effectiveExpandSpring(default: SpringSpec<Float>): SpringSpec<Float> {
        val p = active ?: return default
        return p.expandSpring.toSpringSpec(bypass = p.bypass)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun applyStudioAUniforms(shader: RuntimeShader): Boolean {
        val p = active ?: return false
        p.state.applyTo(shader)
        return true
    }
}

/**
 * Mounts the live [UiTunerOverlay] inside `VibraPlayerSheet` (debug & uiFast builds only).
 * Throttles backdrop re-bakes via `conflate()` + `delay(66L)` (~15 fps live drag updates)
 * while guaranteeing the final value on slider release is always applied.
 */
@Composable
fun VibraPlayerTunerOverlayHost(
    sheet: LiquidSheetState,
    isPlayerVisible: Boolean,
    onRequestRebake: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!isPlayerVisible) return
    val reducedMotion = rememberReducedMotion()
    val params =
        remember(sheet) {
            createPlayerTunerParams(
                onReplay = { sheet.replayExpandFrom(0.08f) },
                includePreviewOnlyLayout = false,
            )
        }

    DisposableEffect(sheet, params, reducedMotion) {
        PlayerUiTunerBridge.attach(params)
        sheet.specOverride = {
            if (reducedMotion) null else params.expandSpring.toSpringSpec(bypass = params.bypass)
        }
        onDispose {
            sheet.specOverride = null
            PlayerUiTunerBridge.detach(params)
        }
    }

    LaunchedEffect(params) {
        snapshotFlow { params.state.agslAndBlurFingerprint() }
            .distinctUntilChanged()
            .drop(1)
            .conflate()
            .collect {
                onRequestRebake()
                delay(66L)
            }
    }

    Box(modifier = modifier.fillMaxSize()) {
        UiTunerOverlay(state = params.state)
    }
}
