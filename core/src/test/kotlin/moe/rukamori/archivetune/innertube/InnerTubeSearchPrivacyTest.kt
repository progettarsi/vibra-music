/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.innertube

import io.ktor.client.request.HttpRequestBuilder
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.models.body.GetSearchSuggestionsBody
import moe.rukamori.archivetune.innertube.models.body.SearchBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeSearchPrivacyTest {
    @OptIn(ExperimentalSerializationApi::class)
    private val wireJsonFormat =
        Json {
            explicitNulls = false
            encodeDefaults = true
        }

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
        val wireJson = wireJsonFormat.encodeToString(SearchBody.serializer(), body)

        assertEquals("coldplay yellow", body.query)
        assertEquals(SearchFilter.FILTER_SONG.value, body.params)
        assertNull("Search body must not include visitorData", body.context.client.visitorData)
        assertFalse("Serialized search payload must not contain visitorData", wireJson.contains("visitorData"))
        assertFalse("Serialized search payload must not contain onBehalfOfUser", wireJson.contains("onBehalfOfUser"))
        assertFalse("Serialized search payload must not contain dataSyncId", wireJson.contains("1234567890"))
        assertEquals("cont-token", request.url.parameters["continuation"])
        assertEquals("cont-token", request.url.parameters["ctoken"])
    }

    @Test
    fun `search suggestions request remains strictly anonymous even when logged in`() {
        val innerTube =
            InnerTube().apply {
                useLoginForBrowse = true
                applyAuthState(
                    PlaybackAuthState(
                        cookie = "SAPISID=test-sapisid; __Secure-3PAPISID=test-3papisid",
                        visitorData = "Cgt0ZXN0LXZpc2l0b3I%3D",
                        dataSyncId = "1234567890||user-session",
                    ),
                )
            }

        val request =
            HttpRequestBuilder().apply {
                with(innerTube) {
                    configureAnonymousSearchSuggestionsRequest(
                        client = YouTubeClient.WEB_REMIX,
                        input = "daft punk",
                    )
                }
            }

        assertNull("Suggestions must not send cookie header", request.headers["cookie"])
        assertNull("Suggestions must not send Authorization header", request.headers["Authorization"])
        assertNull("Suggestions must not send X-Goog-AuthUser header", request.headers["X-Goog-AuthUser"])
        assertNull("Suggestions must not send X-Goog-PageId header", request.headers["X-Goog-PageId"])
        assertNull("Suggestions must not send X-Goog-Visitor-Id header", request.headers["X-Goog-Visitor-Id"])

        val body = request.body as GetSearchSuggestionsBody
        val wireJson = wireJsonFormat.encodeToString(GetSearchSuggestionsBody.serializer(), body)

        assertEquals("daft punk", body.input)
        assertNull("Suggestions body must not include visitorData", body.context.client.visitorData)
        assertFalse("Serialized suggestions payload must not contain visitorData", wireJson.contains("visitorData"))
        assertFalse("Serialized suggestions payload must not contain onBehalfOfUser", wireJson.contains("onBehalfOfUser"))
        assertFalse("Serialized suggestions payload must not contain dataSyncId", wireJson.contains("1234567890"))
    }

    @Test
    fun `authenticated search fallback request attaches account credentials and can omit dataSyncId`() {
        val auth =
            PlaybackAuthState(
                cookie = "SAPISID=test-sapisid; __Secure-3PAPISID=test-3papisid",
                visitorData = "Cgt0ZXN0LXZpc2l0b3I=",
                dataSyncId = "1234567890||user-session",
            )
        val innerTube = InnerTube().apply { applyAuthState(auth) }

        val fullAuthRequest =
            HttpRequestBuilder().apply {
                with(innerTube) {
                    configureAuthenticatedSearchRequest(
                        client = YouTubeClient.WEB_REMIX,
                        query = "radiohead",
                        authState = auth,
                        includeDataSyncId = true,
                    )
                }
            }

        assertEquals(auth.cookie, fullAuthRequest.headers["cookie"])
        assertTrue(
            "Fallback request must include SAPISIDHASH Authorization",
            fullAuthRequest.headers["Authorization"]?.startsWith("SAPISIDHASH ") == true,
        )
        assertEquals(auth.visitorData, fullAuthRequest.headers["X-Goog-Visitor-Id"])
        assertEquals("1234567890", fullAuthRequest.headers["X-Goog-PageId"])
        val fullBody = fullAuthRequest.body as SearchBody
        val fullWireJson = wireJsonFormat.encodeToString(SearchBody.serializer(), fullBody)
        assertEquals(auth.visitorData, fullBody.context.client.visitorData)
        assertTrue("Full fallback payload must include onBehalfOfUser", fullWireJson.contains("\"onBehalfOfUser\":\"1234567890\""))

        val strippedRequest =
            HttpRequestBuilder().apply {
                with(innerTube) {
                    configureAuthenticatedSearchRequest(
                        client = YouTubeClient.WEB_REMIX,
                        query = "radiohead",
                        authState = auth,
                        includeDataSyncId = false,
                    )
                }
            }
        assertEquals(auth.cookie, strippedRequest.headers["cookie"])
        assertNull("Stripped fallback request must omit X-Goog-PageId", strippedRequest.headers["X-Goog-PageId"])
        val strippedBody = strippedRequest.body as SearchBody
        val strippedWireJson = wireJsonFormat.encodeToString(SearchBody.serializer(), strippedBody)
        assertFalse("Stripped fallback payload must omit onBehalfOfUser", strippedWireJson.contains("onBehalfOfUser"))
    }
}
