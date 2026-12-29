/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.tuner

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.player.PlayerBottomScrimGrain
import app.vibra.ui.player.StudioAToneShader
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.launch

/**
 * Stateless, DI-free preview surface mirroring `VibraPlayer` + `OklchBackdropTone.kt`
 * (`STUDIO_A_OKLCH_AGSL`) for instant **Deploy Preview to Device** and live tuning.
 */
@Composable
fun PlayerOklchBackdropContent(
    title: String,
    artist: String,
    artworkSeedColor: Color,
    secondaryColor: Color,
    params: PlayerTunerParams,
    springScale: () -> Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val toneShader = remember { StudioAToneShader() }

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Color(0xFF0A0B0E))) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val coverHorizontalPad = params.controlsPaddingDp.effective(params.bypass)
        val coverCorner = params.coverCornerDp.effective(params.bypass)
        val coverSizePx = (widthPx - with(density) { (coverHorizontalPad * 2).toPx() }).coerceAtLeast(1f)
        val slotTopPx = with(density) { 104.dp.toPx() }
        val coverSlot =
            remember(widthPx, coverSizePx, slotTopPx) {
                val left = (widthPx - coverSizePx) * 0.5f
                Rect(left, slotTopPx, left + coverSizePx, slotTopPx + coverSizePx)
            }

        // Read fingerprint so AGSL/blur layer invalidates when sliders move.
        val fingerprint = params.state.agslAndBlurFingerprint()
        val bypass = params.bypass
        val blurEffect = params.backdropBlur.cachedRenderEffect(density, bypass)
        val blurAlpha = params.backdropBlur.effectiveAlpha(bypass)
        val blurTint = params.backdropBlur.effectiveTintColor(bypass)
        val toneEffect =
            remember(toneShader, heightPx, coverSlot, artworkSeedColor, fingerprint) {
                toneShader.buildRenderEffect(
                    surfaceHeight = heightPx,
                    slotTop = coverSlot.top,
                    slotHeight = coverSlot.height,
                    sourceColor = artworkSeedColor,
                    lightBottom = false,
                    fullField = false,
                )
            }

        // Layer 0: Simulated blurred cover field + API 31+ RenderEffect blur (or clean scrim < API 31)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = blurAlpha
                        renderEffect = blurEffect
                    }.drawWithCache {
                        val gradient =
                            Brush.linearGradient(
                                colors = listOf(artworkSeedColor, secondaryColor, Color(0xFF141824)),
                                start = Offset(0f, 0f),
                                end = Offset(size.width, size.height),
                            )
                        onDrawBehind {
                            drawRect(gradient)
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                                drawRect(Color.Black.copy(alpha = 0.28f))
                            }
                            if (blurTint.alpha > 0.001f) {
                                drawRect(blurTint)
                            }
                        }
                    },
        )

        // Layer 1: Studio A+ OKLCH AGSL tone-mapping pass (API 33+, zero shader recompilation)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        renderEffect = toneEffect
                    }.drawWithCache {
                        val radial =
                            Brush.radialGradient(
                                colors = listOf(artworkSeedColor.copy(alpha = 0.85f), secondaryColor.copy(alpha = 0.45f), Color.Transparent),
                                center = Offset(size.width * 0.5f, coverSlot.center.y),
                                radius = size.width * 0.95f,
                            )
                        onDrawBehind { drawRect(radial) }
                    },
        )

        // Layer 2: Native-resolution bipolar micro-grain over the lower scrim zone
        PlayerBottomScrimGrain(
            slot = coverSlot,
            visibility = { 1f },
        )

        // Layer 3: Mock player foreground (cover with live SpringParam replay + title/controls)
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = coverHorizontalPad, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(48.dp))
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .graphicsLayer {
                            val s = springScale()
                            scaleX = s
                            scaleY = s
                        }.clip(RoundedCornerShape(coverCorner))
                        .background(
                            Brush.linearGradient(
                                listOf(artworkSeedColor, secondaryColor),
                            ),
                        ).border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(coverCorner)),
                contentAlignment = Alignment.BottomStart,
            ) {
                Text(
                    text = "STUDIO A+ · OKLCH",
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(14.dp),
                )
            }

            Spacer(Modifier.height(28.dp))

            val inkColor =
                if (params.forceLightBottom.effective(bypass)) Color(0xFF121316) else Color.White
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = title,
                    color = inkColor,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = artist,
                    color = inkColor.copy(alpha = 0.72f),
                    fontSize = 15.sp,
                )
            }

            Spacer(Modifier.height(24.dp))

            // Mock transport row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                )
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.92f)),
                )
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                )
            }
        }
    }
}

@Preview(
    name = "VibraPlayer · OKLCH Live Tuner",
    showSystemUi = true,
    device = Devices.PIXEL_7_PRO,
)
@Composable
fun VibraPlayerOklchTunerPreview() {
    VibraTheme(darkTheme = true) {
        val scope = rememberCoroutineScope()
        val springScale = remember { Animatable(1f) }
        val params =
            remember {
                createPlayerTunerParams(
                    onReplay = {
                        scope.launch {
                            springScale.snapTo(0.84f)
                            springScale.animateTo(
                                targetValue = 1f,
                                animationSpec = PlayerUiTunerBridge.effectiveExpandSpring(
                                    androidx.compose.animation.core.spring(dampingRatio = 1.0f, stiffness = 300f),
                                ),
                            )
                        }
                    },
                    includePreviewOnlyLayout = true,
                )
            }

        DisposableEffect(params) {
            PlayerUiTunerBridge.attach(params)
            onDispose { PlayerUiTunerBridge.detach(params) }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            PlayerOklchBackdropContent(
                title = "Midnight Telemetry",
                artist = "Vibra Studio Session",
                artworkSeedColor = Color(0xFF4F7CFF),
                secondaryColor = Color(0xFFE05297),
                params = params,
                springScale = { springScale.value },
            )
            UiTunerOverlay(
                state = params.state,
                initiallyExpanded = true,
            )
        }
    }
}
