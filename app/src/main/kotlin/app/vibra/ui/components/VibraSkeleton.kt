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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens

@Composable
fun rememberSkeletonAlpha(): Float {
    if (rememberReducedMotion()) return 0.08f
    val transition = rememberInfiniteTransition(label = "skeletonShimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.05f,
        targetValue = 0.11f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "skeletonAlpha",
    )
    return alpha
}

@Composable
fun VibraSkeletonBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(11.dp),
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
fun VibraSongRowSkeleton(alpha: Float = rememberSkeletonAlpha()) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(VibraDimens.RowHeight)
                .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VibraSkeletonBox(
            modifier = Modifier.size(VibraDimens.RowThumbnail),
            shape = LocalVibraRadii.current.glassThumbShape,
            alpha = alpha,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            VibraSkeletonBox(modifier = Modifier.fillMaxWidth(0.58f).height(15.dp), shape = CircleShape, alpha = alpha)
            VibraSkeletonBox(modifier = Modifier.fillMaxWidth(0.36f).height(12.dp), shape = CircleShape, alpha = alpha)
        }
        VibraSkeletonBox(modifier = Modifier.width(34.dp).height(12.dp), shape = CircleShape, alpha = alpha)
    }
}

@Composable
fun VibraHomeVibraSkeleton(modifier: Modifier = Modifier) {
    val alpha = rememberSkeletonAlpha()
    val radii = LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = VibraDimens.Gutter),
        verticalArrangement = Arrangement.spacedBy(VibraDimens.CardGap),
    ) {
        Spacer(Modifier.height(92.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VibraSkeletonBox(Modifier.width(140.dp).height(34.dp), CircleShape, alpha)
                VibraSkeletonBox(Modifier.width(180.dp).height(14.dp), CircleShape, alpha)
            }
            VibraSkeletonBox(Modifier.width(104.dp).height(56.dp), CircleShape, alpha)
        }
        // Bento Large Grid skeleton
        VibraGlassCard(modifier = Modifier.fillMaxWidth().padding(0.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(11.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VibraSkeletonBox(
                    modifier = Modifier.weight(1f).aspectRatio(1f),
                    shape = radii.glassTileShape,
                    alpha = alpha,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        VibraSkeletonBox(Modifier.weight(1f).aspectRatio(1f), radii.glassTileShape, alpha)
                        VibraSkeletonBox(Modifier.weight(1f).aspectRatio(1f), radii.glassTileShape, alpha)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        VibraSkeletonBox(Modifier.weight(1f).aspectRatio(1f), radii.glassTileShape, alpha)
                        VibraSkeletonBox(Modifier.weight(1f).aspectRatio(1f), radii.glassTileShape, alpha)
                    }
                }
            }
        }
        // Grouped +songs skeleton
        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(7.dp)) {
                repeat(4) { VibraSongRowSkeleton(alpha) }
            }
        }
    }
}

@Composable
fun VibraHomeClassicSkeleton(modifier: Modifier = Modifier) {
    val alpha = rememberSkeletonAlpha()
    val radii = LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = VibraDimens.Gutter),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(52.dp))
        VibraSkeletonBox(Modifier.width(220.dp).height(36.dp), CircleShape, alpha)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(4) { VibraSkeletonBox(Modifier.width(72.dp).height(40.dp), CircleShape, alpha) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(3) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VibraSkeletonBox(Modifier.weight(1f).height(58.dp), radii.glassRowShape, alpha)
                    VibraSkeletonBox(Modifier.weight(1f).height(58.dp), radii.glassRowShape, alpha)
                }
            }
        }
        VibraSkeletonBox(Modifier.width(160.dp).height(24.dp), CircleShape, alpha)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) { VibraSkeletonBox(Modifier.weight(1f).aspectRatio(1f), radii.glassCardShape, alpha) }
        }
    }
}

@Composable
fun VibraLibrarySkeleton(modifier: Modifier = Modifier) {
    val alpha = rememberSkeletonAlpha()
    val radii = LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = VibraDimens.Gutter),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(100.dp))
        VibraSkeletonBox(Modifier.width(190.dp).height(34.dp), CircleShape, alpha)
        VibraSkeletonBox(Modifier.width(140.dp).height(14.dp), CircleShape, alpha)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VibraSkeletonBox(Modifier.width(104.dp).height(56.dp), CircleShape, alpha)
            VibraSkeletonBox(Modifier.size(56.dp), CircleShape, alpha)
            Spacer(Modifier.weight(1f))
            VibraSkeletonBox(Modifier.width(116.dp).height(56.dp), CircleShape, alpha)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VibraSkeletonBox(Modifier.weight(1f).height(132.dp), radii.glassCardShape, alpha)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                VibraSkeletonBox(Modifier.fillMaxWidth().height(61.dp), radii.glassCardShape, alpha)
                VibraSkeletonBox(Modifier.fillMaxWidth().height(61.dp), radii.glassCardShape, alpha)
            }
        }
        VibraGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(7.dp)) {
                repeat(5) { VibraSongRowSkeleton(alpha) }
            }
        }
    }
}
