/*
 * Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.playback

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class PlayerConnectionLifecycleTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun disposeIsIdempotentRemovesListenerAndCancelsTrackedJobs() {
        val listeners = mutableListOf<Player.Listener>()
        var removeCount = 0
        val player = recordingPlayer(listeners, onRemove = { removeCount++ })
        val listener = object : Player.Listener {}

        val session = ConnectionSession(player, listener).apply { attach() }
        assertEquals(1, listeners.size)
        assertFalse(session.isDisposed)

        val job1 = session.track(scope.launch { awaitCancellation() })
        val job2 = session.track(scope.launch { awaitCancellation() })
        assertTrue(job1.isActive)
        assertTrue(job2.isActive)

        session.dispose()
        session.dispose()
        // Re-attaching after dispose must be a no-op
        session.attach()

        assertTrue(session.isDisposed)
        assertTrue(listeners.isEmpty())
        assertEquals(1, removeCount)
        assertTrue(job1.isCancelled)
        assertTrue(job2.isCancelled)
    }

    @Test
    fun stopStartReconnectCycleLeavesZeroLeakedListeners() {
        val listeners = mutableListOf<Player.Listener>()
        val player = recordingPlayer(listeners)

        var current: ConnectionSession? = null
        repeat(5) {
            // Simulates onServiceConnected disposing any previous session before attaching a new one
            current?.dispose()
            current = ConnectionSession(player, object : Player.Listener {}).apply { attach() }
            assertEquals(1, listeners.size)
            // Simulates onStop disposing the session
            current?.dispose()
            assertEquals(0, listeners.size)
        }
    }

    @Test
    fun runIfActiveSkipsMutationsAfterDisposeAndTrackCancelsLateJobs() {
        val listeners = mutableListOf<Player.Listener>()
        val player = recordingPlayer(listeners)
        val session = ConnectionSession(player, object : Player.Listener {}).apply { attach() }

        var executed = 0
        session.runIfActive { executed++ }
        assertEquals(1, executed)

        session.dispose()
        session.runIfActive { executed++ }
        assertEquals(1, executed)

        val lateJob = session.track(scope.launch { awaitCancellation() })
        assertTrue(lateJob.isCancelled)
    }

    @Test
    fun disposeDropsPlayerAndListenerReferences() {
        val listeners = mutableListOf<Player.Listener>()
        val player = recordingPlayer(listeners)
        val listener = object : Player.Listener {}
        val session = ConnectionSession(player, listener).apply { attach() }

        val playerField = ConnectionSession::class.java.getDeclaredField("playerRef").apply { isAccessible = true }
        val listenerField = ConnectionSession::class.java.getDeclaredField("listenerRef").apply { isAccessible = true }
        assertTrue(playerField.get(session) === player)
        assertTrue(listenerField.get(session) === listener)

        session.dispose()

        assertEquals(null, playerField.get(session))
        assertEquals(null, listenerField.get(session))
    }

    private fun recordingPlayer(
        listeners: MutableList<Player.Listener>,
        onRemove: () -> Unit = {},
    ): Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            when (method.name) {
                "addListener" -> {
                    listeners.add(args[0] as Player.Listener)
                    null
                }

                "removeListener" -> {
                    listeners.remove(args[0] as Player.Listener)
                    onRemove()
                    null
                }

                else -> null
            }
        } as Player
}
