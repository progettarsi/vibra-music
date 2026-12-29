/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R
import timber.log.Timber

/**
 * Builds adaptive [RemoteViews] for the VIBRA Quick Picks speed-dial widget.
 * - Uses Android 12+ (`API >= 31`) `RemoteViews(Map<SizeF, RemoteViews>)` when the launcher
 *   supplies multiple distinct sizes via `OPTION_APPWIDGET_SIZES`, with a clean single-view
 *   fallback on Android 8–11 or single-size bounds.
 * - Reuses `VibraWidgetConfig` (Translucent Blur / Noir Solid / Dynamic Solid) and exact iOS 60%
 *   squircle card surfaces from [VibraWidgetRenderer].
 * - Keeps all drawable references strictly inside XML layouts so `VibraSolarIconsGuardTest` stays clean.
 */
internal object VibraQuickPicksWidgetRenderer {
    private const val REQ_QP_OPEN_HOME = 4201
    private const val REQ_QP_SHUFFLE = 4202
    private const val REQ_QP_REFRESH = 4203
    private const val REQ_QP_TILE_BASE = 4210
    private const val TILE_IDLE_FILL_COLOR = 0xFF18181D.toInt()
    private const val TILE_BORDER_COLOR = 0x22FFFFFF
    private val TILE_SCRIM_COLORS =
        intArrayOf(
            0x0008080A,
            0x2E08080A,
            0x8F08080A.toInt(),
            0xD608080A.toInt(),
            0xEE08080A.toInt(),
        )
    private val TILE_SCRIM_STOPS = floatArrayOf(0f, 0.25f, 0.56f, 0.82f, 1f)

    private data class TileViewIds(
        val containerId: Int,
        val artId: Int,
        val placeholderId: Int,
        val activeDotId: Int,
        val titleId: Int,
        val artistId: Int,
    )

    private val TILE_SLOTS: List<TileViewIds> =
        listOf(
            TileViewIds(
                R.id.widget_qp_tile_0,
                R.id.widget_qp_tile_art_0,
                R.id.widget_qp_tile_placeholder_0,
                R.id.widget_qp_tile_active_0,
                R.id.widget_qp_tile_title_0,
                R.id.widget_qp_tile_artist_0,
            ),
            TileViewIds(
                R.id.widget_qp_tile_1,
                R.id.widget_qp_tile_art_1,
                R.id.widget_qp_tile_placeholder_1,
                R.id.widget_qp_tile_active_1,
                R.id.widget_qp_tile_title_1,
                R.id.widget_qp_tile_artist_1,
            ),
            TileViewIds(
                R.id.widget_qp_tile_2,
                R.id.widget_qp_tile_art_2,
                R.id.widget_qp_tile_placeholder_2,
                R.id.widget_qp_tile_active_2,
                R.id.widget_qp_tile_title_2,
                R.id.widget_qp_tile_artist_2,
            ),
            TileViewIds(
                R.id.widget_qp_tile_3,
                R.id.widget_qp_tile_art_3,
                R.id.widget_qp_tile_placeholder_3,
                R.id.widget_qp_tile_active_3,
                R.id.widget_qp_tile_title_3,
                R.id.widget_qp_tile_artist_3,
            ),
            TileViewIds(
                R.id.widget_qp_tile_4,
                R.id.widget_qp_tile_art_4,
                R.id.widget_qp_tile_placeholder_4,
                R.id.widget_qp_tile_active_4,
                R.id.widget_qp_tile_title_4,
                R.id.widget_qp_tile_artist_4,
            ),
            TileViewIds(
                R.id.widget_qp_tile_5,
                R.id.widget_qp_tile_art_5,
                R.id.widget_qp_tile_placeholder_5,
                R.id.widget_qp_tile_active_5,
                R.id.widget_qp_tile_title_5,
                R.id.widget_qp_tile_artist_5,
            ),
            TileViewIds(
                R.id.widget_qp_tile_6,
                R.id.widget_qp_tile_art_6,
                R.id.widget_qp_tile_placeholder_6,
                R.id.widget_qp_tile_active_6,
                R.id.widget_qp_tile_title_6,
                R.id.widget_qp_tile_artist_6,
            ),
            TileViewIds(
                R.id.widget_qp_tile_7,
                R.id.widget_qp_tile_art_7,
                R.id.widget_qp_tile_placeholder_7,
                R.id.widget_qp_tile_active_7,
                R.id.widget_qp_tile_title_7,
                R.id.widget_qp_tile_artist_7,
            ),
            TileViewIds(
                R.id.widget_qp_tile_8,
                R.id.widget_qp_tile_art_8,
                R.id.widget_qp_tile_placeholder_8,
                R.id.widget_qp_tile_active_8,
                R.id.widget_qp_tile_title_8,
                R.id.widget_qp_tile_artist_8,
            ),
        )

    fun slotCountsForOptions(
        context: Context,
        options: Bundle?,
    ): Set<Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = extractOptionSizesApi31(options)
            // Vibra: mirror build(): a single distinct variant falls back to the widget bounds.
            val distinctSizes =
                when {
                    sizes.size >= 2 -> selectDistinctSizeVariants(sizes).takeIf { it.size >= 2 }
                    sizes.size == 1 -> sizes
                    else -> null
                }
            if (distinctSizes != null) {
                return distinctSizes.mapTo(LinkedHashSet(distinctSizes.size)) { sz ->
                    QuickPicksWidgetSpec
                        .resolve(sz.width.roundToInt(), sz.height.roundToInt())
                        .slotCount
                }
            }
        }
        val (widthDp, heightDp) = VibraWidgetRenderer.resolveWidgetBoundsDp(context, options)
        return setOf(QuickPicksWidgetSpec.resolve(widthDp, heightDp).slotCount)
    }

    fun build(
        context: Context,
        snapshot: QuickPicksWidgetSnapshot,
        config: VibraWidgetConfig,
        artworksBySongId: Map<String, Bitmap>,
        options: Bundle?,
    ): RemoteViews {
        val oneUiHome = VibraWidgetRenderer.isHostedByOneUiHome(context, options)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = extractOptionSizesApi31(options)
            if (sizes.size >= 2) {
                val cappedSizes = selectDistinctSizeVariants(sizes)
                if (cappedSizes.size >= 2) {
                    val maxSlots =
                        cappedSizes.maxOf { sz ->
                            QuickPicksWidgetSpec.resolve(sz.width.roundToInt(), sz.height.roundToInt()).slotCount
                        }
                    val tileMaxPx =
                        QuickPicksWidgetSpec.computeTileBitmapSizePx(
                            tileCount = maxSlots,
                            sizeVariantCount = cappedSizes.size,
                        )
                    val mapping =
                        LinkedHashMap<SizeF, RemoteViews>(cappedSizes.size).apply {
                            for (sizeF in cappedSizes) {
                                val spec =
                                    QuickPicksWidgetSpec.resolve(
                                        widthDp = sizeF.width.roundToInt(),
                                        heightDp = sizeF.height.roundToInt(),
                                    )
                                put(
                                    sizeF,
                                    buildForSpec(
                                        context = context,
                                        spec = spec,
                                        snapshot = snapshot,
                                        config = config,
                                        artworksBySongId = artworksBySongId,
                                        tileMaxPx = tileMaxPx,
                                        oneUiHome = oneUiHome,
                                        sizeVariantCount = cappedSizes.size,
                                    ),
                                )
                            }
                        }
                    return RemoteViews(mapping)
                }
            } else if (sizes.size == 1) {
                val sz = sizes.first()
                val spec = QuickPicksWidgetSpec.resolve(sz.width.roundToInt(), sz.height.roundToInt())
                val tileMaxPx = QuickPicksWidgetSpec.computeTileBitmapSizePx(spec.slotCount, sizeVariantCount = 1)
                return buildForSpec(
                    context = context,
                    spec = spec,
                    snapshot = snapshot,
                    config = config,
                    artworksBySongId = artworksBySongId,
                    tileMaxPx = tileMaxPx,
                    oneUiHome = oneUiHome,
                    sizeVariantCount = 1,
                )
            }
        }

        val (widthDp, heightDp) = VibraWidgetRenderer.resolveWidgetBoundsDp(context, options)
        val spec = QuickPicksWidgetSpec.resolve(widthDp, heightDp)
        val tileMaxPx = QuickPicksWidgetSpec.computeTileBitmapSizePx(spec.slotCount, sizeVariantCount = 1)
        return buildForSpec(
            context = context,
            spec = spec,
            snapshot = snapshot,
            config = config,
            artworksBySongId = artworksBySongId,
            tileMaxPx = tileMaxPx,
            oneUiHome = oneUiHome,
            sizeVariantCount = 1,
        )
    }

    /**
     * Compact single-variant fallback used if `AppWidgetManager.updateAppWidget` rejects the
     * primary multi-variant payload (e.g. Binder `TransactionTooLargeException`). Omits the
     * card background bitmap and `RemoteViews(Map)` so the IPC payload stays minimal.
     */
    fun buildSafeFallback(
        context: Context,
        snapshot: QuickPicksWidgetSnapshot,
        config: VibraWidgetConfig,
        artworksBySongId: Map<String, Bitmap>,
        options: Bundle?,
    ): RemoteViews {
        val oneUiHome = VibraWidgetRenderer.isHostedByOneUiHome(context, options)
        val primarySize =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val sizes = extractOptionSizesApi31(options)
                if (sizes.size >= 2) selectDistinctSizeVariants(sizes).firstOrNull() else sizes.firstOrNull()
            } else {
                null
            }
        val spec =
            if (primarySize != null) {
                QuickPicksWidgetSpec.resolve(
                    widthDp = primarySize.width.roundToInt(),
                    heightDp = primarySize.height.roundToInt(),
                )
            } else {
                val (widthDp, heightDp) = VibraWidgetRenderer.resolveWidgetBoundsDp(context, options)
                QuickPicksWidgetSpec.resolve(widthDp, heightDp)
            }
        val compactTilePx = QuickPicksWidgetSpec.computeTileBitmapSizePx(spec.slotCount, sizeVariantCount = 2)
        return buildForSpec(
            context = context,
            spec = spec,
            snapshot = snapshot,
            config = config,
            artworksBySongId = artworksBySongId,
            tileMaxPx = compactTilePx,
            oneUiHome = oneUiHome,
            sizeVariantCount = 2,
            skipCardBitmap = true,
        )
    }

    private fun buildForSpec(
        context: Context,
        spec: QuickPicksWidgetLayoutSpec,
        snapshot: QuickPicksWidgetSnapshot,
        config: VibraWidgetConfig,
        artworksBySongId: Map<String, Bitmap>,
        tileMaxPx: Int,
        oneUiHome: Boolean,
        sizeVariantCount: Int,
        skipCardBitmap: Boolean = false,
    ): RemoteViews {
        val layoutRes = layoutResForTier(spec.tier)
        val views = RemoteViews(context.packageName, layoutRes)

        val hasItems = snapshot.items.isNotEmpty()
        val surface = resolveSurfaceColors(config, snapshot.palette, hasTrack = hasItems)
        val useOneUiLiveBlur =
            config.surfaceMode == VibraWidgetSurfaceMode.TRANSLUCENT_BLUR && oneUiHome

        Timber.tag("VibraWidget").d(
            "buildQuickPicks %dx%ddp tier=%s slots=%d items=%d oneUi=%b blur=%b variants=%d fallback=%b",
            spec.widthDp,
            spec.heightDp,
            spec.tier.name,
            spec.slotCount,
            snapshot.items.size,
            oneUiHome,
            useOneUiLiveBlur,
            sizeVariantCount,
            skipCardBitmap,
        )

        if (useOneUiLiveBlur || skipCardBitmap) {
            val alphaByte =
                if (useOneUiLiveBlur) {
                    surface.fillAlphaByte.coerceIn(1, 254)
                } else {
                    surface.fillAlphaByte.coerceIn(0, 255)
                }
            val bgTintArgb =
                Color.argb(
                    alphaByte,
                    Color.red(surface.fillRgbOpaque),
                    Color.green(surface.fillRgbOpaque),
                    Color.blue(surface.fillRgbOpaque),
                )
            views.setInt(android.R.id.background, "setBackgroundColor", bgTintArgb)
            views.setViewVisibility(R.id.widget_bg_fill, View.GONE)
        } else {
            views.setInt(android.R.id.background, "setBackgroundColor", Color.TRANSPARENT)
            val cardBitmap =
                VibraWidgetRenderer.renderCardSurfaceBitmap(
                    widthDp = spec.widthDp,
                    heightDp = spec.heightDp,
                    outerRadiusDp = spec.outerRadiusDp,
                    surface = surface,
                    maxSidePx = QuickPicksWidgetSpec.computeCardSurfaceMaxPx(sizeVariantCount),
                )
            views.setImageViewBitmap(R.id.widget_bg_fill, cardBitmap)
            views.setViewVisibility(R.id.widget_bg_fill, View.VISIBLE)
        }

        val openHomeIntent = openHomePendingIntent(context)
        if (spec.showHeader) {
            views.setOnClickPendingIntent(R.id.widget_qp_header_click, openHomeIntent)
            views.setOnClickPendingIntent(
                R.id.widget_qp_btn_shuffle,
                if (hasItems) shufflePendingIntent(context) else openHomeIntent,
            )
            views.setOnClickPendingIntent(
                R.id.widget_qp_btn_refresh,
                refreshPendingIntent(context),
            )
        }

        if (!hasItems) {
            views.setViewVisibility(R.id.widget_qp_grid_container, View.GONE)
            views.setViewVisibility(R.id.widget_qp_empty_state, View.VISIBLE)
            views.setOnClickPendingIntent(R.id.widget_qp_empty_state, openHomeIntent)
            return views
        }

        views.setViewVisibility(R.id.widget_qp_grid_container, View.VISIBLE)
        views.setViewVisibility(R.id.widget_qp_empty_state, View.GONE)

        val visibleItems =
            VibraQuickPicksSelector.selectVisiblePage(
                pool = snapshot.items,
                slotCount = spec.slotCount,
                rotationOffset = snapshot.rotationOffset,
            )

        val (activeSlots, goneSlots) = slotMappingForTier(spec.tier)
        for (goneSlotIdx in goneSlots) {
            views.setViewVisibility(TILE_SLOTS[goneSlotIdx].containerId, View.GONE)
        }

        activeSlots.forEachIndexed { logicalIndex, slotIndex ->
            val slot = TILE_SLOTS[slotIndex]
            val item = visibleItems.getOrNull(logicalIndex)
            if (item == null) {
                views.setViewVisibility(slot.containerId, View.INVISIBLE)
                return@forEachIndexed
            }

            views.setViewVisibility(slot.containerId, View.VISIBLE)
            val rawBitmap = artworksBySongId[item.songId]?.takeIf { !it.isRecycled }
            val compositeTile =
                renderQuickPickTileBitmap(
                    artworkBitmap = rawBitmap,
                    tileWidthDp = spec.tileWidthDp,
                    tileHeightDp = spec.tileHeightDp,
                    cornerRadiusDp = spec.tileRadiusDp,
                    maxSidePx = tileMaxPx,
                )
            views.setImageViewBitmap(slot.artId, compositeTile)
            views.setViewVisibility(slot.artId, View.VISIBLE)
            views.setViewVisibility(slot.placeholderId, if (rawBitmap != null) View.GONE else View.VISIBLE)

            views.setTextViewText(slot.titleId, item.title)
            if (spec.showArtist && item.artist.isNotBlank()) {
                views.setTextViewText(slot.artistId, item.artist)
                views.setViewVisibility(slot.artistId, View.VISIBLE)
            } else {
                views.setViewVisibility(slot.artistId, View.GONE)
            }

            val isActive = !snapshot.activeMediaId.isNullOrBlank() && snapshot.activeMediaId == item.songId
            views.setViewVisibility(slot.activeDotId, if (isActive) View.VISIBLE else View.GONE)

            views.setContentDescription(
                slot.containerId,
                context.getString(R.string.vibra_widget_quick_picks_play_tile_desc, item.title),
            )
            views.setOnClickPendingIntent(
                slot.containerId,
                playTilePendingIntent(context, logicalIndex, item),
            )
        }

        return views
    }

    internal fun layoutResForTier(tier: QuickPicksLayoutTier): Int =
        when (tier) {
            QuickPicksLayoutTier.COMPACT_2X2 -> R.layout.vibra_widget_quick_picks_2x2
            QuickPicksLayoutTier.ROW_3X1,
            QuickPicksLayoutTier.ROW_4X1,
            -> R.layout.vibra_widget_quick_picks_row
            QuickPicksLayoutTier.GRID_3X2,
            QuickPicksLayoutTier.GRID_4X2,
            -> R.layout.vibra_widget_quick_picks_grid_2row
            QuickPicksLayoutTier.GRID_2X3,
            QuickPicksLayoutTier.GRID_3X3,
            -> R.layout.vibra_widget_quick_picks_grid_3row
        }

    internal fun slotMappingForTier(tier: QuickPicksLayoutTier): Pair<List<Int>, List<Int>> =
        when (tier) {
            QuickPicksLayoutTier.COMPACT_2X2 -> listOf(0, 1, 2, 3) to emptyList()
            QuickPicksLayoutTier.ROW_3X1 -> listOf(0, 1, 2) to listOf(3)
            QuickPicksLayoutTier.ROW_4X1 -> listOf(0, 1, 2, 3) to emptyList()
            QuickPicksLayoutTier.GRID_3X2 -> listOf(0, 1, 2, 4, 5, 6) to listOf(3, 7)
            QuickPicksLayoutTier.GRID_4X2 -> listOf(0, 1, 2, 3, 4, 5, 6, 7) to emptyList()
            QuickPicksLayoutTier.GRID_2X3 -> listOf(0, 1, 3, 4, 6, 7) to listOf(2, 5, 8)
            QuickPicksLayoutTier.GRID_3X3 -> listOf(0, 1, 2, 3, 4, 5, 6, 7, 8) to emptyList()
        }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun extractOptionSizesApi31(options: Bundle?): List<SizeF> {
        if (options == null) return emptyList()
        val raw: ArrayList<SizeF>? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            } else {
                @Suppress("DEPRECATION")
                options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            }
        return raw.orEmpty().filter { it.width > 0f && it.height > 0f }
    }

    /**
     * Keeps at most 2 distinct `SizeF` variants (portrait + landscape) so `RemoteViews(Map)`
     * adapts cleanly on rotation without multiplying Binder IPC payloads.
     */
    private fun selectDistinctSizeVariants(sizes: List<SizeF>): List<SizeF> {
        val unique = ArrayList<SizeF>(2)
        for (size in sizes) {
            val dup =
                unique.any { existing ->
                    kotlin.math.abs(existing.width - size.width) < 4f &&
                        kotlin.math.abs(existing.height - size.height) < 4f
                }
            if (!dup) {
                unique += size
                if (unique.size >= 2) break
            }
        }
        return unique
    }

    internal fun computeQuickPickTileBitmapMetrics(
        tileWidthDp: Int,
        tileHeightDp: Int,
        maxSidePx: Int,
    ): VibraWidgetRenderer.BitmapRenderMetrics {
        val safeW = tileWidthDp.coerceAtLeast(32).toFloat()
        val safeH = tileHeightDp.coerceAtLeast(32).toFloat()
        val longSide = maxOf(safeW, safeH)
        val scale = (maxSidePx.toFloat() / longSide).coerceIn(0.25f, 2.5f)
        val bmpW = (safeW * scale).roundToInt().coerceAtLeast(24)
        val bmpH = (safeH * scale).roundToInt().coerceAtLeast(24)
        val strokePx = (1f * scale).coerceAtLeast(0.75f)
        return VibraWidgetRenderer.BitmapRenderMetrics(
            widthPx = bmpW,
            heightPx = bmpH,
            scale = scale,
            strokePx = strokePx,
        )
    }

    /**
     * Composites a single Quick Picks tile (center-cropped artwork or Noir idle surface,
     * exponential lower dark scrim, and 1dp hairline border) strictly inside an aspect-exact
     * iOS 60% corner-smoothing squircle so corners stay razor-clean on every Android launcher.
     */
    private fun renderQuickPickTileBitmap(
        artworkBitmap: Bitmap?,
        tileWidthDp: Int,
        tileHeightDp: Int,
        cornerRadiusDp: Int,
        maxSidePx: Int,
    ): Bitmap {
        val metrics = computeQuickPickTileBitmapMetrics(tileWidthDp, tileHeightDp, maxSidePx)
        val bmpW = metrics.widthPx
        val bmpH = metrics.heightPx
        val radiusPx = cornerRadiusDp * metrics.scale
        val strokePx = metrics.strokePx

        val output = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val outerPath = VibraWidgetRenderer.buildSmoothSquirclePath(bmpW.toFloat(), bmpH.toFloat(), radiusPx)

        if (artworkBitmap != null && !artworkBitmap.isRecycled) {
            val srcW = artworkBitmap.width.coerceAtLeast(1).toFloat()
            val srcH = artworkBitmap.height.coerceAtLeast(1).toFloat()
            val cropScale = maxOf(bmpW / srcW, bmpH / srcH)
            val dx = (bmpW - srcW * cropScale) * 0.5f
            val dy = (bmpH - srcH * cropScale) * 0.5f
            val matrix =
                Matrix().apply {
                    setScale(cropScale, cropScale)
                    postTranslate(dx, dy)
                }
            val coverPaint =
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    shader =
                        BitmapShader(artworkBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                            setLocalMatrix(matrix)
                        }
                }
            canvas.drawPath(outerPath, coverPaint)
        } else {
            val idlePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = TILE_IDLE_FILL_COLOR
                }
            canvas.drawPath(outerPath, idlePaint)
        }

        val scrimPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        bmpH * 0.36f,
                        0f,
                        bmpH.toFloat(),
                        TILE_SCRIM_COLORS,
                        TILE_SCRIM_STOPS,
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawPath(outerPath, scrimPaint)

        val borderPath =
            VibraWidgetRenderer.buildSmoothSquirclePath(
                width = bmpW.toFloat(),
                height = bmpH.toFloat(),
                radiusPx = radiusPx,
                inset = strokePx / 2f,
            )
        val borderPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokePx
                color = TILE_BORDER_COLOR
            }
        canvas.drawPath(borderPath, borderPaint)

        return output
    }

    private fun playTilePendingIntent(
        context: Context,
        slotIndex: Int,
        item: QuickPickWidgetItem,
    ): PendingIntent {
        val intent =
            Intent(context, VibraWidgetActionReceiver::class.java).apply {
                action = VibraWidgetActionReceiver.ACTION_QUICK_PICKS_PLAY
                data = Uri.parse("vibra://widget/quick-pick/$slotIndex/${Uri.encode(item.songId)}")
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ID, item.songId)
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_TITLE, item.title)
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ARTIST, item.artist)
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ARTWORK_URL, item.artworkUrl ?: item.fallbackArtworkUrl)
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_ID, item.albumId)
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_ALBUM_TITLE, item.albumTitle)
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_DURATION_SEC, item.durationSec)
                putExtra(VibraWidgetActionReceiver.EXTRA_SONG_EXPLICIT, item.isExplicit)
            }
        return PendingIntent.getBroadcast(
            context,
            REQ_QP_TILE_BASE + slotIndex,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun shufflePendingIntent(context: Context): PendingIntent {
        val intent =
            Intent(context, VibraWidgetActionReceiver::class.java).apply {
                action = VibraWidgetActionReceiver.ACTION_QUICK_PICKS_SHUFFLE
            }
        return PendingIntent.getBroadcast(
            context,
            REQ_QP_SHUFFLE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun refreshPendingIntent(context: Context): PendingIntent {
        val intent =
            Intent(context, VibraWidgetActionReceiver::class.java).apply {
                action = VibraWidgetActionReceiver.ACTION_QUICK_PICKS_REFRESH
            }
        return PendingIntent.getBroadcast(
            context,
            REQ_QP_REFRESH,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openHomePendingIntent(context: Context): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_PLAYER, false)
            }
        return PendingIntent.getActivity(
            context,
            REQ_QP_OPEN_HOME,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
