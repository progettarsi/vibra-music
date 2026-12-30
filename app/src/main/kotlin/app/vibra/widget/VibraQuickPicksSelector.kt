/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.widget

import app.vibra.metadata.MetadataNormalization
import java.util.Locale

/**
 * Raw track candidate gathered from Home Quick Picks, AlgoEngine, or local Room DB before
 * filtering, deduplication, and artist-diversity balancing.
 */
internal data class QuickPickCandidate(
    val songId: String,
    val title: String,
    val artist: String,
    val artistIds: Set<String> = emptySet(),
    val primaryArtistKey: String? = null,
    val artworkUrl: String? = null,
    val fallbackArtworkUrl: String? = null,
    val albumId: String? = null,
    val albumTitle: String? = null,
    val durationSec: Int = -1,
    val isExplicit: Boolean = false,
    val isPodcast: Boolean = false,
    val hasBlockedArtist: Boolean = false,
)

/**
 * Pure JVM selection, deduplication, artist-diversity balancing, and rotation logic for the
 * Quick Picks speed dial widget.
 */
internal object VibraQuickPicksSelector {
    const val DEFAULT_POOL_LIMIT = 18
    const val DEFAULT_MAX_PER_ARTIST = 2

    private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{Nd}]+")
    private val PAREN_SUFFIX_REGEX = Regex("\\s*[\\(\\[](?:feat\\.?|ft\\.?|official|remaster|live|audio|video|lyrics).*?[\\)\\]]", RegexOption.IGNORE_CASE)
    private val ARTIST_SPLIT_REGEX = Regex("\\s*(?:,|;|\\b(?:feat|ft)(?:\\.|\\b))\\s*", RegexOption.IGNORE_CASE)

    fun normalizeBlockedArtistNames(blockedArtistNames: Collection<String>): Set<String> {
        if (blockedArtistNames.isEmpty()) return emptySet()
        return blockedArtistNames
            .asSequence()
            .map(MetadataNormalization::normalizeArtist)
            .filter(String::isNotEmpty)
            .toSet()
    }

    fun isArtistNameBlocked(
        artistLine: String,
        normalizedBlockedNames: Set<String>,
    ): Boolean {
        if (normalizedBlockedNames.isEmpty() || artistLine.isBlank()) return false
        val full = MetadataNormalization.normalizeArtist(artistLine)
        if (full.isNotEmpty() && full in normalizedBlockedNames) return true
        return ARTIST_SPLIT_REGEX.split(artistLine).any { part ->
            val norm = MetadataNormalization.normalizeArtist(part)
            norm.isNotEmpty() && norm in normalizedBlockedNames
        }
    }

    fun isCandidateBlocked(
        candidate: QuickPickCandidate,
        blockedArtistIds: Set<String>,
        normalizedBlockedNames: Set<String>,
    ): Boolean {
        if (candidate.hasBlockedArtist) return true
        if (blockedArtistIds.isNotEmpty()) {
            if (candidate.artistIds.any { it in blockedArtistIds }) return true
            val primary = candidate.primaryArtistKey?.trim()
            if (!primary.isNullOrEmpty() && primary in blockedArtistIds) return true
        }
        return isArtistNameBlocked(candidate.artist, normalizedBlockedNames)
    }

    fun isWidgetItemBlocked(
        item: QuickPickWidgetItem,
        blockedArtistIds: Set<String>,
        blockedArtistNames: Collection<String> = emptySet(),
    ): Boolean {
        if (blockedArtistIds.isNotEmpty() && item.artistIds.any { it in blockedArtistIds }) return true
        val normalizedBlockedNames = normalizeBlockedArtistNames(blockedArtistNames)
        return isArtistNameBlocked(item.artist, normalizedBlockedNames)
    }

    /**
     * Filters invalid/podcast/blocked candidates, deduplicates by [songId] and normalized
     * `(title, artist)`, and enforces artist diversity so the speed dial never turns into a
     * wall of identical covers from one artist.
     *
     * Candidates are expected in priority order (e.g. Algo moment + Home quick picks -> DB quick
     * picks -> recent/most played -> liked fallback).
     */
    fun buildQuickPickPool(
        candidates: List<QuickPickCandidate>,
        maxCount: Int = DEFAULT_POOL_LIMIT,
        maxPerArtist: Int = DEFAULT_MAX_PER_ARTIST,
        previousCacheBySongId: Map<String, Pair<String?, String?>> = emptyMap(),
        blockedArtistIds: Set<String> = emptySet(),
        blockedArtistNames: Set<String> = emptySet(),
    ): List<QuickPickWidgetItem> {
        if (candidates.isEmpty() || maxCount <= 0) return emptyList()

        val normalizedBlockedNames = normalizeBlockedArtistNames(blockedArtistNames)
        val seenIds = HashSet<String>(candidates.size)
        val seenTrackKeys = HashSet<String>(candidates.size)
        val artistCounts = HashMap<String, Int>()
        val selected = ArrayList<Pair<String, QuickPickWidgetItem>>(minOf(maxCount, candidates.size))
        val overflow = ArrayList<Pair<String, QuickPickWidgetItem>>()

        for (candidate in candidates) {
            val id = candidate.songId.trim()
            val title = candidate.title.trim()
            if (id.isEmpty() || title.isEmpty()) continue
            if (candidate.isPodcast || isCandidateBlocked(candidate, blockedArtistIds, normalizedBlockedNames)) continue
            if (!seenIds.add(id)) continue

            val artist = candidate.artist.trim()
            val dedupKey = normalizeTrackDedupKey(title, artist)
            if (dedupKey.isNotEmpty() && !seenTrackKeys.add(dedupKey)) continue

            val artistKey = resolveArtistKey(candidate.primaryArtistKey, artist)
            val resolvedArtwork = candidate.artworkUrl?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedFallback =
                candidate.fallbackArtworkUrl
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && it != resolvedArtwork }

            val cachedEntry = previousCacheBySongId[id]
            val reusableCachePath =
                if (cachedEntry != null && cachedEntry.first == (resolvedArtwork ?: resolvedFallback)) {
                    cachedEntry.second
                } else {
                    null
                }

            val item =
                QuickPickWidgetItem(
                    songId = id,
                    title = title,
                    artist = artist,
                    artistIds =
                        candidate.artistIds
                            .asSequence()
                            .map(String::trim)
                            .filter(String::isNotEmpty)
                            .distinct()
                            .toList(),
                    artworkUrl = resolvedArtwork,
                    fallbackArtworkUrl = resolvedFallback,
                    albumId = candidate.albumId?.trim()?.takeIf { it.isNotEmpty() },
                    albumTitle = candidate.albumTitle?.trim()?.takeIf { it.isNotEmpty() },
                    durationSec = candidate.durationSec,
                    isExplicit = candidate.isExplicit,
                    artCachePath = reusableCachePath,
                )

            val currentArtistCount = if (artistKey.isEmpty()) 0 else (artistCounts[artistKey] ?: 0)
            if (artistKey.isEmpty() || currentArtistCount < maxPerArtist) {
                if (artistKey.isNotEmpty()) {
                    artistCounts[artistKey] = currentArtistCount + 1
                }
                selected += artistKey to item
                if (selected.size >= maxCount) break
            } else {
                overflow += artistKey to item
            }
        }

        // If diversity cap left the pool smaller than requested, top up from overflow so small
        // libraries still fill the widget cleanly instead of showing empty tiles.
        if (selected.size < maxCount && overflow.isNotEmpty()) {
            for (entry in overflow) {
                selected += entry
                if (selected.size >= maxCount) break
            }
        }

        return spreadAdjacentArtists(selected).map { it.second }
    }

    /**
     * Selects the visible page of [slotCount] tiles from [pool] given the user's [rotationOffset]
     * (incremented whenever the Refresh button is tapped). Rotates cleanly across pages without
     * ever duplicating items within a single page.
     */
    fun selectVisiblePage(
        pool: List<QuickPickWidgetItem>,
        slotCount: Int,
        rotationOffset: Int = 0,
    ): List<QuickPickWidgetItem> {
        if (pool.isEmpty() || slotCount <= 0) return emptyList()
        val targetCount = minOf(slotCount, pool.size)
        if (pool.size <= targetCount) {
            val shift = positiveMod(rotationOffset, pool.size)
            if (shift == 0) return pool.take(targetCount)
            return List(targetCount) { idx -> pool[(idx + shift) % pool.size] }
        }

        // Advance by a non-trivial stride (preferring full page or half page) so tapping Refresh
        // visibly brings fresh picks onto the widget immediately.
        val stride = minOf(targetCount, maxOf(1, pool.size - targetCount))
        val start = positiveMod(rotationOffset * stride, pool.size)
        val result = ArrayList<QuickPickWidgetItem>(targetCount)
        val seen = HashSet<String>(targetCount)
        for (i in 0 until pool.size) {
            val item = pool[(start + i) % pool.size]
            if (seen.add(item.songId)) {
                result += item
                if (result.size >= targetCount) break
            }
        }
        return result
    }

    /**
     * Determines whether a cached tile artwork file can be reused without re-downloading/decoding.
     */
    fun shouldReuseCachedTileArt(
        cachedArtworkKey: String?,
        incomingArtworkKey: String?,
        hasValidCachedBitmap: Boolean,
    ): Boolean =
        hasValidCachedBitmap &&
            !cachedArtworkKey.isNullOrBlank() &&
            cachedArtworkKey == incomingArtworkKey

    internal fun normalizeTrackDedupKey(
        title: String,
        artist: String,
    ): String {
        val cleanTitle =
            PAREN_SUFFIX_REGEX
                .replace(title, "")
                .lowercase(Locale.ROOT)
                .replace(NON_ALNUM_REGEX, "")
        if (cleanTitle.isEmpty()) return ""
        val primaryArtist =
            artist
                .lowercase(Locale.ROOT)
                .substringBefore(',')
                .substringBefore('&')
                .substringBefore("feat.")
                .replace(NON_ALNUM_REGEX, "")
        return "$cleanTitle|$primaryArtist"
    }

    private fun resolveArtistKey(
        explicitKey: String?,
        artistDisplay: String,
    ): String {
        val normalizedExplicit = explicitKey?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normalizedExplicit.isNotEmpty()) return normalizedExplicit
        return artistDisplay
            .substringBefore(',')
            .substringBefore('&')
            .lowercase(Locale.ROOT)
            .replace(NON_ALNUM_REGEX, "")
    }

    private fun spreadAdjacentArtists(
        entries: List<Pair<String, QuickPickWidgetItem>>,
    ): List<Pair<String, QuickPickWidgetItem>> {
        if (entries.size <= 2) return entries
        val remaining = entries.toMutableList()
        val ordered = ArrayList<Pair<String, QuickPickWidgetItem>>(entries.size)
        var lastArtist = ""
        while (remaining.isNotEmpty()) {
            val nextIdx =
                if (lastArtist.isEmpty()) {
                    0
                } else {
                    remaining.indexOfFirst { it.first.isEmpty() || it.first != lastArtist }.takeIf { it >= 0 } ?: 0
                }
            val picked = remaining.removeAt(nextIdx)
            ordered += picked
            lastArtist = picked.first
        }
        return ordered
    }

    private fun positiveMod(
        value: Int,
        modulus: Int,
    ): Int {
        if (modulus <= 0) return 0
        val rem = value % modulus
        return if (rem < 0) rem + modulus else rem
    }
}
