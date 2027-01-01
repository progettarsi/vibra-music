/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import app.vibra.metadata.MetadataEnrichmentRegistry
import app.vibra.metadata.MetadataNormalization
import app.vibra.ui.home.HomeCardModel
import app.vibra.ui.home.HomeItemTarget
import moe.rukamori.archivetune.db.entities.Album
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.YTItem

// Bounded cache eliminating repeated Unicode NFKD + regex passes when Home cards re-enter viewport during 120 Hz scroll.
private val EnrichmentKeysCache = LruCache<String, Pair<String?, String?>>(256)

/**
 * Static reference to the singleton [MetadataEnrichmentRegistry].
 * Because this is a `staticCompositionLocalOf` holding a stable singleton reference,
 * registry updates NEVER trigger tree-wide recompositions — only leaf cards observing
 * a matching `entityKey` via [rememberEnrichedArtworkUrl] recompose.
 */
val LocalMetadataEnrichment = staticCompositionLocalOf<MetadataEnrichmentRegistry?> { null }

/**
 * Non-blocking O(1) reactive image URL resolver for Home, Search, Library, Stats, and Details.
 * - At frame 0: synchronously peeks [MetadataEnrichmentRegistry.peekImageUrl] so already-enriched
 *   artwork renders immediately with zero flicker and zero DB queries in composition.
 * - Falls back immediately to [fallbackUrl] if not yet enriched (never blocks rendering).
 * - Strictly returns static image URLs (never animated artwork URLs).
 */
@Composable
fun rememberEnrichedArtworkUrl(
    entityKey: String?,
    fallbackUrl: String?,
    lookupAlias: String? = null,
): String? {
    val registry = LocalMetadataEnrichment.current
    if (registry == null || (entityKey.isNullOrBlank() && lookupAlias.isNullOrBlank())) {
        return fallbackUrl
    }
    val rev = registry.revision
    return remember(registry, rev, entityKey, lookupAlias, fallbackUrl) {
        registry.peekImageUrl(entityKey, lookupAlias) ?: fallbackUrl
    }
}

/** Resolves `(entityKey, lookupAlias)` for a [HomeCardModel] without allocations on cache hit or miss. */
fun HomeCardModel.enrichmentLookupKeys(): Pair<String?, String?> {
    // Fast-path: songs/playlists/podcasts never have Artist/Album enrichment keys.
    if (kind != MediaCardKind.Artist && kind != MediaCardKind.Album) {
        val targetIsEnrichable =
            when (val t = target) {
                is HomeItemTarget.YouTube -> t.item is ArtistItem || t.item is AlbumItem
                is HomeItemTarget.Local -> t.item is Artist || t.item is Album
                else -> false
            }
        if (!targetIsEnrichable) return EmptyEnrichmentKeys
    }
    val cacheKey = "${kind.ordinal}|$id|$title|${subtitle.orEmpty()}"
    EnrichmentKeysCache.get(cacheKey)?.let { return it }
    val computed =
        when (val t = target) {
            is HomeItemTarget.YouTube -> t.item.enrichmentLookupKeys()
            is HomeItemTarget.Local ->
                when (val local = t.item) {
                    is Artist -> MetadataNormalization.artistEntityKey(local.id) to MetadataNormalization.artistLookupAlias(local.artist.name)
                    is Album ->
                        MetadataNormalization.albumEntityKey(local.id) to
                            MetadataNormalization.albumLookupAlias(local.artists.firstOrNull()?.name.orEmpty(), local.album.title)
                    else -> EmptyEnrichmentKeys
                }
            is HomeItemTarget.Browse ->
                when (kind) {
                    MediaCardKind.Artist -> MetadataNormalization.artistEntityKey(t.browseId) to MetadataNormalization.artistLookupAlias(title)
                    MediaCardKind.Album ->
                        MetadataNormalization.albumEntityKey(t.browseId) to
                            MetadataNormalization.albumLookupAlias(subtitle.orEmpty(), title)
                    else -> EmptyEnrichmentKeys
                }
            is HomeItemTarget.Spotify ->
                when (kind) {
                    MediaCardKind.Artist -> null to MetadataNormalization.artistLookupAlias(title)
                    MediaCardKind.Album -> null to MetadataNormalization.albumLookupAlias(subtitle.orEmpty(), title)
                    else -> EmptyEnrichmentKeys
                }
            else -> EmptyEnrichmentKeys
        }
    EnrichmentKeysCache.put(cacheKey, computed)
    return computed
}

private val EmptyEnrichmentKeys: Pair<String?, String?> = null to null

/** Resolves `(entityKey, lookupAlias)` for a [YTItem] (ArtistItem / AlbumItem). */
fun YTItem.enrichmentLookupKeys(): Pair<String?, String?> =
    when (this) {
        is ArtistItem -> MetadataNormalization.artistEntityKey(id) to MetadataNormalization.artistLookupAlias(title)
        is AlbumItem ->
            MetadataNormalization.albumEntityKey(browseId) to
                MetadataNormalization.albumLookupAlias(artists?.firstOrNull()?.name.orEmpty(), title)
        else -> null to null
    }
