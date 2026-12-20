/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.detail

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.vibra.ui.components.EdgePosition
import app.vibra.ui.components.LocalVibraHazeState
import app.vibra.ui.components.LocalVibraSharedBlur
import app.vibra.ui.components.VibraBlurRegion
import app.vibra.ui.components.VibraBlurTokens
import app.vibra.ui.components.rememberVibraSharedBlurLayer
import app.vibra.ui.components.vibraSharedBlurSource
import app.vibra.ui.components.LocalVirtualizedGlassBackingActive
import app.vibra.ui.components.ProvideVibraBlurStack
import app.vibra.ui.components.VibraBlurredHeader
import app.vibra.ui.components.VibraCollapsibleGlassPillButton
import app.vibra.ui.components.VibraEdgeFade
import app.vibra.ui.components.VibraGlassIconButton
import app.vibra.ui.components.VibraGlassPillButton
import app.vibra.ui.components.VibraGlassRole
import app.vibra.ui.components.VibraMarquee
import app.vibra.ui.components.VibraSkeletonBox
import app.vibra.ui.components.VibraVirtualizedGlassGroupBackdrop
import app.vibra.ui.components.rememberQuantizedEdgeBlur
import app.vibra.ui.components.rememberSkeletonAlphaState
import app.vibra.ui.components.rememberVibraCollapsibleHeaderState
import app.vibra.ui.components.vibraCollapsibleHeaderPointerWatcher
import app.vibra.ui.components.vibraCollapsibleHeaderSpacer
import app.vibra.ui.theme.LocalVibraContentSurfaceTint
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import app.vibra.ui.theme.VibraTheme
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.chrisbanes.haze.hazeSource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.rememberReducedMotion
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R

private val ScatteredBackdropCache = LruCache<String, ImageBitmap>(10)

/**
 * Coherent Noir Moderno scaffold for Artist sub-screens displaying a vertical list (`ArtistSongsScreen`,
 * song mode of `ArtistItemsScreen`).
 *
 * - Clean title-only centered TopBar (no mini-avatar, matching Home & Library).
 * - Dedicated top-right `Shuffle` glass button on the TopBar rail when [onShuffle] is provided.
 * - Optional organic scattered multi-cover blurred backdrop ([useScatteredBackdrop]) picking
 *   up to 6 distinct random covers from the tracks for a soft Library-style painterly atmosphere.
 */
@Composable
fun VibraArtistListSubScreenScaffold(
    title: String,
    subtitle: String?,
    artworkUrls: List<String?>,
    listState: LazyListState,
    onBack: () -> Unit,
    onBackLongClick: (() -> Unit)? = null,
    onPlay: (() -> Unit)? = null,
    onShuffle: (() -> Unit)? = null,
    trailingHeroAction: (@Composable RowScope.() -> Unit)? = null,
    useScatteredBackdrop: Boolean = false,
    isLoading: Boolean = false,
    snackbarHost: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val cleanUrls = remember(artworkUrls) { artworkUrls.filterNotNull().filter { it.isNotBlank() }.distinct() }
    val primaryArtUrl = cleanUrls.firstOrNull()
    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = primaryArtUrl,
            fallback = VibraTheme.colors.back,
            tintStrength = if (useScatteredBackdrop) 0.28f else 0.40f,
        )
    val tintedBackColor = backdropPalette.baseColor

    val hasHeroActionRow = onPlay != null || onShuffle != null || trailingHeroAction != null
    val heroHeight = if (hasHeroActionRow) 196.dp else 140.dp
    val compactHeight = 70.dp
    val morphDistance = (heroHeight - compactHeight).coerceAtLeast(64.dp)

    val headerState =
        rememberVibraCollapsibleHeaderState(
            listState = listState,
            morphDistance = morphDistance,
            enabled = true,
        )
    val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("ArtistSubBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("ArtistSubChrome", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val heroAboveFeed by remember(headerState) { derivedStateOf { headerState.progress < 0.015f } }
    val showBehindHero by remember(headerState) { derivedStateOf { headerState.progress < 0.42f } }
    var playWidthPx by remember { mutableIntStateOf(0) }

    CompositionLocalProvider(
        LocalArtistBackdropColor provides tintedBackColor,
        LocalVibraHazeState provides scrollFeedHaze,
    ) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(tintedBackColor)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth

            // Layer 0 + 0.5 + 1 recorded ONCE into screenChromeBlur for Layer 2 TopBar
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(screenChromeBlur),
            ) {
            // Layer 0 (zIndex = 0f): Luminous full-viewport artwork atmosphere
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(0f)
                        .vibraSharedBlurSource(
                            layer = backdropBlur,
                            frozen = { headerState.progress >= 0.999f },
                        ),
            ) {
                if (useScatteredBackdrop) {
                    ArtistScatteredCoverBackdrop(
                        artworkUrls = cleanUrls,
                        tintedBackColor = tintedBackColor,
                        scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    )
                } else {
                    ArtistSubScreenBackdrop(
                        primaryArtUrl = primaryArtUrl,
                        artworkUrls = cleanUrls,
                        tintedBackColor = tintedBackColor,
                        fallbackHeight = heroHeight + topPadding + 320.dp,
                        scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    )
                }
            }

            // Layer 0.5: Subtitle + Hero action row sampling shared backdropBlur
            if (showBehindHero) {
                CompositionLocalProvider(
                    LocalVibraSharedBlur provides backdropBlur,
                    LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
                ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(if (heroAboveFeed) 1.5f else 0f),
                ) {
                    SubScreenBehindHeroContent(
                        topPadding = topPadding,
                        heroHeight = heroHeight,
                        subtitle = subtitle,
                        scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                        isLoading = isLoading,
                        onPlay = onPlay,
                        trailingHeroAction = trailingHeroAction,
                        onPlayWidthMeasured = { playWidthPx = it },
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
                }
            }

            // Layer 1 (zIndex = 1f): Container-free scrolling tracklist
            CompositionLocalProvider(
                LocalVibraSharedBlur provides backdropBlur,
                LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
            ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(1f),
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding =
                        PaddingValues(
                            start = VibraDimens.Gutter,
                            end = VibraDimens.Gutter,
                            top = topPadding,
                            bottom = bottomPadding + 24.dp,
                        ),
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(headerState.nestedScrollConnection),
                ) {
                    item(key = "subscreen_header_spacer") {
                        Spacer(
                            Modifier
                                .fillMaxWidth()
                                .vibraCollapsibleHeaderSpacer(
                                    state = headerState,
                                    compactHeight = compactHeight,
                                    morphDistance = morphDistance,
                                ),
                        )
                    }
                    content()
                }
            }
            }
            }

            // Layer 2 (zIndex = 2f): Choreographed Morphing Sub-Screen TopBar
            CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .zIndex(2f),
            ) {
                MorphingSubScreenHeader(
                    viewportWidth = viewportWidth,
                    topPadding = topPadding,
                    heroHeight = heroHeight,
                    tintedBackColor = tintedBackColor,
                    title = title,
                    playWidthPx = playWidthPx,
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    isLoading = isLoading,
                    onBack = onBack,
                    onBackLongClick = onBackLongClick,
                    onExpandToHero = { headerState.expandToHero() },
                    onTopBarShuffle = onShuffle,
                )
            }
            }

            snackbarHost?.let { host ->
                Box(modifier = Modifier.align(Alignment.BottomCenter).zIndex(3f)) {
                    host()
                }
            }
        }
    }
}

/**
 * Coherent Noir Moderno scaffold for Artist sub-screens displaying an adaptive 2-column cover grid
 * (`ArtistAlbumsScreen`, album/artist/video grid mode of `ArtistItemsScreen`).
 * Uses the exact same symmetric `VibraCollapsibleHeaderState` elastic physics and clean title-only TopBar.
 */
@Composable
fun VibraArtistGridSubScreenScaffold(
    title: String,
    subtitle: String?,
    artworkUrls: List<String?>,
    gridState: LazyGridState,
    onBack: () -> Unit,
    onBackLongClick: (() -> Unit)? = null,
    isLoading: Boolean = false,
    snackbarHost: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: LazyGridScope.() -> Unit,
) {
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val cleanUrls = remember(artworkUrls) { artworkUrls.filterNotNull().filter { it.isNotBlank() }.distinct() }
    val primaryArtUrl = cleanUrls.firstOrNull()
    val backdropPalette =
        rememberMediaDetailPalette(
            artworkUrl = primaryArtUrl,
            fallback = VibraTheme.colors.back,
            tintStrength = 0.36f,
        )
    val tintedBackColor = backdropPalette.baseColor

    val heroHeight = 140.dp
    val compactHeight = 70.dp
    val morphDistance = (heroHeight - compactHeight).coerceAtLeast(64.dp)
    val headerState =
        rememberVibraCollapsibleHeaderState(
            gridState = gridState,
            morphDistance = morphDistance,
            enabled = true,
        )

    val scrollFeedHaze = app.vibra.ui.components.rememberScreenHazeSource()
    val backdropBlur = rememberVibraSharedBlurLayer("ArtistGridBackdrop")
    val screenChromeBlur = rememberVibraSharedBlurLayer("ArtistGridChrome", region = VibraBlurRegion.TopStrip(200.dp), minCaptureIntervalMs = 32L)
    val showBehindHero by remember(headerState) { derivedStateOf { headerState.progress < 0.42f } }

    CompositionLocalProvider(
        LocalArtistBackdropColor provides tintedBackColor,
        LocalVibraHazeState provides scrollFeedHaze,
    ) {
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(tintedBackColor)
                    .vibraCollapsibleHeaderPointerWatcher(headerState),
        ) {
            val viewportWidth = maxWidth
            val columns = if (maxWidth >= 600.dp) GridCells.Adaptive(164.dp) else GridCells.Fixed(2)

            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .vibraSharedBlurSource(screenChromeBlur),
            ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(0f)
                        .vibraSharedBlurSource(
                            layer = backdropBlur,
                            frozen = { headerState.progress >= 0.999f },
                        ),
            ) {
                ArtistSubScreenBackdrop(
                    primaryArtUrl = primaryArtUrl,
                    artworkUrls = cleanUrls,
                    tintedBackColor = tintedBackColor,
                    fallbackHeight = heroHeight + topPadding + 320.dp,
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                )
            }

            if (showBehindHero) {
                CompositionLocalProvider(LocalVibraSharedBlur provides backdropBlur) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(0f),
                ) {
                    SubScreenBehindHeroContent(
                        topPadding = topPadding,
                        heroHeight = heroHeight,
                        subtitle = subtitle,
                        scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                        isLoading = isLoading,
                        onPlay = null,
                        trailingHeroAction = null,
                        onPlayWidthMeasured = {},
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
                }
            }

            CompositionLocalProvider(
                LocalVibraSharedBlur provides backdropBlur,
                LocalVibraContentSurfaceTint provides backdropPalette.primaryGlow,
            ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .zIndex(1f),
            ) {
                LazyVerticalGrid(
                    columns = columns,
                    state = gridState,
                    contentPadding =
                        PaddingValues(
                            start = VibraDimens.Gutter,
                            end = VibraDimens.Gutter,
                            top = topPadding,
                            bottom = bottomPadding + 24.dp,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .nestedScroll(headerState.nestedScrollConnection),
                ) {
                    item(key = "grid_subscreen_header_spacer", span = { GridItemSpan(maxLineSpan) }) {
                        Spacer(
                            Modifier
                                .fillMaxWidth()
                                .vibraCollapsibleHeaderSpacer(
                                    state = headerState,
                                    compactHeight = compactHeight - 12.dp,
                                    morphDistance = morphDistance,
                                ),
                        )
                    }
                    content()
                }
            }
            }
            }

            CompositionLocalProvider(LocalVibraSharedBlur provides screenChromeBlur) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .zIndex(2f),
            ) {
                MorphingSubScreenHeader(
                    viewportWidth = viewportWidth,
                    topPadding = topPadding,
                    heroHeight = heroHeight,
                    tintedBackColor = tintedBackColor,
                    title = title,
                    playWidthPx = 0,
                    scrollProgress = { headerState.progress.coerceIn(0f, 1f) },
                    isLoading = isLoading,
                    onBack = onBack,
                    onBackLongClick = onBackLongClick,
                    onExpandToHero = { headerState.expandToHero() },
                    onTopBarShuffle = null,
                )
            }
            }

            snackbarHost?.let { host ->
                Box(modifier = Modifier.align(Alignment.BottomCenter).zIndex(3f)) {
                    host()
                }
            }
        }
    }
}

/**
 * Organic, non-grid scattered multi-cover blur for Top Songs:
 * picks up to 6 distinct random covers from the song list, renders them as soft, overlapping,
 * radially feathered organic blobs across a tall offscreen canvas, and applies StackBlur so
 * their colors melt into a lush Library-style painterly atmosphere behind the glass list.
 */
@Composable
private fun ArtistScatteredCoverBackdrop(
    artworkUrls: List<String>,
    tintedBackColor: Color,
    scrollProgress: () -> Float,
) {
    val context = LocalContext.current
    val animationsDisabled = rememberReducedMotion()

    // Sample up to 6 DISTINCT random covers from the track list (stable while pool is unchanged)
    val poolKey = remember(artworkUrls) { artworkUrls.joinToString("|") }
    val selectedUrls =
        remember(poolKey) {
            artworkUrls
                .distinct()
                .shuffled()
                .take(6)
        }
    val cacheKey = remember(selectedUrls, tintedBackColor) { "${selectedUrls.joinToString("|")}#${tintedBackColor.toArgb()}" }
    var composedBitmap by remember(cacheKey) { mutableStateOf(ScatteredBackdropCache.get(cacheKey)) }
    val reveal = remember(cacheKey) { Animatable(if (composedBitmap != null || animationsDisabled) 1f else 0f) }

    LaunchedEffect(cacheKey) {
        if (selectedUrls.isEmpty()) return@LaunchedEffect
        val existing = ScatteredBackdropCache.get(cacheKey)
        if (existing != null) {
            composedBitmap = existing
            if (reveal.value < 1f) reveal.snapTo(1f)
            return@LaunchedEffect
        }
        val appContext = context.applicationContext
        val built =
            withContext(Dispatchers.Default) {
                val loader = SingletonImageLoader.get(appContext)
                val bitmaps =
                    selectedUrls
                        .map { url ->
                            async(Dispatchers.IO) {
                                try {
                                    val req =
                                        ImageRequest
                                            .Builder(appContext)
                                            .data(url)
                                            .size(150)
                                            .allowHardware(false)
                                            .build()
                                    (loader.execute(req) as? SuccessResult)
                                        ?.image
                                        ?.toBitmap()
                                        ?.copy(Bitmap.Config.ARGB_8888, false)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        }.awaitAll()
                        .filterNotNull()
                if (bitmaps.isEmpty()) return@withContext null
                val result = composeScatteredBlurBitmap(bitmaps, tintedBackColor.toArgb())
                bitmaps.forEach { it.recycle() }
                val img = result.asImageBitmap()
                ScatteredBackdropCache.put(cacheKey, img)
                img
            }
        if (built != null) {
            composedBitmap = built
            if (animationsDisabled) {
                reveal.snapTo(1f)
            } else {
                reveal.snapTo(0f)
                reveal.animateTo(1f, tween(durationMillis = VibraRevealTokens.CrossfadeDurationMs, easing = FastOutSlowInEasing))
            }
        }
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(tintedBackColor),
    ) {
        composedBitmap?.let { img ->
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = scrollProgress().coerceIn(0f, 1f)
                            scaleX = 1.08f
                            scaleY = 1.08f
                            translationY = -p * 42.dp.toPx()
                            alpha = (0.88f - p * 0.16f).coerceIn(0.62f, 0.88f) * reveal.value
                        },
            )
            // Soft vertical luminosity balance: rich organic glow behind header & track rows
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.00f to tintedBackColor.copy(alpha = 0.18f),
                                0.42f to tintedBackColor.copy(alpha = 0.44f),
                                1.00f to tintedBackColor.copy(alpha = 0.78f),
                            ),
                        ),
            )
        }
    }
}

private data class ScatteredBlobSpec(
    val cxFraction: Float,
    val cyFraction: Float,
    val radiusFraction: Float,
    val rotationDeg: Float,
    val alpha: Int,
)

private val ScatteredBlobSpecs =
    listOf(
        ScatteredBlobSpec(cxFraction = 0.18f, cyFraction = 0.14f, radiusFraction = 0.56f, rotationDeg = -14f, alpha = 235),
        ScatteredBlobSpec(cxFraction = 0.86f, cyFraction = 0.19f, radiusFraction = 0.52f, rotationDeg = 18f, alpha = 225),
        ScatteredBlobSpec(cxFraction = 0.46f, cyFraction = 0.36f, radiusFraction = 0.48f, rotationDeg = -8f, alpha = 205),
        ScatteredBlobSpec(cxFraction = 0.14f, cyFraction = 0.56f, radiusFraction = 0.50f, rotationDeg = 12f, alpha = 190),
        ScatteredBlobSpec(cxFraction = 0.84f, cyFraction = 0.60f, radiusFraction = 0.52f, rotationDeg = -16f, alpha = 185),
        ScatteredBlobSpec(cxFraction = 0.48f, cyFraction = 0.82f, radiusFraction = 0.54f, rotationDeg = 9f, alpha = 165),
    )

private fun composeScatteredBlurBitmap(
    sources: List<Bitmap>,
    baseColorArgb: Int,
): Bitmap {
    val w = 240
    val h = 380
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(baseColorArgb)

    val count = minOf(sources.size, ScatteredBlobSpecs.size)
    for (i in 0 until count) {
        val src = sources[i]
        val spec = ScatteredBlobSpecs[i]
        val cx = w * spec.cxFraction
        val cy = h * spec.cyFraction
        val radius = w * spec.radiusFraction
        val diam = radius * 2f

        // Render cover into a soft radially feathered circular stamp (zero grid/rectangular edges)
        val stampSize = diam.toInt().coerceAtLeast(32)
        val stamp = Bitmap.createBitmap(stampSize, stampSize, Bitmap.Config.ARGB_8888)
        val stampCanvas = Canvas(stamp)
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val matrix = Matrix()
        val scale = maxOf(stampSize.toFloat() / src.width.coerceAtLeast(1), stampSize.toFloat() / src.height.coerceAtLeast(1))
        matrix.setScale(scale, scale)
        matrix.postTranslate((stampSize - src.width * scale) * 0.5f, (stampSize - src.height * scale) * 0.5f)
        shader.setLocalMatrix(matrix)

        val imgPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = shader
            }
        stampCanvas.drawCircle(stampSize * 0.5f, stampSize * 0.5f, stampSize * 0.5f, imgPaint)

        // Feather outer edge radially so overlapping covers blend organically like watercolor bokeh
        val maskPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                this.shader =
                    RadialGradient(
                        stampSize * 0.5f,
                        stampSize * 0.5f,
                        stampSize * 0.5f,
                        intArrayOf(0xFFFFFFFF.toInt(), 0xD8FFFFFF.toInt(), 0x44FFFFFF, 0x00FFFFFF),
                        floatArrayOf(0f, 0.48f, 0.78f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        stampCanvas.drawRect(0f, 0f, stampSize.toFloat(), stampSize.toFloat(), maskPaint)

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(spec.rotationDeg)
        val blitPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = spec.alpha
            }
        canvas.drawBitmap(stamp, -stampSize * 0.5f, -stampSize * 0.5f, blitPaint)
        canvas.restore()
        stamp.recycle()
    }

    stackBlurBitmapInPlace(out, radius = 28)
    return out
}

/** Pure-Kotlin StackBlur on small offscreen canvases (zero RenderScript dependency). */
private fun stackBlurBitmapInPlace(
    bitmap: Bitmap,
    radius: Int,
) {
    val r = radius.coerceIn(2, 40)
    val w = bitmap.width
    val h = bitmap.height
    val pix = IntArray(w * h)
    bitmap.getPixels(pix, 0, w, 0, 0, w, h)
    val wm = w - 1
    val hm = h - 1
    val wh = w * h
    val div = r + r + 1
    val rr = IntArray(wh)
    val gg = IntArray(wh)
    val bb = IntArray(wh)
    val vmin = IntArray(maxOf(w, h))
    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum) { it / divsum }
    val stack = Array(div) { IntArray(3) }
    val r1 = r + 1

    var yi = 0
    var yw = 0
    for (y in 0 until h) {
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        for (i in -r..r) {
            val p = pix[yi + minOf(wm, maxOf(i, 0))]
            val sir = stack[i + r]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            val rbs = r1 - abs(i)
            rsum += sir[0] * rbs
            gsum += sir[1] * rbs
            bsum += sir[2] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
        }
        var stackpointer = r
        for (x in 0 until w) {
            rr[yi] = dv[rsum]
            gg[yi] = dv[gsum]
            bb[yi] = dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val sir = stack[(stackpointer - r + div) % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (y == 0) vmin[x] = minOf(x + r + 1, wm)
            val p = pix[yw + vmin[x]]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val nextSir = stack[stackpointer % div]
            routsum += nextSir[0]
            goutsum += nextSir[1]
            boutsum += nextSir[2]
            rinsum -= nextSir[0]
            ginsum -= nextSir[1]
            binsum -= nextSir[2]
            yi++
        }
        yw += w
    }
    for (x in 0 until w) {
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var yp = -r * w
        for (i in -r..r) {
            yi = maxOf(0, yp) + x
            val sir = stack[i + r]
            sir[0] = rr[yi]
            sir[1] = gg[yi]
            sir[2] = bb[yi]
            val rbs = r1 - abs(i)
            rsum += rr[yi] * rbs
            gsum += gg[yi] * rbs
            bsum += bb[yi] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
            if (i < hm) yp += w
        }
        yi = x
        var stackpointer = r
        for (y in 0 until h) {
            pix[yi] = (0xff shl 24) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val sir = stack[(stackpointer - r + div) % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (x == 0) vmin[y] = minOf(y + r1, hm) * w
            val p = x + vmin[y]
            sir[0] = rr[p]
            sir[1] = gg[p]
            sir[2] = bb[p]
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val nextSir = stack[stackpointer]
            routsum += nextSir[0]
            goutsum += nextSir[1]
            boutsum += nextSir[2]
            rinsum -= nextSir[0]
            ginsum -= nextSir[1]
            binsum -= nextSir[2]
            yi += w
        }
    }
    bitmap.setPixels(pix, 0, w, 0, 0, w, h)
}

@Composable
private fun ArtistSubScreenBackdrop(
    primaryArtUrl: String?,
    artworkUrls: List<String>,
    tintedBackColor: Color,
    fallbackHeight: Dp,
    scrollProgress: () -> Float,
) {
    val resolvedUrls = remember(artworkUrls, primaryArtUrl) { artworkUrls.ifEmpty { listOf(primaryArtUrl) } }
    val fallbackGradientColors = remember(tintedBackColor) { listOf(tintedBackColor, tintedBackColor) }
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(tintedBackColor),
    ) {
        VibraBlurredHeader(
            imageUrls = resolvedUrls,
            height = fallbackHeight,
            backColor = tintedBackColor,
            tintAlpha = 0.22f,
            blurRadius = 30,
            fallbackGradientColors = fallbackGradientColors,
            modifier =
                Modifier.graphicsLayer {
                    val p = scrollProgress().coerceIn(0f, 1f)
                    translationY = -p * 40.dp.toPx()
                    alpha = (0.76f - p * 0.30f).coerceIn(0.36f, 0.76f)
                },
        )
    }
}

@Composable
private fun SubScreenBehindHeroContent(
    topPadding: Dp,
    heroHeight: Dp,
    subtitle: String?,
    scrollProgress: () -> Float,
    isLoading: Boolean,
    onPlay: (() -> Unit)?,
    trailingHeroAction: (@Composable RowScope.() -> Unit)?,
    onPlayWidthMeasured: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val statusTopPx = with(density) { topPadding.toPx() }
    val hasActionRow = onPlay != null || trailingHeroAction != null
    val actionHeight = 44.dp
    val actionsStartY = statusTopPx + with(density) { (heroHeight - 54.dp).toPx() }
    val actionsEndY = actionsStartY - with(density) { 26.dp.toPx() }
    val titleStartY = statusTopPx + with(density) { 70.dp.toPx() }
    val subtitleStartY = titleStartY + with(density) { 36.dp.toPx() }
    val subtitleEndY = subtitleStartY - with(density) { 18.dp.toPx() }
    val heroInteractive by remember(isLoading) { derivedStateOf { !isLoading && scrollProgress() < 0.08f } }
    val behindHeroBlurEnabled by remember { derivedStateOf { scrollProgress() < 0.40f } }

    Box(modifier = modifier.fillMaxWidth()) {
        if (!subtitle.isNullOrBlank()) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VibraDimens.Gutter)
                        .offset {
                            val t = scrollProgress()
                            IntOffset(0, (subtitleStartY + (subtitleEndY - subtitleStartY) * t).roundToInt())
                        }.graphicsLayer {
                            val t = scrollProgress()
                            alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                        },
            ) {
                VibraAutoDjBlurCrossfade(
                    targetState = subtitle,
                    maxBlur = VibraRevealTokens.SubtleBlur,
                    drift = VibraRevealTokens.SubtleDrift,
                    durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
                ) { text ->
                    Text(
                        text = text,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                        color = VibraNoir.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (hasActionRow) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VibraDimens.Gutter)
                        .offset {
                            val t = scrollProgress()
                            IntOffset(0, (actionsStartY + (actionsEndY - actionsStartY) * t).roundToInt())
                        }.graphicsLayer {
                            val t = scrollProgress()
                            alpha = (1f - t * 2.6f).coerceIn(0f, 1f)
                        },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (onPlay != null) {
                    VibraGlassPillButton(
                        text = stringResource(R.string.play),
                        icon = VibraIcons.Play,
                        height = actionHeight,
                        iconSize = 16.dp,
                        useRealBlur = behindHeroBlurEnabled,
                        interactive = heroInteractive,
                        role = VibraGlassRole.Content,
                        onClick = onPlay,
                        modifier = Modifier.onSizeChanged { onPlayWidthMeasured(it.width) },
                    )
                }
                Spacer(Modifier.weight(1f))
                trailingHeroAction?.invoke(this)
            }
        }
    }
}

@Composable
private fun MorphingSubScreenHeader(
    viewportWidth: Dp,
    topPadding: Dp,
    heroHeight: Dp,
    tintedBackColor: Color,
    title: String,
    playWidthPx: Int,
    scrollProgress: () -> Float,
    isLoading: Boolean,
    onBack: () -> Unit,
    onBackLongClick: (() -> Unit)?,
    onExpandToHero: () -> Unit,
    onTopBarShuffle: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val animationsDisabled = rememberReducedMotion()
    val gutterPx = with(density) { VibraDimens.Gutter.toPx() }
    val viewportWidthPx = with(density) { viewportWidth.toPx() }
    val statusTopPx = with(density) { topPadding.toPx() }

    val railTopPx = statusTopPx + with(density) { 10.dp.toPx() }
    val railCenterY = railTopPx + with(density) { (VibraDimens.TopBarButtonHeight * 0.5f).toPx() }
    val compactBtnPx = with(density) { VibraDimens.TopBarButtonHeight.toPx() }
    val minSlotGapPx = with(density) { 12.dp.toPx() }

    val actionsStartY = statusTopPx + with(density) { (heroHeight - 54.dp).toPx() }
    val titleStartY = statusTopPx + with(density) { 70.dp.toPx() }

    var titleWidthPx by remember { mutableIntStateOf(0) }
    var titleHeightPx by remember { mutableIntStateOf(0) }

    val hasRightButton = onTopBarShuffle != null
    val leftBoundX = gutterPx + compactBtnPx + minSlotGapPx
    val rightBoundX = viewportWidthPx - gutterPx - (if (hasRightButton) compactBtnPx + minSlotGapPx else 0f)
    val availableCenterW = (rightBoundX - leftBoundX).coerceAtLeast(64f)

    // Title-only centered TopBar (24 sp Bold Hero -> 15 sp centered TopBar; marquee on overflow)
    val targetScale = 15f / 24f
    val maxUnscaledTitleW =
        minOf(
            (viewportWidth - VibraDimens.Gutter * 2).coerceAtLeast(160.dp),
            with(density) { (availableCenterW / targetScale).toDp() }.coerceAtLeast(120.dp),
        )
    val scaledTitleW = (titleWidthPx * targetScale).coerceAtMost(availableCenterW)
    val maxTitleX = (rightBoundX - scaledTitleW).coerceAtLeast(leftBoundX)
    val titleEndX = ((viewportWidthPx - scaledTitleW) * 0.5f).coerceIn(leftBoundX, maxTitleX)
    val titleEndY = railCenterY - titleHeightPx * 0.5f

    val topBarInteractive by remember { derivedStateOf { scrollProgress() > 0.5f } }

    Box(modifier = modifier.fillMaxWidth()) {
        val topEdgeBlur = rememberQuantizedEdgeBlur(scrollProgress)
        // Masked hardware top edge blur
        VibraEdgeFade(
            edge = EdgePosition.Top,
            height = topPadding + VibraBlurTokens.TopEdgeFadeReach,
            backColor = tintedBackColor,
            visibilityAlpha = scrollProgress,
        )

        // Slot 1 (Left): `< Back` glass pill -> 48 dp `[<]` circle
        Box(
            modifier =
                Modifier.offset {
                    IntOffset(gutterPx.roundToInt(), railTopPx.roundToInt())
                },
        ) {
            ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = tintedBackColor) {
                VibraCollapsibleGlassPillButton(
                    text = stringResource(R.string.vibra_back),
                    icon = VibraIcons.Back,
                    onClick = onBack,
                    onLongClick = onBackLongClick,
                    collapseProgress = scrollProgress,
                    expandedHeight = VibraDimens.TopBarButtonHeight,
                    compactSize = VibraDimens.TopBarButtonHeight,
                    iconSize = 18.dp,
                    useRealBlur = true,
                )
            }
        }

        // Slot 3 (Right, contextual): starts as circular `[🔀]` right beside `[▶ Play]` in the Hero
        // (`actionsStartY`) and glides smoothly up to TopBar right (`railTopPx`) on scroll!
        if (onTopBarShuffle != null) {
            val shuffleAlpha by animateFloatAsState(
                targetValue = if (isLoading) 0.55f else 1f,
                animationSpec = VibraMotion.fadeDefault(),
                label = "topBarShuffleAlpha",
            )
            val startX =
                if (playWidthPx > 0) {
                    gutterPx + playWidthPx + with(density) { 8.dp.toPx() }
                } else {
                    gutterPx + with(density) { 104.dp.toPx() }
                }
            val endX = viewportWidthPx - gutterPx - compactBtnPx
            val startY = actionsStartY - with(density) { 2.dp.toPx() }
            val startScale = 44f / 48f
            Box(
                modifier =
                    Modifier
                        .offset {
                            val t = scrollProgress()
                            IntOffset(
                                x = (startX + (endX - startX) * t).roundToInt(),
                                y = (startY + (railTopPx - startY) * t).roundToInt(),
                            )
                        }.graphicsLayer {
                            val t = scrollProgress()
                            val s = startScale + (1f - startScale) * t
                            scaleX = s
                            scaleY = s
                            alpha = shuffleAlpha
                        },
            ) {
                ProvideVibraBlurStack(addedBlur = topEdgeBlur, backgroundColor = tintedBackColor) {
                    VibraGlassIconButton(
                        icon = VibraIcons.Shuffle,
                        contentDescription = stringResource(R.string.shuffle),
                        onClick = onTopBarShuffle,
                        enabled = !isLoading,
                        size = VibraDimens.TopBarButtonHeight,
                        iconSize = 19.dp,
                        useRealBlur = true,
                    )
                }
            }
        }

        // Slot 2 (Title ONLY — morphs cleanly from 24 sp Bold Hero left -> 15 sp centered TopBar)
        Box(
            modifier =
                Modifier
                    .widthIn(max = maxUnscaledTitleW)
                    .onSizeChanged {
                        titleWidthPx = it.width
                        titleHeightPx = it.height
                    }.graphicsLayer {
                        val t = scrollProgress()
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        translationX = gutterPx + (titleEndX - gutterPx) * t
                        translationY = titleStartY + (titleEndY - titleStartY) * t
                        val s = 1f + (targetScale - 1f) * t
                        scaleX = s
                        scaleY = s
                    }.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = topBarInteractive && title.isNotEmpty(),
                        onClick = onExpandToHero,
                    ),
        ) {
            VibraAutoDjBlurCrossfade(
                targetState = title.ifBlank { null },
                contentAlignment = Alignment.CenterStart,
                maxBlur = VibraRevealTokens.RevealBlur,
                drift = VibraRevealTokens.SubtleDrift,
                durationMs = VibraRevealTokens.FastCrossfadeDurationMs,
            ) { resolvedTitle ->
                if (resolvedTitle == null) {
                    val skeletonAlpha = rememberSkeletonAlphaState()
                    VibraSkeletonBox(
                        alphaProvider = { skeletonAlpha.value * 0.48f },
                        shape = CircleShape,
                        modifier = Modifier.width(156.dp).height(24.dp),
                    )
                } else {
                    VibraMarquee(
                        text = resolvedTitle,
                        style =
                            MaterialTheme.typography.headlineMedium.copy(
                                fontSize = 24.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.2).sp,
                            ),
                        color = VibraNoir.Accent,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }
        }
    }
}

/** Coherent Noir container-free list skeleton for Artist sub-screens. */
@Composable
fun VibraArtistSubListSkeleton(
    rows: Int = 8,
    modifier: Modifier = Modifier,
) {
    val alphaState = rememberSkeletonAlphaState()
    val alphaProvider: () -> Float = { alphaState.value * 0.44f }
    val radii = app.vibra.ui.theme.LocalVibraRadii.current
    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth().height(VibraDimens.RowHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VibraSkeletonBox(alphaProvider, Modifier.size(44.dp), radii.glassThumbShape)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.56f).height(14.dp), CircleShape)
                    VibraSkeletonBox(alphaProvider, Modifier.fillMaxWidth(0.32f).height(11.dp), CircleShape)
                }
                VibraSkeletonBox(alphaProvider, Modifier.width(30.dp).height(12.dp), CircleShape)
            }
        }
    }
}

/** Coherent Noir grid cover skeleton tile for Artist sub-screens. */
@Composable
fun VibraArtistGridTileSkeleton(
    circular: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val alphaState = rememberSkeletonAlphaState()
    val shape = if (circular) CircleShape else app.vibra.ui.theme.LocalVibraRadii.current.glassCardShape
    VibraSkeletonBox(
        alphaProvider = { alphaState.value * 0.44f },
        shape = shape,
        modifier = modifier.fillMaxWidth().aspectRatio(1f),
    )
}
