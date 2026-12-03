/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.lastfm.models

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer

/**
 * Last.fm's legacy XML-to-JSON bridge emits a single JSON object `{...}` instead of a 1-element
 * array `[{...}]` whenever a collection has exactly 1 item (common on incremental `from=` fetches),
 * or `null` / empty string when empty. This serializer normalizes all shapes into a JSON array.
 */
internal open class SingleOrListSerializer<T>(
    elementSerializer: KSerializer<T>,
) : JsonTransformingSerializer<List<T>>(ListSerializer(elementSerializer)) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        when (element) {
            is JsonArray -> element
            is JsonObject -> JsonArray(listOf(element))
            is JsonNull -> JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
}

private object RecentTrackListSerializer : SingleOrListSerializer<LastFmRecentTracksResponse.RecentTrack>(
    LastFmRecentTracksResponse.RecentTrack.serializer(),
)

private object TopTrackListSerializer : SingleOrListSerializer<LastFmTopTracksResponse.TopTrack>(
    LastFmTopTracksResponse.TopTrack.serializer(),
)

private object TopArtistListSerializer : SingleOrListSerializer<LastFmTopArtistsResponse.TopArtist>(
    LastFmTopArtistsResponse.TopArtist.serializer(),
)

private object ImageValueListSerializer : SingleOrListSerializer<LastFmRecentTracksResponse.ImageValue>(
    LastFmRecentTracksResponse.ImageValue.serializer(),
)

@Serializable
data class LastFmRecentTracksResponse(
    val recenttracks: RecentTracksContainer = RecentTracksContainer(),
) {
    @Serializable
    data class RecentTracksContainer(
        @Serializable(with = RecentTrackListSerializer::class)
        val track: List<RecentTrack> = emptyList(),
        @SerialName("@attr") val attr: PageAttr? = null,
    )

    @Serializable
    data class PageAttr(
        val user: String = "",
        val totalPages: String = "1",
        val page: String = "1",
        val total: String = "0",
    )

    @Serializable
    data class RecentTrack(
        val name: String = "",
        val artist: TextValue? = null,
        val album: TextValue? = null,
        val date: TrackDate? = null,
        @Serializable(with = ImageValueListSerializer::class)
        val image: List<ImageValue> = emptyList(),
        @SerialName("@attr") val attr: TrackAttr? = null,
    ) {
        val isNowPlaying: Boolean
            get() = attr?.nowplaying.equals("true", ignoreCase = true)

        val timestampSeconds: Long?
            get() = date?.uts?.toLongOrNull()

        val bestImageUrl: String?
            get() =
                image
                    .lastOrNull { it.url.isNotBlank() }
                    ?.url
                    ?.takeUnless { it.contains("2a96cbd8b46e442fc41c2b86b821562f") }
    }

    @Serializable
    data class TextValue(
        @SerialName("#text") val text: String = "",
    )

    @Serializable
    data class TrackDate(
        val uts: String = "",
    )

    @Serializable
    data class TrackAttr(
        val nowplaying: String? = null,
    )

    @Serializable
    data class ImageValue(
        @SerialName("#text") val url: String = "",
        val size: String = "",
    )
}

@Serializable
data class LastFmTopTracksResponse(
    val toptracks: TopTracksContainer = TopTracksContainer(),
) {
    @Serializable
    data class TopTracksContainer(
        @Serializable(with = TopTrackListSerializer::class)
        val track: List<TopTrack> = emptyList(),
    )

    @Serializable
    data class TopTrack(
        val name: String = "",
        val playcount: String = "0",
        val duration: String = "0",
        val artist: ArtistRef? = null,
        @SerialName("@attr") val attr: RankAttr? = null,
    )

    @Serializable
    data class ArtistRef(
        val name: String = "",
    )

    @Serializable
    data class RankAttr(
        val rank: String = "0",
    )
}

@Serializable
data class LastFmTopArtistsResponse(
    val topartists: TopArtistsContainer = TopArtistsContainer(),
) {
    @Serializable
    data class TopArtistsContainer(
        @Serializable(with = TopArtistListSerializer::class)
        val artist: List<TopArtist> = emptyList(),
    )

    @Serializable
    data class TopArtist(
        val name: String = "",
        val playcount: String = "0",
        @SerialName("@attr") val attr: RankAttr? = null,
    )

    @Serializable
    data class RankAttr(
        val rank: String = "0",
    )
}
