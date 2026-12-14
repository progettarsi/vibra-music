/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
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
    val resolvedState =
        remember(registry, entityKey, lookupAlias) {
            mutableStateOf(registry.peekImageUrl(entityKey, lookupAlias))
        }
    LaunchedEffect(registry, entityKey, lookupAlias) {
        registry.observeImageUrl(entityKey, lookupAlias).collect { url ->
            resolvedState.value = url
        }
    }
    return resolvedState.value ?: fallbackUrl
}

/** Resolves `(entityKey, lookupAlias)` for a [HomeCardModel] without allocations on miss. */
fun HomeCardModel.enrichmentLookupKeys(): Pair<String?, String?> =
    when (val t = target) {
        is HomeItemTarget.YouTube -> t.item.enrichmentLookupKeys()
        is HomeItemTarget.Local ->
            when (val local = t.item) {
                is Artist -> MetadataNormalization.artistEntityKey(local.id) to MetadataNormalization.artistLookupAlias(local.artist.name)
                is Album ->
                    MetadataNormalization.albumEntityKey(local.id) to
                        MetadataNormalization.albumLookupAlias(local.artists.firstOrNull()?.name.orEmpty(), local.album.title)
                else -> null to null
            }
        is HomeItemTarget.Browse ->
            when (kind) {
                MediaCardKind.Artist -> MetadataNormalization.artistEntityKey(t.browseId) to MetadataNormalization.artistLookupAlias(title)
                MediaCardKind.Album ->
                    MetadataNormalization.albumEntityKey(t.browseId) to
                        MetadataNormalization.albumLookupAlias(subtitle.orEmpty(), title)
                else -> null to null
            }
        is HomeItemTarget.Spotify ->
            when (kind) {
                MediaCardKind.Artist -> null to MetadataNormalization.artistLookupAlias(title)
                MediaCardKind.Album -> null to MetadataNormalization.albumLookupAlias(subtitle.orEmpty(), title)
                else -> null to null
            }
        else -> null to null
    }

/** Resolves `(entityKey, lookupAlias)` for a [YTItem] (ArtistItem / AlbumItem). */
fun YTItem.enrichmentLookupKeys(): Pair<String?, String?> =
    when (this) {
        is ArtistItem -> MetadataNormalization.artistEntityKey(id) to MetadataNormalization.artistLookupAlias(title)
        is AlbumItem ->
            MetadataNormalization.albumEntityKey(browseId) to
                MetadataNormalization.albumLookupAlias(artists?.firstOrNull()?.name.orEmpty(), title)
        else -> null to null
    }
