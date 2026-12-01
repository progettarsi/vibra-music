/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import androidx.compose.runtime.Immutable
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

enum class UpcomingReleaseKind {
    ALBUM,
    EP,
    SINGLE,
}

enum class UpcomingReleaseSource {
    APPLE_ITUNES,
    MUSICBRAINZ,
}

/**
 * An announced future release (album, EP or single) for an artist.
 * Either [releaseDate] (exact day, enabling a day countdown) or [releaseYearMonth]
 * (month-level announcement) is non-null.
 */
@Immutable
data class UpcomingRelease(
    val id: String,
    val title: String,
    val artistName: String,
    val kind: UpcomingReleaseKind,
    val releaseDate: LocalDate?,
    val releaseYearMonth: YearMonth?,
    val artworkUrl: String?,
    val trackCount: Int?,
    val externalUrl: String?,
    val source: UpcomingReleaseSource,
) {
    /** Exact number of days remaining from [today], or `null` when only a month is announced. */
    fun daysUntil(today: LocalDate = LocalDate.now()): Long? =
        releaseDate?.let { ChronoUnit.DAYS.between(today, it) }
}

/**
 * Upcoming release paired with the local/followed artist's browseId for Home navigation.
 */
@Immutable
data class FollowedArtistUpcoming(
    val artistId: String,
    val artistName: String,
    val release: UpcomingRelease,
)

/**
 * Pure Kotlin parsing, filtering and ranking for [ArtistUpcomingReleaseRepository].
 */
object UpcomingReleaseParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val exactDateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val yearMonthRegex = Regex("^\\d{4}-\\d{2}$")

    /**
     * Parses iTunes Lookup (`entity=album`) JSON and returns releases whose release date is
     * strictly after [today].
     */
    fun parseItunesAlbums(
        body: String,
        today: LocalDate = LocalDate.now(),
    ): List<UpcomingRelease> {
        val results =
            runCatching { json.parseToJsonElement(body).jsonObject["results"]?.jsonArray }
                .getOrNull() ?: return emptyList()

        return buildList {
            for (element in results) {
                val obj = element as? JsonObject ?: continue
                if (obj.str("wrapperType") != "collection") continue
                val rawTitle = obj.str("collectionName")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val rawDate = obj.str("releaseDate") ?: continue
                val date = parseIsoDate(rawDate) ?: continue
                if (!date.isAfter(today)) continue

                val collectionId = obj["collectionId"]?.jsonPrimitive?.longOrNull ?: continue
                val artistName = obj.str("artistName")?.trim().orEmpty()
                val trackCount = obj.int("trackCount")?.takeIf { it > 0 }
                val (cleanTitle, kind) = classifyItunesRelease(rawTitle, trackCount)
                val artwork =
                    (obj.str("artworkUrl100") ?: obj.str("artworkUrl60"))
                        ?.let(::upscaleItunesArtwork)
                val externalUrl =
                    obj.str("collectionViewUrl")
                        ?.takeIf { it.startsWith("https://") }

                add(
                    UpcomingRelease(
                        id = "itunes:$collectionId",
                        title = cleanTitle,
                        artistName = artistName,
                        kind = kind,
                        releaseDate = date,
                        releaseYearMonth = YearMonth.from(date),
                        artworkUrl = artwork,
                        trackCount = trackCount,
                        externalUrl = externalUrl,
                        source = UpcomingReleaseSource.APPLE_ITUNES,
                    ),
                )
            }
        }
    }

    /**
     * Picks the best MusicBrainz artist MBID whose normalized name matches [expectedKey].
     */
    fun parseMusicBrainzArtistId(
        body: String,
        expectedKey: String,
    ): String? {
        if (expectedKey.isEmpty()) return null
        val artists =
            runCatching { json.parseToJsonElement(body).jsonObject["artists"]?.jsonArray }
                .getOrNull() ?: return null

        for (element in artists) {
            val obj = element as? JsonObject ?: continue
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: continue
            val name = obj.str("name") ?: continue
            if (AppleArtistArtParser.matchKey(name) == expectedKey) {
                return id
            }
        }
        return null
    }

    /**
     * Parses MusicBrainz `/ws/2/release-group` JSON and returns release groups with a future
     * `first-release-date` (`YYYY-MM-DD` or `YYYY-MM`).
     */
    fun parseMusicBrainzReleaseGroups(
        body: String,
        artistName: String,
        today: LocalDate = LocalDate.now(),
    ): List<UpcomingRelease> {
        val groups =
            runCatching { json.parseToJsonElement(body).jsonObject["release-groups"]?.jsonArray }
                .getOrNull() ?: return emptyList()
        val currentMonth = YearMonth.from(today)

        return buildList {
            for (element in groups) {
                val obj = element as? JsonObject ?: continue
                val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: continue
                val title = obj.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val rawDate = obj.str("first-release-date")?.trim() ?: continue

                val exactDate: LocalDate?
                val yearMonth: YearMonth?
                when {
                    exactDateRegex.matches(rawDate) -> {
                        val parsed = runCatching { LocalDate.parse(rawDate) }.getOrNull() ?: continue
                        if (!parsed.isAfter(today)) continue
                        exactDate = parsed
                        yearMonth = YearMonth.from(parsed)
                    }

                    yearMonthRegex.matches(rawDate) -> {
                        val parsed = runCatching { YearMonth.parse(rawDate) }.getOrNull() ?: continue
                        if (!parsed.isAfter(currentMonth)) continue
                        exactDate = null
                        yearMonth = parsed
                    }

                    else -> continue
                }

                val kind =
                    when (obj.str("primary-type")?.lowercase()) {
                        "ep" -> UpcomingReleaseKind.EP
                        "single" -> UpcomingReleaseKind.SINGLE
                        else -> UpcomingReleaseKind.ALBUM
                    }

                add(
                    UpcomingRelease(
                        id = "mb:$id",
                        title = title,
                        artistName = artistName,
                        kind = kind,
                        releaseDate = exactDate,
                        releaseYearMonth = yearMonth,
                        artworkUrl = "https://coverartarchive.org/release-group/$id/front-500",
                        trackCount = null,
                        externalUrl = "https://musicbrainz.org/release-group/$id",
                        source = UpcomingReleaseSource.MUSICBRAINZ,
                    ),
                )
            }
        }
    }

    val releaseComparator: Comparator<UpcomingRelease> =
        compareBy(
            { it.releaseDate == null },
            { it.releaseDate ?: it.releaseYearMonth?.atEndOfMonth() ?: LocalDate.MAX },
            {
                when (it.kind) {
                    UpcomingReleaseKind.ALBUM -> 0
                    UpcomingReleaseKind.EP -> 1
                    UpcomingReleaseKind.SINGLE -> 2
                }
            },
        )

    /**
     * Selects the most relevant upcoming release to surface in the Artist countdown card:
     * 1. Exact dates beat month-only dates.
     * 2. Soonest release date wins.
     * 3. On the same date, Album > EP > Single.
     */
    fun selectBestUpcoming(
        candidates: List<UpcomingRelease>,
        today: LocalDate = LocalDate.now(),
    ): UpcomingRelease? =
        candidates
            .filter { release ->
                val exact = release.releaseDate
                val ym = release.releaseYearMonth
                (exact != null && exact.isAfter(today)) ||
                    (exact == null && ym != null && ym.isAfter(YearMonth.from(today)))
            }.minWithOrNull(releaseComparator)

    private fun parseIsoDate(raw: String): LocalDate? =
        runCatching { Instant.parse(raw).atZone(ZoneOffset.UTC).toLocalDate() }
            .recoverCatching { LocalDate.parse(raw.take(10)) }
            .getOrNull()

    private fun classifyItunesRelease(
        rawTitle: String,
        trackCount: Int?,
    ): Pair<String, UpcomingReleaseKind> =
        when {
            rawTitle.endsWith(" - Single", ignoreCase = true) ->
                rawTitle.dropLast(" - Single".length).trim() to UpcomingReleaseKind.SINGLE

            rawTitle.endsWith(" - EP", ignoreCase = true) ->
                rawTitle.dropLast(" - EP".length).trim() to UpcomingReleaseKind.EP

            trackCount != null && trackCount == 1 ->
                rawTitle to UpcomingReleaseKind.SINGLE

            trackCount != null && trackCount in 2..6 ->
                rawTitle to UpcomingReleaseKind.EP

            else ->
                rawTitle to UpcomingReleaseKind.ALBUM
        }

    private fun upscaleItunesArtwork(url: String): String =
        url.replace(Regex("/\\d+x\\d+bb\\.(jpg|png)$"), "/600x600bb.$1")

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
}

/**
 * Looks up announced upcoming releases (albums, EPs, singles) for an artist using:
 * 1. iTunes Lookup API (fast, exact pre-order release dates & HD artwork) when [appleArtistId] is known.
 * 2. MusicBrainz API fallback (catches announced projects before they hit store pre-orders).
 */
class ArtistUpcomingReleaseRepository(
    private val http: CanvasHttp = OkHttpCanvasHttp,
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private class Entry(
        val release: UpcomingRelease?,
        val fetchedAtMs: Long,
    )

    private val cache =
        object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
                size > CACHE_SIZE
        }

    fun cached(browseId: String): UpcomingRelease? =
        synchronized(cache) {
            val entry = cache[browseId] ?: return null
            if (clockMs() - entry.fetchedAtMs > CACHE_TTL_MS) {
                cache.remove(browseId)
                return null
            }
            entry.release
        }

    suspend fun upcomingFor(
        browseId: String,
        artistName: String,
        appleArtistId: Long?,
    ): UpcomingRelease? {
        val key = AppleArtistArtParser.matchKey(artistName)
        if (key.isEmpty()) return null

        synchronized(cache) {
            val existing = cache[browseId]
            if (existing != null && clockMs() - existing.fetchedAtMs <= CACHE_TTL_MS) {
                return existing.release
            }
        }

        val today = todayProvider()
        val resolved =
            withContext(Dispatchers.IO) {
                try {
                    lookup(artistName, key, appleArtistId, today)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }

        synchronized(cache) {
            cache[browseId] = Entry(release = resolved, fetchedAtMs = clockMs())
        }
        return resolved
    }

    /**
     * Fetches upcoming releases for a batch of followed artists with bounded concurrency,
     * deduplicates by release ID, and returns the soonest [limit] releases.
     */
    suspend fun upcomingForArtists(
        artists: List<Triple<String, String, Long?>>,
        maxConcurrency: Int = 3,
        limit: Int = 5,
    ): List<FollowedArtistUpcoming> {
        if (artists.isEmpty()) return emptyList()
        val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
        val results =
            coroutineScope {
                artists
                    .map { (browseId, artistName, appleArtistId) ->
                        async {
                            semaphore.withPermit {
                                val release = upcomingFor(browseId, artistName, appleArtistId)
                                release?.let {
                                    FollowedArtistUpcoming(
                                        artistId = browseId,
                                        artistName = artistName,
                                        release = it,
                                    )
                                }
                            }
                        }
                    }.awaitAll()
            }

        val seenReleaseIds = HashSet<String>()
        return results
            .filterNotNull()
            .filter { seenReleaseIds.add(it.release.id) }
            .sortedWith(compareBy(UpcomingReleaseParser.releaseComparator) { it.release })
            .take(limit)
    }

    fun clearCache() {
        synchronized(cache) {
            cache.clear()
        }
    }

    private suspend fun lookup(
        artistName: String,
        expectedKey: String,
        appleArtistId: Long?,
        today: LocalDate,
    ): UpcomingRelease? {
        val resolvedAppleId =
            appleArtistId?.takeIf { it > 0L }
                ?: lookupAppleArtistId(artistName, expectedKey)

        if (resolvedAppleId != null && resolvedAppleId > 0L) {
            val itunesResp =
                http.get(
                    url = "https://itunes.apple.com/lookup?id=$resolvedAppleId&entity=album&limit=50",
                    headers = ITUNES_HEADERS,
                )
            if (itunesResp.isSuccessful) {
                val body = itunesResp.body
                if (!body.isNullOrBlank()) {
                    val upcoming = UpcomingReleaseParser.parseItunesAlbums(body, today)
                    UpcomingReleaseParser.selectBestUpcoming(upcoming, today)?.let { return it }
                }
            }
        }

        val encoded = URLEncoder.encode(artistName, "UTF-8")
        val searchResp =
            http.get(
                url = "https://musicbrainz.org/ws/2/artist/?query=artist:%22$encoded%22&limit=5&fmt=json",
                headers = MUSICBRAINZ_HEADERS,
            )
        if (!searchResp.isSuccessful) return null
        val mbid =
            searchResp.body
                ?.let { UpcomingReleaseParser.parseMusicBrainzArtistId(it, expectedKey) }
                ?: return null

        val groupsResp =
            http.get(
                url = "https://musicbrainz.org/ws/2/release-group?artist=$mbid&type=album|ep|single&limit=100&fmt=json",
                headers = MUSICBRAINZ_HEADERS,
            )
        if (!groupsResp.isSuccessful) return null
        val groupsBody = groupsResp.body ?: return null
        val mbUpcoming = UpcomingReleaseParser.parseMusicBrainzReleaseGroups(groupsBody, artistName, today)
        return UpcomingReleaseParser.selectBestUpcoming(mbUpcoming, today)
    }

    private suspend fun lookupAppleArtistId(
        artistName: String,
        expectedKey: String,
    ): Long? {
        val encoded = URLEncoder.encode(artistName, "UTF-8")
        val resp =
            http.get(
                url = "https://itunes.apple.com/search?term=$encoded&entity=musicArtist&limit=5",
                headers = ITUNES_HEADERS,
            )
        if (!resp.isSuccessful) return null
        val body = resp.body ?: return null
        return AppleArtistArtParser.parseSearchCandidates(body, expectedKey).firstOrNull()?.first
    }

    companion object {
        private const val CACHE_SIZE = 64
        private const val CACHE_TTL_MS = 6L * 60 * 60 * 1000 // 6 hours
        private val ITUNES_HEADERS = mapOf("User-Agent" to CanvasConfig.USER_AGENT)
        private val MUSICBRAINZ_HEADERS =
            mapOf(
                "User-Agent" to "VibraMusic/2.0 (https://github.com/progettarsi/vibra-music)",
                "Accept" to "application/json",
            )

        val shared: ArtistUpcomingReleaseRepository by lazy { ArtistUpcomingReleaseRepository() }
    }
}
