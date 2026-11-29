/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class MediaSessionNavigationPlayerTest {
    @Test
    fun `isCommandAvailable keeps seek to next disabled when seek to previous is unavailable`() {
        val fake = FakePlayerState(availableCommands = setOf(Player.COMMAND_PLAY_PAUSE))
        val navPlayer = MediaSessionNavigationPlayer(fake.asPlayer())

        assertTrue(navPlayer.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
        assertFalse(navPlayer.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
    }

    @Test
    fun `isCommandAvailable exposes seek to next when seek to previous is available`() {
        val fake =
            FakePlayerState(
                availableCommands = setOf(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_TO_PREVIOUS),
            )
        val navPlayer = MediaSessionNavigationPlayer(fake.asPlayer())

        assertTrue(navPlayer.isCommandAvailable(Player.COMMAND_PLAY_PAUSE))
        assertTrue(navPlayer.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(navPlayer.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
    }

    @Test
    fun `seekToNext seeks to end of track when wrapped player cannot seek to next`() {
        val fake =
            FakePlayerState(
                availableCommands =
                    setOf(
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    ),
                durationMs = 180_000L,
            )
        val navPlayer = MediaSessionNavigationPlayer(fake.asPlayer())

        navPlayer.seekToNext()

        assertEquals(0, fake.seekToNextCalls)
        assertEquals(180_000L, fake.lastSeekPositionMs)
    }

    @Test
    fun `seekToNext delegates directly when wrapped player supports seek to next`() {
        val fake =
            FakePlayerState(
                availableCommands = setOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
                durationMs = 180_000L,
            )
        val navPlayer = MediaSessionNavigationPlayer(fake.asPlayer())

        navPlayer.seekToNext()

        assertEquals(1, fake.seekToNextCalls)
        assertEquals(null, fake.lastSeekPositionMs)
    }

    private class FakePlayerState(
        private val availableCommands: Set<Int>,
        private val durationMs: Long = C.TIME_UNSET,
    ) {
        var seekToNextCalls: Int = 0
        var lastSeekPositionMs: Long? = null

        fun asPlayer(): Player =
            Proxy.newProxyInstance(
                Player::class.java.classLoader,
                arrayOf(Player::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "isCommandAvailable" -> (args?.get(0) as? Int) in availableCommands
                    "getDuration" -> durationMs
                    "seekToNext" -> {
                        seekToNextCalls++
                        Unit
                    }
                    "seekTo" -> {
                        if (args != null && args.size == 1 && args[0] is Long) {
                            lastSeekPositionMs = args[0] as Long
                        }
                        Unit
                    }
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
            } as Player
    }
}
