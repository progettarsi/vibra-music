/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.shell

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavBackStackEntry
import app.vibra.ui.components.LocalScreenHazeSourceRegistry
import app.vibra.ui.components.LocalSharedBlurFrozen
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.vibraFrozenSnapshot
import app.vibra.ui.motion.ExpansionSession
import app.vibra.ui.motion.ExpansionSource
import app.vibra.ui.motion.Liquid
import app.vibra.ui.motion.OpeningMediaPreview
import app.vibra.ui.motion.VibraNavTransitionProfile
import app.vibra.ui.motion.VibraNavTransitions
import app.vibra.ui.motion.rememberReducedMotion
import app.vibra.ui.motion.rememberScreenCorners
import app.vibra.ui.theme.WindowCornerPixels
import dev.chrisbanes.haze.rememberHazeState

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  PAGE MOTION — unified iOS-depth spatial grammar for every screen transition
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Every transition maps to one of three centralized profiles ([VibraNavTransitions]):
 *
 *   • DEPTH_ZOOM       default drill-down (Settings, Search/Player/Menu drill-downs,
 *                      deep links, engine routes): incoming page zooms in cleanly
 *                      (0.92f -> 1f + quick fade + display-concentric rounded clip),
 *                      while the underneath page recedes in depth (1f -> 0.94f +
 *                      display-concentric rounded clip + opaque black scrim 0..0.35f,
 *                      zero transition blur for stable 120 Hz).
 *   • ORIGIN           explicit [ExpansionSource] card (cover/title flight) or explicit
 *                      Dock Avatar -> Profile ([AvatarFlightOverlay]): top page grows
 *                      out of and shrinks back into its source while the underneath
 *                      page uses the same iOS depth retreat.
 *   • SHARED_ELEMENT   active [StatsFlightOverlay] (Profile <-> Stats) or [MoodFlightOverlay]
 *                      (Search -> Mood -> Dock): incoming page uses clean fade without
 *                      conflicting global scaleIn; underneath recedes gently (0.96f +
 *                      display-concentric rounded clip + scrim 0.30f). Falls back to
 *                      DEPTH_ZOOM when no flight session is active.
 *
 *  All poses render strictly in graphicsLayer / drawWithContent (0 recompositions/frame),
 *  driven by NavHost's native AnimatedVisibilityScope.transition so Predictive Back
 *  finger-scrubbing and zIndex ordering (top always above under) work natively.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/** How a page enters and leaves; see the file header. */
internal enum class PageStyle {
    Origin,
    DepthZoom,
    SharedElement,
    ;

    fun toProfile(): VibraNavTransitionProfile =
        when (this) {
            Origin -> VibraNavTransitionProfile.OriginExpand
            DepthZoom -> VibraNavTransitionProfile.DepthZoom
            SharedElement -> VibraNavTransitionProfile.SharedElementFriendly
        }
}

/**
 * The element a page grew out of: [bounds] in window coordinates, on the page [hostId],
 * in a window of size [window] (a rotation invalidates it).
 */
@Immutable
internal data class PageOrigin(
    val bounds: Rect,
    val cornerPx: Float,
    val hostId: String,
    val window: IntSize,
    val corners: WindowCornerPixels = WindowCornerPixels.uniform(cornerPx),
)

/** A page's part in the transition it last joined: the page that moves, or the one beneath. */
@Immutable
internal data class PageRole(
    val top: Boolean,
    val style: PageStyle,
    val origin: PageOrigin?,
    val predictive: Boolean,
    val isPop: Boolean = false,
    val isStatsMorph: Boolean = false,
)

/**
 * Unscaled root window origin supplied by [VibraAppShell] so [PageFrame] coordinate math stays
 * invariant even when [VibraNavHost] applies [VibraNavTransitionProfile.OverlayDepth] scaling.
 */
internal val LocalShellOffset = staticCompositionLocalOf<(() -> Offset)?> { null }

/**
 * The shell's record of where pages came from, shared by the NavHost transitions (which
 * decide each page's [PageRole]) and every [PageFrame] (which draws it).
 *
 * Roles are stored in a snapshot state map (mutated only on discrete navigation transitions,
 * never per frame) so shell-hoisted overlays reactively update their z-ordering via
 * [PageFlight.isTopOverlay], while per-frame animation stays strictly in the draw/layer phase.
 */
@Stable
class PageMotion {
    internal var ownerView: android.view.View? = null
    internal var clock: () -> Long = SystemClock::uptimeMillis
    internal var statsFlight: StatsFlightController? = null
    internal var moodFlight: MoodFlightController? = null
    internal val expansionElements = LinkedHashSet<app.vibra.ui.motion.ExpansionElement>()
    var expansion by mutableStateOf<ExpansionSession?>(null)
        private set
    private var pendingExpansion: ExpansionSource? = null
    private var pendingTime = 0L
    private var pendingDockAvatarBounds: Rect? = null
    private var pendingDockAvatarTime = 0L
    private val expansionOrigins = HashMap<String, String>()
    private val expansionSources = HashMap<String, ExpansionSource>()
    private val expansionDescriptors = HashMap<String, ExpansionSource>()
    private val expansionKeys = HashMap<String, Set<String>>()
    private val mediaPreviews = mutableStateMapOf<String, OpeningMediaPreview>()

    internal fun mediaPreview(entry: String): OpeningMediaPreview? = mediaPreviews[entry]

    internal fun registerExpansion(source: ExpansionSource) {
        expansionSources[source.id] = source
        expansion?.takeIf { it.source.id == source.id }?.let { active ->
            if (active.source !== source) {
                active.source.returningSession = null
                active.source = source
            }
            if (active.returning) {
                source.returningSession = active
            }
        }
    }

    internal fun unregisterExpansion(source: ExpansionSource) {
        if (expansionSources[source.id] === source) expansionSources.remove(source.id)
        if (source.returningSession != null && expansion?.source !== source) {
            source.returningSession = null
        }
    }

    internal fun disposeExpansion() {
        expansion?.dispose()
        expansion = null
        pendingExpansion = null
        pendingDockAvatarBounds = null
    }

    fun prepareExpansion(source: ExpansionSource) {
        pendingExpansion = source
        pendingTime = clock()
        pendingDockAvatarBounds = null
    }

    /**
     * Explicit origin handoff for the Dock's circular Profile avatar button (which lives in
     * [VibraAppShell] outside any [PageFrame], so it cannot hold a page-scoped [ExpansionSource]).
     */
    fun prepareDockAvatarOrigin(bounds: Rect?) {
        pendingExpansion = null
        if (bounds != null && bounds.width > 0f && bounds.height > 0f) {
            pendingDockAvatarBounds = bounds
            pendingDockAvatarTime = clock()
        } else {
            pendingDockAvatarBounds = null
        }
    }

    /** Retain the source before asynchronous work, then bind it only when navigation occurs. */
    fun pendingExpansionSource(): ExpansionSource? = pendingExpansion

    fun navigateFrom(source: ExpansionSource?, navigate: () -> Unit) {
        pendingExpansion = null
        pendingDockAvatarBounds = null
        if (source != null && expansionSources[source.id] === source && source.bounds != null) prepareExpansion(source)
        navigate()
    }

    private fun startExpansion(source: ExpansionSource?, entry: String, origin: PageOrigin?, returning: Boolean = false) {
        val previousProgress = expansion?.takeIf { it.entry == entry }?.progress
        expansion?.dispose()
        expansion = if (source != null && origin != null) {
            ExpansionSession(
                source, origin.bounds, entry,
                initialProgress = if (returning) 1f else 0f,
                originCornerPx = origin.cornerPx,
                originCorners = origin.corners,
                returning = returning,
            ).also { session ->
                if (returning) source.returningSession = session
                if (previousProgress != null) session.progress = previousProgress
                session.candidateKeys.addAll(expansionKeys[entry].orEmpty())
                expansionElements.forEach { element ->
                    val coordinates = element.coordinates
                    val elementBounds =
                        element.restBounds() ?: coordinates?.takeIf { it.isAttached }?.boundsInWindow()
                    if (element.owner == source.owner && elementBounds != null && elementBounds.overlaps(origin.bounds)) {
                        session.candidateKeys.add(element.pairingKey)
                    }
                }
            }
        } else {
            null
        }
    }

    internal fun finishExpansion(session: ExpansionSession, restoreFocus: Boolean = false) {
        if (expansion === session) {
            session.dispose()
            expansion = null
            // A cancelled predictive back can be retried between the same two entries.
            lastTransition = null
            if (restoreFocus) {
                try {
                    expansionSources[session.source.id]?.focus?.requestFocus()
                } catch (_: IllegalStateException) {
                    // Source was detached during navigation.
                }
            }
        }
    }

    /**
     * Called when a page's [AnimatedVisibilityScope.transition] settles cleanly at [EnterExitState.Visible].
     * Clears stale `predictive` flags and [lastTransition] on routes without an [ExpansionSession]
     * (DepthZoom, SharedElement, AvatarFlight) so cancelled predictive backs can be retried cleanly,
     * while guarding against a delayed settle wiping a newer in-flight `forward(A -> B)` transition.
     */
    internal fun onPageSettled(entryId: String) {
        val role = roles[entryId]
        if (role != null && role.predictive) {
            roles[entryId] = role.copy(predictive = false)
        }
        if (role?.top == true || lastTransition?.endsWith(">$entryId") == true) {
            lastTransition = null
        }
        statsFlight?.onTransitionSettled(entryId)
    }

    /**
     * Attempts to bind a returning [session] to the revealed page's live source bounds.
     * Returns `true` once resolved (or if the session is no longer active), and `false`
     * while the revealed page has not yet attached/laid out its source card.
     */
    internal fun tryResolveReturnOrigin(session: ExpansionSession): Boolean {
        if (expansion !== session || !session.returning) return true
        val role = roles[session.entry] ?: return true
        val original = role.origin ?: return true
        val actual = expansionSources[session.source.id]?.bounds ?: return false
        if (actual != original.bounds) {
            val origin = original.copy(bounds = actual)
            roles[session.entry] = role.copy(origin = origin)
            roles[original.hostId]?.let { roles[original.hostId] = it.copy(origin = origin) }
            session.bounds = actual
        }
        return true
    }

    /**
     * Called only after giving the revealed page several frames to lay out its source card.
     * If the card is still absent (e.g. feed changed while this page was open), fall back to
     * [PageStyle.DepthZoom] instead of shrinking into stale coordinates.
     */
    internal fun fallbackMissingReturnOrigin(session: ExpansionSession) {
        if (expansion !== session || !session.returning) return
        val role = roles[session.entry] ?: return
        val original = role.origin ?: return
        if (expansionSources[session.source.id]?.bounds != null) {
            tryResolveReturnOrigin(session)
            return
        }
        roles[session.entry] = role.copy(style = PageStyle.DepthZoom, origin = null)
        roles[original.hostId]?.let { roles[original.hostId] = it.copy(style = PageStyle.DepthZoom, origin = null) }
        finishExpansion(session)
    }

    /** Size of the window the pages fill; origins from another size are dropped. */
    internal var window: IntSize = IntSize.Zero

    /** Largest corner radius given to an origin (a row or card, not a pill). */
    internal var maxOriginCornerPx: Float = 0f

    private val origins = HashMap<String, PageOrigin>()
    private val roles = mutableStateMapOf<String, PageRole>()
    private val watched = HashSet<String>()
    internal var lastTransition: String? = null
        private set

    internal fun role(entry: String): PageRole? = roles[entry]

    /** [to] is opened on top of [from]. */
    internal fun forward(
        from: NavBackStackEntry,
        to: NavBackStackEntry,
    ) {
        val isStatsMorph =
            from.destination.route == VibraRoutes.Profile &&
                to.destination.route == VibraRoutes.Stats &&
                statsFlight?.canMorphForward(window) == true &&
                statsFlight?.statsBounds?.isValid() == true
        val isMoodFlight =
            to.destination.route == VibraRoutes.MoodPattern &&
                moodFlight?.activeSession != null
        val toIsProfile = to.destination.route == VibraRoutes.Profile
        forward(
            fromId = from.id,
            toId = to.id,
            isStatsMorph = isStatsMorph,
            isMoodFlight = isMoodFlight,
            toIsProfile = toIsProfile,
        )
    }

    internal fun forward(
        fromId: String,
        toId: String,
        isStatsMorph: Boolean = false,
        isMoodFlight: Boolean = false,
        toIsProfile: Boolean = false,
    ) {
        if (fromId == toId) {
            statsFlight?.cancelFlight()
            return
        }
        // During a predictive back gesture (especially when triggered quickly after opening),
        // NavHost can drop inPredictiveBack to false while isPop is still false and invoke
        // enterTransition/exitTransition with (B -> A) right after pop(B -> A, predictive = true).
        // Never overwrite an active pop or treat returning to B's own origin host as a forward DepthZoom.
        if (lastTransition == "gesture:$fromId>$toId" || lastTransition == "back:$fromId>$toId") return
        if (origins[fromId]?.hostId == toId) return
        if (!begin("forward", fromId, toId)) return

        val dockBounds =
            pendingDockAvatarBounds?.takeIf {
                toIsProfile &&
                    clock() - pendingDockAvatarTime in 0..TapToNavigationMillis &&
                    it.overlaps(Rect(0f, 0f, window.width.toFloat(), window.height.toFloat()))
            }
        pendingDockAvatarBounds = null

        val source =
            pendingExpansion?.takeIf {
                !isStatsMorph &&
                    !isMoodFlight &&
                    it.owner == fromId &&
                    clock() - pendingTime in 0..TapToNavigationMillis &&
                    it.bounds?.overlaps(Rect(0f, 0f, window.width.toFloat(), window.height.toFloat())) == true
            }
        pendingExpansion = null

        if (isStatsMorph || isMoodFlight) {
            origins.remove(toId)
            if (isStatsMorph) {
                statsFlight?.onForwardStarted(toId)
            } else {
                statsFlight?.cancelFlight()
            }
            assign(
                topId = toId,
                underId = fromId,
                style = PageStyle.SharedElement,
                origin = null,
                predictive = false,
                isPop = false,
                isStatsMorph = isStatsMorph,
            )
            return
        }
        statsFlight?.cancelFlight()

        val origin: PageOrigin? =
            when {
                source?.bounds != null -> {
                    val bounds = source.bounds!!
                    val halfMin = bounds.minDimension / 2f
                    val rawCorners = source.cornerRadii()
                    val fallbackCorner = minOf(halfMin, source.cornerRadius() ?: maxOriginCornerPx)
                    val resolvedCorners =
                        rawCorners?.let {
                            WindowCornerPixels(
                                topLeft = it.topLeft.coerceIn(0f, halfMin),
                                topRight = it.topRight.coerceIn(0f, halfMin),
                                bottomRight = it.bottomRight.coerceIn(0f, halfMin),
                                bottomLeft = it.bottomLeft.coerceIn(0f, halfMin),
                            )
                        } ?: WindowCornerPixels.uniform(fallbackCorner)
                    PageOrigin(
                        bounds = bounds,
                        cornerPx = resolvedCorners.topLeft,
                        hostId = fromId,
                        window = window,
                        corners = resolvedCorners,
                    )
                }

                dockBounds != null -> {
                    val radius = dockBounds.minDimension / 2f
                    PageOrigin(
                        bounds = dockBounds,
                        cornerPx = radius,
                        hostId = fromId,
                        window = window,
                        corners = WindowCornerPixels.uniform(radius),
                    )
                }

                else -> null
            }

        if (source != null) expansionOrigins[toId] = source.id
        if (source != null) expansionDescriptors[toId] = source
        if (source != null && origin != null) {
            val elements = source.elementsInside(expansionElements, origin.bounds)
            val artwork =
                elements.firstOrNull { it.artwork != null && it.primary }?.artwork
                    ?: elements.firstOrNull { it.artwork != null }?.artwork
            val title = elements.firstOrNull { it.role == "title" }?.key ?: artwork?.label
            if (artwork != null) {
                mediaPreviews[toId] =
                    OpeningMediaPreview(
                        title = title.orEmpty(),
                        thumbnailUrl = artwork.url,
                        sizePx = artwork.sizePx,
                        painter = artwork.painter?.value,
                    )
            }
        }
        startExpansion(source, toId, origin)
        expansion?.let { expansionKeys[toId] = it.candidateKeys.toSet() }
        if (origin != null) origins[toId] = origin else origins.remove(toId)

        val profile =
            VibraNavTransitions.resolveProfile(
                hasActiveStatsMorph = false,
                hasActiveMoodFlight = false,
                hasExplicitOrigin = origin != null,
            )
        assign(
            topId = toId,
            underId = fromId,
            style = profile.toPageStyle(),
            origin = origin,
            predictive = false,
            isPop = false,
            isStatsMorph = false,
        )
    }

    /** [from] is closed, revealing [to]; [predictive] while a back gesture drives it. */
    internal fun pop(
        from: NavBackStackEntry,
        to: NavBackStackEntry,
        predictive: Boolean,
    ) {
        val isStatsMorph =
            from.destination.route == VibraRoutes.Stats &&
                to.destination.route == VibraRoutes.Profile &&
                statsFlight?.canMorphReturn(window) == true
        val isMoodFlight =
            from.destination.route == VibraRoutes.MoodPattern &&
                moodFlight?.activeSession != null
        pop(
            fromId = from.id,
            toId = to.id,
            predictive = predictive,
            isStatsMorph = isStatsMorph,
            isMoodFlight = isMoodFlight,
        )
    }

    internal fun pop(
        fromId: String,
        toId: String,
        predictive: Boolean,
        isStatsMorph: Boolean = false,
        isMoodFlight: Boolean = false,
    ) {
        // When back is pressed while a forward transition (A -> B) is still in flight,
        // NavHost's SeekableTransitionState still has currentState == A and can invoke
        // pop transitions with (A -> A) or (A -> B). Preserve the in-flight origin roles
        // and expansion session so B reverses smoothly into its origin instead of jumping.
        if (fromId == toId) return
        if (lastTransition == "forward:$fromId>$toId") return
        if (origins[fromId]?.hostId != toId && origins[toId]?.hostId == fromId) return
        if (!begin(if (predictive) "gesture" else "back", fromId, toId)) return

        if (isStatsMorph || isMoodFlight) {
            if (isStatsMorph) {
                statsFlight?.onReturnStarted(fromId)
            } else {
                statsFlight?.cancelFlight()
            }
            assign(
                topId = fromId,
                underId = toId,
                style = PageStyle.SharedElement,
                origin = null,
                predictive = predictive,
                isPop = true,
                isStatsMorph = isStatsMorph,
            )
            return
        }
        statsFlight?.cancelFlight()

        // Keep the origin fixed for this transition. The source can be reattached by
        // the revealed page after the animation starts, without changing the page's pose.
        var origin = origins[fromId]?.takeIf { it.hostId == toId && it.window == window }
        val sourceId = expansionOrigins[fromId]
        val source = expansionSources[sourceId] ?: expansionDescriptors[fromId]
        if (source?.bounds != null && origin != null) origin = origin.copy(bounds = source.bounds!!)
        startExpansion(source, fromId, origin, returning = true)

        val profile =
            VibraNavTransitions.resolveProfile(
                hasActiveStatsMorph = false,
                hasActiveMoodFlight = false,
                hasExplicitOrigin = origin != null,
            )
        assign(
            topId = fromId,
            underId = toId,
            style = profile.toPageStyle(),
            origin = origin,
            predictive = predictive,
            isPop = true,
            isStatsMorph = false,
        )
    }

    /** Forgets [entry] once it leaves the back stack for good. */
    internal fun watch(entry: NavBackStackEntry) {
        if (!watched.add(entry.id)) return
        entry.lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_DESTROY) {
                    expansion?.takeIf { it.entry == entry.id }?.let { finishExpansion(it) }
                    statsFlight?.onEntryDestroyed(entry.id)
                    origins.remove(entry.id)
                    expansionOrigins.remove(entry.id)
                    expansionDescriptors.remove(entry.id)
                    expansionKeys.remove(entry.id)
                    mediaPreviews.remove(entry.id)
                    roles.remove(entry.id)
                    watched.remove(entry.id)
                }
            },
        )
    }

    /** The NavHost asks for the enter and the exit of one transition: decide it once. */
    private fun begin(
        kind: String,
        fromId: String,
        toId: String,
    ): Boolean {
        val key = "$kind:$fromId>$toId"
        if (key == lastTransition) return false
        lastTransition = key
        return true
    }

    private fun assign(
        topId: String,
        underId: String,
        style: PageStyle,
        origin: PageOrigin?,
        predictive: Boolean,
        isPop: Boolean,
        isStatsMorph: Boolean,
    ) {
        roles[topId] =
            PageRole(
                top = true,
                style = style,
                origin = origin,
                predictive = predictive,
                isPop = isPop,
                isStatsMorph = isStatsMorph,
            )
        roles[underId] =
            PageRole(
                top = false,
                style = style,
                origin = origin,
                predictive = predictive,
                isPop = isPop,
                isStatsMorph = isStatsMorph,
            )
    }
}

private fun VibraNavTransitionProfile.toPageStyle(): PageStyle =
    when (this) {
        VibraNavTransitionProfile.OriginExpand -> PageStyle.Origin
        VibraNavTransitionProfile.SharedElementFriendly -> PageStyle.SharedElement
        VibraNavTransitionProfile.DepthZoom,
        VibraNavTransitionProfile.OverlayDepth,
        -> PageStyle.DepthZoom
    }

/** Shell-wide [PageMotion]; null outside the Vibra shell (pages then never animate). */
val LocalPageMotion = staticCompositionLocalOf<PageMotion?> { null }

/**
 * What a page tells its own content about the transition it is in, so one element of the page
 * can fly on its own between the page and the element the page grew out of (a shared element,
 * e.g. the profile avatar landing in the dock's avatar button).
 *
 * Everything here is read in the draw phase: [progress] reads the page's animated value, so a
 * layer that reads it redraws every frame without recomposing anything.
 */
@Stable
class PageFlight internal constructor(
    internal val entryId: String,
    private val motion: PageMotion?,
    private val shown: () -> Float,
    private val frame: FrameGeometry,
    private val shellOffset: (() -> Offset)? = null,
    private val isExiting: () -> Boolean = { false },
) {
    fun openingMediaPreview(): OpeningMediaPreview? = motion?.mediaPreview(entryId)

    /** Layout coordinates of the page's content root (set by [PageFrame]). */
    internal var contentCoordinates: LayoutCoordinates? = null

    /**
     * The page's pose progress while it grows out of / shrinks into an origin element as the page
     * on top (1 = at rest, 0 = folded into the origin); null in any other situation (at rest,
     * DepthZoom, SharedElement, or the page beneath).
     */
    fun progress(): Float? {
        // Always read the animated value (see the content layer in PageFrame): callers in a layer
        // must stay subscribed to it even while this page is beneath another one.
        val shownNow = shown()
        val role = motion?.role(entry = entryId) ?: return null
        if (!role.top || role.style != PageStyle.Origin || role.origin == null) return null
        val progress = PagePose.progress(shownNow, role.predictive)
        return progress.takeIf { it < 1f }
    }

    /**
     * Single source of truth for Profile <-> Stats 3-card morph: non-null (`0f..1f`) throughout the
     * forward spring, Back spring, predictive back scrub, AND frame 0 of `PostExit` so
     * `vibraFrozenSnapshot` never captures ghost duplicates of the 3 flying cards.
     */
    fun statsMorphProgress(): Float? {
        val shownNow = shown()
        val role = motion?.role(entry = entryId) ?: return null
        if (!role.top || !role.isStatsMorph) return null
        val progress = PagePose.progress(shownNow, role.predictive)
        val exiting = isExiting()
        return if (exiting || progress < 0.999f) progress.coerceIn(0f, 1f) else null
    }

    /**
     * Draw-phase progress (`0f` = Profile at rest, `1f` = Stats covering Profile) driving
     * Profile's directional exit/re-entry choreography (upper profile exits up, Pinned + Library
     * exit down) symmetrically across forward open, Back, and Predictive Back.
     */
    fun statsExitProgress(): Float {
        val shownNow = shown()
        val role = motion?.role(entry = entryId) ?: return 0f
        if (role.top || !role.isStatsMorph) return 0f
        val progress = PagePose.progress(shownNow, role.predictive)
        return (1f - progress).coerceIn(0f, 1f)
    }

    /**
     * Draw-phase progress (`0f` = hidden/dismissed, `1f` = Stats at rest) driving
     * `VibraStatsScreen`'s directional chrome & lower-feed choreography symmetrically across
     * forward open, Back, and Predictive Back.
     */
    fun statsEnterProgress(): Float {
        val shownNow = shown()
        val role = motion?.role(entry = entryId) ?: return 1f
        if (!role.top || !role.isStatsMorph) return 1f
        return PagePose.progress(shownNow, role.predictive).coerceIn(0f, 1f)
    }

    /** Window bounds of the element the page grew out of, while [progress] is not null. */
    fun originBounds(): Rect? = motion?.role(entry = entryId)?.origin?.bounds

    /**
     * Whether this page is currently the foreground (or at-rest) destination, used to order
     * shell-hoisted overlays when two pages with overlays overlap during a transition.
     */
    internal fun isTopOverlay(): Boolean = motion?.role(entry = entryId)?.top != false

    /**
     * Applies this page's container transition pose (`RoundedRectClip`, depth/origin scale, alpha)
     * inside a draw-phase [GraphicsLayerScope]. When [fadeUnderneath] is true (for shell-hoisted
     * overlays rendered above [VibraNavHost]), receding underneath overlays also fade out cleanly
     * so they scale with their owner page without bleeding over the incoming foreground page.
     */
    internal fun GraphicsLayerScope.applyContainerPose(
        screenCorners: WindowCornerPixels,
        reducedMotion: Boolean,
        fadeUnderneath: Boolean = false,
    ) {
        // Always read the animated value first so the layer stays subscribed across role changes.
        val shownNow = shown()
        val role = motion?.role(entry = entryId) ?: return
        val progress = PagePose.progress(shownNow, role.predictive)
        val windowOffset = shellOffset?.invoke() ?: frame.windowOffset
        poseContainer(
            role = role,
            progress = progress,
            windowOffset = windowOffset,
            screenCorners = screenCorners,
            reducedMotion = reducedMotion,
        )
        if (fadeUnderneath && !role.top && !role.isStatsMorph && progress < 1f) {
            alpha = PagePose.underneathOverlayAlpha(progress, reducedMotion)
        }
    }

    /**
     * Applies this page's origin-expansion content scaling/translation inside a draw-phase
     * [GraphicsLayerScope], matching [PageFrame]'s inner content layer pixel-for-pixel.
     */
    internal fun GraphicsLayerScope.applyOriginContentPose(reducedMotion: Boolean) {
        // Read the progress before anything else: a layer only re-runs for the state
        // it read last time. Had it returned early while this page was beneath another
        // (Settings over the profile), it would never pose the page again and the
        // profile would close by being cut away instead of shrinking.
        val shownNow = shown()
        val role = motion?.role(entry = entryId) ?: return
        if (!reducedMotion && role.top && role.style == PageStyle.Origin && role.origin != null) {
            val windowOffset = shellOffset?.invoke() ?: frame.windowOffset
            poseOriginContent(role.origin, PagePose.progress(shownNow, role.predictive), windowOffset)
        }
    }

    /**
     * Where [coordinates] (something inside this page) sits in the window when the page is at
     * rest — i.e. ignoring the page's own transition pose (and any shell overlay scale), which
     * scales and moves the content while it opens or closes.
     */
    fun restBoundsInWindow(coordinates: LayoutCoordinates): Rect? {
        val root = contentCoordinates?.takeIf { it.isAttached } ?: return null
        if (!coordinates.isAttached) return null
        val originOffset = shellOffset?.invoke() ?: frame.windowOffset
        return root.localBoundingBoxOf(coordinates, clipBounds = false).translate(originOffset)
    }
}

/** The [PageFlight] of the page this content belongs to; null outside a Vibra page. */
val LocalPageFlight = staticCompositionLocalOf<PageFlight?> { null }

/**
 * A destination's frame: the opaque page plus the pose of the transition it is in.
 * Two layers: the outer one is the page's container (depth scale, hardware rounded clip matching
 * display corners, opacity, scrim on underneath pages), the inner one its content (scaled to fit
 * the container while it grows out of an origin, frozen on exit via [vibraFrozenSnapshot]).
 */
@Composable
internal fun AnimatedVisibilityScope.PageFrame(
    entry: NavBackStackEntry,
    content: @Composable () -> Unit,
) {
    val motion = LocalPageMotion.current
    val shellOffset = LocalShellOffset.current
    val reducedMotion = rememberReducedMotion()
    // Keep the card-to-page motion visible when Android shortens the animation.
    val originSpringSpec = Liquid.container<Float>(minimumDurationScale = 0.85f)
    val depthEnterSpec = VibraNavTransitions.rememberDepthSpringSpec(isPop = false, reducedMotion = reducedMotion)
    val depthPopSpec = VibraNavTransitions.rememberDepthSpringSpec(isPop = true, reducedMotion = reducedMotion)
    val statsMorphEnterSpec = VibraNavTransitions.rememberStatsMorphSpringSpec(isPop = false, reducedMotion = reducedMotion)
    val statsMorphPopSpec = VibraNavTransitions.rememberStatsMorphSpringSpec(isPop = true, reducedMotion = reducedMotion)
    val depthGestureSpec: FiniteAnimationSpec<Float> = if (reducedMotion) snap() else VibraNavTransitions.DepthGestureSpec
    val originGestureSpec: FiniteAnimationSpec<Float> = if (reducedMotion) snap() else VibraNavTransitions.OriginGestureSpec
    // 1 = the page at rest, 0 = not there (still to come in, or gone).
    val shown =
        transition.animateFloat(
            transitionSpec = {
                val role = motion?.role(entry.id)
                when {
                    reducedMotion -> snap()
                    role?.predictive == true ->
                        if (role.style == PageStyle.Origin) originGestureSpec else depthGestureSpec
                    role?.style == PageStyle.Origin -> originSpringSpec
                    role?.isStatsMorph == true -> if (role.isPop) statsMorphPopSpec else statsMorphEnterSpec
                    role?.isPop == true -> depthPopSpec
                    else -> depthEnterSpec
                }
            },
            label = "page",
        ) { state -> if (state == EnterExitState.Visible) 1f else 0f }
    val screenCorners = rememberScreenCorners().pixels(LocalDensity.current)
    val frame = remember { FrameGeometry() }
    val flight =
        remember(entry, motion, shellOffset) {
            PageFlight(
                entryId = entry.id,
                motion = motion,
                shown = { shown.value },
                frame = frame,
                shellOffset = shellOffset,
                isExiting = { transition.targetState == EnterExitState.PostExit },
            )
        }
    val background = MaterialTheme.colorScheme.background
    // Isolate exiting top pages onto their own HazeState so their glass buttons always blur the
    // closing screen itself instead of sampling the revealed origin screen behind them.
    // Keep a SINGLE CompositionLocalProvider slot group so transitioning into/out of PostExit
    // NEVER disposes and recreates the screen (which would wipe rememberSaveable expansion IDs
    // and reset page state/backgrounds mid-animation).
    val currentRole = motion?.role(entry.id)
    val isExiting = transition.targetState == EnterExitState.PostExit
    val isExitingTop = isExiting && currentRole?.top == true
    val isStatsMorphExit = isExitingTop && currentRole.isStatsMorph
    val isStatsTopPage = currentRole?.top == true && currentRole.isStatsMorph
    val statsFlight = motion?.statsFlight
    DisposableEffect(statsFlight, flight, isStatsTopPage) {
        val provider: (() -> Float?)? = if (isStatsTopPage) flight::statsMorphProgress else null
        if (provider != null) {
            statsFlight?.attachProgress(provider)
        }
        onDispose {
            if (provider != null) {
                statsFlight?.detachProgress(provider)
            }
        }
    }
    val isCoveredPage =
        !isExitingTop &&
            currentRole?.top == false &&
            (transition.currentState != transition.targetState || transition.isRunning)
    val parentHazeState = LocalVibraHazeState.current
    val parentHazeRegistry = LocalScreenHazeSourceRegistry.current
    val exitingHazeState = rememberHazeState()
    DisposableEffect(entry, motion) {
        motion?.watch(entry)
        onDispose { motion?.expansion?.takeIf { it.entry == entry.id }?.let { motion.finishExpansion(it) } }
    }
    LaunchedEffect(entry.id, motion) {
        snapshotFlow {
            transition.currentState == transition.targetState &&
                !transition.isRunning &&
                transition.currentState == EnterExitState.Visible
        }.collect { settled ->
            if (settled) motion?.onPageSettled(entry.id)
        }
    }
    val session = motion?.expansion?.takeIf { it.entry == entry.id }
    if (session != null) {
        SideEffect {
            session.progress = { PagePose.progress(shown.value, motion.role(entry.id)?.predictive == true) }
        }
        LaunchedEffect(session) {
            try {
                if (session.returning) {
                    var resolved = motion.tryResolveReturnOrigin(session)
                    if (!resolved) {
                        for (frameIndex in 0 until ReturnOriginResolveFrames) {
                            withFrameNanos { }
                            if (motion.tryResolveReturnOrigin(session)) {
                                resolved = true
                                break
                            }
                        }
                    }
                    if (!resolved) {
                        motion.fallbackMissingReturnOrigin(session)
                    }
                }
                snapshotFlow { transition.currentState == transition.targetState && !transition.isRunning }
                    .collect { settled -> if (settled) motion.finishExpansion(session, restoreFocus = shown.value < 0.001f) }
            } finally {
                // Safe teardown cleanup only: finishExpansion checks `if (expansion === session)`
                // and never mutates an unrelated active transition or steals focus.
                motion.finishExpansion(session, restoreFocus = false)
            }
        }
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .onPlaced { frame.windowOffset = it.positionInWindow() }
                .graphicsLayer {
                    with(flight) {
                        applyContainerPose(
                            screenCorners = screenCorners,
                            reducedMotion = reducedMotion,
                        )
                    }
                }
                .drawWithContent {
                    val shownNow = shown.value
                    val role = motion?.role(entry.id)
                    val progress = role?.let { PagePose.progress(shownNow, it.predictive) } ?: 1f
                    if (!reducedMotion && role != null && role.top && role.isStatsMorph) {
                        val bgAlpha = StatsTransitionChoreography.statsBackdropAlpha(progress)
                        if (bgAlpha > 0.001f) {
                            drawRect(background, alpha = bgAlpha)
                        }
                    } else {
                        drawRect(background)
                    }
                    drawContent()
                    if (role == null) return@drawWithContent
                    if (!role.top && !role.isStatsMorph) {
                        val scrim =
                            VibraNavTransitions.depthUnderScrim(
                                covered = 1f - progress,
                                profile = role.style.toProfile(),
                                reducedMotion = reducedMotion,
                            )
                        if (scrim > 0f) drawRect(Color.Black, alpha = scrim)
                    }
                },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        with(flight) {
                            applyOriginContentPose(reducedMotion = reducedMotion)
                        }
                    }.onPlaced { flight.contentCoordinates = it }
                    .vibraFrozenSnapshot(frozen = isExitingTop && !isStatsMorphExit),
        ) {
            val providedHaze =
                if (isExitingTop) {
                    LocalVibraHazeState provides exitingHazeState
                } else {
                    LocalVibraHazeState provides parentHazeState
                }
            val providedRegistry =
                if (isExitingTop) {
                    LocalScreenHazeSourceRegistry provides null
                } else {
                    LocalScreenHazeSourceRegistry provides parentHazeRegistry
                }
            CompositionLocalProvider(
                LocalPageFlight provides flight,
                LocalSharedBlurFrozen provides (isCoveredPage || isStatsMorphExit),
                providedHaze,
                providedRegistry,
                content = content,
            )
        }
    }
}

/** Where the frame sits in the window (origins are in window coordinates). */
internal class FrameGeometry {
    var windowOffset: Offset = Offset.Zero
}

private fun GraphicsLayerScope.poseContainer(
    role: PageRole,
    progress: Float,
    windowOffset: Offset,
    screenCorners: WindowCornerPixels,
    reducedMotion: Boolean,
) {
    if (progress >= 1f) return
    if (reducedMotion) {
        if (role.top) alpha = progress.coerceIn(0f, 1f)
        return
    }
    val origin = role.origin
    when {
        // Underneath page: recedes smoothly in depth (1.0f -> 0.94f for DepthZoom/Origin,
        // 1.0f -> 0.96f for SharedElementFriendly) with hardware rounded corners nested to the
        // physical display curvature, matching the incoming foreground page.
        !role.top && role.isStatsMorph -> {
            // Profile underneath Stats stays 1:1 without DepthZoom scale/clip so its internal
            // directional choreography (upper profile -> up, Pinned + Library -> down) reads cleanly.
        }

        !role.top -> {
            val scale = VibraNavTransitions.depthUnderScale(covered = 1f - progress, profile = role.style.toProfile())
            transformOrigin = TransformOrigin.Center
            scaleX = scale
            scaleY = scale
            shape = RoundedRectClip(Rect(Offset.Zero, size), screenCorners)
            clip = true
        }

        role.style == PageStyle.SharedElement && role.isStatsMorph -> {
            // Stats foreground delegates per-section directional motion & alpha to VibraStatsScreen
            // and progressive backdrop reveal to PageFrame.drawWithContent (zero double fade).
            alpha = if (progress <= 0.001f) 0f else 1f
        }

        role.style == PageStyle.SharedElement -> {
            // SharedElementFriendly (Mood): clean fade without global scaleIn so
            // dedicated flight overlays align 1:1 with resting target bounds.
            alpha = progress.coerceIn(0f, 1f)
        }

        role.style == PageStyle.Origin && origin != null -> {
            val rect = PagePose.originRect(origin.bounds.translate(-windowOffset), size, progress)
            shape = RoundedRectClip(
                rect,
                screenCorners,
                origin.corners,
                PagePose.cornerProgress(progress),
            )
            clip = true
            alpha = PagePose.originDissolveAlpha(progress)
        }

        else -> {
            // Default DepthZoom: iOS-style zoom-in / dezoom-out (0.92f <-> 1.0f) + crisp fade +
            // hardware RoundedRectClip matching physical display corners (zero SWPathRenderer).
            val scale = VibraNavTransitions.depthTopScale(progress)
            transformOrigin = TransformOrigin.Center
            scaleX = scale
            scaleY = scale
            alpha = VibraNavTransitions.depthTopAlpha(progress)
            shape = RoundedRectClip(Rect(Offset.Zero, size), screenCorners)
            clip = true
        }
    }
}

/** The content of a page growing out of [origin], scaled to cover the container (it fades under the veil). */
private fun GraphicsLayerScope.poseOriginContent(
    origin: PageOrigin,
    progress: Float,
    windowOffset: Offset,
) {
    if (progress >= 1f) return
    val rect = PagePose.originRect(origin.bounds.translate(-windowOffset), size, progress)
    val scale = PagePose.coverScale(rect.size, size)
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = scale
    scaleY = scale
    translationX = rect.left + (rect.width - size.width * scale) / 2f
    translationY = rect.top
}

/** Clips a layer to [rect] (layer coordinates) with hardware-analytic rounded corners (`Outline.Rounded`). */
internal data class RoundedRectClip(
    private val rect: Rect,
    private val corners: WindowCornerPixels,
    private val from: WindowCornerPixels = WindowCornerPixels.uniform(0f),
    private val progress: Float = 1f,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline =
        if (rect.width <= 0f || rect.height <= 0f) {
            RectangleShape.createOutline(Size.Zero, layoutDirection, density)
        } else {
            Outline.Rounded(corners.roundRect(rect, from, progress))
        }
}

/**
 * Pure geometry helpers for page poses (0 = away, 1 = at rest), testable on JVM and shared
 * between both pages of every transition.
 */
internal object PagePose {
    /** Progress at which corners finish morphing from the origin shape to the physical display corners. */
    const val CornerMorphEnd = 0.85f

    /** Darkening of the page beneath when fully covered (DepthZoom / OriginExpand). */
    const val MaxScrim = VibraNavTransitions.DepthUnderMaxScrim

    /** Opening share over which an origin's container turns opaque. */
    const val ContainerFadeSpan = 0.12f

    /** Share of an origin transition over which the page dissolves cleanly without darkening. */
    const val OriginDissolveSpan = 0.34f

    /** Opening share over which the content fades in once the container is there. */
    const val ContentFadeSpan = 0.40f

    /**
     * The pose's progress for a transition progress [shown]. A back gesture drives the
     * transition linearly with the finger; [GestureEasing] makes the page answer at once
     * and land softly when released.
     */
    fun progress(
        shown: Float,
        predictive: Boolean,
    ): Float = if (predictive) 1f - GestureEasing.transform((1f - shown).coerceIn(0f, 1f)) else shown

    fun lerp(
        start: Float,
        stop: Float,
        fraction: Float,
    ): Float = start + (stop - start) * fraction

    /**
     * Corner radii morph smoothly from the origin element's shape to the physical display shape,
     * reaching the display curvature at [CornerMorphEnd] so the final settle frames match the
     * bezel cleanly. Using pose progress makes the same curve run backwards when the page closes.
     */
    fun cornerProgress(progress: Float): Float =
        (progress.coerceIn(0f, 1f) / CornerMorphEnd).coerceIn(0f, 1f)

    /** The container of a page between its [origin] (0) and the full [page] (1). */
    fun originRect(
        origin: Rect,
        page: Size,
        progress: Float,
    ): Rect =
        Rect(
            left = lerp(origin.left, 0f, progress),
            top = lerp(origin.top, 0f, progress),
            right = lerp(origin.right, page.width, progress),
            bottom = lerp(origin.bottom, page.height, progress),
        )

    /** Uniform scale at which the full [page] covers [container] (no gaps, no stretching). */
    fun coverScale(
        container: Size,
        page: Size,
    ): Float = maxOf(container.width / page.width.coerceAtLeast(1f), container.height / page.height.coerceAtLeast(1f))

    fun containerAlpha(progress: Float): Float = (progress / ContainerFadeSpan).coerceIn(0f, 1f)

    fun originDissolveAlpha(progress: Float): Float = (progress / OriginDissolveSpan).coerceIn(0f, 1f)

    fun contentAlpha(progress: Float): Float = ((progress - ContainerFadeSpan) / ContentFadeSpan).coerceIn(0f, 1f)

    fun scrim(covered: Float): Float =
        VibraNavTransitions.depthUnderScrim(covered, VibraNavTransitionProfile.DepthZoom)

    /**
     * Opacity of a screen-owned floating overlay rendered above [VibraNavHost] (such as Library
     * category chips above the bottom scrim) while its owner page recedes underneath another
     * destination. Fades out over [VibraNavTransitions.DepthTopFadeSpan] so the receding overlay
     * scales/clips with its page without bleeding in front of the incoming foreground screen.
     */
    fun underneathOverlayAlpha(
        progress: Float,
        reducedMotion: Boolean = false,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        if (reducedMotion) return if (p >= 0.999f) 1f else 0f
        val covered = 1f - p
        return (1f - covered / VibraNavTransitions.DepthTopFadeSpan).coerceIn(0f, 1f)
    }
}

/** Close to the finger while swiping (a little ahead of it), soft at the end. */
private val GestureEasing = CubicBezierEasing(0.3f, 0.38f, 0.6f, 1f)

/** A navigation later than this after the tap is not the tap's doing (e.g. a menu item). */
private const val TapToNavigationMillis = 600L

/**
 * Frames to wait for the revealed page to re-attach and lay out its source card before
 * treating the origin as gone (a LazyColumn/LazyRow on 120 Hz can need several frames).
 */
private const val ReturnOriginResolveFrames = 8
