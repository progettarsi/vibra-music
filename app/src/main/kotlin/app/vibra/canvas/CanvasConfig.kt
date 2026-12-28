/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.concurrent.CopyOnWriteArrayList

/** Appearance-settings switch for Player Canvas; on by default. Off: no lookup, no request, no video. */
val CanvasEnabledKey = booleanPreferencesKey("vibraCanvasEnabled")

/** Appearance-settings switch for animated covers on Album detail screens; on by default. */
val AlbumMotionEnabledKey = booleanPreferencesKey("vibraAlbumMotionEnabled")

/** User-selected format priority for Now Playing Canvas (see [CanvasFormatPriority]). */
val CanvasFormatPriorityKey = stringPreferencesKey("vibraCanvasFormatPriority")

/**
 * Which Canvas / animated artwork sources are enabled.
 * Only providers verified live end-to-end are enabled by default.
 */
object CanvasConfig {
    /** Reads the anonymous token Apple's web player gives every visitor (AMP catalog API). */
    const val APPLE_ENABLED = true

    /** Public Apple Music + Spotify Canvas proxy (verified live 200 OK; returns HLS + MP4 + Spotify Canvas). */
    const val BOIDU_ENABLED = true

    /** Public Apple Music animated artwork proxy (verified live 200 OK; returns square + tall HLS). */
    const val M8TEC_ENABLED = true

    /**
     * Tidal's public embed token is disabled because the live endpoint returns HTTP 401 Unauthorized.
     * Kept as an injectable nullable hook so a future valid token can re-enable it cleanly.
     */
    val tidalEmbedToken: String? = null

    /** A plain JSON index; no credentials involved (verified live 200 OK). */
    const val COMMUNITY_ENABLED = true
    const val COMMUNITY_MANIFEST = "https://vivimusicanvas.mkmdevilmi.workers.dev/canvas.json"

    /** Honest about who is asking; the catalogue hosts decide whether they answer. */
    const val USER_AGENT = "Vibra/1.4 (Android; motion artwork lookup)"

    /** Shared web token source so player Canvas, Album Motion, and Catalog Enrichment reuse the same Apple Music JWT. */
    private val sharedAppleTokens: AppleWebTokenSource by lazy { AppleWebTokenSource(OkHttpCanvasHttp) }

    /** Extension registry for external `module-bridge` animated artwork providers. */
    private val externalArtworkProviders = CopyOnWriteArrayList<AnimatedArtworkProvider>()

    fun appleTokenSource(): AppleTokenSource = sharedAppleTokens

    fun registerExternalProvider(provider: AnimatedArtworkProvider) {
        externalArtworkProviders.removeAll { it.providerId == provider.providerId }
        externalArtworkProviders.add(provider)
    }

    fun unregisterExternalProvider(providerId: String) {
        externalArtworkProviders.removeAll { it.providerId == providerId }
    }

    fun externalProviders(): List<AnimatedArtworkProvider> = externalArtworkProviders.toList()

    /**
     * Verified live track-level providers:
     * 1. Boidu Apple (fast, returns HLS+MP4 square+tall + iTunes albumId fallback)
     * 2. Apple Music AMP (direct catalog editorialVideo, multi-step + storefront fallback)
     * 3. M8tec Apple (square+tall HLS fallback)
     * 4. Boidu Spotify Canvas (9:16 `canvaz.scdn.co` loops)
     * 5. Community manifest
     * 6. Registered external module-bridge providers
     */
    fun providers(http: CanvasHttp = OkHttpCanvasHttp): List<CanvasProvider> =
        buildList {
            if (BOIDU_ENABLED) add(BoiduAppleMotionProvider(http))
            if (APPLE_ENABLED) {
                val tokens = if (http === OkHttpCanvasHttp) sharedAppleTokens else AppleWebTokenSource(http)
                add(AppleMotionProvider(http, tokens, enableExtendedFallback = true))
            }
            if (M8TEC_ENABLED) add(M8tecMotionProvider(http))
            if (BOIDU_ENABLED) add(BoiduSpotifyCanvasProvider(http))
            tidalEmbedToken?.let { add(TidalMotionProvider(http, it)) }
            if (COMMUNITY_ENABLED) add(CommunityMotionProvider(http))
            addAll(externalArtworkProviders)
        }

    /** Verified live album-level motion artwork providers. */
    fun albumProviders(http: CanvasHttp = OkHttpCanvasHttp): List<AlbumMotionProvider> =
        buildList {
            if (BOIDU_ENABLED) add(BoiduAppleMotionProvider(http))
            if (APPLE_ENABLED) {
                val tokens = if (http === OkHttpCanvasHttp) sharedAppleTokens else AppleWebTokenSource(http)
                add(AppleMotionProvider(http, tokens, enableExtendedFallback = true))
            }
            if (M8TEC_ENABLED) add(M8tecMotionProvider(http))
            tidalEmbedToken?.let { add(TidalMotionProvider(http, it)) }
        }
}
