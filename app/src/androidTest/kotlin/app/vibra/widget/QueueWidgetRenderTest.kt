/* Vibra (2026) — Queue widget. GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */

package app.vibra.widget

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import moe.rukamori.archivetune.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueWidgetRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun selectionChecksLiveIdentityBeforeSeeking() = instrumentation.runOnMainSync {
        val backend = ExoPlayer.Builder(context).build()
        try {
            val player = object : ForwardingPlayer(backend) {
                var plays = 0
                override fun play() { plays++ }
                override fun prepare() = Unit
            }
            backend.setMediaItems(listOf("a", "b", "c").map {
                MediaItem.Builder().setMediaId(it).setUri("asset:///$it").build()
            })
            assertEquals(listOf("b", "c"), QueueWidget.capture(player).upcoming.map { it.id })
            QueueWidget.select(player, 1, "stale")
            assertEquals(0, player.plays)
            QueueWidget.select(player, 2, "c")
            assertEquals(2, player.currentMediaItemIndex)
            assertEquals(1, player.plays)
            assertEquals("a", QueueWidget.capture(player).restart?.id)
            QueueWidget.select(player, 0, "a")
            assertEquals(0, player.currentMediaItemIndex)
            backend.clearMediaItems()
            assertTrue(QueueWidget.capture(player).upcoming.isEmpty())
        } finally {
            backend.release()
        }
    }

    @Test
    fun renderLayoutsAndSurfaces() = instrumentation.runOnMainSync {
        val manager = AppWidgetManager.getInstance(context)
        val provider = manager.installedProviders.first { it.provider.className == VibraWidget4x4Provider::class.java.name }
        assertEquals(0, provider.updatePeriodMillis)
        val image = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(205, 103, 65)) }
        val palette = VibraWidgetPaletteExtractor.extract(image)
        val playing = VibraWidgetSnapshot(title = "Sunset Lover", artist = "Petit Biscuit", hasTrack = true, isPlaying = true, palette = palette)
        val tracks = (1..8).map { QueueEntry(it, "id$it", "Track $it", "Artist", 187, "cover") }
        val thumb = VibraWidgetRenderer.renderCoverBitmap(image, 36, 8, 96)
        assertEquals(0, Color.alpha(thumb.getPixel(0, 0)))
        val full = WidgetQueue(tracks, progress = 375, total = tracks.size, covers = mapOf("cover" to thumb))
        val density = context.resources.displayMetrics.density
        fun render(width: Int, height: Int, mode: VibraWidgetSurfaceMode, queue: WidgetQueue?, snapshot: VibraWidgetSnapshot) {
            val host = AppWidgetHostView(context)
            host.setAppWidget(100, provider)
            host.setPadding(0, 0, 0, 0)
            val bounds = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
            }
            val views = VibraWidgetRenderer.build4x2(
                context, snapshot, VibraWidgetConfig(mode), image, bounds,
                if (queue != null) 100 else null, queue ?: WidgetQueue(),
            )
            val root = views.apply(context, host)
            val w = (width * density).toInt()
            val h = (height * density).toInt()
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, w, h)
            val controls = root.findViewById<View>(R.id.widget_controls_row)
            assertTrue("clipped controls at $width x $height", controls.width >= controls.findViewById<View>(R.id.widget_btn_next).right)
            assertTrue(controls.width > 0)
            if (queue == null) return
            val list = root.findViewById<ListView>(R.id.widget_queue)
            assertEquals(queue.progress, root.findViewById<ProgressBar>(R.id.widget_progress).progress)
            if (queue.upcoming.isNotEmpty()) {
                assertTrue("list height at $width x $height", list.height >= 80 * density)
                if (Build.VERSION.SDK_INT >= 31) {
                    assertEquals(8, list.count)
                    val expected = when (width) {
                        272 -> 3
                        348 -> 4
                        564 -> 6
                        680 -> 8
                        else -> 2
                    }
                    val complete = (0 until list.childCount).count { list.getChildAt(it).bottom <= list.height + 1 }
                    assertTrue("At $width x $height only $complete rows fit, expected $expected", complete >= expected)
                    assertEquals("Track 1", list.getChildAt(0).findViewById<TextView>(R.id.widget_queue_title).text.toString())
                }
            } else {
                assertEquals(View.GONE, list.visibility)
                val label = if (queue.restart != null) R.string.vibra_widget_queue_restart else R.string.vibra_widget_queue_empty
                assertEquals(context.getString(label), root.findViewById<TextView>(R.id.widget_queue_empty).text.toString())
            }
            val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(result))
            File(context.cacheDir, "queue-${width}-$mode.png").outputStream().use {
                result.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            result.recycle()
        }
        for (mode in VibraWidgetSurfaceMode.entries) {
            for ((width, height) in listOf(260 to 260, 272 to 302, 348 to 398, 564 to 368, 680 to 458)) {
                render(width, height, mode, full, playing)
            }
        }
        val noir = VibraWidgetSurfaceMode.NOIR_SOLID
        render(340, 340, noir, WidgetQueue(), VibraWidgetSnapshot.Idle)
        render(350, 350, noir, WidgetQueue(restart = tracks.first()), playing.copy(isPlaying = false))
        render(340, 164, noir, null, playing)
        render(270, 130, noir, null, playing)
    }
}
