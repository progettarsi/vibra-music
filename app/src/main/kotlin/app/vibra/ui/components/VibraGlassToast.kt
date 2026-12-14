/*
 * Vibra (2026) — reusable VIBRA v2 Dark Glass toast pill & offline UI primitives.
 * Positioned above the floating dock (never overlapping it, zero Material Snackbars).
 * Compliant with 120 Hz shared blur and hardware-analytic Hybrid 1B rounding rules.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraPressScale
import app.vibra.ui.motion.vibraPressScale
import app.vibra.ui.motion.Liquid
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraShapes
import app.vibra.ui.theme.VibraTheme
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.R

@Immutable
data class VibraToastMessage(
    val id: Long,
    val text: String,
    val durationMs: Long = DEFAULT_DURATION_MS,
    @DrawableRes val iconRes: Int? = null,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val onDismissed: (() -> Unit)? = null,
) {
    companion object {
        const val DEFAULT_DURATION_MS: Long = 2_400L
        const val UNDO_DURATION_MS: Long = 3_000L
    }
}

/**
 * Reusable controller for lightweight Dark Glass feedback pills rendered above the floating dock.
 *
 * Guarantees single-pill semantics: consecutive [show] calls replace the active pill immediately
 * (never stacking), reset the auto-dismiss timer cleanly via a monotonically increasing `id`,
 * and notify [VibraToastMessage.onDismissed] if a superseded/expired pill was not acted on.
 */
@Stable
class VibraGlassToastController {
    private var seq = 0L
    var current by mutableStateOf<VibraToastMessage?>(null)
        private set

    fun show(
        text: String,
        durationMs: Long? = null,
        @DrawableRes iconRes: Int? = null,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        onDismissed: (() -> Unit)? = null,
    ) {
        if (text.isBlank()) return
        val resolvedDuration =
            (durationMs ?: if (actionLabel != null && onAction != null) {
                VibraToastMessage.UNDO_DURATION_MS
            } else {
                VibraToastMessage.DEFAULT_DURATION_MS
            }).coerceAtLeast(600L)
        val superseded = current
        current =
            VibraToastMessage(
                id = ++seq,
                text = text,
                durationMs = resolvedDuration,
                iconRes = iconRes,
                actionLabel = actionLabel?.takeIf { it.isNotBlank() },
                onAction = onAction,
                onDismissed = onDismissed,
            )
        // Notify superseded message after swapping so callers (e.g. queue undo) can discard cleanly.
        superseded?.onDismissed?.invoke()
    }

    /** Executes the active toast's action (e.g. Undo) and dismisses without triggering [onDismissed]. */
    fun performAction() {
        val active = current ?: return
        current = null
        active.onAction?.invoke()
    }

    /** Dismisses the active toast (optionally guarded by [expectedId]) and invokes [onDismissed]. */
    fun dismiss(expectedId: Long? = null) {
        val active = current ?: return
        if (expectedId != null && active.id != expectedId) return
        current = null
        active.onDismissed?.invoke()
    }
}

val LocalVibraToastHost = staticCompositionLocalOf<VibraGlassToastController?> { null }

/**
 * Floating Dark Glass toast pill mounted inside [app.vibra.ui.shell.VibraAppShell] cleanly above
 * the floating dock (and above the full player / queue when expanded), with smooth slide/fade
 * animation, optional leading icon, optional `Undo` action chip, and deterministic auto-dismiss.
 */
@Composable
fun VibraGlassToastHost(
    controller: VibraGlassToastController,
    dockVisible: Boolean,
    playerExpanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberVibraHaptics()
    val message = controller.current
    var lastRendered by remember { mutableStateOf<VibraToastMessage?>(null) }
    if (message != null) {
        lastRendered = message
    }

    LaunchedEffect(message?.id) {
        val active = message ?: return@LaunchedEffect
        delay(active.durationMs)
        controller.dismiss(expectedId = active.id)
    }

    val bottomOffset =
        when {
            playerExpanded -> 88.dp
            dockVisible -> VibraDimens.DockBottomMargin + VibraDimens.DockHeight + 14.dp
            else -> 20.dp
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(horizontal = VibraDimens.Gutter)
                .padding(bottom = bottomOffset),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = message != null,
            enter = slideInVertically(Liquid.spatial()) { it / 2 } + fadeIn(Liquid.effects()),
            exit = slideOutVertically(Liquid.spatial()) { it / 2 } + fadeOut(Liquid.effects()),
        ) {
            val rendered = lastRendered ?: return@AnimatedVisibility
            val colors = VibraTheme.colors
            Row(
                modifier =
                    Modifier
                        .vibraGlassSurface(
                            shape = VibraShapes.Pill,
                            blurRadius = VibraBlurTokens.SurfaceBlur,
                            tint = colors.floatingSurface,
                            fallbackTint = colors.floatingSurfaceFallback,
                            strokeColor = colors.surfaceStroke,
                        ).padding(
                            start = 16.dp,
                            end = if (rendered.actionLabel != null && rendered.onAction != null) 8.dp else 16.dp,
                            top = 9.dp,
                            bottom = 9.dp,
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (rendered.iconRes != null) {
                    Icon(
                        painter = painterResource(rendered.iconRes),
                        contentDescription = null,
                        tint = colors.muted,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = rendered.text,
                    style =
                        MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    color = colors.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val actionLabel = rendered.actionLabel
                if (actionLabel != null && rendered.onAction != null) {
                    Box(
                        modifier =
                            Modifier
                                .clip(VibraShapes.Pill)
                                .background(Color.White.copy(alpha = 0.14f), VibraShapes.Pill)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = {
                                        haptics.confirm()
                                        controller.performAction()
                                    },
                                ).padding(horizontal = 12.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = actionLabel,
                            style =
                                MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            color = colors.accent,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact, non-invasive Dark Glass offline pill ("Offline · Vai ai download") with subtle hairline
 * border and zero aggressive red Material chrome. Safe inside scrollable LazyColumns (Hybrid 1B).
 */
@Composable
fun VibraOfflineBannerPill(
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Row(
        modifier =
            modifier
                .vibraPressScale(pressed, VibraPressScale.Card)
                .clip(VibraShapes.Pill)
                .vibraGlassSurface(
                    shape = VibraShapes.Pill,
                    blurRadius = VibraBlurTokens.SurfaceBlur,
                    tint = colors.surface.copy(alpha = 0.82f),
                    fallbackTint = colors.surfaceFallback,
                    strokeColor = colors.surfaceStroke,
                ).clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onOpenDownloads()
                    },
                ).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(VibraIcons.Offline),
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = stringResource(R.string.vibra_offline_pill_go_downloads),
            style =
                MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                ),
            color = colors.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            painter = painterResource(VibraIcons.ChevronRight),
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.size(15.dp),
        )
    }
}

/**
 * Hardware-analytic Dark Glass "Available offline" quick-access card shown at the top of Home
 * when offline and the user has completed local downloads (Hybrid 1B: RoundedCornerShape).
 */
@Composable
fun VibraOfflineDownloadsCard(
    downloadCount: Int,
    onPlayDownloads: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val cardShape = remember { RoundedCornerShape(18.dp) }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val playInteraction = remember { MutableInteractionSource() }
    val playPressed by playInteraction.collectIsPressedAsState()
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .vibraPressScale(pressed, VibraPressScale.Card)
                .clip(cardShape)
                .vibraGlassCard(
                    shape = cardShape,
                    fill = colors.surface,
                    stroke = colors.surfaceStroke,
                ).clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptics.press()
                        onOpenDownloads()
                    },
                ).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(VibraShapes.Pill)
                    .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Download),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.vibra_offline_available_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.vibra_offline_available_subtitle, downloadCount),
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier =
                Modifier
                    .size(36.dp)
                    .vibraPressScale(playPressed, VibraPressScale.Icon)
                    .clip(VibraShapes.Pill)
                    .background(Color.White)
                    .clickable(
                        interactionSource = playInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            haptics.press()
                            onPlayDownloads()
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(VibraIcons.Play),
                contentDescription = stringResource(R.string.play),
                tint = Color.Black,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
