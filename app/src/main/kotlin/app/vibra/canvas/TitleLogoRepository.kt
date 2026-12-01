/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * Artist & album title logo pipeline inspired by Zenith's AlbumLogos / AppleArtistArt
 * architecture (github.com/rezapranata089-bit/Zenith, GPL-3.0), implemented with a
 * zero-config, unauthenticated backend:
 *  - Artists: Apple Music official `artistLogo` PNG (primary) with Wikidata `P154` +
 *    Wikimedia Commons fallback (strict music-entity verification).
 *  - Albums: Wikidata `P154` (`logo image`) + Wikimedia Commons with strict music-release
 *    (`P31`) and artist/performer (`P175` / description) verification.
 */

package app.vibra.canvas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.caverock.androidsvg.SVG
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A verified artist or album title logo already decoded into a trimmed transparent [ImageBitmap]
 * suitable for centered hero display on Vibra's dark Noir backdrop.
 */
@Immutable
data class TitleLogo(
    val imageUrl: String,
    val aspect: Float,
    val isSvg: Boolean,
    val bitmap: ImageBitmap? = null,
)

/** Parsed Wikimedia Commons file descriptor prior to byte download. */
internal data class WikimediaLogoAsset(
    val originalUrl: String?,
    val thumbUrl: String?,
    val aspect: Float,
    val isSvg: Boolean,
)

/** Unverified album candidate whose `P175` performer QIDs still need label resolution. */
data class PendingAlbumLogoCandidate(
    val fileName: String,
    val performerIds: List<String>,
)

/** Outcome of inspecting a Wikidata `wbgetentities` response for an album logo. */
data class AlbumLogoCandidateResult(
    val verifiedFileName: String? = null,
    val pendingPerformers: List<PendingAlbumLogoCandidate> = emptyList(),
)

/**
 * Pure Kotlin Wikidata `P154` (`logo image`) and Wikimedia Commons `imageinfo` parsing helpers
 * for both artists and albums.
 */
object TitleLogoParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val MUSIC_IDENTITY_CLAIMS =
        listOf(
            "P2850", // Apple Music artist ID
            "P1902", // Spotify artist ID
            "P434", // MusicBrainz artist ID
            "P2397", // YouTube channel ID
            "P1728", // AllMusic artist ID
            "P1953", // Discogs artist ID
            "P3192", // Last.fm ID
        )

    private val ALBUM_INSTANCE_TYPES =
        setOf(
            "Q482994", // album
            "Q208569", // studio album
            "Q169930", // extended play (EP)
            "Q222910", // compilation album
            "Q209939", // live album
            "Q24672043", // soundtrack album
            "Q10590726", // mixtape
            "Q59481898", // remix album
        )

    /** Extracts candidate Q-ids from a Wikidata `wbsearchentities` JSON response. */
    fun parseSearchIds(body: String): List<String> {
        val search =
            runCatching { json.parseToJsonElement(body).jsonObject["search"]?.jsonArray }
                .getOrNull() ?: return emptyList()
        return search.mapNotNull { (it as? JsonObject)?.str("id")?.takeIf { id -> id.startsWith("Q") } }
    }

    /** Strips edition suffixes like `(Deluxe Edition)`, `[Remastered]`, `- EP`, `- Single`. */
    fun cleanAlbumSearchTitle(title: String): String =
        title
            .substringBefore(" (")
            .substringBefore(" [")
            .removeSuffix(" - Single")
            .removeSuffix(" - EP")
            .trim()
            .ifBlank { title.trim() }

    /** Normalized comparison key for an album title after stripping edition suffixes. */
    fun albumMatchKey(title: String): String =
        AppleArtistArtParser.matchKey(cleanAlbumSearchTitle(title))

    /** Extracts the primary artist name from a combined credit (`"A, B & C"` -> `"A"`). */
    fun primaryArtist(artistName: String): String =
        artistName.split(',', '&', '•', '·').firstOrNull()?.trim().orEmpty()

    /**
     * Picks the best verified musician's `P154` (logo image) Wikimedia Commons filename from a
     * `wbgetentities` JSON response.
     *
     * Priority:
     *  1. Exact YouTube channel ID (`P2397`) or Apple Music artist ID (`P2850`) match.
     *  2. Exact normalized label/alias match on an entity carrying at least one music database ID.
     */
    fun pickVerifiedArtistLogoFile(
        entitiesBody: String,
        candidateIds: List<String>,
        artistName: String,
        youtubeChannelIds: Set<String> = emptySet(),
        appleArtistId: Long? = null,
    ): String? {
        val entities =
            runCatching { json.parseToJsonElement(entitiesBody).jsonObject["entities"]?.jsonObject }
                .getOrNull() ?: return null
        val targetNameKey = AppleArtistArtParser.matchKey(artistName)
        val appleIdStr = appleArtistId?.toString()

        var bestFile: String? = null
        var bestTier = 0

        for (qid in candidateIds) {
            val entity = entities[qid] as? JsonObject ?: continue
            val claims = entity["claims"] as? JsonObject ?: continue
            val logoFile = bestLogoClaim(claims) ?: continue

            val ytIds = allStringClaims(claims, "P2397")
            val appleIds = allStringClaims(claims, "P2850")

            val exactIdMatch =
                (youtubeChannelIds.isNotEmpty() && ytIds.any { it in youtubeChannelIds }) ||
                    (appleIdStr != null && appleIdStr in appleIds)

            val tier =
                if (exactIdMatch) {
                    3
                } else {
                    val isMusician = MUSIC_IDENTITY_CLAIMS.any { claimId -> claims[claimId] != null }
                    if (!isMusician) {
                        0
                    } else if (matchesLabelOrAlias(entity, targetNameKey)) {
                        2
                    } else {
                        0
                    }
                }

            if (tier > bestTier) {
                bestTier = tier
                bestFile = logoFile
                if (bestTier == 3) break
            }
        }
        return bestFile
    }

    /**
     * Inspects a `wbgetentities` response for album candidates with `P154` (logo image).
     *
     * Requires:
     *  - `P31` (instance of) includes a known music release type (`ALBUM_INSTANCE_TYPES`).
     *  - Normalized entity label or alias matches [albumTitle] (ignoring edition suffixes).
     *  - Artist matches either directly in the English description (immediate verification) or
     *    via `P175` (performer) QIDs returned in [AlbumLogoCandidateResult.pendingPerformers].
     */
    fun findAlbumLogoCandidates(
        entitiesBody: String,
        candidateIds: List<String>,
        albumTitle: String,
        artistName: String,
    ): AlbumLogoCandidateResult {
        val entities =
            runCatching { json.parseToJsonElement(entitiesBody).jsonObject["entities"]?.jsonObject }
                .getOrNull() ?: return AlbumLogoCandidateResult()
        val targetAlbumKey = albumMatchKey(albumTitle)
        if (targetAlbumKey.isEmpty()) return AlbumLogoCandidateResult()
        val artistKeys = artistVerificationKeys(artistName)

        val pending = mutableListOf<PendingAlbumLogoCandidate>()

        for (qid in candidateIds) {
            val entity = entities[qid] as? JsonObject ?: continue
            val claims = entity["claims"] as? JsonObject ?: continue
            val instanceIds = allEntityIdClaims(claims, "P31")
            if (instanceIds.none { it in ALBUM_INSTANCE_TYPES }) continue

            val logoFile = bestLogoClaim(claims) ?: continue
            if (!matchesAlbumLabelOrAlias(entity, targetAlbumKey)) continue

            // If we have no artist context at all, do not guess across homonymous albums.
            if (artistKeys.isEmpty()) continue

            val enDesc =
                ((entity["descriptions"] as? JsonObject)?.get("en") as? JsonObject)?.str("value")
                    .orEmpty()
            val descKey = AppleArtistArtParser.matchKey(enDesc)
            if (descKey.isNotEmpty() && artistKeys.any { key -> key.length >= 3 && descKey.contains(key) }) {
                return AlbumLogoCandidateResult(verifiedFileName = logoFile)
            }

            val performerIds = allEntityIdClaims(claims, "P175")
            if (performerIds.isNotEmpty()) {
                pending += PendingAlbumLogoCandidate(fileName = logoFile, performerIds = performerIds)
            }
        }

        return AlbumLogoCandidateResult(pendingPerformers = pending)
    }

    /**
     * Resolves [PendingAlbumLogoCandidate] entries against a batched `wbgetentities` response
     * for their `P175` performer QIDs.
     */
    fun pickByPerformerLabels(
        performerEntitiesBody: String,
        candidates: List<PendingAlbumLogoCandidate>,
        artistName: String,
    ): String? {
        if (candidates.isEmpty()) return null
        val entities =
            runCatching { json.parseToJsonElement(performerEntitiesBody).jsonObject["entities"]?.jsonObject }
                .getOrNull() ?: return null
        val artistKeys = artistVerificationKeys(artistName)
        if (artistKeys.isEmpty()) return null

        for (candidate in candidates) {
            val matched =
                candidate.performerIds.any { qid ->
                    val performer = entities[qid] as? JsonObject ?: return@any false
                    artistKeys.any { key -> matchesLabelOrAlias(performer, key) }
                }
            if (matched) return candidate.fileName
        }
        return null
    }

    /** Parses Wikimedia Commons `action=query&prop=imageinfo` JSON into a downloadable descriptor. */
    internal fun parseWikimediaAsset(body: String): WikimediaLogoAsset? {
        val pages =
            runCatching {
                json.parseToJsonElement(body).jsonObject["query"]?.jsonObject?.get("pages")?.jsonObject
            }.getOrNull() ?: return null

        for (page in pages.values) {
            val pageObj = page as? JsonObject ?: continue
            val info =
                (pageObj["imageinfo"] as? JsonArray)
                    ?.firstOrNull() as? JsonObject ?: continue

            val mime = info.str("mime").orEmpty().lowercase(Locale.ROOT)
            val originalUrl = info.str("url")?.takeIf { it.startsWith("https://") }
            val thumbUrl = info.str("thumburl")?.takeIf { it.startsWith("https://") }
            if (originalUrl == null && thumbUrl == null) continue

            val isSvg = mime == "image/svg+xml" || originalUrl?.endsWith(".svg", ignoreCase = true) == true
            val w = info.int("thumbwidth")?.takeIf { it > 0 } ?: info.int("width")?.takeIf { it > 0 } ?: 0
            val h = info.int("thumbheight")?.takeIf { it > 0 } ?: info.int("height")?.takeIf { it > 0 } ?: 0
            val aspect = if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.45f, 6f) else 2.5f

            return WikimediaLogoAsset(
                originalUrl = originalUrl,
                thumbUrl = thumbUrl,
                aspect = aspect,
                isSvg = isSvg,
            )
        }
        return null
    }

    /**
     * Picks the best `P154` claim value, preferring vector SVGs and transparent PNGs over
     * lossy JPEGs when an entity lists multiple logos.
     */
    private fun bestLogoClaim(claims: JsonObject): String? {
        val values = allStringClaims(claims, "P154")
        if (values.isEmpty()) return null
        return values.maxByOrNull { name ->
            val lower = name.lowercase(Locale.ROOT)
            when {
                lower.endsWith(".svg") -> 4
                lower.endsWith(".png") -> 3
                lower.endsWith(".webp") -> 2
                lower.endsWith(".gif") -> 1
                else -> 0
            }
        }
    }

    private fun artistVerificationKeys(artistName: String): Set<String> =
        buildSet {
            AppleArtistArtParser.matchKey(artistName).takeIf { it.isNotEmpty() }?.let(::add)
            val primary = primaryArtist(artistName)
            AppleArtistArtParser.matchKey(primary).takeIf { it.isNotEmpty() }?.let(::add)
            // Handle leading "The " differences (e.g. "The Weeknd" vs "Weeknd")
            if (primary.startsWith("the ", ignoreCase = true)) {
                AppleArtistArtParser.matchKey(primary.substring(4)).takeIf { it.length >= 4 }?.let(::add)
            }
        }

    private fun matchesAlbumLabelOrAlias(
        entity: JsonObject,
        targetAlbumKey: String,
    ): Boolean {
        val labels = entity["labels"] as? JsonObject
        labels?.values?.forEach { entry ->
            val value = (entry as? JsonObject)?.str("value") ?: return@forEach
            if (albumMatchKey(value) == targetAlbumKey) return true
        }
        val aliases = entity["aliases"] as? JsonObject
        aliases?.values?.forEach { langArray ->
            (langArray as? JsonArray)?.forEach { entry ->
                val value = (entry as? JsonObject)?.str("value") ?: return@forEach
                if (albumMatchKey(value) == targetAlbumKey) return true
            }
        }
        return false
    }

    private fun matchesLabelOrAlias(
        entity: JsonObject,
        targetKey: String,
    ): Boolean {
        if (targetKey.isEmpty()) return false
        val labels = entity["labels"] as? JsonObject
        labels?.values?.forEach { entry ->
            val value = (entry as? JsonObject)?.str("value") ?: return@forEach
            if (AppleArtistArtParser.matchKey(value) == targetKey) return true
        }
        val aliases = entity["aliases"] as? JsonObject
        aliases?.values?.forEach { langArray ->
            (langArray as? JsonArray)?.forEach { entry ->
                val value = (entry as? JsonObject)?.str("value") ?: return@forEach
                if (AppleArtistArtParser.matchKey(value) == targetKey) return true
            }
        }
        return false
    }

    private fun allStringClaims(
        claims: JsonObject,
        property: String,
    ): List<String> {
        val arr = claims[property] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { statement ->
            val mainsnak = (statement as? JsonObject)?.get("mainsnak") as? JsonObject ?: return@mapNotNull null
            val datavalue = mainsnak["datavalue"] as? JsonObject ?: return@mapNotNull null
            datavalue.str("value")?.takeIf { it.isNotBlank() }
        }
    }

    private fun allEntityIdClaims(
        claims: JsonObject,
        property: String,
    ): List<String> {
        val arr = claims[property] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { statement ->
            val mainsnak = (statement as? JsonObject)?.get("mainsnak") as? JsonObject ?: return@mapNotNull null
            val datavalue = mainsnak["datavalue"] as? JsonObject ?: return@mapNotNull null
            val valueObj = datavalue["value"] as? JsonObject ?: return@mapNotNull null
            valueObj.str("id")?.takeIf { it.startsWith("Q") }
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
}

/** Shared low-level binary download + SVG/raster decoding for [ArtistLogoRepository] and [AlbumLogoRepository]. */
internal object TitleLogoAssetDecoder {
    private const val RASTER_TARGET_WIDTH = 1024
    private const val MAX_LOGO_BYTES = 5L * 1024 * 1024

    internal const val WIKIMEDIA_USER_AGENT =
        "VibraMusic/2.0 (https://github.com/progettarsi/vibra-music; contact@vibra.music) OkHttp/4.12"
    internal val WIKIMEDIA_HEADERS = mapOf("User-Agent" to WIKIMEDIA_USER_AGENT)

    private val binaryClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    suspend fun fetchAndDecodeWikimediaLogo(
        http: CanvasHttp,
        fileName: String,
    ): TitleLogo? {
        val encodedFile = URLEncoder.encode("File:$fileName", "UTF-8")
        val infoResp =
            http.get(
                url = "https://commons.wikimedia.org/w/api.php?action=query&titles=$encodedFile&prop=imageinfo&iiprop=url|size|mime&iiurlwidth=$RASTER_TARGET_WIDTH&format=json",
                headers = WIKIMEDIA_HEADERS,
            )
        if (!infoResp.isSuccessful) return null
        val asset = TitleLogoParser.parseWikimediaAsset(infoResp.body ?: return null) ?: return null
        return decodeWikimediaAsset(asset)
    }

    fun decodeRemotePngLogo(
        url: String,
        fallbackAspect: Float,
    ): TitleLogo? {
        val bytes = downloadBytes(url, userAgent = null) ?: return null
        val bmp = decodeRasterLogo(bytes, allowDarkMonochromeTint = true) ?: return null
        val aspect =
            if (bmp.height > 0) {
                (bmp.width.toFloat() / bmp.height).coerceIn(0.45f, 6f)
            } else {
                fallbackAspect.coerceIn(0.45f, 6f)
            }
        return TitleLogo(
            imageUrl = url,
            aspect = aspect,
            isSvg = false,
            bitmap = bmp.asImageBitmap(),
        )
    }

    private fun decodeWikimediaAsset(asset: WikimediaLogoAsset): TitleLogo? {
        if (asset.isSvg) {
            asset.originalUrl?.let { svgUrl ->
                val svgBytes = downloadBytes(svgUrl, userAgent = WIKIMEDIA_USER_AGENT)
                if (svgBytes != null) {
                    rasterizeSvgLogo(svgBytes.toString(Charsets.UTF_8), asset.aspect)?.let { bmp ->
                        return TitleLogo(
                            imageUrl = svgUrl,
                            aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.45f, 6f),
                            isSvg = true,
                            bitmap = bmp.asImageBitmap(),
                        )
                    }
                }
            }
            asset.thumbUrl?.let { pngUrl ->
                val pngBytes = downloadBytes(pngUrl, userAgent = WIKIMEDIA_USER_AGENT)
                if (pngBytes != null) {
                    decodeRasterLogo(pngBytes, allowDarkMonochromeTint = true)?.let { bmp ->
                        return TitleLogo(
                            imageUrl = pngUrl,
                            aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.45f, 6f),
                            isSvg = true,
                            bitmap = bmp.asImageBitmap(),
                        )
                    }
                }
            }
            return null
        }

        val rasterUrl = asset.thumbUrl ?: asset.originalUrl ?: return null
        val bytes = downloadBytes(rasterUrl, userAgent = WIKIMEDIA_USER_AGENT) ?: return null
        val bmp = decodeRasterLogo(bytes, allowDarkMonochromeTint = true) ?: return null
        return TitleLogo(
            imageUrl = rasterUrl,
            aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.45f, 6f),
            isSvg = false,
            bitmap = bmp.asImageBitmap(),
        )
    }

    private fun downloadBytes(
        url: String,
        userAgent: String?,
    ): ByteArray? =
        runCatching {
            val builder =
                Request.Builder()
                    .url(url)
                    .header("Accept", "*/*")
            if (userAgent != null) {
                builder.header("User-Agent", userAgent)
            }
            binaryClient.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body
                if (body.contentLength() > MAX_LOGO_BYTES) throw IOException("Logo asset too large")
                body.bytes()
            }
        }.getOrNull()

    private fun rasterizeSvgLogo(
        svgXml: String,
        fallbackAspect: Float,
    ): Bitmap? =
        runCatching {
            val svg = SVG.getFromString(svgXml)
            val viewBox = svg.documentViewBox
            val rawW =
                when {
                    viewBox != null && viewBox.width() > 0f -> viewBox.width()
                    svg.documentWidth > 0f -> svg.documentWidth
                    else -> RASTER_TARGET_WIDTH.toFloat()
                }
            val rawH =
                when {
                    viewBox != null && viewBox.height() > 0f -> viewBox.height()
                    svg.documentHeight > 0f -> svg.documentHeight
                    else -> rawW / fallbackAspect.coerceIn(0.45f, 6f)
                }
            val aspect = (rawW / rawH.coerceAtLeast(1f)).coerceIn(0.35f, 6f)
            val outW = RASTER_TARGET_WIDTH
            val outH = (outW / aspect).roundToInt().coerceIn(120, RASTER_TARGET_WIDTH)

            if (viewBox == null) {
                svg.setDocumentViewBox(0f, 0f, rawW, rawH)
            }
            svg.setDocumentWidth(outW.toFloat())
            svg.setDocumentHeight(outH.toFloat())

            val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            svg.renderToCanvas(canvas)

            val processed = TitleLogoProcessor.processBitmap(bitmap, allowDarkMonochromeTint = true)
            if (processed !== bitmap) bitmap.recycle()
            processed
        }.getOrNull()

    private fun decodeRasterLogo(
        bytes: ByteArray,
        allowDarkMonochromeTint: Boolean,
    ): Bitmap? =
        runCatching {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val processed = TitleLogoProcessor.processBitmap(decoded, allowDarkMonochromeTint = allowDarkMonochromeTint)
            if (processed !== decoded) decoded.recycle()
            processed
        }.getOrNull()
}

/**
 * In-memory LRU repository resolving verified artist title logos:
 *  1. Official Apple Music transparent `artistLogo` PNG (when present in [AppleArtistArt]).
 *  2. Verified Wikidata `P154` (`logo image`) + Wikimedia Commons SVG/PNG fallback.
 */
class ArtistLogoRepository(
    private val http: CanvasHttp = OkHttpCanvasHttp,
) {
    private class Entry(
        val logo: TitleLogo?,
        val usedAppleLogo: Boolean,
    )

    private val cache =
        object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
                size > CACHE_SIZE
        }

    fun cached(
        browseId: String,
        artistName: String,
    ): TitleLogo? {
        val key = cacheKey(browseId, artistName) ?: return null
        return synchronized(cache) { cache[key] }?.logo
    }

    suspend fun logoFor(
        browseId: String,
        artistName: String,
        appleLogoUrl: String? = null,
        appleLogoAspect: Float = 2.5f,
        youtubeChannelIds: Set<String> = emptySet(),
        appleArtistId: Long? = null,
    ): TitleLogo? {
        val key = cacheKey(browseId, artistName) ?: return null
        val existing = synchronized(cache) { cache[key] }
        if (existing != null) {
            val canUpgradeToApple = !appleLogoUrl.isNullOrBlank() && !existing.usedAppleLogo
            if (!canUpgradeToApple && existing.logo != null) return existing.logo
            if (!canUpgradeToApple && appleArtistId == null) return existing.logo
        }

        val settled =
            withContext(Dispatchers.IO) {
                try {
                    lookup(
                        artistName = artistName,
                        appleLogoUrl = appleLogoUrl,
                        appleLogoAspect = appleLogoAspect,
                        youtubeChannelIds = youtubeChannelIds,
                        appleArtistId = appleArtistId,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            } ?: return existing?.logo

        synchronized(cache) { cache[key] = settled }
        return settled.logo
    }

    private suspend fun lookup(
        artistName: String,
        appleLogoUrl: String?,
        appleLogoAspect: Float,
        youtubeChannelIds: Set<String>,
        appleArtistId: Long?,
    ): Entry? {
        // Primary: Apple Music's curated transparent artist wordmark PNG
        if (!appleLogoUrl.isNullOrBlank()) {
            TitleLogoAssetDecoder.decodeRemotePngLogo(appleLogoUrl, appleLogoAspect)?.let { appleLogo ->
                return Entry(logo = appleLogo, usedAppleLogo = true)
            }
        }

        // Fallback: Wikidata P154 (logo image) + Wikimedia Commons
        val encodedName = URLEncoder.encode(artistName, "UTF-8")
        val searchResp =
            http.get(
                url = "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$encodedName&language=en&format=json&limit=6",
                headers = TitleLogoAssetDecoder.WIKIMEDIA_HEADERS,
            )
        if (!searchResp.isSuccessful) return null
        val ids = TitleLogoParser.parseSearchIds(searchResp.body ?: return null)
        if (ids.isEmpty()) return Entry(logo = null, usedAppleLogo = false)

        val idsParam = ids.joinToString("|")
        val entitiesResp =
            http.get(
                url = "https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$idsParam&props=claims|labels|aliases&languages=en&format=json",
                headers = TitleLogoAssetDecoder.WIKIMEDIA_HEADERS,
            )
        if (!entitiesResp.isSuccessful) return null
        val fileName =
            TitleLogoParser.pickVerifiedArtistLogoFile(
                entitiesBody = entitiesResp.body ?: return null,
                candidateIds = ids,
                artistName = artistName,
                youtubeChannelIds = youtubeChannelIds,
                appleArtistId = appleArtistId,
            ) ?: return Entry(logo = null, usedAppleLogo = false)

        val decoded = TitleLogoAssetDecoder.fetchAndDecodeWikimediaLogo(http, fileName)
        return Entry(logo = decoded, usedAppleLogo = false)
    }

    private fun cacheKey(
        browseId: String,
        artistName: String,
    ): String? {
        val norm = AppleArtistArtParser.matchKey(artistName)
        if (norm.isEmpty()) return null
        return "$browseId\n$norm"
    }

    companion object {
        private const val CACHE_SIZE = 64

        val shared: ArtistLogoRepository by lazy { ArtistLogoRepository() }
    }
}

/**
 * In-memory LRU repository resolving verified album title logos via Wikidata `P154`
 * (`logo image`) and Wikimedia Commons, strictly verified by music release type (`P31`)
 * and artist/performer match (`descriptions` / `P175`).
 */
class AlbumLogoRepository(
    private val http: CanvasHttp = OkHttpCanvasHttp,
) {
    private class Entry(val logo: TitleLogo?)

    private val cache =
        object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
                size > CACHE_SIZE
        }

    fun cached(
        albumId: String,
        albumTitle: String,
    ): TitleLogo? {
        val key = cacheKey(albumId, albumTitle) ?: return null
        return synchronized(cache) { cache[key] }?.logo
    }

    suspend fun logoFor(
        albumId: String,
        albumTitle: String,
        artistName: String,
    ): TitleLogo? {
        val key = cacheKey(albumId, albumTitle) ?: return null
        synchronized(cache) { cache[key] }?.let { return it.logo }

        val settled =
            withContext(Dispatchers.IO) {
                try {
                    lookup(albumTitle = albumTitle, artistName = artistName)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            } ?: return null

        synchronized(cache) { cache[key] = settled }
        return settled.logo
    }

    private suspend fun lookup(
        albumTitle: String,
        artistName: String,
    ): Entry? {
        val cleanTitle = TitleLogoParser.cleanAlbumSearchTitle(albumTitle)
        if (cleanTitle.isBlank() || artistName.isBlank()) return Entry(null)

        val primaryArtist = TitleLogoParser.primaryArtist(artistName)

        // Pass 1: search by clean album title
        val pass1 = searchAndVerifyAlbumFile(query = cleanTitle, limit = 8, albumTitle = albumTitle, artistName = artistName)
            ?: return null
        val fileName =
            pass1.fileName
                ?: if (primaryArtist.isNotBlank()) {
                    // Pass 2: disambiguate common album titles ("Red", "1989", "21", "Views") with artist name
                    searchAndVerifyAlbumFile(
                        query = "$cleanTitle $primaryArtist",
                        limit = 6,
                        albumTitle = albumTitle,
                        artistName = artistName,
                    )?.fileName
                } else {
                    null
                }
                ?: return Entry(null)

        val decoded = TitleLogoAssetDecoder.fetchAndDecodeWikimediaLogo(http, fileName)
        return Entry(decoded)
    }

    private data class SearchOutcome(val fileName: String?)

    private suspend fun searchAndVerifyAlbumFile(
        query: String,
        limit: Int,
        albumTitle: String,
        artistName: String,
    ): SearchOutcome? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val searchResp =
            http.get(
                url = "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$encoded&language=en&format=json&limit=$limit",
                headers = TitleLogoAssetDecoder.WIKIMEDIA_HEADERS,
            )
        if (!searchResp.isSuccessful) return null
        val ids = TitleLogoParser.parseSearchIds(searchResp.body ?: return null)
        if (ids.isEmpty()) return SearchOutcome(null)

        val idsParam = ids.joinToString("|")
        val entitiesResp =
            http.get(
                url = "https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$idsParam&props=claims|labels|aliases|descriptions&languages=en&format=json",
                headers = TitleLogoAssetDecoder.WIKIMEDIA_HEADERS,
            )
        if (!entitiesResp.isSuccessful) return null
        val result =
            TitleLogoParser.findAlbumLogoCandidates(
                entitiesBody = entitiesResp.body ?: return null,
                candidateIds = ids,
                albumTitle = albumTitle,
                artistName = artistName,
            )
        if (result.verifiedFileName != null) return SearchOutcome(result.verifiedFileName)
        if (result.pendingPerformers.isEmpty()) return SearchOutcome(null)

        val performerIds = result.pendingPerformers.flatMap { it.performerIds }.distinct().take(12)
        if (performerIds.isEmpty()) return SearchOutcome(null)
        val perfResp =
            http.get(
                url = "https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${performerIds.joinToString("|")}&props=labels|aliases&languages=en&format=json",
                headers = TitleLogoAssetDecoder.WIKIMEDIA_HEADERS,
            )
        if (!perfResp.isSuccessful) return null
        val matched =
            TitleLogoParser.pickByPerformerLabels(
                performerEntitiesBody = perfResp.body ?: return null,
                candidates = result.pendingPerformers,
                artistName = artistName,
            )
        return SearchOutcome(matched)
    }

    private fun cacheKey(
        albumId: String,
        albumTitle: String,
    ): String? {
        val norm = TitleLogoParser.albumMatchKey(albumTitle)
        if (norm.isEmpty()) return null
        return "$albumId\n$norm"
    }

    companion object {
        private const val CACHE_SIZE = 64

        val shared: AlbumLogoRepository by lazy { AlbumLogoRepository() }
    }
}
