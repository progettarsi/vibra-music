/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.motion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.*
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Constraints
import app.vibra.ui.shell.LocalPageFlight
import app.vibra.ui.shell.LocalPageMotion
import app.vibra.ui.shell.PagePose
import app.vibra.ui.theme.WindowCornerPixels
import app.vibra.ui.theme.extractCornerRadiiPx

/** A visible instance, never an entity ID shared by several list occurrences. */
class ExpansionSource internal constructor(
    internal val owner: String,
    internal val id: String,
    private val page: app.vibra.ui.shell.PageFlight? = null,
) {
    internal var color = Color.Transparent
    internal var cornerRadius: () -> Float? = { null }
    internal var cornerRadii: () -> WindowCornerPixels? = { null }
    internal val focus = FocusRequester()
    internal var coordinatesProvider: (() -> LayoutCoordinates?)? = null
    private var fallbackCoordinates: LayoutCoordinates? = null
    internal var coordinates: LayoutCoordinates?
        get() = (coordinatesProvider?.invoke() ?: fallbackCoordinates)?.takeIf { it.isAttached }
        set(value) {
            fallbackCoordinates = value
            if (value == null) coordinatesProvider = null
        }
    internal var returningSession by mutableStateOf<ExpansionSession?>(null)
    internal val bounds: Rect?
        get() =
            coordinates
                ?.takeIf { it.isAttached }
                ?.let { coords -> page?.restBoundsInWindow(coords) ?: coords.boundsInWindow() }
                ?.takeIf { it.width > 0 && it.height > 0 }

    internal fun elementsInside(elements: Collection<ExpansionElement>, bounds: Rect): List<ExpansionElement> =
        elements.filter { element ->
            element.owner == owner &&
                element.coordinates?.takeIf { it.isAttached }?.let { coords ->
                    element.restBounds() ?: coords.boundsInWindow()
                }?.let {
                    it.width > 0f && it.height > 0f && bounds.contains(it.center)
                } == true
        }
}

/**
 * Optional host so a component whose `clickable` modifier sits inside `.clip(...)` (e.g. [VibraRow])
 * can place [expansionSource] and the return-landing transform on its outer container.
 */
internal val LocalHostedExpansionSource = compositionLocalOf<ExpansionSource?> { null }

@Composable
fun ExpansionSourceHost(content: @Composable (Modifier) -> Unit) {
    val source = rememberExpansionSource()
    CompositionLocalProvider(LocalHostedExpansionSource provides source) {
        content(Modifier.expansionSource(source))
    }
}

data class OpeningMediaPreview(
    val title: String,
    val thumbnailUrl: String,
    val sizePx: Int,
    internal val painter: Painter? = null,
)

/** Transient rendering resources: only the selected source allocates a layer. */
class ExpansionSession internal constructor(
    source: ExpansionSource,
    internal var bounds: Rect,
    val entry: String,
    initialProgress: Float = 0f,
    internal val originCornerPx: Float = 0f,
    internal val originCorners: WindowCornerPixels = WindowCornerPixels.uniform(originCornerPx),
    internal val returning: Boolean = false,
) {
    internal var source by mutableStateOf(source)
    internal var layer by mutableStateOf<GraphicsLayer?>(null)
    internal var layerOrigin = bounds.topLeft
    internal var overlayDrawing by mutableStateOf(false)
    internal var recordingBody = false
    internal var release: (() -> Unit)? = null
    internal var progress: () -> Float by mutableStateOf({ initialProgress })
    internal fun preparePairs(elements: Collection<ExpansionElement>, allowNew: Boolean): Boolean {
        val candidates = source.elementsInside(elements, bounds)
        val targets = elements.filter { it.owner == entry && it.coordinates?.isAttached == true }
        var changed = false
        candidates.forEach { from ->
            val existing = parts.firstOrNull { it.source === from }
            if (existing?.target?.coordinates?.isAttached == true) return@forEach
            if (existing == null && !allowNew) return@forEach
            val sameRole = targets.filter { it.role == from.role }
            val hero = sameRole.singleOrNull { it.primary }
            val target = selectExpansionTarget(from, candidates, sameRole, hero) ?: return@forEach
            val sourceBounds = from.restBounds() ?: from.coordinates?.boundsInWindow() ?: return@forEach
            val targetBounds = target.restBounds()?.takeIf { it.width > 0f && it.height > 0f } ?: return@forEach
            if (existing == null) {
                parts.add(ExpansionPart(from, target, sourceBounds, targetBounds))
            } else {
                existing.target = target
            }
            changed = true
        }
        return changed
    }
    internal val parts = mutableStateListOf<ExpansionPart>()
    internal val candidateKeys = hashSetOf<String>()
    internal val resources = mutableListOf<() -> Unit>()
    internal fun dispose() {
        if (source.returningSession === this) source.returningSession = null
        release?.invoke(); release = null; layer = null; resources.forEach { it() }; resources.clear(); parts.clear()
    }
}

private val expansionSessionPrefix =
    java.lang.Long.toHexString(System.currentTimeMillis() xor System.nanoTime())
private val expansionSourceIdCounter = java.util.concurrent.atomic.AtomicLong(0L)

@Composable
internal fun rememberExpansionSource(): ExpansionSource? {
    val page = LocalPageFlight.current ?: return null
    // Must survive NavHost back-stack leave/re-enter via SaveableStateHolder so returning pages
    // match their original ExpansionSource id in PageMotion.tryResolveReturnOrigin without
    // falling back mid-close to DepthZoom.
    val id = rememberSaveable { "exp_${expansionSessionPrefix}_${expansionSourceIdCounter.incrementAndGet()}" }
    return remember(page, id) { ExpansionSource(page.entryId, id, page) }
}

/** Keeps the layout placeholder intact while its recorded drawing is owned by the overlay. */
internal fun Modifier.expansionSource(source: ExpansionSource?): Modifier =
    if (source == null) {
        this
    } else {
        this.focusRequester(source.focus).then(ExpansionSourceModifierElement(source))
    }

private class ExpansionSourceModifierElement(
    private val source: ExpansionSource,
) : ModifierNodeElement<ExpansionSourceModifierNode>() {
    override fun create(): ExpansionSourceModifierNode = ExpansionSourceModifierNode(source)

    override fun update(node: ExpansionSourceModifierNode) {
        node.updateSource(source)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "expansionSource"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ExpansionSourceModifierElement) return false
        return source === other.source
    }

    override fun hashCode(): Int = System.identityHashCode(source)
}

private class ExpansionSourceModifierNode(
    private var source: ExpansionSource,
) : LayoutModifierNode,
    DrawModifierNode,
    CompositionLocalConsumerModifierNode,
    Modifier.Node() {
    private var activeMotion: app.vibra.ui.shell.PageMotion? = null

    private fun attachToMotion() {
        val motion = currentValueOf(LocalPageMotion)
        val disabled = currentValueOf(LocalReducedMotion)
        val view = currentValueOf(LocalView)
        if (motion != null && !disabled && (motion.ownerView == null || motion.ownerView === view)) {
            source.coordinatesProvider = { if (isAttached) requireLayoutCoordinates() else null }
            motion.registerExpansion(source)
            activeMotion = motion
        } else {
            activeMotion = null
        }
    }

    private fun detachFromMotion() {
        source.coordinatesProvider = null
        activeMotion?.unregisterExpansion(source)
        activeMotion = null
    }

    fun updateSource(newSource: ExpansionSource) {
        if (source === newSource) return
        if (isAttached) detachFromMotion()
        source = newSource
        if (isAttached) attachToMotion()
    }

    override fun onAttach() {
        attachToMotion()
    }

    override fun onDetach() {
        detachFromMotion()
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val motion = activeMotion
            val session = source.returningSession
            if (motion != null && session != null && session.returning && session.source === source) {
                val window = motion.window
                if (window.width > 0 && window.height > 0) {
                    val windowSize = Size(window.width.toFloat(), window.height.toFloat())
                    placeable.placeWithLayer(0, 0) {
                        val origin = source.bounds ?: session.bounds
                        val pose =
                            ExpansionPose.returnLanding(
                                origin = origin,
                                window = windowSize,
                                progress = session.progress().coerceIn(0f, 1f),
                            )
                        scaleX = pose.scale
                        scaleY = pose.scale
                        translationX = pose.translationX
                        translationY = pose.translationY
                    }
                    return@layout
                }
            }
            placeable.place(0, 0)
        }
    }

    override fun ContentDrawScope.draw() {
        val motion = activeMotion
        val session = motion?.expansion
        if (motion == null || session?.source !== source) {
            drawContent()
            return
        }
        val progress = session.progress()
        val allowNewPairs = session.returning || progress < PairingLimit
        val pairsChanged =
            (allowNewPairs || session.parts.isNotEmpty()) &&
                session.preparePairs(motion.expansionElements, allowNewPairs)
        if (session.returning) {
            // The real card is the landing surface and stays visible beneath the page.
            drawContent()
            return
        }
        if (session.layer == null || pairsChanged) {
            val coordinates = source.coordinates?.takeIf { it.isAttached }
            if (coordinates == null) {
                drawContent()
                return
            }
            val context = currentValueOf(LocalGraphicsContext)
            val layer =
                session.layer ?: context.createGraphicsLayer().also { captured ->
                    session.release = { context.releaseGraphicsLayer(captured) }
                }
            session.layerOrigin = source.bounds?.topLeft ?: coordinates.localToWindow(Offset.Zero)
            session.recordingBody = true
            try {
                layer.record { this@draw.drawContent() }
            } finally {
                session.recordingBody = false
            }
            session.layer = layer
        }
        // Drawing the snapshot and publishing it happen on different nodes. Leave the
        // source visible until the overlay has actually picked it up.
        if (!session.overlayDrawing) drawContent()
    }
}

/** Registration wraps the actual click, including keyboard and accessibility activation. */
internal fun Modifier.expandingClick(
    onClick: () -> Unit,
    color: Color = Color.Transparent,
    shape: Shape? = null,
    build: @Composable Modifier.(() -> Unit) -> Modifier,
): Modifier = composed {
    val hosted = LocalHostedExpansionSource.current
    val source = hosted ?: rememberExpansionSource()
    val motion = LocalPageMotion.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    source?.color = color
    source?.cornerRadii = {
        val size = source.coordinates?.size
        if (shape == null || size == null || size.width <= 0 || size.height <= 0) {
            null
        } else {
            extractCornerRadiiPx(shape, Size(size.width.toFloat(), size.height.toFloat()), direction, density)
        }
    }
    source?.cornerRadius = { source.cornerRadii()?.topLeft }
    val sourceMod = if (hosted != null) this else this.expansionSource(source)
    sourceMod.build {
        if (source != null) motion?.prepareExpansion(source)
        onClick()
    }
}

/** Draw-only overlay; no input handlers or duplicate accessibility nodes. */
@Composable
fun ExpansionOverlay(session: ExpansionSession?, offset: () -> Offset, modifier: Modifier = Modifier) {
    if (session == null) return

    val corners = rememberScreenCorners().pixels(LocalDensity.current)
    val clip = remember(session) { Path() }
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val p = session.progress().coerceIn(0f, 1f)
            val layer = session.layer
            if (p >= 1f) return@Canvas
            if (layer == null && session.parts.isEmpty()) return@Canvas
            if (!session.overlayDrawing) session.overlayDrawing = true

            // PageFrame owns the surface and dissolves cleanly on return directly into the live card
            // underneath, so only draw the captured source card snapshot while opening.
            val alpha = if (session.returning) 0f else ExpansionPose.sourceAlpha(p)
            val windowOffset = offset()
            if (layer != null && alpha > 0f) {
                val start = session.bounds.translate(-windowOffset)
                val frame = PagePose.originRect(start, size, p)
                val factor = ExpansionPose.sourceScale(start.size, frame.size, p)
                val halfWidth = start.width * factor / 2f
                val halfHeight = start.height * factor / 2f
                val visible = Rect(frame.center - Offset(halfWidth, halfHeight), frame.center + Offset(halfWidth, halfHeight))
                val origin = visible.topLeft + (session.layerOrigin - session.bounds.topLeft) * factor
                clip.reset()
                clip.addRoundRect(
                    corners.roundRect(
                        rect = frame,
                        from = session.originCorners,
                        progress = PagePose.cornerProgress(p),
                    ),
                )
                clipPath(clip) {
                    clipRect(visible.left, visible.top, visible.right, visible.bottom) {
                        translate(origin.x, origin.y) {
                            scale(factor, factor, Offset.Zero) {
                                layer.alpha = alpha
                                drawLayer(layer)
                            }
                        }
                    }
                }
            }
            session.parts.filter { it.sourceArtwork == null }.forEach { part ->
                val bounds = ExpansionPose.interpolate(part.from, part.to, p).translate(-windowOffset)
                // Keep a single title visible, including the frame where typography changes.
                val title = if (p < 0.5f) part.sourceLayer ?: part.targetLayer else part.targetLayer ?: part.sourceLayer
                title?.let { drawExpansionLayer(it, bounds, ExpansionPose.titleOpacity(p)) }
            }
            session.parts.forEach { part ->
                drawExpansionArtwork(part, session.returning, p, windowOffset)
            }
        }
    }
}

private fun DrawScope.drawExpansionArtwork(part: ExpansionPart, returning: Boolean, progress: Float, windowOffset: Offset) {
    val source = part.sourceArtwork ?: return
    val target = part.targetArtwork ?: source
    val alpha = if (returning) (progress / 0.08f).coerceIn(0f, 1f) else 1f
    if (alpha <= 0f) return

    // Freeze the pixels and outline at the first draw. Rebinding the loaded header
    // may change a Coil painter, but it must not reset the current frame.
    if (part.firstPainter == null) {
        val sourcePainter = source.painter?.value
        val targetPainter = target.painter?.value ?: part.target.artwork?.painter?.value
        part.firstPainter = sourcePainter ?: targetPainter ?: return
        part.secondPainter = targetPainter?.takeIf { sourcePainter != null && it !== sourcePainter }
    }
    val painter = part.firstPainter ?: return
    val morph = part.artworkMorph ?: ArtworkOutlineMorph(
        source.shape, target.shape, part.from.size, part.to.size, layoutDirection, this,
    ).also { part.artworkMorph = it }
    val bounds = ExpansionPose.interpolate(part.from, part.to, progress).translate(-windowOffset)
    translate(bounds.left, bounds.top) {
        clipPath(morph.pathAt(bounds.size, progress)) {
            if (source.containerColor != Color.Transparent) {
                drawRect(source.containerColor, size = bounds.size, alpha = alpha)
            }
            drawCroppedArtwork(painter, bounds.size, alpha)
            part.secondPainter?.let {
                val blend = ((progress - 0.5f) / 0.4f).coerceIn(0f, 1f)
                drawCroppedArtwork(it, bounds.size, alpha * blend)
            }
        }
    }
    if (!part.artworkDrawn) part.artworkDrawn = true
}

private fun DrawScope.drawCroppedArtwork(painter: Painter, bounds: Size, alpha: Float) {
    if (alpha <= 0f) return
    val intrinsic = painter.intrinsicSize
    val size = if (intrinsic != Size.Unspecified && intrinsic.width > 0f && intrinsic.height > 0f) {
        val scale = maxOf(bounds.width / intrinsic.width, bounds.height / intrinsic.height)
        Size(intrinsic.width * scale, intrinsic.height * scale)
    } else {
        bounds
    }
    translate((bounds.width - size.width) / 2f, (bounds.height - size.height) / 2f) {
        with(painter) { draw(size, alpha = alpha) }
    }
}

private fun DrawScope.drawExpansionLayer(layer: GraphicsLayer, bounds: Rect, opacity: Float) {
    if (opacity <= 0f) return
    // Uniform fit keeps glyphs, artwork and pre-laid-out text undistorted.
    val factor = minOf(bounds.width / layer.size.width.coerceAtLeast(1), bounds.height / layer.size.height.coerceAtLeast(1))
    translate(bounds.center.x - layer.size.width * factor / 2, bounds.center.y - layer.size.height * factor / 2) {
        scale(factor, factor, Offset.Zero) { layer.alpha = opacity; drawLayer(layer) }
    }
}

/** A role-specific endpoint, scoped to its actual navigation entry. */
data class ExpansionArtworkContent(
    val url: String,
    val shape: Shape,
    val sizePx: Int,
    val containerColor: Color,
    val label: String? = null,
    val painter: State<Painter?>? = null,
)

internal class ExpansionElement(
    val owner: String,
    val key: String,
    val role: String,
    val primary: Boolean,
    private val page: app.vibra.ui.shell.PageFlight? = null,
) {
    val pairingKey = "$role:$key"
    var artwork: ExpansionArtworkContent? = null
    var coordinatesProvider: (() -> LayoutCoordinates?)? = null
    private var fallbackCoordinates: LayoutCoordinates? = null
    var coordinates: LayoutCoordinates?
        get() = (coordinatesProvider?.invoke() ?: fallbackCoordinates)?.takeIf { it.isAttached }
        set(value) {
            fallbackCoordinates = value
            if (value == null) coordinatesProvider = null
        }

    fun restBounds(): Rect? {
        val coords = coordinates ?: return null
        return page?.restBoundsInWindow(coords)
    }
}

internal class ExpansionPart(
    val source: ExpansionElement,
    target: ExpansionElement,
    val from: Rect,
    val to: Rect,
) {
    var target by mutableStateOf(target)
    val sourceArtwork = source.artwork
    val targetArtwork = target.artwork
    var firstPainter: Painter? = null
    var secondPainter: Painter? = null
    var artworkMorph: ArtworkOutlineMorph? = null
    var artworkDrawn by mutableStateOf(false)
    var sourceLayer by mutableStateOf<GraphicsLayer?>(null)
    var targetLayer by mutableStateOf<GraphicsLayer?>(null)
}

internal fun selectExpansionTarget(
    source: ExpansionElement,
    candidates: List<ExpansionElement>,
    targets: List<ExpansionElement>,
    hero: ExpansionElement?,
): ExpansionElement? {
    // The clicked card and this navigation entry already identify the media. Resized
    // URLs and refreshed labels must not break a unique card-to-hero match.
    if (hero != null && candidates.count { it.role == source.role } == 1) return hero
    return targets.singleOrNull { it.key == source.key }
}

/**
 * Marks matching visual content. Only unique endpoints on the selected destination match;
 * repeated artwork in a list never steals the selected card's flight. Missing endpoints
 * keep the card's own geometry while the destination is being measured.
 */
fun Modifier.expansionElement(
    key: String?,
    role: String,
    artwork: ExpansionArtworkContent? = null,
    primary: Boolean = false,
): Modifier =
    if (key == null) {
        this
    } else {
        this.then(ExpansionTargetModifierElement(key, role, artwork, primary))
    }

private class ExpansionTargetModifierElement(
    private val key: String,
    private val role: String,
    private val artwork: ExpansionArtworkContent?,
    private val primary: Boolean,
) : ModifierNodeElement<ExpansionTargetModifierNode>() {
    override fun create(): ExpansionTargetModifierNode =
        ExpansionTargetModifierNode(key, role, artwork, primary)

    override fun update(node: ExpansionTargetModifierNode) {
        node.updateTarget(key, role, artwork, primary)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "expansionElement"
        properties["key"] = key
        properties["role"] = role
        properties["primary"] = primary
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ExpansionTargetModifierElement) return false
        return key == other.key &&
            role == other.role &&
            artwork == other.artwork &&
            primary == other.primary
    }

    override fun hashCode(): Int {
        var result = key.hashCode()
        result = 31 * result + role.hashCode()
        result = 31 * result + (artwork?.hashCode() ?: 0)
        result = 31 * result + primary.hashCode()
        return result
    }
}

private class ExpansionTargetModifierNode(
    private var key: String,
    private var role: String,
    private var artwork: ExpansionArtworkContent?,
    private var primary: Boolean,
) : DrawModifierNode, CompositionLocalConsumerModifierNode, Modifier.Node() {
    private var activeMotion: app.vibra.ui.shell.PageMotion? = null
    private var element: ExpansionElement? = null

    private fun attachElement() {
        val page = currentValueOf(LocalPageFlight)
        val motion = currentValueOf(LocalPageMotion)
        val disabled = currentValueOf(LocalReducedMotion)
        val view = currentValueOf(LocalView)
        if (page != null && motion != null && !disabled && (motion.ownerView == null || motion.ownerView === view)) {
            val el =
                ExpansionElement(page.entryId, key, role, primary, page).apply {
                    this.artwork = this@ExpansionTargetModifierNode.artwork
                    this.coordinatesProvider = { if (isAttached) requireLayoutCoordinates() else null }
                }
            motion.expansionElements.add(el)
            element = el
            activeMotion = motion
        } else {
            element = null
            activeMotion = null
        }
    }

    private fun detachElement() {
        element?.let { el ->
            el.coordinatesProvider = null
            activeMotion?.expansionElements?.remove(el)
        }
        element = null
        activeMotion = null
    }

    fun updateTarget(
        newKey: String,
        newRole: String,
        newArtwork: ExpansionArtworkContent?,
        newPrimary: Boolean,
    ) {
        val identityChanged = key != newKey || role != newRole || primary != newPrimary
        key = newKey
        role = newRole
        artwork = newArtwork
        primary = newPrimary
        if (identityChanged) {
            if (isAttached) {
                detachElement()
                attachElement()
            }
        } else {
            element?.artwork = newArtwork
        }
    }

    override fun onAttach() {
        attachElement()
    }

    override fun onDetach() {
        detachElement()
    }

    override fun ContentDrawScope.draw() {
        val motion = activeMotion
        val el = element
        val session = motion?.expansion
        if (motion == null || el == null) {
            drawContent()
            return
        }
        // Only potential target endpoints follow progress. Other visible rows draw once,
        // rather than every frame of an unrelated card's transition.
        if (session != null && (el.owner == session.entry || el.owner == session.source.owner) && el.pairingKey in session.candidateKeys) {
            session.progress()
        }
        if (session == null) {
            drawContent()
            return
        }
        val part = session.parts.firstOrNull { it.target === el || it.source === el }
        if (part != null) {
            if ((!session.overlayDrawing && !session.recordingBody) || (part.target === el && session.progress() >= 1f)) {
                drawContent()
                return
            }
            val target = part.target === el
            val liveLanding = session.returning && !target
            if (part.sourceArtwork != null && part.targetArtwork != null) {
                val hasPixels = part.artworkDrawn || part.sourceArtwork.painter?.value != null || part.targetArtwork.painter?.value != null
                if (liveLanding || !hasPixels || (!part.artworkDrawn && !session.recordingBody)) drawContent()
                return
            }
            val layer = if (target) part.targetLayer else part.sourceLayer
            if (layer == null) {
                val context = currentValueOf(LocalGraphicsContext)
                val captured = context.createGraphicsLayer()
                captured.record { this@draw.drawContent() }
                if (target) part.targetLayer = captured else part.sourceLayer = captured
                session.resources.add { context.releaseGraphicsLayer(captured) }
                if (!session.recordingBody) drawContent()
            }
            return
        }
        drawContent()
    }
}

@Immutable
internal data class ReturnLandingPose(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
) {
    companion object {
        val Rest = ReturnLandingPose(scale = 1f, translationX = 0f, translationY = 0f)
    }
}

internal object ExpansionPose {
    /** Progress window near the end of close where the destination element visibly settles into place. */
    const val ReturnLandingSpan = 0.44f

    fun interpolate(from: Rect, to: Rect, p: Float): Rect = Rect(
        from.left + (to.left - from.left)*p, from.top + (to.top - from.top)*p,
        from.right + (to.right - from.right)*p, from.bottom + (to.bottom - from.bottom)*p,
    )
    fun sourceAlpha(progress: Float): Float = (1f - (progress - 0.08f) / 0.47f).coerceIn(0f, 1f)

    fun titleOpacity(progress: Float): Float =
        1f - 0.15f * (1f - kotlin.math.abs(progress - 0.5f) / 0.10f).coerceIn(0f, 1f)

    fun sourceScale(source: Size, frame: Size, progress: Float): Float =
        minOf(maxOf(frame.width / source.width, frame.height / source.height), 1f + progress * 2f)

    /**
     * Gentle landing follow for the destination element during close: as the closing page dissolves
     * near [ReturnLandingSpan] -> 0, the target card scales down slightly and glides along the exact
     * shrinking trajectory into its resting bounds instead of sitting static.
     */
    fun returnLanding(
        origin: Rect,
        window: Size,
        progress: Float,
    ): ReturnLandingPose {
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0.0005f || origin.width <= 0f || origin.height <= 0f || window.width <= 0f || window.height <= 0f) {
            return ReturnLandingPose.Rest
        }
        val u = (p / ReturnLandingSpan).coerceIn(0f, 1f)
        // Soft ease-out ceiling so near p = 0 the card inherits the exact closing spring deceleration.
        val eased = u * (2f - u)
        val roomScaleX = (window.width / origin.width - 1f).coerceAtLeast(0f)
        val maxExtraScale = minOf(0.14f, maxOf(0.045f, roomScaleX * 0.28f))
        val scale = 1f + maxExtraScale * eased

        // Compute the shrinking page's center at the clamped landing progress so direction matches 1:1.
        val effectiveP = p.coerceAtMost(ReturnLandingSpan)
        val frame = PagePose.originRect(origin, window, effectiveP)
        val maxShiftX = minOf(origin.width * 0.20f, window.width * 0.055f)
        val maxShiftY = minOf(origin.height * 0.24f, window.height * 0.032f)
        val tx = ((frame.center.x - origin.center.x) * 0.28f).coerceIn(-maxShiftX, maxShiftX)
        val ty = ((frame.center.y - origin.center.y) * 0.28f).coerceIn(-maxShiftY, maxShiftY)
        return ReturnLandingPose(scale = scale, translationX = tx, translationY = ty)
    }
}

private const val PairingLimit = 0.55f
