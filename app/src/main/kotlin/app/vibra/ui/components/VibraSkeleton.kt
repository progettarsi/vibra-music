/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens

@Composable
fun rememberSkeletonAlphaState(): State<Float> {
    if (rememberReducedMotion()) return remember { mutableFloatStateOf(0.08f) }
    val transition = rememberInfiniteTransition(label = "skeletonShimmer")
    return transition.animateFloat(
        initialValue = 0.05f,
        targetValue = 0.11f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "skeletonAlpha",
    )
}

@Composable
fun rememberSkeletonAlpha(): Float = rememberSkeletonAlphaState().value

@Composable
fun VibraSkeletonBox(
    modifier: Modifier = Modifier,
    shape: Shape = app.vibra.ui.theme.LocalVibraRadii.current.glassThumbShape,
    alpha: Float = rememberSkeletonAlpha(),
) {
    Box(
        modifier =
            modifier
                .clip(shape)
                .background(Color.White.copy(alpha = alpha)),
    )
}

@Composable
fun VibraSkeletonBox(
    alphaProvider: () -> Float,
    modifier: Modifier = Modifier,
    shape: Shape = app.vibra.ui.theme.LocalVibraRadii.current.glassThumbShape,
) {
    Box(
        modifier =
            modifier
                .clip(shape)
                .drawBehind {
                    drawRect(Color.White.copy(alpha = alphaProvider().coerceIn(0f, 1f)))
                },
    )
}

@Composable
fun VibraSkeletonBox(
    alphaState: State<Float>,
    modifier: Modifier = Modifier,
    shape: Shape = app.vibra.ui.theme.LocalVibraRadii.current.glassThumbShape,
) {
    VibraSkeletonBox(
        alphaProvider = { alphaState.value },
        modifier = modifier,
        shape = shape,
    )
}

@Composable
fun VibraSongRowSkeleton() {
    val alphaState = rememberSkeletonAlphaState()
    VibraSongRowSkeleton(alphaProvider = { alphaState.value })
}

@Composable
fun VibraSongRowSkeleton(alpha: Float) {
    VibraSongRowSkeleton(alphaProvider = { alpha })
}

@Composable
fun VibraSongRowSkeleton(alphaProvider: () -> Float) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(VibraDimens.RowHeight)
                .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VibraSkeletonBox(
            alphaProvider = alphaProvider,
            modifier = Modifier.size(VibraDimens.RowThumbnail),
            shape = LocalVibraRadii.current.glassThumbShape,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            VibraSkeletonBox(alphaProvider = alphaProvider, modifier = Modifier.fillMaxWidth(0.58f).height(15.dp), shape = CircleShape)
            VibraSkeletonBox(alphaProvider = alphaProvider, modifier = Modifier.fillMaxWidth(0.36f).height(12.dp), shape = CircleShape)
        }
        VibraSkeletonBox(alphaProvider = alphaProvider, modifier = Modifier.width(34.dp).height(12.dp), shape = CircleShape)
    }
}

@Composable
fun VibraHomeVibraSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val radii = LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        // Slot 0 — 3-column Quick-Access skeleton (compact 1.16:1 covers, 10 dp gap)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(3) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VibraSkeletonBox(
                        alphaProvider = alphaProvider,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1.16f),
                        shape = radii.homeSmallCardShape,
                    )
                    VibraSkeletonBox(
                        alphaProvider = alphaProvider,
                        modifier = Modifier.fillMaxWidth(0.84f).height(11.dp),
                        shape = CircleShape,
                    )
                    VibraSkeletonBox(
                        alphaProvider = alphaProvider,
                        modifier = Modifier.fillMaxWidth(0.52f).height(9.dp),
                        shape = CircleShape,
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        // Wide Cover Card skeleton (22 dp radius)
        VibraSkeletonBox(
            alphaProvider = alphaProvider,
            modifier = Modifier.fillMaxWidth().height(196.dp),
            shape = radii.glassCardShape,
        )
        Spacer(Modifier.height(12.dp))
        // Open tracklist skeleton directly on canvas (3 rows, no outer card box)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(3) { VibraSongRowSkeleton(alphaProvider) }
        }
        Spacer(Modifier.height(24.dp))
        // 3-column Artists / Mixes skeleton
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(VibraDimens.HomeIntraSectionGap),
        ) {
            repeat(3) {
                VibraSkeletonBox(
                    alphaProvider = alphaProvider,
                    modifier = Modifier.weight(1f).aspectRatio(1f),
                    shape = CircleShape,
                )
            }
        }
    }
}

@Composable
fun VibraHomeClassicSkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val tileShape = app.vibra.ui.theme.VibraShapes.HomeSmallCard
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = VibraDimens.Gutter),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Compact 34 dp filter chip placeholders
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VibraSkeletonBox(alphaProvider, Modifier.width(56.dp).height(34.dp), CircleShape)
            VibraSkeletonBox(alphaProvider, Modifier.width(84.dp).height(34.dp), CircleShape)
            VibraSkeletonBox(alphaProvider, Modifier.width(78.dp).height(34.dp), CircleShape)
            VibraSkeletonBox(alphaProvider, Modifier.width(82.dp).height(34.dp), CircleShape)
        }
        // 2×3 compact dark-glass Quick Picks pills (54 dp height, 8 dp gaps)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VibraSkeletonBox(alphaProvider, Modifier.weight(1f).height(54.dp), tileShape)
                    VibraSkeletonBox(alphaProvider, Modifier.weight(1f).height(54.dp), tileShape)
                }
            }
        }
        // Clean carousel section with text lines strictly BELOW covers
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            VibraSkeletonBox(alphaProvider, Modifier.width(156.dp).height(22.dp), CircleShape)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(2) {
                    Column(
                        modifier = Modifier.width(140.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        VibraSkeletonBox(alphaProvider, Modifier.size(140.dp), tileShape)
                        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.82f).height(13.dp), CircleShape)
                        VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.56f).height(11.dp), CircleShape)
                    }
                }
            }
        }
    }
}

@Composable
fun VibraLibrarySkeleton(modifier: Modifier = Modifier) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value }
    val radii = LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = VibraDimens.Gutter),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(100.dp))
        VibraSkeletonBox(alphaProvider, Modifier.width(190.dp).height(34.dp), CircleShape)
        VibraSkeletonBox(alphaProvider, Modifier.width(140.dp).height(14.dp), CircleShape)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VibraSkeletonBox(alphaProvider, Modifier.width(104.dp).height(56.dp), CircleShape)
            VibraSkeletonBox(alphaProvider, Modifier.size(56.dp), CircleShape)
            Spacer(Modifier.weight(1f))
            VibraSkeletonBox(alphaProvider, Modifier.width(116.dp).height(56.dp), CircleShape)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VibraSkeletonBox(alphaProvider, Modifier.weight(1f).height(132.dp), radii.glassCardShape)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth().height(61.dp), radii.glassCardShape)
                VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth().height(61.dp), radii.glassCardShape)
            }
        }
        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(7.dp)) {
                repeat(5) { VibraSongRowSkeleton(alphaProvider) }
            }
        }
    }
}
