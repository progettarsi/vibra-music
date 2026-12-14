/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.hybrid

enum class HybridProvider(val wireName: String) {
    SPOTIFY("spotify"),
    APPLE("apple"),
    ;

    companion object {
        fun fromWire(value: String): HybridProvider? =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) }
    }
}

data class HybridAlbumRef(
    val provider: HybridProvider,
    val externalId: String,
) {
    fun toAlbumId(): String = "${HybridIds.ALBUM_PREFIX}${provider.wireName}:$externalId"
}

data class HybridTrackRef(
    val provider: HybridProvider,
    val externalTrackId: String,
) {
    fun toTrackId(): String = "${HybridIds.TRACK_PREFIX}${provider.wireName}:$externalTrackId"
}

/**
 * Typed identifiers and defensive guards for hybrid albums & tracks sourced from
 * Spotify / Apple Music when absent as albums on YouTube Music.
 *
 * Guardrail: unresolved `hybridtrk:` IDs must NEVER be persisted into likes, local playlists,
 * downloads, or listening stats/history tables.
 */
object HybridIds {
    const val ALBUM_PREFIX = "hybrid:"
    const val TRACK_PREFIX = "hybridtrk:"

    fun albumId(provider: HybridProvider, externalId: String): String =
        "$ALBUM_PREFIX${provider.wireName}:$externalId"

    fun trackId(provider: HybridProvider, externalTrackId: String): String =
        "$TRACK_PREFIX${provider.wireName}:$externalTrackId"

    fun isHybridAlbumId(id: String?): Boolean =
        !id.isNullOrBlank() && id.startsWith(ALBUM_PREFIX)

    fun isHybridTrackId(id: String?): Boolean =
        !id.isNullOrBlank() && id.startsWith(TRACK_PREFIX)

    fun isAnyHybridId(id: String?): Boolean = isHybridAlbumId(id) || isHybridTrackId(id)

    fun parseAlbumId(id: String?): HybridAlbumRef? {
        if (!isHybridAlbumId(id)) return null
        val rest = id!!.removePrefix(ALBUM_PREFIX)
        val sep = rest.indexOf(':')
        if (sep <= 0 || sep >= rest.lastIndex) return null
        val provider = HybridProvider.fromWire(rest.substring(0, sep)) ?: return null
        val extId = rest.substring(sep + 1).takeIf { it.isNotBlank() } ?: return null
        return HybridAlbumRef(provider, extId)
    }

    fun parseTrackId(id: String?): HybridTrackRef? {
        if (!isHybridTrackId(id)) return null
        val rest = id!!.removePrefix(TRACK_PREFIX)
        val sep = rest.indexOf(':')
        if (sep <= 0 || sep >= rest.lastIndex) return null
        val provider = HybridProvider.fromWire(rest.substring(0, sep)) ?: return null
        val extId = rest.substring(sep + 1).takeIf { it.isNotBlank() } ?: return null
        return HybridTrackRef(provider, extId)
    }
}

fun String?.isHybridAlbumId(): Boolean = HybridIds.isHybridAlbumId(this)

fun String?.isHybridTrackId(): Boolean = HybridIds.isHybridTrackId(this)
