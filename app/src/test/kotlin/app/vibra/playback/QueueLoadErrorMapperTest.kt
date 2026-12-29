/*
 * Vibra (2026) — unit tests for QueueLoadErrorMapper across offline, 429, 403, empty, and generic queue failures.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.playback

import kotlinx.serialization.SerializationException
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.HttpStatusException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class QueueLoadErrorMapperTest {
    @Test
    fun `maps queue failures and empty queues to structured reasons and localized strings`() {
        val offline = QueueLoadErrorMapper.fromThrowable(IOException("no network"), nowMs = 100L)
        assertEquals(QueueLoadErrorReason.OFFLINE, offline.reason)
        assertEquals(R.string.vibra_queue_load_error_offline, offline.messageResId)
        assertEquals(100L, offline.timestampMs)

        val rateLimited = QueueLoadErrorMapper.fromThrowable(HttpStatusException(429), nowMs = 200L)
        assertEquals(QueueLoadErrorReason.RATE_LIMITED, rateLimited.reason)
        assertEquals(R.string.vibra_queue_load_error, rateLimited.messageResId)

        val forbidden = QueueLoadErrorMapper.fromThrowable(HttpStatusException(403), nowMs = 300L)
        assertEquals(QueueLoadErrorReason.FORBIDDEN, forbidden.reason)
        assertEquals(R.string.vibra_queue_load_error, forbidden.messageResId)

        val parsing = QueueLoadErrorMapper.fromThrowable(SerializationException("malformed"), nowMs = 400L)
        assertEquals(QueueLoadErrorReason.UNKNOWN, parsing.reason)
        assertEquals(R.string.vibra_queue_load_error, parsing.messageResId)

        val empty = QueueLoadErrorMapper.emptyQueue(nowMs = 500L)
        assertEquals(QueueLoadErrorReason.EMPTY, empty.reason)
        assertEquals(R.string.vibra_queue_empty_error, empty.messageResId)
        assertEquals(500L, empty.timestampMs)
    }
}
