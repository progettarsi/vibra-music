/*
 * Vibra (2026) — unit tests for searchErrorMessageRes mapping across offline, 429, 403, parsing, and generic failures.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.search

import kotlinx.serialization.SerializationException
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.HttpStatusException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class SearchErrorMapperTest {
    @Test
    fun `maps each InnerTube error category to the expected string resource`() {
        assertEquals(R.string.error_no_internet, searchErrorMessageRes(null))
        assertEquals(R.string.error_no_internet, searchErrorMessageRes(IOException("network down")))
        assertEquals(R.string.vibra_search_error_rate_limited, searchErrorMessageRes(HttpStatusException(429, retryAfterHeader = "2")))
        assertEquals(R.string.vibra_search_error_blocked, searchErrorMessageRes(HttpStatusException(403)))
        assertEquals(R.string.vibra_search_error_parsing, searchErrorMessageRes(SerializationException("unexpected json")))
        assertEquals(R.string.error_unknown, searchErrorMessageRes(HttpStatusException(500)))
        assertEquals(R.string.error_unknown, searchErrorMessageRes(IllegalStateException("unexpected")))
    }
}
