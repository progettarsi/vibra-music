/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * In-window modal entry rendered inside MainActivity's root Box (same Android Window, zIndex = 4f),
 * so Haze 2.0.1 blur(14.dp) + 45% black scrim + VibraMotion.dialog interruptible spring
 * work deterministically over both app pages and the full player without cross-window glitches.
 */
@Immutable
data class VibraModalEntry(
    val id: Any,
    val dismissOnOutsideTap: Boolean = true,
    val dismissOnBack: Boolean = true,
    val alignment: Alignment = Alignment.Center,
    val onDismiss: () -> Unit,
    val content: @Composable BoxScope.(dismiss: () -> Unit) -> Unit,
)

@Stable
class VibraModalHostState {
    internal val entries = mutableStateListOf<VibraModalEntry>()
    val isVisible: Boolean get() = entries.isNotEmpty()
    internal var isAnimatingOut by mutableStateOf(false)
    val isActiveOrAnimating: Boolean get() = isVisible || isAnimatingOut

    fun show(entry: VibraModalEntry) {
        val idx = entries.indexOfFirst { it.id == entry.id }
        if (idx >= 0) entries[idx] = entry else entries.add(entry)
    }

    fun dismiss(id: Any) {
        entries.removeAll { it.id == id }
    }
}

val LocalVibraModalHost = staticCompositionLocalOf<VibraModalHostState?> { null }

@Composable
fun rememberVibraModalHostState(): VibraModalHostState = remember { VibraModalHostState() }

@Composable
fun VibraModalHost(
    state: VibraModalHostState,
    modifier: Modifier = Modifier,
) {
    val top = state.entries.lastOrNull()
    var renderedEntry by remember { mutableStateOf<VibraModalEntry?>(null) }
    var targetVisible by remember { mutableStateOf(false) }

    if (top != null) {
        renderedEntry = top
        targetVisible = true
    } else if (renderedEntry != null) {
        targetVisible = false
    }

    val entry = renderedEntry ?: return
    val reducedMotion = rememberReducedMotion()
    val progress = remember { Animatable(0f) }
    val spec = VibraMotion.dialogSpec<Float>(reducedMotion)

    LaunchedEffect(targetVisible, entry.id) {
        if (targetVisible) {
            state.isAnimatingOut = false
            progress.animateTo(1f, spec)
        } else {
            state.isAnimatingOut = true
            progress.animateTo(0f, spec)
            if (!targetVisible && state.entries.isEmpty()) {
                renderedEntry = null
                state.isAnimatingOut = false
            }
        }
    }

    val hazeState = LocalVibraHazeState.current
    val realBlur = rememberRealBlurEnabled() && hazeState != null
    val scrimBlurMod =
        if (realBlur && hazeState != null) {
            val scrimStyle =
                remember {
                    HazeBlurStyle {
                        blurEnabled(true)
                        blurRadius(VibraBlurTokens.OverlayScrimBlur)
                        noiseFactor(0f)
                        backgroundColor(VibraNoir.Back)
                    }
                }
            Modifier.hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = scrimStyle,
                performanceMode = HazePerformanceMode.Performance,
            )
        } else {
            Modifier
        }

    BackHandler(enabled = targetVisible && entry.dismissOnBack) {
        entry.onDismiss()
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(4f),
    ) {
        // Blurred + 45% black scrim driven by the same VibraMotion.dialog progress
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = progress.value }
                    .then(scrimBlurMod)
                    .background(VibraNoir.Scrim)
                    .pointerInput(entry.id, entry.dismissOnOutsideTap) {
                        detectTapGestures {
                            if (entry.dismissOnOutsideTap) entry.onDismiss()
                        }
                    },
        )

        // Dialog card container with IME & system bars insets + interruptible scale(0.84 -> 1)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = VibraDimens.Gutter, vertical = 16.dp),
            contentAlignment = entry.alignment,
        ) {
            val shape = LocalVibraRadii.current.glassCardShape
            Box(
                modifier =
                    Modifier
                        .graphicsLayer {
                            val p = progress.value.coerceIn(0f, 1f)
                            alpha = p
                            val s = 0.84f + 0.16f * p
                            scaleX = s
                            scaleY = s
                        }.vibraOuterShadow(VibraElevation.Level3, shape)
                        .pointerInput(Unit) {
                            // Consume taps inside the card so they don't dismiss via scrim
                            detectTapGestures { }
                        },
            ) {
                // Propagate the 14 dp + 45% scrim layer so every modal card sums blur (14 + 20 = 34 dp)
                // and composites tint seamlessly in ONE GPU pass (DESIGN.md §7).
                ProvideVibraBlurStack(
                    addedBlur = VibraBlurTokens.OverlayScrimBlur,
                    addedTint = VibraNoir.Scrim,
                ) {
                    entry.content(this) { entry.onDismiss() }
                }
            }
        }
    }
}
