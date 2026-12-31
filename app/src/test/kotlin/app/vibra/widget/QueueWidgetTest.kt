/* Vibra (2026) — Queue widget. GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */

package app.vibra.widget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueWidgetTest {
    private fun mainRoot(): File =
        listOf(File("src/main"), File("app/src/main")).firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main from workingDir=${File(".").absolutePath}")

    @Test
    fun oneUiBlurMetadataIsConfiguredFor4x4Widget() {
        val main = mainRoot()

        val infoXml = File(main, "res/xml/vibra_widget_4x4_info.xml").readText()
        assertTrue(infoXml.contains("""app:widgetStyle="colorful""""))
        assertTrue(infoXml.contains("""app:widgetSize="large|extraLarge|extraLargeLong""""))
        assertTrue(infoXml.contains("""app:featuredWidget="extraLarge""""))
        assertTrue(infoXml.contains("""app:previewLayoutLarge="@layout/vibra_widget_4x4_preview""""))
        assertTrue(infoXml.contains("""app:previewLayoutExtraLarge="@layout/vibra_widget_4x4_preview""""))
        assertTrue(infoXml.contains("""app:previewLayoutExtraLargeLong="@layout/vibra_widget_4x4_preview""""))

        val cellSizesInfo = File(main, "res/xml/vibra_widget_4x4_supported_cell_sizes.xml").readText()
        assertTrue(cellSizesInfo.contains("""supportCellSizes="@array/vibra_widget_4x4_support_cell_sizes""""))

        val sizesXml = File(main, "res/values/vibra_widget_sizes.xml").readText()
        val arrayBlock = sizesXml.substringAfter("""name="vibra_widget_4x4_support_cell_sizes"""").substringBefore("</string-array>")
        assertTrue(arrayBlock.contains("<item>4x4</item>"))

        val manifest = File(main, "AndroidManifest.xml").readText()
        val receiverBlock = manifest.substringAfter("""android:name="app.vibra.widget.VibraWidget4x4Provider"""").substringBefore("</receiver>")
        assertTrue(receiverBlock.contains("""android:exported="true""""))
        assertTrue(receiverBlock.contains("""android:name="com.sec.android.appwidget.widgetinfo""""))
        assertTrue(receiverBlock.contains("""android:resource="@xml/vibra_widget_4x4_supported_cell_sizes""""))

        val keepXml = File(main, "res/raw/vibra_widget_keep.xml").readText()
        assertTrue(keepXml.contains("@array/vibra_widget_4x4_support_cell_sizes"))
        assertTrue(keepXml.contains("@xml/vibra_widget_4x4_supported_cell_sizes"))
        assertTrue(keepXml.contains("@layout/vibra_widget_4x4_preview"))

        for (layout in listOf("vibra_widget_4x4.xml", "vibra_widget_4x4_compact.xml", "vibra_widget_4x4_wide.xml")) {
            val xml = File(main, "res/layout/$layout").readText()
            assertTrue("Missing @android:id/background in $layout", xml.contains("""android:id="@android:id/background""""))
        }
    }

    @Test
    fun followsPlaybackOrderAndStopsBeforeWrap() {
        val next = listOf(3, 0, 1, 2)
        assertEquals(listOf(3, 2, 1), QueueWidget.upcomingIndices(0, 4) { next[it] })
    }

    @Test
    fun boundedWorkOnLargeAndBrokenQueues() {
        assertEquals((1..12).toList(), QueueWidget.upcomingIndices(0, 100000) { it + 1 })
        assertEquals(listOf(1), QueueWidget.upcomingIndices(0, 8) { 1 })
        assertTrue(QueueWidget.upcomingIndices(0, 0) { error("empty") }.isEmpty())
        assertTrue(QueueWidget.upcomingIndices(2, 3) { -1 }.isEmpty())
    }

    @Test
    fun progressHandlesUnknownDurationAndOutOfBoundsSeeks() {
        assertEquals(0, QueueWidget.progress(100, -1))
        assertEquals(0, QueueWidget.progress(-1, 200))
        assertEquals(375, QueueWidget.progress(75, 200))
        assertEquals(1000, QueueWidget.progress(300, 200))
    }

    @Test
    fun sizesLeaveRoomForTransportAndQueue() {
        assertTrue(QueueWidget.spec(272, 302).isCompact)
        assertFalse(QueueWidget.spec(348, 398).isCompact)
        assertEquals(348, QueueWidget.spec(0, 0).widthDp)
        for (width in 260..509) {
            for (height in listOf(260, 302, 325, 398, 560)) {
                val spec = QueueWidget.spec(width, height)
                val available = width - spec.paddingDp - spec.paddingEndDp - spec.coverSizeDp - spec.coverToColumnGapDp
                assertTrue(available >= if (spec.isCompact) 118 else 142)
                assertTrue(height - spec.coverSizeDp >= 160)
            }
        }
        assertEquals(200, QueueWidget.spec(600, 400).coverSizeDp)
    }

    @Test
    fun widgetQueuePersistedJsonRoundTripPreservesUpcomingRestartAndArtistIds() {
        val original =
            WidgetQueue(
                upcoming =
                    listOf(
                        QueueEntry(
                            index = 2,
                            id = "song-2",
                            title = "Track Two",
                            artist = "Artist A",
                            seconds = 195,
                            artwork = "https://example.com/2.jpg",
                            artistIds = listOf("UC_a"),
                        ),
                        QueueEntry(
                            index = 3,
                            id = "song-3",
                            title = "Track Three",
                            artist = "Artist B",
                            seconds = 240,
                            artwork = null,
                            artistIds = listOf("UC_b", "UC_c"),
                        ),
                    ),
                restart =
                    QueueEntry(
                        index = 0,
                        id = "song-0",
                        title = "Track Zero",
                        artist = "Artist Z",
                        seconds = 180,
                        artwork = "https://example.com/0.jpg",
                        artistIds = listOf("UC_z"),
                    ),
                progress = 420,
                total = 5,
            )

        val encoded = VibraWidgetStore.encodeQueue(original)
        assertTrue(!encoded.isNullOrBlank())
        val decoded = VibraWidgetStore.decodeQueue(encoded)
        assertEquals(original, decoded)
        assertEquals(null, VibraWidgetStore.encodeQueue(WidgetQueue()))
        assertEquals(WidgetQueue(), VibraWidgetStore.decodeQueue("invalid-json"))
    }
}
