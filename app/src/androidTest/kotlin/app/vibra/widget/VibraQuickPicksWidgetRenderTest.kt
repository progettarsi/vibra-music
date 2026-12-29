/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt
import moe.rukamori.archivetune.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Instrumented Android rendering verification for the adaptive Quick Picks widget across
 * all primary launcher grid sizes (2x2, 4x2 compact 3x1, 4x2 standard 4x1, 4x3 4x2, 4x4 3x3,
 * and Noir empty state). Renders real Android RemoteViews and exports crisp PNG snapshots.
 */
class VibraQuickPicksWidgetRenderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private data class SampleTrack(
        val id: String,
        val title: String,
        val artist: String,
        val primaryColor: Int,
        val secondaryColor: Int,
        val accentColor: Int,
    )

    private val sampleTracks =
        listOf(
            SampleTrack("t1", "Midnight City", "M83", 0xFF5B21B6.toInt(), 0xFF1E1B4B.toInt(), 0xFFF472B6.toInt()),
            SampleTrack("t2", "Nightcall", "Kavinsky", 0xFF991B1B.toInt(), 0xFF1F1215.toInt(), 0xFFFB7185.toInt()),
            SampleTrack("t3", "Instant Crush", "Daft Punk", 0xFF0E7490.toInt(), 0xFF0B1F2A.toInt(), 0xFF38BDF8.toInt()),
            SampleTrack("t4", "After Hours", "The Weeknd", 0xFF166534.toInt(), 0xFF0A1F14.toInt(), 0xFF4ADE80.toInt()),
            SampleTrack("t5", "Redbone", "Childish Gambino", 0xFF1D4ED8.toInt(), 0xFF101935.toInt(), 0xFF60A5FA.toInt()),
            SampleTrack("t6", "Less I Know", "Tame Impala", 0xFFB45309.toInt(), 0xFF261708.toInt(), 0xFFFBBF24.toInt()),
            SampleTrack("t7", "Nights", "Frank Ocean", 0xFF4338CA.toInt(), 0xFF151332.toInt(), 0xFFA5B4FC.toInt()),
            SampleTrack("t8", "Space Song", "Beach House", 0xFF9D174D.toInt(), 0xFF230E18.toInt(), 0xFFF9A8D4.toInt()),
            SampleTrack("t9", "Resonance", "HOME", 0xFF0F766E.toInt(), 0xFF0D2220.toInt(), 0xFF2DD4BF.toInt()),
        )

    @Test
    fun renderAllAdaptiveWidgetSizesAndVerifyLayout() {
        val artworks = sampleTracks.associate { it.id to generateRichAlbumArt(it) }
        val leadPalette = VibraWidgetPaletteExtractor.extract(artworks.getValue("t1"))
        val snapshot =
            QuickPicksWidgetSnapshot(
                items =
                    sampleTracks.map { t ->
                        QuickPickWidgetItem(
                            songId = t.id,
                            title = t.title,
                            artist = t.artist,
                            artworkUrl = "https://example.invalid/${t.id}.jpg",
                        )
                    },
                activeMediaId = "t1",
                rotationOffset = 0,
                updatedAtMs = System.currentTimeMillis(),
                accentColor = leadPalette.accentColor,
                onAccentColor = leadPalette.onAccentColor,
                dynamicBgColor = leadPalette.dynamicBgColor,
                dynamicBorderColor = leadPalette.dynamicBorderColor,
            )

        val outDir = File(context.getExternalFilesDir(null), "quick_picks_preview").apply { mkdirs() }

        val noirConfig = VibraWidgetConfig(surfaceMode = VibraWidgetSurfaceMode.NOIR_SOLID)
        val dynamicConfig = VibraWidgetConfig(surfaceMode = VibraWidgetSurfaceMode.DYNAMIC_SOLID)

        val img2x2 =
            renderAndAssert(
                widthDp = 164,
                heightDp = 164,
                expectedVisibleTiles = 4,
                snapshot = snapshot,
                config = noirConfig,
                artworks = artworks,
            )
        savePng(img2x2, File(outDir, "qp_2x2.png"))

        val img4x2Row4 =
            renderAndAssert(
                widthDp = 340,
                heightDp = 164,
                expectedVisibleTiles = 4,
                snapshot = snapshot,
                config = noirConfig,
                artworks = artworks,
            )
        savePng(img4x2Row4, File(outDir, "qp_4x2_row4.png"))

        val img4x2Compact3 =
            renderAndAssert(
                widthDp = 270,
                heightDp = 130,
                expectedVisibleTiles = 3,
                snapshot = snapshot,
                config = noirConfig,
                artworks = artworks,
            )
        savePng(img4x2Compact3, File(outDir, "qp_4x2_compact3.png"))

        val img4x3Grid4x2 =
            renderAndAssert(
                widthDp = 340,
                heightDp = 240,
                expectedVisibleTiles = 8,
                snapshot = snapshot,
                config = noirConfig,
                artworks = artworks,
            )
        savePng(img4x3Grid4x2, File(outDir, "qp_4x3_grid4x2.png"))

        val img4x4Grid3x3 =
            renderAndAssert(
                widthDp = 340,
                heightDp = 340,
                expectedVisibleTiles = 9,
                snapshot = snapshot,
                config = dynamicConfig,
                artworks = artworks,
            )
        savePng(img4x4Grid3x3, File(outDir, "qp_4x4_grid3x3_dynamic.png"))

        val imgEmpty =
            renderAndAssert(
                widthDp = 340,
                heightDp = 164,
                expectedVisibleTiles = 0,
                snapshot = QuickPicksWidgetSnapshot.Empty,
                config = noirConfig,
                artworks = emptyMap(),
            )
        savePng(imgEmpty, File(outDir, "qp_4x2_empty.png"))
    }

    private fun renderAndAssert(
        widthDp: Int,
        heightDp: Int,
        expectedVisibleTiles: Int,
        snapshot: QuickPicksWidgetSnapshot,
        config: VibraWidgetConfig,
        artworks: Map<String, Bitmap>,
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val widthPx = (widthDp * density).roundToInt()
        val heightPx = (heightDp * density).roundToInt()
        val padPx = (24 * density).roundToInt()

        val options =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, widthDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, widthDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, heightDp)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, heightDp)
            }

        val remoteViews =
            VibraQuickPicksWidgetRenderer.build(
                context = context,
                snapshot = snapshot,
                config = config,
                artworksBySongId = artworks,
                options = options,
            )

        var rendered: Bitmap? = null
        var visibleTileCount = 0
        var emptyVisible = false

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val host = FrameLayout(context)
            val view = remoteViews.apply(context, host)
            host.addView(view, FrameLayout.LayoutParams(widthPx, heightPx))
            host.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY),
            )
            host.layout(0, 0, widthPx, heightPx)

            val tileIds =
                intArrayOf(
                    R.id.widget_qp_tile_0,
                    R.id.widget_qp_tile_1,
                    R.id.widget_qp_tile_2,
                    R.id.widget_qp_tile_3,
                    R.id.widget_qp_tile_4,
                    R.id.widget_qp_tile_5,
                    R.id.widget_qp_tile_6,
                    R.id.widget_qp_tile_7,
                    R.id.widget_qp_tile_8,
                )
            val grid = view.findViewById<View>(R.id.widget_qp_grid_container)
            if (grid != null && grid.visibility == View.VISIBLE) {
                visibleTileCount = tileIds.count { id -> view.findViewById<View>(id)?.visibility == View.VISIBLE }
            }
            emptyVisible = view.findViewById<View>(R.id.widget_qp_empty_state)?.visibility == View.VISIBLE

            val outW = widthPx + padPx * 2
            val outH = heightPx + padPx * 2
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawWallpaperBackdrop(canvas, outW.toFloat(), outH.toFloat())
            canvas.save()
            canvas.translate(padPx.toFloat(), padPx.toFloat())
            host.draw(canvas)
            canvas.restore()
            rendered = bmp
        }

        if (expectedVisibleTiles == 0) {
            assertTrue("Expected empty state to be visible", emptyVisible)
        } else {
            assertEquals("Unexpected visible tile count for ${widthDp}x${heightDp}dp", expectedVisibleTiles, visibleTileCount)
        }
        return requireNotNull(rendered)
    }

    private fun drawWallpaperBackdrop(
        canvas: Canvas,
        w: Float,
        h: Float,
    ) {
        val bgPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        w,
                        h,
                        intArrayOf(0xFF1B1932.toInt(), 0xFF0A0B12.toInt(), 0xFF28172E.toInt()),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRect(0f, 0f, w, h, bgPaint)
    }

    private fun generateRichAlbumArt(track: SampleTrack): Bitmap {
        val size = 320
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bg =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    LinearGradient(
                        0f,
                        0f,
                        size.toFloat(),
                        size.toFloat(),
                        track.primaryColor,
                        track.secondaryColor,
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)

        val orb =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader =
                    RadialGradient(
                        size * 0.68f,
                        size * 0.34f,
                        size * 0.55f,
                        intArrayOf(track.accentColor, Color.TRANSPARENT),
                        floatArrayOf(0f, 1f),
                        Shader.TileMode.CLAMP,
                    )
            }
        canvas.drawCircle(size * 0.68f, size * 0.34f, size * 0.55f, orb)

        val ring =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 10f
                color = 0x55FFFFFF
            }
        canvas.drawCircle(size * 0.5f, size * 0.44f, size * 0.24f, ring)

        val disc =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = 0x33000000
            }
        canvas.drawCircle(size * 0.5f, size * 0.44f, size * 0.10f, disc)
        return bmp
    }

    private fun savePng(
        bitmap: Bitmap,
        file: File,
    ) {
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }
}
