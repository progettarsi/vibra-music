/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import androidx.compose.runtime.Immutable
import app.vibra.canvas.FollowedArtistUpcoming
import app.vibra.ui.components.MediaCardKind
import moe.rukamori.archivetune.db.entities.LocalItem
import moe.rukamori.archivetune.db.entities.Playlist
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem

/**
 * Compose-immutable list wrapper with zero external collection dependency, ensuring every
 * [HomeBlock] and feed snapshot is strongly immutable for the Compose compiler.
 */
@Immutable
data class ImmutableItems<out T>(
    val items: List<T>,
) : List<T> by items

fun <T> List<T>.toImmutableItems(): ImmutableItems<T> = ImmutableItems(this)

fun <T> emptyImmutableItems(): ImmutableItems<T> = ImmutableItems(emptyList())

/**
 * Concrete interaction target decoupled from UI lambdas so [HomeLayoutComposer] remains pure,
 * deterministic, off-main-thread, and JVM-testable.
 */
@Immutable
sealed interface HomeItemTarget {
    @Immutable
    data class YouTube(val item: YTItem) : HomeItemTarget

    @Immutable
    data class Local(val item: LocalItem) : HomeItemTarget

    @Immutable
    data class Spotify(val item: SpotifyHomeFeedItem) : HomeItemTarget

    @Immutable
    data class AlgoPick(
        val song: MediaMetadata,
        val queue: ImmutableItems<MediaMetadata>,
        val title: String,
    ) : HomeItemTarget

    @Immutable
    data class Browse(
        val browseId: String,
        val playEndpoint: WatchEndpoint? = null,
    ) : HomeItemTarget

    @Immutable
    data class LocalRoute(val route: String) : HomeItemTarget
}

/** Explicit semantic media category enforcing grid homogeneity and clear user labeling. */
enum class HomeItemCategory {
    SONG,
    ALBUM,
    EDITORIAL_PLAYLIST,
    USER_OR_PUBLIC_PLAYLIST,
    PERSONAL_MIX,
    ARTIST,
    PODCAST,
}

/** Normalized card model shared across Quick Access, Wide Cards, 3-Col Grids, Bento & Rhythmic Grids. */
@Immutable
data class HomeCardModel(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val description: String? = null,
    val artworkUrl: String? = null,
    val kind: MediaCardKind = MediaCardKind.Album,
    val category: HomeItemCategory =
        when (kind) {
            MediaCardKind.Song -> HomeItemCategory.SONG
            MediaCardKind.Album -> HomeItemCategory.ALBUM
            MediaCardKind.Artist -> HomeItemCategory.ARTIST
            MediaCardKind.Playlist -> HomeItemCategory.USER_OR_PUBLIC_PLAYLIST
            MediaCardKind.Podcast -> HomeItemCategory.PODCAST
        },
    val hasBakedArtworkTitle: Boolean = false,
    val isPodcast: Boolean = false,
    val isVerifiedNewRelease: Boolean = false,
    val tasteScore: Double = 0.0,
    val target: HomeItemTarget,
    val canonicalKey: String? = null,
)

/** Normalized song row inside [HomeBlock.GroupedTracklist] (3 tracks, no overflow menu button). */
@Immutable
data class HomeTrackRowModel(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String? = null,
    val durationText: String? = null,
    val isExplicit: Boolean = false,
    val target: HomeItemTarget,
    val canonicalKey: String? = null,
)

/** Optional section header metadata rendered only when `HomeShowSectionTitlesKey` is enabled. */
@Immutable
data class HomeSectionHeaderMeta(
    val title: String,
    val browseId: String? = null,
)

enum class HomeBlockFamily {
    QUICK_ACCESS,
    WIDE_COVER,
    WIDE_BLEED,
    TRACKLIST,
    THREE_COL_ARTISTS,
    THREE_COL_MIXES,
    THREE_COL_EDITORIAL_PORTRAIT,
    THREE_COL_PODCASTS,
    THREE_COL_MEDIA,
    BENTO_ONE_PLUS_TWO,
    RHYTHMIC_DUO,
    RHYTHMIC_QUAD,
    RHYTHMIC_SOLO,
    UPCOMING_RELEASES,
}

enum class VisualWeight {
    LIGHT,
    MEDIUM,
    HEAVY,
}

/**
 * Explicit per-item bottom spacing replacing `Arrangement.spacedBy(...)` so coupled Lead + Child
 * blocks emit as flat, independent `LazyColumn` items while keeping `5.dp` intra-section cadence
 * and `20.dp` inter-section cadence.
 */
enum class HomeBlockSpacing {
    INTRA_SECTION,
    SECTION,
    NONE,
}

enum class ThreeColVariant {
    MEDIA,
    ARTISTS,
    EDITORIAL_MIXES,
    EDITORIAL_PORTRAIT,
    PODCASTS,
}

enum class RhythmicVariant {
    DUO_1X2,
    QUAD_2X2,
    SOLO_1X1,
}

/**
 * Flat, strongly-immutable Mobile Homepage feed blocks.
 *
 * Every block is emitted directly as an individual item in `LazyColumn` with its true `contentType`
 * (never wrapped in composite container items) for optimal recycling and steady 120 Hz frame times.
 */
@Immutable
sealed interface HomeBlock {
    val key: String
    val family: HomeBlockFamily
    val visualWeight: VisualWeight
    val sectionHeader: HomeSectionHeaderMeta?
    val spacingAfter: HomeBlockSpacing
    val couplingGroupId: String?

    fun withSpacing(spacing: HomeBlockSpacing): HomeBlock

    fun withKey(newKey: String): HomeBlock

    @Immutable
    data class QuickAccessRow(
        override val key: String,
        val items: ImmutableItems<HomeCardModel>,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
    ) : HomeBlock {
        override val family: HomeBlockFamily get() = HomeBlockFamily.QUICK_ACCESS
        override val visualWeight: VisualWeight get() = VisualWeight.LIGHT
        override val sectionHeader: HomeSectionHeaderMeta? get() = null
        override val couplingGroupId: String? get() = null

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }

    /** Wide Card Tipo A (ref. SANGHA): full-bleed artwork + dominant bottom gradient + title/metadata. */
    @Immutable
    data class WideCoverCard(
        override val key: String,
        val card: HomeCardModel,
        val metadataLine: String? = null,
        override val sectionHeader: HomeSectionHeaderMeta? = null,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
        override val couplingGroupId: String? = null,
    ) : HomeBlock {
        override val family: HomeBlockFamily get() = HomeBlockFamily.WIDE_COVER
        override val visualWeight: VisualWeight get() = VisualWeight.HEAVY

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }

    /** Wide Card Tipo B (ref. Supermix, Your favourites, Gimme Five): left artwork dissolving rightward. */
    @Immutable
    data class WideBleedCard(
        override val key: String,
        val card: HomeCardModel,
        val kicker: String? = null,
        val description: String? = null,
        val isPodcast: Boolean = false,
        val suppressKickerWhenSectionTitled: Boolean = true,
        override val sectionHeader: HomeSectionHeaderMeta? = null,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
        override val couplingGroupId: String? = null,
    ) : HomeBlock {
        override val family: HomeBlockFamily get() = HomeBlockFamily.WIDE_BLEED
        override val visualWeight: VisualWeight get() = VisualWeight.MEDIUM

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }

    /** Grouped 3-track glass card (22 dp outer radius, concentric nested thumbnails, zero MoreVert). */
    @Immutable
    data class GroupedTracklist(
        override val key: String,
        val tracks: ImmutableItems<HomeTrackRowModel>,
        override val sectionHeader: HomeSectionHeaderMeta? = null,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
        override val couplingGroupId: String? = null,
    ) : HomeBlock {
        override val family: HomeBlockFamily get() = HomeBlockFamily.TRACKLIST
        override val visualWeight: VisualWeight get() = VisualWeight.LIGHT

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }

    /** 3-column grid (5 dp gap): Circular Artists, Editorial Mixes, Editorial Portrait, Podcasts, or Media. */
    @Immutable
    data class ThreeColGrid(
        override val key: String,
        val items: ImmutableItems<HomeCardModel>,
        val variant: ThreeColVariant,
        override val sectionHeader: HomeSectionHeaderMeta? = null,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
        override val couplingGroupId: String? = null,
    ) : HomeBlock {
        override val family: HomeBlockFamily
            get() =
                when (variant) {
                    ThreeColVariant.ARTISTS -> HomeBlockFamily.THREE_COL_ARTISTS
                    ThreeColVariant.EDITORIAL_MIXES -> HomeBlockFamily.THREE_COL_MIXES
                    ThreeColVariant.EDITORIAL_PORTRAIT -> HomeBlockFamily.THREE_COL_EDITORIAL_PORTRAIT
                    ThreeColVariant.PODCASTS -> HomeBlockFamily.THREE_COL_PODCASTS
                    ThreeColVariant.MEDIA -> HomeBlockFamily.THREE_COL_MEDIA
                }
        override val visualWeight: VisualWeight
            get() =
                when (variant) {
                    ThreeColVariant.ARTISTS -> VisualWeight.LIGHT
                    ThreeColVariant.EDITORIAL_MIXES,
                    ThreeColVariant.EDITORIAL_PORTRAIT,
                    ThreeColVariant.PODCASTS,
                    ThreeColVariant.MEDIA,
                    -> VisualWeight.MEDIUM
                }

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }

    /** Asymmetric Bento 1+2 (ref. Non è solo SWAG + Orbit Orbit / carattere sp...): 5 dp gap. */
    @Immutable
    data class BentoOnePlusTwo(
        override val key: String,
        val lead: HomeCardModel,
        val secondaryTop: HomeCardModel,
        val secondaryBottom: HomeCardModel,
        override val sectionHeader: HomeSectionHeaderMeta? = null,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
    ) : HomeBlock {
        override val family: HomeBlockFamily get() = HomeBlockFamily.BENTO_ONE_PLUS_TWO
        override val visualWeight: VisualWeight get() = VisualWeight.HEAVY
        override val couplingGroupId: String? get() = null

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }

    /** Rhythmic layout variants breaking 3-column monotony (`1×2`, `2×2`, `1×1`). */
    @Immutable
    data class RhythmicGrid(
        override val key: String,
        val items: ImmutableItems<HomeCardModel>,
        val variant: RhythmicVariant,
        override val sectionHeader: HomeSectionHeaderMeta? = null,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
    ) : HomeBlock {
        override val family: HomeBlockFamily
            get() =
                when (variant) {
                    RhythmicVariant.DUO_1X2 -> HomeBlockFamily.RHYTHMIC_DUO
                    RhythmicVariant.QUAD_2X2 -> HomeBlockFamily.RHYTHMIC_QUAD
                    RhythmicVariant.SOLO_1X1 -> HomeBlockFamily.RHYTHMIC_SOLO
                }
        override val visualWeight: VisualWeight
            get() =
                when (variant) {
                    RhythmicVariant.QUAD_2X2 -> VisualWeight.HEAVY
                    RhythmicVariant.DUO_1X2, RhythmicVariant.SOLO_1X1 -> VisualWeight.MEDIUM
                }
        override val couplingGroupId: String? get() = null

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }

    /** Followed artists upcoming release countdown card. */
    @Immutable
    data class UpcomingReleases(
        override val key: String,
        val items: ImmutableItems<FollowedArtistUpcoming>,
        override val sectionHeader: HomeSectionHeaderMeta? = null,
        override val spacingAfter: HomeBlockSpacing = HomeBlockSpacing.SECTION,
    ) : HomeBlock {
        override val family: HomeBlockFamily get() = HomeBlockFamily.UPCOMING_RELEASES
        override val visualWeight: VisualWeight get() = VisualWeight.LIGHT
        override val couplingGroupId: String? get() = null

        override fun withSpacing(spacing: HomeBlockSpacing): HomeBlock = copy(spacingAfter = spacing)

        override fun withKey(newKey: String): HomeBlock = copy(key = newKey)
    }
}

/** Estimated rendered vertical footprint (dp) used by Viewport-Height Cooldown in [HomeLayoutComposer]. */
fun HomeBlock.estimatedHeightDp(): Float {
    val contentDp =
        when (this) {
            is HomeBlock.QuickAccessRow -> 154f
            is HomeBlock.WideCoverCard -> 196f
            is HomeBlock.WideBleedCard -> if (isPodcast && !description.isNullOrBlank()) 114f else 106f
            is HomeBlock.GroupedTracklist -> 196f
            is HomeBlock.ThreeColGrid -> {
                val rows = ((items.size + 2) / 3).coerceAtLeast(1)
                when (variant) {
                    ThreeColVariant.ARTISTS -> rows * 144f + (rows - 1) * 12f
                    ThreeColVariant.EDITORIAL_PORTRAIT -> rows * 148f + (rows - 1) * 5f
                    ThreeColVariant.EDITORIAL_MIXES -> rows * 122f + (rows - 1) * 5f
                    ThreeColVariant.PODCASTS, ThreeColVariant.MEDIA -> rows * 148f + (rows - 1) * 12f
                }
            }
            is HomeBlock.BentoOnePlusTwo -> 236f
            is HomeBlock.RhythmicGrid ->
                when (variant) {
                    RhythmicVariant.DUO_1X2 -> 182f
                    RhythmicVariant.QUAD_2X2 -> 368f
                    RhythmicVariant.SOLO_1X1 -> 226f
                }
            is HomeBlock.UpcomingReleases -> 176f
        }
    val gapDp =
        when (spacingAfter) {
            HomeBlockSpacing.INTRA_SECTION -> 12f
            HomeBlockSpacing.SECTION -> 24f
            HomeBlockSpacing.NONE -> 0f
        }
    return contentDp + gapDp
}

/** Dynamic "For You" hero metadata computed off-main-thread from the exact ForYou playback pool. */
@Immutable
data class ForYouPreview(
    val coverUrls: ImmutableItems<String>,
    val featuredArtists: ImmutableItems<String>,
) {
    companion object {
        val EMPTY = ForYouPreview(emptyImmutableItems(), emptyImmutableItems())
    }
}

/** Complete composed snapshot for one Homepage Mobile session. */
@Immutable
data class HomeComposedFeed(
    val sessionId: String,
    val blocks: ImmutableItems<HomeBlock>,
    val ambientCoverUrls: ImmutableItems<String>,
    val isPodcastOnlyMode: Boolean = false,
)

/** Localized strings passed into the pure off-main-thread [HomeLayoutComposer]. */
@Immutable
data class HomeComposerLabels(
    val likedTitle: String = "Liked",
    val yourMixesKicker: String = "Your mixes",
    val yourFavouritesKicker: String = "Your favourites",
    val editorialLabel: String = "Editorial",
    val chartsLabel: String = "Charts",
    val newReleaseLabel: String = "New release",
    val albumLabel: String = "Album",
    val epLabel: String = "EP",
    val singleLabel: String = "Single",
    val playlistLabel: String = "Playlist",
    val podcastsLabel: String = "Podcasts",
    val artistsLabel: String = "Artists",
    val mixesLabel: String = "Mixes",
    val songsLabel: String = "Songs",
    val discoveriesLabel: String = "Discoveries",
    val rotationLabel: String = "Back in rotation",
    val forgottenLabel: String = "Forgotten favourites",
    val forYouLabel: String = "For You",
)

/** Pre-loaded local Room playlist + top tracks (in-memory only, zero speculative network calls). */
@Immutable
data class HomeFavoritePlaylistBundle(
    val id: String,
    val title: String,
    val artworkUrl: String?,
    val target: HomeItemTarget,
    val tracks: List<Song>,
    val canonicalKey: String? = null,
)
