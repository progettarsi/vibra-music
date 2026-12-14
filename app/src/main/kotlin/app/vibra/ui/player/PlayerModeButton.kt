/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.player

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.interactiveSurface
import app.vibra.ui.theme.VibraIcons
import kotlin.math.sin
import moe.rukamori.archivetune.R

/**
 * Shared repeat/shuffle response. The disc and glyph compress as one surface; a small turn
 * follows the state transition and settles upright. Repeat's arrows stay in place while its
 * centre mark dissolves, including when a transition is interrupted by another tap.
 */
@Composable
internal fun PlayerModeButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    repeatOne: Boolean = false,
) {
    val accent = LocalPlayerAccent.current
    val activation = animateFloatAsState(
        if (active) 1f else 0f,
        animationSpec = Liquid.effects(),
        label = "playerModeActivation",
    )
    val one = animateFloatAsState(
        if (repeatOne) 1f else 0f,
        animationSpec = Liquid.effects(),
        label = "playerRepeatOne",
    )
    val tint by animateColorAsState(
        if (active) accent.color else Color.White.copy(alpha = 0.6f),
        animationSpec = Liquid.effects(),
        label = "playerModeInk",
    )
    Box(
        modifier
            .size(48.dp)
            .interactiveSurface(shape = CircleShape, onClick = onClick)
            .semantics {
                this.contentDescription = contentDescription
                selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(24.dp).graphicsLayer {
            val arc = sin(activation.value.coerceIn(0f, 1f) * Math.PI).toFloat()
            val mark = sin(one.value.coerceIn(0f, 1f) * Math.PI).toFloat()
            rotationZ = (if (icon == VibraIcons.Shuffle) -8f else 8f) * arc
            scaleX = 1f - 0.06f * maxOf(arc, mark)
            scaleY = scaleX
        }) {
            if (icon == VibraIcons.Repeat) {
                Icon(
                    painterResource(VibraIcons.Repeat),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp).graphicsLayer {
                        alpha = 1f - one.value
                    },
                )
                Icon(
                    painterResource(VibraIcons.RepeatOne),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp).graphicsLayer {
                        alpha = one.value
                        scaleX = 0.8f + 0.2f * one.value
                        scaleY = scaleX
                    },
                )
            } else {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}
