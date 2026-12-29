/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Rect
import app.vibra.ui.theme.SmoothCornerGeometry
import kotlin.math.roundToInt
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R
import timber.log.Timber

/**
 * Builds RemoteViews for both official VIBRA widgets (4x2 and 2x2).
 * Structural drawables (shapes, scrim, rings) live in XML layouts; Kotlin only references
 * verified Solar Icons (`ic_solar_*`) and view IDs so `VibraSolarIconsGuardTest` stays intact.
 */
internal object VibraWidgetRenderer {
    private const val ONE_UI_HOME_PACKAGE = "com.sec.android.app.launcher"

    private const val REQ_PLAY_PAUSE = 4101
    private const val REQ_SKIP_NEXT = 4102
    private const val REQ_SKIP_PREV = 4103
    private const val REQ_OPEN_PLAYER = 4104
    private const val REQ_OPEN_IDLE = 4105

    private const val IDLE_PLAY_BG_RGB = 0xFFFFFFFF.toInt()
    private const val IDLE_PLAY_BG_ALPHA = 0x24 // ~14% white soft circle
    private const val IDLE_PLAY_ICON_RGB = 0xFFFFFFFF.toInt()
    private const val IDLE_PLAY_ICON_ALPHA = 0xCC // ~80% white
    private const val IDLE_SIDE_ICON_ALPHA = 0x66 // ~40% white

    private const val CARD_SURFACE_MAX_PX = 440f
    private const val COVER_4X2_PX = 280
    private const val COMPOSITE_2X2_SQUARE_PX = 384f
    private const val COMPOSITE_2X2_RECT_MAX_PX = 420f
    private const val BORDER_2X2_COLOR = 0x24FFFFFF // ~14% white hairline

    private val SCRIM_2X2_COLORS =
        intArrayOf(
            0x0008080A,
            0x2608080A,
            0x8C08080A.toInt(),
            0xCC08080A.toInt(),
            0xE608080A.toInt(),
        )
    private val SCRIM_2X2_STOPS = floatArrayOf(0f, 0.24f, 0.54f, 0.80f, 1f)

    fun build4x2(
        context: Context,
        snapshot: VibraWidgetSnapshot,
        config: VibraWidgetConfig,
        artworkBitmap: Bitmap?,
        options: Bundle?,
        queueWidgetId: Int? = null,
        queue: WidgetQueue = WidgetQueue(),
    ): RemoteViews {
        val (widthDp, heightDp) = resolveWidgetBoundsDp(context, options)
        val spec = if (queueWidgetId != null) QueueWidget.spec(widthDp, heightDp)
            else VibraWidgetLayoutSpec.resolve4x2(widthDp, heightDp)
        val layoutRes = when {
            queueWidgetId == null -> if (spec.isCompact) R.layout.vibra_widget_4x2_compact else R.layout.vibra_widget_4x2
            spec.widthDp >= 510 -> R.layout.vibra_widget_4x4_wide
            spec.isCompact -> R.layout.vibra_widget_4x4_compact
            else -> R.layout.vibra_widget_4x4
        }

        val views = RemoteViews(context.packageName, layoutRes)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val coverDp = spec.coverSizeDp.toFloat()
            views.setViewLayoutWidth(R.id.widget_cover_container, coverDp, TypedValue.COMPLEX_UNIT_DIP)
            views.setViewLayoutHeight(R.id.widget_cover_container, coverDp, TypedValue.COMPLEX_UNIT_DIP)
        }

        val surface = resolveSurfaceColors(config, snapshot.palette, snapshot.hasTrack)
        val oneUiHome = isHostedByOneUiHome(context, options)
        val useOneUiLiveBlur =
            config.surfaceMode == VibraWidgetSurfaceMode.TRANSLUCENT_BLUR && oneUiHome

        Timber.tag("VibraWidget").d(
            "build4x2 %dx%ddp (compact=%b cover=%ddp) oneUi=%b blur=%b opts=%s",
            spec.widthDp,
            spec.heightDp,
            spec.isCompact,
            spec.coverSizeDp,
            oneUiHome,
            useOneUiLiveBlur,
            options?.keySet()?.joinToString(",").orEmpty(),
        )

        if (useOneUiLiveBlur) {
            // One UI Home blurs the live wallpaper behind @android:id/background when alpha is in 1..254
            // and automatically clips the host container to One UI's smooth squircle.
            val blurTintArgb =
                Color.argb(
                    surface.fillAlphaByte.coerceIn(1, 254),
                    Color.red(surface.fillRgbOpaque),
                    Color.green(surface.fillRgbOpaque),
                    Color.blue(surface.fillRgbOpaque),
                )
            views.setInt(android.R.id.background, "setBackgroundColor", blurTintArgb)
            views.setViewVisibility(R.id.widget_bg_fill, View.GONE)
        } else {
            // Alpha 0 disables One UI blur for solid modes and removes rectangular ColorDrawable backing
            // on non-One UI launchers so our true iOS 60% squircle bitmap defines the card silhouette.
            views.setInt(android.R.id.background, "setBackgroundColor", Color.TRANSPARENT)
            val cardBitmap =
                renderCardSurfaceBitmap(
                    widthDp = spec.widthDp,
                    heightDp = spec.heightDp,
                    outerRadiusDp = spec.outerRadiusDp,
                    surface = surface,
                    maxSidePx = CARD_SURFACE_MAX_PX,
                )
            views.setImageViewBitmap(R.id.widget_bg_fill, cardBitmap)
            views.setViewVisibility(R.id.widget_bg_fill, View.VISIBLE)
        }

        bind4x2Cover(views, snapshot.hasTrack, artworkBitmap, spec)
        bindMetadata(context, views, snapshot)
        bindExpressivePlayPause(context, views, snapshot)

        val openAppIntent = openAppPendingIntent(context, openPlayer = snapshot.hasTrack)
        views.setOnClickPendingIntent(R.id.widget_root_click, openAppIntent)
        views.setOnClickPendingIntent(R.id.widget_cover_container, openAppIntent)
        views.setOnClickPendingIntent(R.id.widget_metadata_container, openAppIntent)

        if (snapshot.hasTrack) {
            views.setInt(R.id.widget_icon_prev, "setImageAlpha", 255)
            views.setInt(R.id.widget_icon_next, "setImageAlpha", 255)
            views.setOnClickPendingIntent(
                R.id.widget_btn_prev,
                actionPendingIntent(context, VibraWidgetActionReceiver.ACTION_SKIP_PREV, REQ_SKIP_PREV),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                actionPendingIntent(context, VibraWidgetActionReceiver.ACTION_PLAY_PAUSE, REQ_PLAY_PAUSE),
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                actionPendingIntent(context, VibraWidgetActionReceiver.ACTION_SKIP_NEXT, REQ_SKIP_NEXT),
            )
        } else {
            views.setInt(R.id.widget_icon_prev, "setImageAlpha", IDLE_SIDE_ICON_ALPHA)
            views.setInt(R.id.widget_icon_next, "setImageAlpha", IDLE_SIDE_ICON_ALPHA)
            views.setOnClickPendingIntent(R.id.widget_btn_prev, openAppIntent)
            views.setOnClickPendingIntent(R.id.widget_btn_play_pause, openAppIntent)
            views.setOnClickPendingIntent(R.id.widget_btn_next, openAppIntent)
        }

        if (queueWidgetId != null) QueueWidget.bind(context, views, queueWidgetId, queue)
        return views
    }

    fun build2x2(
        context: Context,
        snapshot: VibraWidgetSnapshot,
        artworkBitmap: Bitmap?,
        options: Bundle? = null,
    ): RemoteViews {
        val (widthDp, heightDp) = resolveWidgetBoundsDp(context, options)
        val spec = VibraWidgetLayoutSpec.resolve2x2(widthDp, heightDp)
        val views = RemoteViews(context.packageName, R.layout.vibra_widget_2x2)

        val hasArtwork = snapshot.hasTrack && artworkBitmap != null && !artworkBitmap.isRecycled
        val composite =
            render2x2CompositeBitmap(
                widthDp = spec.widthDp,
                heightDp = spec.heightDp,
                outerRadiusDp = spec.outerRadiusDp,
                artworkBitmap = if (hasArtwork) artworkBitmap else null,
            )
        views.setImageViewBitmap(R.id.widget_cover_art, composite)
        views.setViewVisibility(R.id.widget_cover_art, View.VISIBLE)
        views.setViewVisibility(R.id.widget_cover_placeholder, if (hasArtwork) View.GONE else View.VISIBLE)

        bindMetadata(context, views, snapshot)
        bindExpressivePlayPause(context, views, snapshot)

        val openAppIntent = openAppPendingIntent(context, openPlayer = snapshot.hasTrack)
        views.setOnClickPendingIntent(R.id.widget_root_click, openAppIntent)
        views.setOnClickPendingIntent(R.id.widget_metadata_container, openAppIntent)

        if (snapshot.hasTrack) {
            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                actionPendingIntent(context, VibraWidgetActionReceiver.ACTION_PLAY_PAUSE, REQ_PLAY_PAUSE),
            )
        } else {
            views.setOnClickPendingIntent(R.id.widget_btn_play_pause, openAppIntent)
        }

        return views
    }

    internal fun resolveWidgetBoundsDp(
        context: Context,
        options: Bundle?,
    ): Pair<Int, Int> {
        if (options == null) return 0 to 0
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val widthPrimary =
            options.getInt(
                if (isLandscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,
                0,
            )
        val widthDp =
            if (widthPrimary > 0) widthPrimary else options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)

        val heightPrimary =
            options.getInt(
                if (isLandscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,
                0,
            )
        val heightDp =
            if (heightPrimary > 0) heightPrimary else options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        return widthDp to heightDp
    }

    internal fun isHostedByOneUiHome(
        context: Context,
        options: Bundle?,
    ): Boolean {
        if (options != null &&
            options.keySet().any {
                it.startsWith("sem", ignoreCase = true) || it.contains("oneui", ignoreCase = true)
            }
        ) {
            return true
        }
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pkg =
            runCatching {
                context.packageManager
                    .resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                    ?.activityInfo
                    ?.packageName
            }.getOrNull()
        return pkg == ONE_UI_HOME_PACKAGE
    }

    private fun bind4x2Cover(
        views: RemoteViews,
        hasTrack: Boolean,
        artworkBitmap: Bitmap?,
        spec: Widget4x2LayoutSpec,
    ) {
        if (hasTrack && artworkBitmap != null && !artworkBitmap.isRecycled) {
            val clipped = renderCoverBitmap(artworkBitmap, spec.coverSizeDp, spec.coverRadiusDp)
            views.setImageViewBitmap(R.id.widget_cover_art, clipped)
            views.setViewVisibility(R.id.widget_cover_art, View.VISIBLE)
            views.setViewVisibility(R.id.widget_cover_placeholder, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_cover_art, View.GONE)
            views.setViewVisibility(R.id.widget_cover_placeholder, View.VISIBLE)
        }
    }

    private fun bindMetadata(
        context: Context,
        views: RemoteViews,
        snapshot: VibraWidgetSnapshot,
    ) {
        val title =
            if (snapshot.hasTrack && snapshot.title.isNotBlank()) {
                snapshot.title
            } else {
                context.getString(R.string.vibra_widget_idle_title)
            }
        val artist =
            when {
                !snapshot.hasTrack -> context.getString(R.string.vibra_widget_idle_subtitle)
                snapshot.artist.isNotBlank() -> snapshot.artist
                else -> context.getString(R.string.unknown_artist)
            }
        views.setTextViewText(R.id.widget_title, title)
        views.setTextViewText(R.id.widget_artist, artist)
    }

    private fun bindExpressivePlayPause(
        context: Context,
        views: RemoteViews,
        snapshot: VibraWidgetSnapshot,
    ) {
        if (!snapshot.hasTrack) {
            // Clean Noir idle full circle with subtle translucent fill
            views.setViewVisibility(R.id.widget_play_bg_cookie, View.GONE)
            views.setViewVisibility(R.id.widget_play_bg_circle, View.VISIBLE)
            views.setInt(R.id.widget_play_bg_circle, "setColorFilter", IDLE_PLAY_BG_RGB)
            views.setInt(R.id.widget_play_bg_circle, "setImageAlpha", IDLE_PLAY_BG_ALPHA)
            views.setImageViewResource(R.id.widget_icon_play_pause, R.drawable.ic_solar_play_bold)
            views.setInt(R.id.widget_icon_play_pause, "setColorFilter", IDLE_PLAY_ICON_RGB)
            views.setInt(R.id.widget_icon_play_pause, "setImageAlpha", IDLE_PLAY_ICON_ALPHA)
            views.setContentDescription(
                R.id.widget_btn_play_pause,
                context.getString(R.string.vibra_widget_idle_subtitle),
            )
            return
        }

        val accentOpaque = snapshot.palette.accentColor or 0xFF000000.toInt()
        val onAccentOpaque = snapshot.palette.onAccentColor or 0xFF000000.toInt()

        if (snapshot.isPlaying) {
            views.setViewVisibility(R.id.widget_play_bg_cookie, View.VISIBLE)
            views.setViewVisibility(R.id.widget_play_bg_circle, View.GONE)
            views.setInt(R.id.widget_play_bg_cookie, "setColorFilter", accentOpaque)
            views.setInt(R.id.widget_play_bg_cookie, "setImageAlpha", 255)
            views.setImageViewResource(R.id.widget_icon_play_pause, R.drawable.ic_solar_pause_bold)
            views.setContentDescription(R.id.widget_btn_play_pause, context.getString(R.string.pause))
        } else {
            // Full circle when paused (never square/squircle)
            views.setViewVisibility(R.id.widget_play_bg_cookie, View.GONE)
            views.setViewVisibility(R.id.widget_play_bg_circle, View.VISIBLE)
            views.setInt(R.id.widget_play_bg_circle, "setColorFilter", accentOpaque)
            views.setInt(R.id.widget_play_bg_circle, "setImageAlpha", 255)
            views.setImageViewResource(R.id.widget_icon_play_pause, R.drawable.ic_solar_play_bold)
            views.setContentDescription(R.id.widget_btn_play_pause, context.getString(R.string.play))
        }

        views.setInt(R.id.widget_icon_play_pause, "setColorFilter", onAccentOpaque)
        views.setInt(R.id.widget_icon_play_pause, "setImageAlpha", 255)
    }

    internal data class BitmapRenderMetrics(
        val widthPx: Int,
        val heightPx: Int,
        val scale: Float,
        val strokePx: Float,
    )

    internal fun computeCardSurfaceBitmapMetrics(
        widthDp: Int,
        heightDp: Int,
        maxSidePx: Float = CARD_SURFACE_MAX_PX,
    ): BitmapRenderMetrics {
        val longSide = maxOf(widthDp, heightDp).coerceAtLeast(1).toFloat()
        val scale = (maxSidePx / longSide).coerceIn(0.25f, 2.5f)
        val bmpW = (widthDp * scale).roundToInt().coerceAtLeast(16)
        val bmpH = (heightDp * scale).roundToInt().coerceAtLeast(16)
        val strokePx = (1f * scale).coerceAtLeast(0.75f)
        return BitmapRenderMetrics(
            widthPx = bmpW,
            heightPx = bmpH,
            scale = scale,
            strokePx = strokePx,
        )
    }

    /**
     * Renders an aspect-exact iOS 60% corner-smoothing squircle card surface (fill + 1dp hairline border)
     * for non-One UI launchers and solid surface modes.
     */
    internal fun renderCardSurfaceBitmap(
        widthDp: Int,
        heightDp: Int,
        outerRadiusDp: Int,
        surface: ResolvedWidgetSurface,
        maxSidePx: Float = CARD_SURFACE_MAX_PX,
    ): Bitmap {
        val metrics = computeCardSurfaceBitmapMetrics(widthDp, heightDp, maxSidePx)
        val bmpW = metrics.widthPx
        val bmpH = metrics.heightPx
        val radiusPx = outerRadiusDp * metrics.scale
        val strokePx = metrics.strokePx

        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val fillPath = buildSmoothSquirclePath(bmpW.toFloat(), bmpH.toFloat(), radiusPx)
        val fillPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color =
                    Color.argb(
                        surface.fillAlphaByte.coerceIn(0, 255),
                        Color.red(surface.fillRgbOpaque),
                        Color.green(surface.fillRgbOpaque),
                        Color.blue(surface.fillRgbOpaque),
                    )
            }
        canvas.drawPath(fillPath, fillPaint)

        if (surface.borderAlphaByte > 0) {
            val borderPath =
                buildSmoothSquirclePath(
                    width = bmpW.toFloat(),
                    height = bmpH.toFloat(),
                    radiusPx = radiusPx,
                    inset = strokePx / 2f,
                )
            val borderPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokePx
                    color =
                        Color.argb(
                            surface.borderAlphaByte.coerceIn(0, 255),
                            Color.red(surface.borderRgbOpaque),
                            Color.green(surface.borderRgbOpaque),
                            Color.blue(surface.borderRgbOpaque),
                        )
                }
            canvas.drawPath(borderPath, borderPaint)
        }

        return bitmap
    }

    /** Clips album artwork into a 1:1 iOS 60% corner-smoothing squircle with centerCrop scaling. */
    internal fun renderCoverBitmap(
        artworkBitmap: Bitmap,
        coverSizeDp: Int,
        coverRadiusDp: Int,
        sizePx: Int = COVER_4X2_PX,
    ): Bitmap {
        val radiusPx = sizePx * (coverRadiusDp.toFloat() / coverSizeDp.coerceAtLeast(1).toFloat())
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val path = buildSmoothSquirclePath(sizePx.toFloat(), sizePx.toFloat(), radiusPx)
        val shader = createCenterCropShader(artworkBitmap, sizePx.toFloat(), sizePx.toFloat())
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = shader
            }
        canvas.drawPath(path, paint)
        return output
    }

    /**
     * Composites the 2x2 widget full-bleed cover (or idle Noir surface), lower exponential scrim,
     * and subtle 1dp hairline border inside a single aspect-exact iOS 60% corner-smoothing squircle.
     */
    private fun render2x2CompositeBitmap(
        widthDp: Int,
        heightDp: Int,
        outerRadiusDp: Int,
        artworkBitmap: Bitmap?,
    ): Bitmap {
        val longSide = maxOf(widthDp, heightDp).coerceAtLeast(1).toFloat()
        val maxSide = if (widthDp == heightDp) COMPOSITE_2X2_SQUARE_PX else COMPOSITE_2X2_RECT_MAX_PX
        val scale = (maxSide / longSide).coerceIn(1.5f, 2.6f)
        val bmpW = (widthDp * scale).roundToInt().coerceAtLeast(16)
        val bmpH = (heightDp * scale).roundToInt().coerceAtLeast(16)
        val radiusPx = outerRadiusDp * scale
        val strokePx = (1f * scale).coerceAtLeast(1f)

        val output = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val outerPath = buildSmoothSquirclePath(bmpW.toFloat(), bmpH.toFloat(), radiusPx)

        if (artworkBitmap != null && !artworkBitmap.isRecycled) {
            val coverPaint =
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    shader = createCenterCropShader(artworkBitmap, bmpW.toFloat(), bmpH.toFloat())
                }
            canvas.drawPath(outerPath, coverPaint)
        } else {
            val idlePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = VibraWidgetPalette.NOIR_SOLID_BG_COLOR
                }
            canvas.drawPath(outerPath, idlePaint)
        }

        // Exponential lower dark scrim clipped strictly to the same iOS 60% squircle path
        val scrimPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        bmpH * 0.45f,
                        0f,
                        bmpH.toFloat(),
                        SCRIM_2X2_COLORS,
                        SCRIM_2X2_STOPS,
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawPath(outerPath, scrimPaint)

        // Subtle perimeter hairline matching Noir design
        val borderPath =
            buildSmoothSquirclePath(
                width = bmpW.toFloat(),
                height = bmpH.toFloat(),
                radiusPx = radiusPx,
                inset = strokePx / 2f,
            )
        val borderPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                color = BORDER_2X2_COLOR
            }
        canvas.drawPath(borderPath, borderPaint)

        return output
    }

    private fun createCenterCropShader(
        source: Bitmap,
        dstW: Float,
        dstH: Float,
    ): BitmapShader {
        val srcW = source.width.coerceAtLeast(1).toFloat()
        val srcH = source.height.coerceAtLeast(1).toFloat()
        val scale = maxOf(dstW / srcW, dstH / srcH)
        val dx = (dstW - srcW * scale) * 0.5f
        val dy = (dstH - srcH * scale) * 0.5f
        val matrix =
            Matrix().apply {
                setScale(scale, scale)
                postTranslate(dx, dy)
            }
        return BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(matrix)
        }
    }

    internal fun buildSmoothSquirclePath(
        width: Float,
        height: Float,
        radiusPx: Float,
        smoothing: Float = SmoothCornerGeometry.DefaultSmoothing,
        inset: Float = 0f,
    ): Path {
        val innerW = (width - inset * 2f).coerceAtLeast(0f)
        val innerH = (height - inset * 2f).coerceAtLeast(0f)
        val innerR = (radiusPx - inset).coerceAtLeast(0f)
        val geom =
            SmoothCornerGeometry.compute(
                width = innerW,
                height = innerH,
                topLeft = innerR,
                topRight = innerR,
                bottomRight = innerR,
                bottomLeft = innerR,
                smoothing = smoothing,
            )
        val path = Path()
        if (geom.isEmpty) return path
        SmoothCornerGeometry.emitPath(
            geom = geom,
            offsetX = inset,
            offsetY = inset,
            sink =
                object : SmoothCornerGeometry.PathSink {
                    override fun moveTo(
                        x: Float,
                        y: Float,
                    ) = path.moveTo(x, y)

                    override fun lineTo(
                        x: Float,
                        y: Float,
                    ) = path.lineTo(x, y)

                    override fun cubicTo(
                        x1: Float,
                        y1: Float,
                        x2: Float,
                        y2: Float,
                        x3: Float,
                        y3: Float,
                    ) = path.cubicTo(x1, y1, x2, y2, x3, y3)

                    override fun arcTo(
                        rect: Rect,
                        startAngleDegrees: Float,
                        sweepAngleDegrees: Float,
                    ) = path.arcTo(
                        RectF(rect.left, rect.top, rect.right, rect.bottom),
                        startAngleDegrees,
                        sweepAngleDegrees,
                        false,
                    )

                    override fun close() = path.close()
                },
        )
        return path
    }

    private fun actionPendingIntent(
        context: Context,
        action: String,
        requestCode: Int,
    ): PendingIntent {
        val intent =
            Intent(context, VibraWidgetActionReceiver::class.java).apply {
                this.action = action
            }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openAppPendingIntent(
        context: Context,
        openPlayer: Boolean,
    ): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_PLAYER, openPlayer)
            }
        return PendingIntent.getActivity(
            context,
            if (openPlayer) REQ_OPEN_PLAYER else REQ_OPEN_IDLE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
