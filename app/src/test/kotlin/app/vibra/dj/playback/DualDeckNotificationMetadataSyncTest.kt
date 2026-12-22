/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import moe.rukamori.archivetune.extensions.notificationDurationMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

@androidx.annotation.OptIn(UnstableApi::class)
class DualDeckNotificationMetadataSyncTest {
    @Test
    fun `active deck onTimelineChanged updates canonical timeline window and period duration`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        val item = MediaItem.Builder().setMediaId("chihiro").build()
        player.setMediaItems(mutableListOf(item), 0, 0L)

        val initialTimeline = player.currentTimeline
        assertEquals(C.TIME_UNSET, initialTimeline.getWindow(0, Timeline.Window()).durationUs)
        assertEquals(C.TIME_UNSET, initialTimeline.getPeriod(0, Timeline.Period()).durationUs)

        // Stream finishes resolving duration after initial playlist setup.
        deckA.durationMs = 303_412L
        deckA.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)

        val updatedTimeline = player.currentTimeline
        assertNotSame(initialTimeline, updatedTimeline)
        assertEquals(303_412_000L, updatedTimeline.getWindow(0, Timeline.Window()).durationUs)
        assertEquals(303_412_000L, updatedTimeline.getPeriod(0, Timeline.Period()).durationUs)

        // Identical duration updates do not rebuild the canonical timeline redundantly.
        deckA.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
        assertSame(updatedTimeline, player.currentTimeline)
        player.release()
    }

    @Test
    fun `active deck STATE_READY updates canonical timeline when duration resolves on ready`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        player.setMediaItems(mutableListOf(MediaItem.Builder().setMediaId("track-1").build()), 0, 0L)
        assertEquals(C.TIME_UNSET, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)

        deckA.durationMs = 215_000L
        deckA.emitPlaybackStateChanged(Player.STATE_READY)

        assertEquals(215_000_000L, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)
        assertEquals(215_000_000L, player.currentTimeline.getPeriod(0, Timeline.Period()).durationUs)
        player.release()
    }

    @Test
    fun `deck listener explicitly overrides onTimelineChanged and onAvailableCommandsChanged`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        val registered = deckA.listeners.single()
        val listenerClass = registered::class.java
        val overridesTimeline =
            listenerClass.declaredMethods.any {
                it.name == "onTimelineChanged" &&
                    it.parameterTypes.contentEquals(arrayOf(Timeline::class.java, Int::class.javaPrimitiveType))
            }
        val overridesAvailableCommands =
            listenerClass.declaredMethods.any {
                it.name == "onAvailableCommandsChanged" &&
                    it.parameterTypes.contentEquals(arrayOf(Player.Commands::class.java))
            }

        assertTrue("DualDeckPlayer deck listener must override onTimelineChanged", overridesTimeline)
        assertTrue("DualDeckPlayer deck listener must override onAvailableCommandsChanged", overridesAvailableCommands)
        player.release()
    }

    @Test
    fun `standby deck timeline updates are ignored`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        player.setMediaItems(mutableListOf(MediaItem.Builder().setMediaId("track-1").build()), 0, 0L)
        val initialTimeline = player.currentTimeline

        deckB.durationMs = 999_000L
        deckB.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)

        assertSame(initialTimeline, player.currentTimeline)
        assertEquals(C.TIME_UNSET, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)
        player.release()
    }

    @Test
    fun `gapless auto advance followed by late duration resolution updates canonical timeline`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        val track1 = MediaItem.Builder().setMediaId("track-1").build()
        val track2 = MediaItem.Builder().setMediaId("track-2").build()
        deckA.durationMs = 180_000L
        deckA.playbackState = Player.STATE_READY
        player.setMediaItems(mutableListOf(track1, track2), 0, 0L)
        deckA.emitPlaybackStateChanged(Player.STATE_READY)
        assertEquals(180_000_000L, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)

        // Natural gapless advance into track 2 while track 2's duration is not yet resolved.
        deckA.currentMediaItemIndex = 1
        deckA.durationMs = C.TIME_UNSET
        deckA.emitMediaItemTransition(track2, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)

        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(C.TIME_UNSET, player.currentTimeline.getWindow(1, Timeline.Window()).durationUs)

        // Track 2 resolves its duration while deck stays STATE_READY (no STATE_READY callback).
        val timelineBeforeResolve = player.currentTimeline
        deckA.durationMs = 303_000L
        deckA.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)

        assertNotSame(timelineBeforeResolve, player.currentTimeline)
        assertEquals(303_000_000L, player.currentTimeline.getWindow(1, Timeline.Window()).durationUs)
        assertEquals(303_000_000L, player.currentTimeline.getPeriod(1, Timeline.Period()).durationUs)
        player.release()
    }

    @Test
    fun `commitRoleSwap and commitPreBufferedQualityHotSwap refresh canonical timeline duration`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        val track1 = MediaItem.Builder().setMediaId("track-1").build()
        val track2 = MediaItem.Builder().setMediaId("track-2").build()
        player.setMediaItems(mutableListOf(track1, track2), 0, 0L)

        // Dual-deck role swap into track 2 on deckB.
        assertTrue(player.armStandbyDeck(1, track2, cuePositionMs = 0L))
        assertTrue(player.beginPreCommitMix(1, track2, outStartMs = 150_000L))
        deckB.durationMs = 240_000L

        assertTrue(player.commitRoleSwap(hasTailRemaining = false))
        assertEquals(240_000_000L, player.currentTimeline.getWindow(1, Timeline.Window()).durationUs)

        // Pre-buffered quality hot-swap back to deckA with refined duration.
        assertTrue(player.prepareStandbyForQualityHotSwap(cuePositionMs = 10_000L))
        deckA.durationMs = 240_500L
        val beforeHotSwap = player.currentTimeline

        assertTrue(player.commitPreBufferedQualityHotSwap())
        assertNotSame(beforeHotSwap, player.currentTimeline)
        assertEquals(240_500_000L, player.currentTimeline.getWindow(1, Timeline.Window()).durationUs)
        player.release()
    }

    @Test
    fun `effectiveCanonicalCommands tracks seek next and previous across canonical queue positions`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        val track1 = MediaItem.Builder().setMediaId("track-1").build()
        val track2 = MediaItem.Builder().setMediaId("track-2").build()
        player.setMediaItems(mutableListOf(track1, track2), 0, 0L)

        val atFirst = player.effectiveCanonicalCommands()
        assertTrue(Player.COMMAND_GET_TIMELINE in atFirst)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM in atFirst)
        assertTrue(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM !in atFirst)

        // Advance to second track: previous becomes available, next is dropped without repeat.
        deckA.currentMediaItemIndex = 1
        deckA.emitMediaItemTransition(track2, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        val atLast = player.effectiveCanonicalCommands()
        assertTrue(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM in atLast)
        assertTrue(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM !in atLast)

        player.release()
    }

    @Test
    fun `active deck onTimelineChanged ignores non-zero physical index before transition`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        val track1 = MediaItem.Builder().setMediaId("track-1").build()
        val track2 = MediaItem.Builder().setMediaId("track-2").build()
        player.setMediaItems(mutableListOf(track1, track2), 0, 0L)
        deckA.durationMs = 180_000L
        deckA.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
        assertEquals(180_000_000L, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)

        // Deck physically points to index 1 before onMediaItemTransition arrives; must not overwrite track 1 duration.
        deckA.currentMediaItemIndex = 1
        deckA.durationMs = 420_000L
        deckA.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)

        assertEquals(180_000_000L, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)
        player.release()
    }

    @Test
    fun `removeMediaItems and replaceMediaItems reset cachedActiveDurationUs when current item changes`() {
        val deckA = FakeExoDeck()
        val deckB = FakeExoDeck()
        val player = DualDeckPlayer(deckA = deckA.asExoPlayer(), deckB = deckB.asExoPlayer(), onStatsReady = { _, _ -> })

        val track1 = MediaItem.Builder().setMediaId("track-1").build()
        val track2 = MediaItem.Builder().setMediaId("track-2").build()
        val track3 = MediaItem.Builder().setMediaId("track-3").build()
        player.setMediaItems(mutableListOf(track1, track2), 0, 0L)
        deckA.durationMs = 200_000L
        deckA.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
        assertEquals(200_000_000L, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)

        // Replacing current item resets duration until the new item resolves.
        player.replaceMediaItems(0, 1, mutableListOf(track3))
        assertEquals(C.TIME_UNSET, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)

        deckA.durationMs = 250_000L
        deckA.emitTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
        assertEquals(250_000_000L, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)

        // Removing current item resets duration for the promoted item.
        player.removeMediaItems(0, 1)
        assertEquals(C.TIME_UNSET, player.currentTimeline.getWindow(0, Timeline.Window()).durationUs)
        player.release()
    }

    @Test
    fun `notificationDurationMs converts positive seconds and keeps unknown unset`() {
        assertEquals(303_000L, notificationDurationMs(303))
        assertNull(notificationDurationMs(0))
        assertNull(notificationDurationMs(-1))
        assertNull(notificationDurationMs(null))

        val known =
            MediaMetadata.Builder()
                .setTitle("CHIHIRO")
                .setDurationMs(notificationDurationMs(303))
                .build()
        val unknown =
            MediaMetadata.Builder()
                .setTitle("Unknown")
                .setDurationMs(notificationDurationMs(-1))
                .build()

        assertEquals(303_000L, known.durationMs)
        assertNull(unknown.durationMs)
    }

    private class FakeExoDeck {
        val listeners = mutableListOf<Player.Listener>()
        private val mediaItems = mutableListOf<MediaItem>()

        var durationMs: Long = C.TIME_UNSET
        var currentPositionMs: Long = 0L
        var currentMediaItemIndex: Int = 0
        var playbackState: Int = Player.STATE_BUFFERING
        var playbackParameters: PlaybackParameters = PlaybackParameters.DEFAULT
        var availableCommands: Player.Commands? = null

        fun emitTimelineChanged(timeline: Timeline, reason: Int) {
            listeners.toList().forEach { it.onTimelineChanged(timeline, reason) }
        }

        fun emitAvailableCommandsChanged(commands: Player.Commands) {
            availableCommands = commands
            listeners.toList().forEach { it.onAvailableCommandsChanged(commands) }
        }

        fun emitPlaybackStateChanged(state: Int) {
            playbackState = state
            listeners.toList().forEach { it.onPlaybackStateChanged(state) }
        }

        fun emitMediaItemTransition(item: MediaItem?, reason: Int) {
            listeners.toList().forEach { it.onMediaItemTransition(item, reason) }
        }

        @Suppress("UNCHECKED_CAST")
        fun asExoPlayer(): ExoPlayer =
            Proxy.newProxyInstance(
                ExoPlayer::class.java.classLoader,
                arrayOf(ExoPlayer::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "addListener" -> {
                        listeners += args[0] as Player.Listener
                        Unit
                    }
                    "removeListener" -> {
                        listeners -= args[0] as Player.Listener
                        Unit
                    }
                    "addAnalyticsListener", "removeAnalyticsListener" -> Unit
                    "getDuration" -> durationMs
                    "getCurrentPosition", "getContentPosition", "getBufferedPosition", "getContentBufferedPosition" -> currentPositionMs
                    "getTotalBufferedDuration" -> 0L
                    "getCurrentMediaItemIndex" -> currentMediaItemIndex
                    "getPlaybackState" -> playbackState
                    "getPlaybackParameters" -> playbackParameters
                    "getAvailableCommands" -> availableCommands
                    "setPlaybackParameters" -> {
                        playbackParameters = args[0] as PlaybackParameters
                        Unit
                    }
                    "getMediaItemCount" -> mediaItems.size
                    "getMediaItemAt" -> mediaItems[args[0] as Int]
                    "setMediaItem" -> {
                        mediaItems.clear()
                        mediaItems += args[0] as MediaItem
                        currentMediaItemIndex = 0
                        Unit
                    }
                    "setMediaItems" -> {
                        mediaItems.clear()
                        mediaItems.addAll(args[0] as List<MediaItem>)
                        currentMediaItemIndex = if (args.size >= 2 && args[1] is Int) args[1] as Int else 0
                        Unit
                    }
                    "addMediaItem" -> {
                        mediaItems += args[0] as MediaItem
                        Unit
                    }
                    "replaceMediaItem" -> {
                        mediaItems[args[0] as Int] = args[1] as MediaItem
                        Unit
                    }
                    "removeMediaItems" -> {
                        val from = (args[0] as Int).coerceIn(0, mediaItems.size)
                        val to = (args[1] as Int).coerceIn(from, mediaItems.size)
                        mediaItems.subList(from, to).clear()
                        if (currentMediaItemIndex >= to) {
                            currentMediaItemIndex -= (to - from)
                        } else if (currentMediaItemIndex >= mediaItems.size) {
                            currentMediaItemIndex = (mediaItems.size - 1).coerceAtLeast(0)
                        }
                        Unit
                    }
                    "clearMediaItems" -> {
                        mediaItems.clear()
                        currentMediaItemIndex = 0
                        Unit
                    }
                    "getMediaMetadata" -> MediaMetadata.EMPTY
                    else ->
                        when (method.returnType) {
                            Boolean::class.javaPrimitiveType -> false
                            Int::class.javaPrimitiveType -> 0
                            Long::class.javaPrimitiveType -> 0L
                            Float::class.javaPrimitiveType -> 0f
                            Double::class.javaPrimitiveType -> 0.0
                            else -> null
                        }
                }
            } as ExoPlayer
    }
}
