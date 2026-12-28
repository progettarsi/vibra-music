/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.theme.SmoothCornerShape
import app.vibra.ui.theme.VibraDisplay
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraSans
import app.vibra.ui.theme.VibraTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.PureBlackKey
import moe.rukamori.archivetune.constants.SurfaceStrokeEnabledKey
import moe.rukamori.archivetune.utils.PreferenceStore
import moe.rukamori.archivetune.utils.rememberPreference
import timber.log.Timber

private val widgetConfigRefreshScope =
    CoroutineScope(
        SupervisorJob() +
            Dispatchers.IO +
            CoroutineExceptionHandler { _, throwable ->
                if (throwable !is CancellationException) {
                    Timber.tag("VibraWidget").w(throwable, "Async widget refresh after config apply failed")
                }
            },
    )

/**
 * Noir configuration screen for VIBRA home screen widgets.
 * Launched automatically when placing/reconfiguring the 4x2 widget (`android:configure`),
 * and also accessible directly from Settings -> Appearance -> Widgets.
 */
class VibraWidgetConfigActivity : ComponentActivity() {
    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        appWidgetId =
            intent?.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(
                RESULT_CANCELED,
                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
            )
        }

        PreferenceStore.warmUpAsync(applicationContext)

        setContent {
            val (pureBlack) = rememberPreference(PureBlackKey, false)
            val (surfaceStrokeEnabled) = rememberPreference(SurfaceStrokeEnabledKey, false)

            VibraTheme(
                darkTheme = true,
                pureBlack = pureBlack,
                surfaceStrokeEnabled = surfaceStrokeEnabled,
            ) {
                VibraWidgetConfigScreen(
                    showQueue = remember(appWidgetId) {
                        appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
                            AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider?.className ==
                            VibraWidget4x4Provider::class.java.name
                    },
                    context = applicationContext,
                    onClose = { finish() },
                    onApply = { config ->
                        val appContext = applicationContext
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                VibraWidgetStore.saveConfig(appContext, config)
                            }
                            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                setResult(
                                    RESULT_OK,
                                    Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                                )
                            }
                            widgetConfigRefreshScope.launch {
                                VibraWidgetUpdater.refreshAllWidgets(appContext)
                            }
                            finish()
                        }
                    },
                )
            }
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, VibraWidgetConfigActivity::class.java)
    }
}

private enum class PreviewBackdrop {
    BOKEH,
    ARCTIC,
    NOIR_MESH,
}

@Composable
private fun VibraWidgetConfigScreen(
    showQueue: Boolean,
    context: Context,
    onClose: () -> Unit,
    onApply: (VibraWidgetConfig) -> Unit,
) {
    val colors = VibraTheme.colors
    val haptics = rememberVibraHaptics()
    val scope = rememberCoroutineScope()

    var selectedMode by remember { mutableStateOf(VibraWidgetSurfaceMode.TRANSLUCENT_BLUR) }
    var opacitySlider by remember { mutableFloatStateOf(VibraWidgetConfig.DEFAULT_BLUR_OPACITY_PERCENT.toFloat()) }
    var previewSnapshot by remember { mutableStateOf(VibraWidgetSnapshot.Idle) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewPlaying by remember { mutableStateOf(true) }
    var backdropIndex by remember { mutableIntStateOf(0) }
    var loadedInitial by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val (savedConfig, savedSnap) =
            withContext(Dispatchers.IO) {
                VibraWidgetStore.getConfig(context) to VibraWidgetStore.getSnapshot(context)
            }
        selectedMode = savedConfig.surfaceMode
        opacitySlider = savedConfig.clampedOpacityPercent.toFloat()
        previewSnapshot = savedSnap
        previewPlaying = if (savedSnap.hasTrack) savedSnap.isPlaying else true
        previewBitmap =
            withContext(Dispatchers.IO) {
                if (savedSnap.hasTrack) VibraWidgetArtworkLoader.decodeCachedPath(savedSnap.artPath) else null
            }
        loadedInitial = true
    }

    val currentConfig =
        remember(selectedMode, opacitySlider) {
            VibraWidgetConfig(
                surfaceMode = selectedMode,
                blurOpacityPercent = opacitySlider.roundToInt(),
            )
        }

    // Apply live preview changes to active home widgets as the user adjusts controls
    LaunchedEffect(currentConfig, loadedInitial) {
        if (!loadedInitial) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            VibraWidgetStore.saveConfig(context, currentConfig)
            VibraWidgetUpdater.refreshAllWidgets(context)
        }
    }

    val backdrop = PreviewBackdrop.entries[backdropIndex % PreviewBackdrop.entries.size]

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(colors.back)
                .statusBarsPadding()
                .navigationBarsPadding(),
    ) {
        // Top header bar
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(colors.cardSurface)
                        .border(1.dp, Color(0x1AFFFFFF), CircleShape)
                        .clickable {
                            haptics.press()
                            onClose()
                        },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(VibraIcons.Back),
                    contentDescription = stringResource(R.string.vibra_back),
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.vibra_widget_config_title),
                    style =
                        TextStyle(
                            fontFamily = VibraDisplay,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                            lineHeight = 26.sp,
                        ),
                    color = colors.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.vibra_widget_config_subtitle),
                    style =
                        TextStyle(
                            fontFamily = VibraSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                        ),
                    color = colors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Live 4x2 widget preview stage
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.vibra_widget_config_preview_label).uppercase(),
                        style =
                            TextStyle(
                                fontFamily = VibraSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                letterSpacing = 0.9.sp,
                            ),
                        color = colors.secondary,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PreviewBackdropDot(
                            selected = backdrop == PreviewBackdrop.BOKEH,
                            color = Color(0xFF6B482C),
                            onClick = {
                                haptics.press()
                                backdropIndex = 0
                            },
                        )
                        PreviewBackdropDot(
                            selected = backdrop == PreviewBackdrop.ARCTIC,
                            color = Color(0xFFDDE6F0),
                            onClick = {
                                haptics.press()
                                backdropIndex = 1
                            },
                        )
                        PreviewBackdropDot(
                            selected = backdrop == PreviewBackdrop.NOIR_MESH,
                            color = Color(0xFF2B2262),
                            onClick = {
                                haptics.press()
                                backdropIndex = 2
                            },
                        )
                    }
                }

                WidgetLivePreviewStage(
                    showQueue = showQueue,
                    config = currentConfig,
                    snapshot = previewSnapshot,
                    artworkBitmap = previewBitmap,
                    isPlaying = previewPlaying,
                    backdrop = backdrop,
                    onTogglePlay = {
                        haptics.press()
                        previewPlaying = !previewPlaying
                    },
                )
            }

            // Surface mode picker
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.vibra_widget_config_surface_label).uppercase(),
                    style =
                        TextStyle(
                            fontFamily = VibraSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            letterSpacing = 0.9.sp,
                        ),
                    color = colors.secondary,
                )

                SurfaceOptionCard(
                    title = stringResource(R.string.vibra_widget_mode_blur_title),
                    description = stringResource(R.string.vibra_widget_mode_blur_desc),
                    selected = selectedMode == VibraWidgetSurfaceMode.TRANSLUCENT_BLUR,
                    onClick = {
                        haptics.press()
                        selectedMode = VibraWidgetSurfaceMode.TRANSLUCENT_BLUR
                    },
                )

                SurfaceOptionCard(
                    title = stringResource(R.string.vibra_widget_mode_solid_title),
                    description = stringResource(R.string.vibra_widget_mode_solid_desc),
                    selected = selectedMode == VibraWidgetSurfaceMode.NOIR_SOLID,
                    onClick = {
                        haptics.press()
                        selectedMode = VibraWidgetSurfaceMode.NOIR_SOLID
                    },
                )

                SurfaceOptionCard(
                    title = stringResource(R.string.vibra_widget_mode_dynamic_title),
                    description = stringResource(R.string.vibra_widget_mode_dynamic_desc),
                    selected = selectedMode == VibraWidgetSurfaceMode.DYNAMIC_SOLID,
                    onClick = {
                        haptics.press()
                        selectedMode = VibraWidgetSurfaceMode.DYNAMIC_SOLID
                    },
                )
            }

            // Blur opacity slider (active only in Translucent Blur mode)
            val blurModeActive = selectedMode == VibraWidgetSurfaceMode.TRANSLUCENT_BLUR
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(colors.cardSurface)
                        .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(22.dp))
                        .alpha(if (blurModeActive) 1f else 0.42f)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.vibra_widget_config_opacity_label),
                        style =
                            TextStyle(
                                fontFamily = VibraSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp,
                            ),
                        color = colors.accent,
                    )
                    Text(
                        text = "${opacitySlider.roundToInt()}%",
                        style =
                            TextStyle(
                                fontFamily = VibraSans,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                fontFeatureSettings = "tnum",
                            ),
                        color = colors.accent,
                    )
                }

                Slider(
                    value = opacitySlider,
                    onValueChange = { value ->
                        if (blurModeActive) opacitySlider = value
                    },
                    enabled = blurModeActive,
                    valueRange =
                        VibraWidgetConfig.MIN_BLUR_OPACITY_PERCENT.toFloat()..
                            VibraWidgetConfig.MAX_BLUR_OPACITY_PERCENT.toFloat(),
                    colors =
                        SliderDefaults.colors(
                            thumbColor = colors.accent,
                            activeTrackColor = colors.accent,
                            inactiveTrackColor = Color(0x29FFFFFF),
                            disabledThumbColor = colors.secondary,
                            disabledActiveTrackColor = colors.secondary,
                            disabledInactiveTrackColor = Color(0x1AFFFFFF),
                        ),
                )

                Text(
                    text = stringResource(R.string.vibra_widget_config_opacity_hint),
                    style =
                        TextStyle(
                            fontFamily = VibraSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        ),
                    color = colors.secondary,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }

        // Thumb-zone primary apply button
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .clickable {
                            haptics.press()
                            scope.launch { onApply(currentConfig) }
                        },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.vibra_widget_config_apply),
                    style =
                        TextStyle(
                            fontFamily = VibraSans,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        ),
                    color = colors.onAccent,
                )
            }
        }
    }
}

@Composable
private fun PreviewBackdropDot(
    selected: Boolean,
    color: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(color)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) Color.White else Color(0x40FFFFFF),
                    shape = CircleShape,
                ).clickable(onClick = onClick),
    )
}

@Composable
private fun WidgetLivePreviewStage(
    showQueue: Boolean,
    config: VibraWidgetConfig,
    snapshot: VibraWidgetSnapshot,
    artworkBitmap: Bitmap?,
    isPlaying: Boolean,
    backdrop: PreviewBackdrop,
    onTogglePlay: () -> Unit,
) {
    val stageBrush =
        remember(backdrop) {
            when (backdrop) {
                PreviewBackdrop.BOKEH ->
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF422C1B), Color(0xFF1D1510), Color(0xFF332215)),
                    )

                PreviewBackdrop.ARCTIC ->
                    Brush.linearGradient(
                        colors = listOf(Color(0xFFF8FAFC), Color(0xFFDCE6F2), Color(0xFFE9F2FB)),
                    )

                PreviewBackdrop.NOIR_MESH ->
                    Brush.linearGradient(
                        colors = listOf(Color(0xFF1D1B4B), Color(0xFF0A0A14), Color(0xFF3B1B6E)),
                    )
            }
        }

    // Use real track palette if available, otherwise a representative violet Noir sample so
    // Dynamic Solid & Expressive Play/Pause are immediately visible during initial setup.
    val effectivePalette =
        if (snapshot.hasTrack) {
            snapshot.palette
        } else {
            VibraWidgetPalette(
                accentColor = 0xFF7C3AED.toInt(),
                onAccentColor = 0xFFFFFFFF.toInt(),
                dynamicBgColor = 0xFF1A1326.toInt(),
                dynamicBorderColor = 0x33A78BFA,
            )
        }
    val surface = resolveSurfaceColors(config, effectivePalette, hasTrack = true)
    val widgetFill = Color(surface.fillRgbOpaque).copy(alpha = surface.fillAlphaByte / 255f)
    val widgetBorder = Color(surface.borderRgbOpaque).copy(alpha = surface.borderAlphaByte / 255f)
    val accentColor = Color(effectivePalette.accentColor)
    val onAccentColor = Color(effectivePalette.onAccentColor)

    val displayTitle =
        if (snapshot.hasTrack && snapshot.title.isNotBlank()) snapshot.title else "VIBRA · Noir"
    val displayArtist =
        if (snapshot.hasTrack && snapshot.artist.isNotBlank()) snapshot.artist else stringResource(R.string.vibra_now_playing)

    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(stageBrush)
                .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(26.dp))
                .padding(horizontal = 12.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Scale proportionally to the real 342dp 4x2 widget so all 3 buttons fit cleanly with breathing room
        val previewScale = (maxWidth / 342.dp).coerceIn(0.75f, 1.0f)
        val outerRadius = 28.dp * previewScale
        val padOuter = 16.dp * previewScale
        val padEnd = 22.dp * previewScale
        val coverRadius = (outerRadius - padOuter).coerceAtLeast(8.dp)
        val coverSize = 120.dp * previewScale
        val cardHeight = coverSize + padOuter * 2f
        val columnGap = 20.dp * previewScale
        val sideBtnSize = 38.dp * previewScale
        val playBtnSize = 46.dp * previewScale
        val btnGap = 10.dp * previewScale
        val sideIconSize = 17.dp * previewScale
        val playIconSize = 20.dp * previewScale

        val widgetCardShape = remember(outerRadius) { SmoothCornerShape(outerRadius) }
        val widgetCoverShape = remember(coverRadius) { SmoothCornerShape(coverRadius) }
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(widgetCardShape)
                .background(widgetFill, widgetCardShape)
                .border(1.dp, widgetBorder, widgetCardShape),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(cardHeight)
                    .padding(start = padOuter, top = padOuter, bottom = padOuter, end = padEnd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: 1:1 square cover with concentric iOS 60% squircle corner
                Box(
                    modifier =
                        Modifier
                            .size(coverSize)
                            .clip(widgetCoverShape)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(Color(0xFF5B21B6), Color(0xFF2E1065), Color(0xFF18181F)),
                                ),
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artworkBitmap != null && !artworkBitmap.isRecycled) {
                        Image(
                            bitmap = artworkBitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_vibra_wave_logo),
                            contentDescription = null,
                            tint = Color(0xCCFFFFFF),
                            modifier = Modifier.size(40.dp * previewScale),
                        )
                    }
                }

                Spacer(modifier = Modifier.width(columnGap))

                // Right column: vertically centered cohesive block with tight internal spacing
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp * previewScale),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp * previewScale)) {
                        Text(
                            text = displayTitle,
                            style =
                                TextStyle(
                                    fontFamily = VibraDisplay,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = (16.5f * previewScale).sp,
                                    lineHeight = (20f * previewScale).sp,
                                ),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = displayArtist,
                            style =
                                TextStyle(
                                    fontFamily = VibraSans,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = (13.5f * previewScale).sp,
                                    lineHeight = (16f * previewScale).sp,
                                ),
                            color = Color(0xB8FFFFFF),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(btnGap),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(sideBtnSize)
                                    .clip(CircleShape)
                                    .background(Color(0x1AFFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.RewindBack),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(sideIconSize),
                            )
                        }

                        Box(
                            modifier =
                                Modifier
                                    .size(playBtnSize)
                                    .clickable(onClick = onTogglePlay),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                if (isPlaying) {
                                    drawPath(
                                        path = buildScallopPreviewPath(size),
                                        color = accentColor,
                                    )
                                } else {
                                    drawCircle(
                                        color = accentColor,
                                        radius = size.minDimension * 0.46f,
                                    )
                                }
                            }
                            Icon(
                                painter = painterResource(if (isPlaying) VibraIcons.Pause else VibraIcons.Play),
                                contentDescription = null,
                                tint = onAccentColor,
                                modifier = Modifier.size(playIconSize),
                            )
                        }

                        Box(
                            modifier =
                                Modifier
                                    .size(sideBtnSize)
                                    .clip(CircleShape)
                                    .background(Color(0x1AFFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(VibraIcons.RewindForward),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(sideIconSize),
                            )
                        }
                    }
                }
            }
            if (showQueue) {
                val queue = QueueWidget.current
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = padOuter).padding(bottom = padOuter),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.vibra_queue_next), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (queue.upcoming.isEmpty()) {
                        Text(stringResource(R.string.vibra_widget_queue_empty), color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
                    }
                    queue.upcoming.take(3).forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val art = queue.covers[item.artwork]
                            val coverModifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp))
                            if (art != null) {
                                Image(art.asImageBitmap(), null, modifier = coverModifier)
                            } else {
                                Icon(painterResource(R.drawable.ic_vibra_wave_logo), null, modifier = coverModifier, tint = Color.White)
                            }
                            Column {
                                Text(item.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                                Text(item.artist, color = Color.White.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SurfaceOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = VibraTheme.colors
    val cardShape = RoundedCornerShape(20.dp)
    val borderColor = if (selected) Color(0x66FFFFFF) else Color(0x14FFFFFF)
    val bgColor = if (selected) Color(0xFF1C1C22) else colors.cardSurface

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(bgColor, cardShape)
                .border(1.dp, borderColor, cardShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        lineHeight = 19.sp,
                    ),
                color = colors.accent,
            )
            Text(
                text = description,
                style =
                    TextStyle(
                        fontFamily = VibraSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.5.sp,
                        lineHeight = 16.5.sp,
                    ),
                color = colors.secondary,
            )
        }

        Box(
            modifier =
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (selected) colors.accent else Color.Transparent)
                    .border(
                        width = if (selected) 0.dp else 1.5.dp,
                        color = if (selected) Color.Transparent else Color(0x40FFFFFF),
                        shape = CircleShape,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    painter = painterResource(VibraIcons.Check),
                    contentDescription = null,
                    tint = colors.onAccent,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

private fun buildScallopPreviewPath(size: Size): Path {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val scale = size.minDimension / 100f
    val rOuter = 48f * scale
    val rInner = 42.2f * scale
    val steps = 24
    val path = Path()
    for (i in 0 until steps) {
        val a0 = (i * 2.0 * PI) / steps - PI / 2.0
        val a1 = ((i + 0.5) * 2.0 * PI) / steps - PI / 2.0
        val a2 = ((i + 1.0) * 2.0 * PI) / steps - PI / 2.0
        val r0 = if (i % 2 == 0) rOuter else rInner
        val r2 = if ((i + 1) % 2 == 0) rOuter else rInner
        val rCtrl = if (i % 2 == 0) rOuter + 1.4f * scale else rInner - 1.0f * scale

        val x0 = cx + (r0 * cos(a0)).toFloat()
        val y0 = cy + (r0 * sin(a0)).toFloat()
        val xc = cx + (rCtrl * cos(a1)).toFloat()
        val yc = cy + (rCtrl * sin(a1)).toFloat()
        val x2 = cx + (r2 * cos(a2)).toFloat()
        val y2 = cy + (r2 * sin(a2)).toFloat()

        if (i == 0) path.moveTo(x0, y0)
        path.quadraticTo(xc, yc, x2, y2)
    }
    path.close()
    return path
}
