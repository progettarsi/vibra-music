/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.vibra.mood.MoodDescriptor
import app.vibra.mood.localizedTitle
import app.vibra.ui.components.VibraElevation
import app.vibra.ui.components.shadowBleedFor
import app.vibra.ui.components.vibraOuterShadow
import app.vibra.ui.components.vibraUnboundedShadowLayer
import app.vibra.ui.mood.MoodOrganicShape
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.VibraNavTransitions
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 0-Lookahead, 100% `graphicsLayer` flight session for Mood navigation:
 * - [Entry]: smoothly translates and scales the Search Mood Card's organic shape & title
 *   into the Mood Hero's exact window bounds (zero `LookaheadScope` overhead on `VibraNavHost`).
 * - [ReturnToSearch]: contracts the Mood card/shape along a quadratic Bézier arc
 *   ([QueueFlightGeometry]) into the Dock's Search pill, triggering its elastic landing bounce.
 */
@Immutable
internal sealed interface MoodFlightSession {
    val id: Int
    val descriptor: MoodDescriptor

    @Immutable
    data class Entry(
        override val id: Int,
        override val descriptor: MoodDescriptor,
        val shapeStart: Rect,
        val titleStart: Rect?,
    ) : MoodFlightSession

    @Immutable
    data class ReturnToSearch(
        override val id: Int,
        override val descriptor: MoodDescriptor,
        val startBounds: Rect,
        val onLanded: () -> Unit,
    ) : MoodFlightSession
}

@Stable
class MoodFlightController {
    private var nextId by mutableIntStateOf(0)

    internal var activeSession by mutableStateOf<MoodFlightSession?>(null)
        private set

    internal var entryTargetShape by mutableStateOf<Rect?>(null)
    internal var entryTargetTitle by mutableStateOf<Rect?>(null)
    internal var entryTargetMoodId by mutableStateOf<String?>(null)

    fun startEntry(
        descriptor: MoodDescriptor,
        shapeStartBounds: Rect?,
        titleStartBounds: Rect?,
        reducedMotion: Boolean,
    ) {
        if (reducedMotion || shapeStartBounds == null || shapeStartBounds.width <= 0f || shapeStartBounds.height <= 0f) {
            clear()
            return
        }
        entryTargetShape = null
        entryTargetTitle = null
        entryTargetMoodId = null
        nextId += 1
        activeSession =
            MoodFlightSession.Entry(
                id = nextId,
                descriptor = descriptor,
                shapeStart = shapeStartBounds,
                titleStart = titleStartBounds?.takeIf { it.width > 0f && it.height > 0f },
            )
    }

    fun publishHeroTargets(
        moodId: String,
        shapeTarget: Rect?,
        titleTarget: Rect?,
    ) {
        val current = activeSession as? MoodFlightSession.Entry ?: return
        if (!current.descriptor.id.equals(moodId, ignoreCase = true)) return
        entryTargetMoodId = moodId
        if (shapeTarget != null && shapeTarget.width > 0f && shapeTarget.height > 0f) {
            entryTargetShape = shapeTarget
        }
        if (titleTarget != null && titleTarget.width > 0f && titleTarget.height > 0f) {
            entryTargetTitle = titleTarget
        }
    }

    fun startReturnToSearch(
        descriptor: MoodDescriptor,
        startBounds: Rect?,
        reducedMotion: Boolean,
        onLanded: () -> Unit,
    ) {
        if (reducedMotion || startBounds == null || startBounds.width <= 0f || startBounds.height <= 0f) {
            clear()
            return
        }
        nextId += 1
        activeSession =
            MoodFlightSession.ReturnToSearch(
                id = nextId,
                descriptor = descriptor,
                startBounds = startBounds,
                onLanded = onLanded,
            )
    }

    /** True while the Hero shape should stay hidden (`alpha = 0f`) because the overlay owns it. */
    fun isHidingHeroShape(moodId: String): Boolean {
        val session = activeSession ?: return false
        return session.descriptor.id.equals(moodId, ignoreCase = true)
    }

    /** True while the Hero title should stay hidden (`alpha = 0f`) during entry flight. */
    fun isHidingHeroTitle(moodId: String): Boolean {
        val session = activeSession as? MoodFlightSession.Entry ?: return false
        return session.titleStart != null && session.descriptor.id.equals(moodId, ignoreCase = true)
    }

    internal fun finish(id: Int) {
        if (activeSession?.id == id) {
            clear()
        }
    }

    private fun clear() {
        activeSession = null
        entryTargetShape = null
        entryTargetTitle = null
        entryTargetMoodId = null
    }
}

val LocalMoodFlight = staticCompositionLocalOf<MoodFlightController?> { null }

/**
 * Full-screen overlay rendering both Mood entry (Search Card -> Mood Hero) and Mood return
 * (Mood -> Dock Search pill Bézier arc) strictly in `graphicsLayer` with zero recompositions
 * per frame and zero `LookaheadScope` overhead.
 */
@Composable
fun MoodFlightOverlay(
    controller: MoodFlightController,
    searchButtonBounds: () -> Rect?,
    shellOffset: () -> Offset,
    modifier: Modifier = Modifier,
) {
    when (val session = controller.activeSession) {
        null -> Unit
        is MoodFlightSession.Entry ->
            MoodEntryFlightLayer(
                controller = controller,
                session = session,
                shellOffset = shellOffset,
                modifier = modifier,
            )

        is MoodFlightSession.ReturnToSearch ->
            MoodReturnFlightLayer(
                controller = controller,
                session = session,
                searchButtonBounds = searchButtonBounds,
                shellOffset = shellOffset,
                modifier = modifier,
            )
    }
}

@Composable
private fun MoodEntryFlightLayer(
    controller: MoodFlightController,
    session: MoodFlightSession.Entry,
    shellOffset: () -> Offset,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val progress = remember(session.id) { Animatable(0f) }

    val targetShape = controller.entryTargetShape
    val targetTitle = controller.entryTargetTitle

    DisposableEffect(session.id) {
        onDispose { controller.finish(session.id) }
    }

    LaunchedEffect(session.id) {
        try {
            if (reducedMotion) return@LaunchedEffect
            val resolved =
                controller.entryTargetShape
                    ?: withTimeoutOrNull(TargetWaitTimeoutMs) {
                        snapshotFlow { controller.entryTargetShape }
                            .filterNotNull()
                            .first()
                    }
            if (resolved == null) return@LaunchedEffect
            progress.animateTo(
                targetValue = 1f,
                animationSpec =
                    VibraNavTransitions.depthSpringSpec(
                        isPop = false,
                        reducedMotion = reducedMotion,
                    ),
            )
        } finally {
            controller.finish(session.id)
        }
    }

    val resolvedTargetShape = targetShape ?: session.shapeStart
    val offset = shellOffset()
    val startShapeCenter = session.shapeStart.center - offset
    val endShapeCenter = resolvedTargetShape.center - offset
    val targetShapeWidthDp = with(density) { resolvedTargetShape.width.toDp() }
    val targetShapeHeightDp = with(density) { resolvedTargetShape.height.toDp() }
    val startScaleX = (session.shapeStart.width / resolvedTargetShape.width.coerceAtLeast(1f)).coerceIn(0.15f, 3f)
    val startScaleY = (session.shapeStart.height / resolvedTargetShape.height.coerceAtLeast(1f)).coerceIn(0.15f, 3f)

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(1.5f)
                .clearAndSetSemantics {},
    ) {
        // 1. Flying MoodOrganicShape (rendered crisp at final hero size and scaled smoothly from Search card)
        MoodOrganicShape(
            polygon = session.descriptor.polygon,
            baseColor = session.descriptor.baseColor,
            highlightColor = session.descriptor.highlightColor,
            modifier =
                Modifier
                    .size(width = targetShapeWidthDp, height = targetShapeHeightDp)
                    .graphicsLayer {
                        val t = progress.value.coerceIn(0f, 1f)
                        val cx = lerpF(startShapeCenter.x, endShapeCenter.x, t)
                        val cy = lerpF(startShapeCenter.y, endShapeCenter.y, t)
                        transformOrigin = TransformOrigin.Center
                        translationX = cx - size.width * 0.5f
                        translationY = cy - size.height * 0.5f
                        scaleX = lerpF(startScaleX, 1f, t)
                        scaleY = lerpF(startScaleY, 1f, t)
                    },
        )

        // 2. Flying Mood Title (rendered at hero display style and scaled smoothly from Search card)
        val startTitleRect = session.titleStart
        val endTitleRect = targetTitle
        if (startTitleRect != null && endTitleRect != null) {
            val startTitleCenter = startTitleRect.center - offset
            val endTitleCenter = endTitleRect.center - offset
            val titleStartScale = (startTitleRect.height / endTitleRect.height.coerceAtLeast(1f)).coerceIn(0.32f, 1.2f)
            Text(
                text = session.descriptor.localizedTitle(),
                style =
                    MaterialTheme.typography.displaySmall.copy(
                        fontSize = 42.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 46.sp,
                        letterSpacing = (-1.1).sp,
                    ),
                color = VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.graphicsLayer {
                        val t = progress.value.coerceIn(0f, 1f)
                        val cx = lerpF(startTitleCenter.x, endTitleCenter.x, t)
                        val cy = lerpF(startTitleCenter.y, endTitleCenter.y, t)
                        val s = lerpF(titleStartScale, 1f, t)
                        transformOrigin = TransformOrigin.Center
                        translationX = cx - size.width * 0.5f
                        translationY = cy - size.height * 0.5f
                        scaleX = s
                        scaleY = s
                    },
            )
        }
    }
}

@Composable
private fun MoodReturnFlightLayer(
    controller: MoodFlightController,
    session: MoodFlightSession.ReturnToSearch,
    searchButtonBounds: () -> Rect?,
    shellOffset: () -> Offset,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val targetRect = searchButtonBounds()
    val progress = remember(session.id) { Animatable(0f) }

    DisposableEffect(session.id) {
        onDispose { controller.finish(session.id) }
    }

    LaunchedEffect(session.id) {
        try {
            if (reducedMotion || targetRect == null || targetRect.width <= 0f) {
                return@LaunchedEffect
            }
            progress.animateTo(1f, VibraMotion.flySpec(false))
            session.onLanded()
        } finally {
            controller.finish(session.id)
        }
    }

    if (targetRect == null || targetRect.width <= 0f) return

    val offset = shellOffset()
    val startCenter = session.startBounds.center - offset
    val endCenter = targetRect.center - offset
    val liftPx = with(density) { 120.dp.toPx() }
    val control =
        remember(startCenter, endCenter, liftPx) {
            QueueFlightGeometry.controlPoint(startCenter, endCenter, liftPx)
        }
    // Render a compact dark-glass badge carrying the MoodOrganicShape so it visibly contracts
    // like a card diving directly into the Dock's Search pill.
    val badgeSizeDp = 76.dp
    val badgeSizePx = with(density) { badgeSizeDp.toPx() }
    val startCornerPx = with(density) { 20.dp.toPx() }
    val badgeShape = remember { app.vibra.ui.theme.SmoothCornerShape(20.dp) }
    val endScale = (targetRect.minDimension * 0.62f / badgeSizePx.coerceAtLeast(1f)).coerceIn(0.28f, 1f)

    val badgeShadowBleed = shadowBleedFor(VibraElevation.Level4)
    val badgeShadowBleedPx = with(density) { badgeShadowBleed.toPx() }
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .zIndex(1.5f)
                .clearAndSetSemantics {},
    ) {
        // Outer layer: unbounded shadow + flight transform (clip = false) so Level4 shadow is
        // never clipped by the badge's rounded shape or by HWUI's fade-out FBO.
        Box(
            modifier =
                Modifier
                    .size(badgeSizeDp)
                    .vibraUnboundedShadowLayer(bleed = badgeShadowBleed) {
                        val t = progress.value.coerceIn(0f, 1f)
                        val center = QueueFlightGeometry.quadraticBezier(startCenter, control, endCenter, t)
                        val s = QueueFlightGeometry.scaleAt(t, endScale)
                        val rot = QueueFlightGeometry.rotationDegreesAt(t)
                        val logicalW = (size.width - badgeShadowBleedPx * 2f).coerceAtLeast(1f)
                        val logicalH = (size.height - badgeShadowBleedPx * 2f).coerceAtLeast(1f)
                        transformOrigin = TransformOrigin.Center
                        translationX = center.x - logicalW * 0.5f
                        translationY = center.y - logicalH * 0.5f
                        scaleX = s
                        scaleY = s
                        rotationZ = rot
                        alpha = if (t >= 0.90f) ((1f - t) / 0.10f).coerceIn(0f, 1f) else 1f
                    }.vibraOuterShadow(VibraElevation.Level4, badgeShape, isMorphing = false),
            contentAlignment = Alignment.Center,
        ) {
            // Inner layer: clipped badge surface + organic shape.
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val t = progress.value.coerceIn(0f, 1f)
                            val corner = QueueFlightGeometry.cornerRadiusPxAt(t, startCornerPx, size.minDimension)
                            shape = RoundedCornerShape(corner)
                            clip = true
                        }.background(VibraNoir.SurfaceFallback)
                        .border(1.dp, VibraNoir.SurfaceStroke, badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                MoodOrganicShape(
                    polygon = session.descriptor.polygon,
                    baseColor = session.descriptor.baseColor,
                    highlightColor = session.descriptor.highlightColor,
                    modifier = Modifier.size(48.dp),
                )
            }
        }
    }
}

private const val TargetWaitTimeoutMs = 200L

private fun lerpF(
    start: Float,
    end: Float,
    fraction: Float,
): Float = start + (end - start) * fraction
