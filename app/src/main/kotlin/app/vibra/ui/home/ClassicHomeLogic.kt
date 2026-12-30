/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import androidx.annotation.DrawableRes
import app.vibra.ui.components.MediaCardKind
import app.vibra.ui.components.isLikedSongsArtworkUrl
import app.vibra.ui.theme.VibraIcons
import java.util.Locale

/** Candidate item entering the Classic Home 2×3 compact quick-access grid. */
internal data class ClassicQuickPickCandidate<T>(
    val id: String,
    val canonicalKey: String?,
    val title: String,
    val thumbnailUrl: String?,
    val isArtist: Boolean = false,
    val payload: T,
)

/** Localized fallback labels for Classic Home carousel cards when an item omits a subtitle. */
internal data class ClassicKindLabels(
    val song: String,
    val album: String,
    val playlist: String,
    val artist: String,
    val podcast: String,
) {
    fun forKind(kind: MediaCardKind): String =
        when (kind) {
            MediaCardKind.Song -> song
            MediaCardKind.Album -> album
            MediaCardKind.Playlist -> playlist
            MediaCardKind.Artist -> artist
            MediaCardKind.Podcast -> podcast
        }
}

/** Resolved below-cover presentation metadata for a Classic Home carousel card. */
internal data class ClassicCarouselCardMeta(
    val displayTitle: String,
    val displaySubtitle: String,
    @DrawableRes val microIconRes: Int,
    val isCircularArtist: Boolean,
    val isDirectPlayback: Boolean,
)

/** Generic section container used for Pure-Kotlin Classic Home section normalization & deduplication. */
internal data class ClassicSectionModel<T>(
    val key: String,
    val title: String,
    val items: List<T>,
    val browseId: String? = null,
    val onSeeAll: (() -> Unit)? = null,
)

/**
 * Pure composition, presentation, and deduplication logic for `HomeStyle.CLASSIC`.
 * Kept free of Android/Compose runtime dependencies so every invariant is unit-testable.
 */
internal object ClassicHomeLogic {
    const val QUICK_PICKS_MAX_ITEMS: Int = 6
    const val QUICK_PICKS_MIN_ITEMS: Int = 2
    const val CAROUSEL_SINGLE_LINE_TITLE_SLOTS: Int = 1
    const val CAROUSEL_TWO_LINE_TITLE_SLOTS: Int = 2

    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{Nd}]+")

    private val MADE_FOR_PREFIXES =
        listOf(
            "made for ",
            "creato per ",
            "creati per ",
            "pensato per ",
            "pensati per ",
            "fatto per ",
            "fatti per ",
        )

    private val MADE_FOR_EXACT =
        setOf(
            "made for you",
            "creato per te",
            "creati per te",
            "pensato per te",
            "pensati per te",
            "fatto per te",
        )

    private val RECENTLY_PLAYED_EXACT =
        setOf(
            "recently played",
            "ascoltati di recente",
            "riprodotti di recente",
            "keep listening",
            "continua ad ascoltare",
        )

    /**
     * Composes the compact 2×3 Quick Picks grid for Classic Home:
     * - Drops blank titles and circular artists (artists belong in carousels, not pill tiles).
     * - Deduplicates by [ClassicQuickPickCandidate.canonicalKey] (falling back to [ClassicQuickPickCandidate.id]).
     * - Caps at [maxItems] (6) and collapses cleanly to an empty list when fewer than [minItems] (2)
     *   useful items exist so no empty rows or fake placeholders ever appear.
     */
    fun <T> composeQuickPicks(
        candidates: List<ClassicQuickPickCandidate<T>>,
        maxItems: Int = QUICK_PICKS_MAX_ITEMS,
        minItems: Int = QUICK_PICKS_MIN_ITEMS,
    ): List<ClassicQuickPickCandidate<T>> {
        if (candidates.isEmpty() || maxItems <= 0) return emptyList()
        val seen = HashSet<String>(maxItems * 2)
        val picked = ArrayList<ClassicQuickPickCandidate<T>>(maxItems)
        for (candidate in candidates) {
            if (candidate.isArtist) continue
            if (candidate.title.isBlank()) continue
            val dedupeKey =
                candidate.canonicalKey?.takeIf { it.isNotBlank() }
                    ?: candidate.id.takeIf { it.isNotBlank() }
                    ?: continue
            if (!seen.add(dedupeKey)) continue
            picked += candidate
            if (picked.size >= maxItems) break
        }
        return if (picked.size >= minItems) picked else emptyList()
    }

    /** Chunks up to 6 quick-pick pills into 2-column rows (at most 3 rows). */
    fun <T> chunkQuickPicks(items: List<T>): List<List<T>> =
        items.take(QUICK_PICKS_MAX_ITEMS).chunked(2)

    /**
     * Prevents copy-paste repetition between the 2×3 Quick Picks grid and the "Recently played"
     * carousel immediately beneath it:
     * - When at least [minRemainingToFilter] non-overlapping items exist, omits the quick-pick items
     *   from the carousel entirely.
     * - Otherwise keeps all items but surfaces non-overlapping items first so the visible head of
     *   the carousel feels fresh instead of duplicating the pills directly above.
     */
    fun <T> prioritizeDistinctFromQuickPicks(
        items: List<T>,
        quickPickKeys: Set<String>,
        keyOf: (T) -> String?,
        minRemainingToFilter: Int = 3,
    ): List<T> {
        if (items.isEmpty() || quickPickKeys.isEmpty()) return items
        val distinct = ArrayList<T>(items.size)
        val overlapping = ArrayList<T>(items.size)
        for (item in items) {
            val k = keyOf(item)
            if (k != null && k in quickPickKeys) {
                overlapping += item
            } else {
                distinct += item
            }
        }
        return when {
            distinct.size >= minRemainingToFilter -> distinct
            distinct.isNotEmpty() -> distinct + overlapping
            else -> items
        }
    }

    /**
     * Resolves the effective [MediaCardKind] for a Classic Home carousel card so card metadata
     * and row-height calculation always agree on whether an item renders as a circular artist.
     */
    fun resolveCarouselEffectiveKind(
        kind: MediaCardKind,
        circular: Boolean,
        playable: Boolean,
    ): MediaCardKind =
        when {
            circular -> MediaCardKind.Artist
            kind == MediaCardKind.Podcast -> MediaCardKind.Podcast
            playable && kind != MediaCardKind.Song -> MediaCardKind.Song
            else -> kind
        }

    /** True when the carousel card renders as a single-line circular artist tile. */
    fun isCircularArtistCard(
        kind: MediaCardKind,
        circular: Boolean,
        playable: Boolean,
    ): Boolean = resolveCarouselEffectiveKind(kind = kind, circular = circular, playable = playable) == MediaCardKind.Artist

    /**
     * Returns the uniform title-line slot budget for a Classic Home horizontal carousel:
     * - Artist-only carousels always render single-line names (`1`).
     * - Any carousel containing songs, albums, playlists, or podcasts reserves `2` title lines so
     *   horizontally scrolling a long title into or out of the `LazyRow` viewport never alters
     *   the row height or shifts sections below it.
     */
    fun carouselTitleSlotLines(allCircularArtists: Boolean): Int =
        if (allCircularArtists) CAROUSEL_SINGLE_LINE_TITLE_SLOTS else CAROUSEL_TWO_LINE_TITLE_SLOTS

    /**
     * Computes the deterministic dp height for a Classic Home carousel `LazyRow` from its cover
     * size, spacing tokens, font-scaled line heights, and rounding safety slack.
     */
    fun computeCarouselRowHeightDp(
        coverSizeDp: Float,
        coverToTitleGapDp: Float,
        titleLineHeightDp: Float,
        titleSlotLines: Int,
        titleToSubtitleGapDp: Float,
        subtitleLineHeightDp: Float,
        microIconSizeDp: Float,
        verticalSlackDp: Float,
    ): Float {
        val safeTitleLines = titleSlotLines.coerceAtLeast(CAROUSEL_SINGLE_LINE_TITLE_SLOTS)
        val subtitleRowHeightDp = maxOf(subtitleLineHeightDp, microIconSizeDp)
        return coverSizeDp +
            coverToTitleGapDp +
            (titleLineHeightDp * safeTitleLines) +
            titleToSubtitleGapDp +
            subtitleRowHeightDp +
            verticalSlackDp
    }

    /**
     * Resolves title, localized subtitle, and subtle micro-icon for a Classic Home carousel card.
     * Guarantees circular artists ALWAYS have a non-blank name and localized "Artist" subtitle, and
     * distinguishes immediate playback (Song -> [VibraIcons.MusicNote]) from detail navigation
     * (Album / Playlist / Artist / Podcast).
     */
    fun resolveCarouselCardMeta(
        title: String,
        subtitle: String?,
        kind: MediaCardKind,
        circular: Boolean,
        playable: Boolean,
        artworkUrl: String?,
        labels: ClassicKindLabels,
    ): ClassicCarouselCardMeta {
        val effectiveKind = resolveCarouselEffectiveKind(kind = kind, circular = circular, playable = playable)
        val isCircularArtist = effectiveKind == MediaCardKind.Artist
        val isDirectPlayback = effectiveKind == MediaCardKind.Song || (playable && effectiveKind == MediaCardKind.Podcast)
        val microIconRes =
            if (isLikedSongsArtworkUrl(artworkUrl)) {
                VibraIcons.HeartFilled
            } else {
                when (effectiveKind) {
                    MediaCardKind.Song -> VibraIcons.MusicNote
                    MediaCardKind.Album -> VibraIcons.Album
                    MediaCardKind.Playlist -> VibraIcons.Playlist
                    MediaCardKind.Artist -> MediaCardKind.Artist.badgeIconRes
                    MediaCardKind.Podcast -> VibraIcons.Mic
                }
            }
        val cleanedTitle = title.trim().ifBlank { labels.forKind(effectiveKind) }
        val cleanedSubtitle =
            if (isCircularArtist) {
                subtitle?.trim()?.takeIf { it.isNotBlank() } ?: labels.artist
            } else {
                subtitle?.trim()?.takeIf { it.isNotBlank() } ?: labels.forKind(effectiveKind)
            }
        return ClassicCarouselCardMeta(
            displayTitle = cleanedTitle,
            displaySubtitle = cleanedSubtitle,
            microIconRes = microIconRes,
            isCircularArtist = isCircularArtist,
            isDirectPlayback = isDirectPlayback,
        )
    }

    /**
     * Normalizes erratic capitalization on Classic Home section titles (e.g. Spotify's
     * `"Made For Augusto"` -> `"Made for Augusto"`, `"Made For You"` -> `"Made for you"`).
     */
    fun normalizeSectionTitle(rawTitle: String): String {
        val collapsed = rawTitle.trim().replace(MULTI_SPACE_REGEX, " ")
        if (collapsed.isEmpty()) return ""
        val lower = collapsed.lowercase(Locale.ROOT)
        return when {
            lower == "made for you" -> "Made for you"
            lower.startsWith("made for ") -> "Made for " + collapsed.substring("made for ".length).trimStart()
            lower == "creato per te" -> "Creato per te"
            lower.startsWith("creato per ") -> "Creato per " + collapsed.substring("creato per ".length).trimStart()
            lower == "creati per te" -> "Creati per te"
            lower.startsWith("creati per ") -> "Creati per " + collapsed.substring("creati per ".length).trimStart()
            lower == "recently played" -> "Recently played"
            else -> collapsed
        }
    }

    /**
     * Maps equivalent section headers across YouTube Music, Spotify, and local Algo sections onto
     * one canonical semantic key so pairs like `"Made for you"` + `"Made For <Username>"` collapse
     * cleanly instead of rendering back-to-back duplicate headers.
     */
    fun sectionSemanticKey(title: String): String {
        val normalized = normalizeSectionTitle(title).lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return ""
        if (normalized in MADE_FOR_EXACT || MADE_FOR_PREFIXES.any { normalized.startsWith(it) }) {
            return "family:made_for"
        }
        if (normalized in RECENTLY_PLAYED_EXACT) {
            return "family:recently_played"
        }
        val compact = normalized.replace(NON_ALNUM_REGEX, " ").trim()
        return "title:$compact"
    }

    /**
     * Deduplicates and normalizes Classic Home sections:
     * - Drops blank titles and empty sections.
     * - Normalizes header capitalization via [normalizeSectionTitle].
     * - When two sections share the same [sectionSemanticKey] (e.g. `"Made for you"` followed by
     *   `"Made For Augusto"`), merges unique items into the first section without emitting a second
     *   redundant header.
     */
    fun <T> deduplicateSections(
        sections: List<ClassicSectionModel<T>>,
        itemKeyOf: (T) -> String,
    ): List<ClassicSectionModel<T>> {
        if (sections.isEmpty()) return emptyList()
        val result = ArrayList<ClassicSectionModel<T>>(sections.size)
        val indexBySemanticKey = HashMap<String, Int>(sections.size)
        val itemKeysBySectionIdx = HashMap<Int, MutableSet<String>>(sections.size)

        for (section in sections) {
            val normalizedTitle = normalizeSectionTitle(section.title)
            if (normalizedTitle.isEmpty() || section.items.isEmpty()) continue
            val semanticKey = sectionSemanticKey(normalizedTitle)
            val existingIdx = indexBySemanticKey[semanticKey]
            if (existingIdx == null) {
                val seenItems = HashSet<String>(section.items.size * 2)
                val uniqueItems = ArrayList<T>(section.items.size)
                for (item in section.items) {
                    if (seenItems.add(itemKeyOf(item))) {
                        uniqueItems += item
                    }
                }
                if (uniqueItems.isEmpty()) continue
                val idx = result.size
                result += section.copy(title = normalizedTitle, items = uniqueItems)
                indexBySemanticKey[semanticKey] = idx
                itemKeysBySectionIdx[idx] = seenItems
            } else {
                val existing = result[existingIdx]
                val seenItems = itemKeysBySectionIdx.getValue(existingIdx)
                val extras = ArrayList<T>()
                for (item in section.items) {
                    if (seenItems.add(itemKeyOf(item))) {
                        extras += item
                    }
                }
                if (extras.isNotEmpty() || (existing.onSeeAll == null && section.onSeeAll != null)) {
                    result[existingIdx] =
                        existing.copy(
                            items = if (extras.isEmpty()) existing.items else existing.items + extras,
                            browseId = existing.browseId ?: section.browseId,
                            onSeeAll = existing.onSeeAll ?: section.onSeeAll,
                        )
                }
            }
        }
        return result
    }
}
