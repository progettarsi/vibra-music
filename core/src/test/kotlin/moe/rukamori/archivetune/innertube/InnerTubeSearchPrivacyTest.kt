/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.innertube

import io.ktor.client.request.HttpRequestBuilder
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.models.body.SearchBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class InnerTubeSearchPrivacyTest {
    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `search request strips all account credentials even when logged in with useLoginForBrowse`() {
        val innerTube =
            InnerTube().apply {
                useLoginForBrowse = true
                applyAuthState(
                    PlaybackAuthState(
                        cookie = "SAPISID=test-sapisid; __Secure-3PAPISID=test-3papisid",
                        visitorData = "Cgt0ZXN0LXZpc2l0b3I%3D",
                        dataSyncId = "1234567890||",
                    ),
                )
            }

        val request =
            HttpRequestBuilder().apply {
                with(innerTube) {
                    configureAnonymousSearchRequest(
                        client = YouTubeClient.WEB_REMIX,
                        query = "coldplay yellow",
                        params = SearchFilter.FILTER_SONG.value,
                        continuation = "cont-token",
                    )
                }
            }

        assertNull("Search must not send cookie header", request.headers["cookie"])
        assertNull("Search must not send Authorization header", request.headers["Authorization"])
        assertNull("Search must not send X-Goog-AuthUser header", request.headers["X-Goog-AuthUser"])
        assertNull("Search must not send X-Goog-PageId header", request.headers["X-Goog-PageId"])
        assertNull("Search must not send X-Goog-Visitor-Id header", request.headers["X-Goog-Visitor-Id"])

        val body = request.body as SearchBody
        val wireJson =
            Json {
                explicitNulls = false
                encodeDefaults = true
            }.encodeToString(SearchBody.serializer(), body)

        assertEquals("coldplay yellow", body.query)
        assertEquals(SearchFilter.FILTER_SONG.value, body.params)
        assertNull("Search body must not include visitorData", body.context.client.visitorData)
        assertFalse("Serialized search payload must not contain visitorData", wireJson.contains("visitorData"))
        assertFalse("Serialized search payload must not contain onBehalfOfUser", wireJson.contains("onBehalfOfUser"))
        assertFalse("Serialized search payload must not contain dataSyncId", wireJson.contains("1234567890"))
        assertEquals("cont-token", request.url.parameters["continuation"])
        assertEquals("cont-token", request.url.parameters["ctoken"])
    }
}
