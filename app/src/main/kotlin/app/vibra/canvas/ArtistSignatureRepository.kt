/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 *
 * Signature presentation and ink-extraction contract inspired by BitChord's ArtistSignatures.kt
 * (github.com/kushagrasinghx/BitChord, GPL-3.0), backed directly by zero-config Wikidata P109 +
 * Wikimedia Commons with strict music-entity identity verification and direct AndroidSVG / raster
 * decoding using a Wikimedia-compliant User-Agent (eliminating Coil 403 rejections).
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
 * A verified handwritten artist signature already rasterized in pure white ink on transparency
 * with transparent outer margins trimmed for pixel-accurate hero placement.
 */
@Immutable
data class ArtistSignature(
    val imageUrl: String,
    val aspect: Float,
    val isSvg: Boolean,
    val isRasterScan: Boolean,
    val bitmap: ImageBitmap? = null,
)

/** Parsed Wikimedia Commons file descriptor prior to byte download. */
internal data class WikimediaSignatureAsset(
    val originalUrl: String?,
    val thumbUrl: String?,
    val aspect: Float,
    val isSvg: Boolean,
)

/**
 * Pure Kotlin Wikidata P109 and Wikimedia Commons `imageinfo` parsing helpers.
 */
object ArtistSignatureParser {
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

    /** Extracts candidate Q-ids from `wbsearchentities` JSON response. */
    fun parseSearchIds(body: String): List<String> {
        val search =
            runCatching { json.parseToJsonElement(body).jsonObject["search"]?.jsonArray }
                .getOrNull() ?: return emptyList()
        return search.mapNotNull { (it as? JsonObject)?.str("id")?.takeIf { id -> id.startsWith("Q") } }
    }

    /**
     * Picks the best verified musician's `P109` (signature) Wikimedia Commons filename from a
     * `wbgetentities` JSON response.
     *
     * Priority:
     *  1. Exact YouTube channel ID (`P2397`) or Apple Music artist ID (`P2850`) match.
     *  2. Exact normalized label/alias match on an entity carrying at least one music database ID.
     */
    fun pickVerifiedSignatureFile(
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
            val signatureFile = firstStringClaim(claims, "P109") ?: continue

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
                bestFile = signatureFile
                if (bestTier == 3) break
            }
        }
        return bestFile
    }

    /** Parses Wikimedia Commons `action=query&prop=imageinfo` JSON into a downloadable descriptor. */
    internal fun parseWikimediaAsset(body: String): WikimediaSignatureAsset? {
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
            val aspect = if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.4f, 6f) else 2.4f

            return WikimediaSignatureAsset(
                originalUrl = originalUrl,
                thumbUrl = thumbUrl,
                aspect = aspect,
                isSvg = isSvg,
            )
        }
        return null
    }

    /** Convenience wrapper for tests inspecting parsed metadata without decoding bitmaps. */
    fun parseWikimediaImageInfo(body: String): ArtistSignature? {
        val asset = parseWikimediaAsset(body) ?: return null
        val chosenUrl =
            if (asset.isSvg) {
                asset.originalUrl ?: asset.thumbUrl ?: return null
            } else {
                asset.thumbUrl ?: asset.originalUrl ?: return null
            }
        return ArtistSignature(
            imageUrl = chosenUrl,
            aspect = asset.aspect,
            isSvg = asset.isSvg,
            isRasterScan = !asset.isSvg,
            bitmap = null,
        )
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

    private fun firstStringClaim(
        claims: JsonObject,
        property: String,
    ): String? = allStringClaims(claims, property).firstOrNull()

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

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
}

/**
 * In-memory LRU repository resolving verified handwritten artist signatures via Wikidata `P109`
 * and Wikimedia Commons, downloading and decoding SVG / PNG assets directly with a Wikimedia-compliant
 * User-Agent so signatures render reliably without Coil 403 rejections.
 */
class ArtistSignatureRepository(
    private val http: CanvasHttp = OkHttpCanvasHttp,
) {
    private class Entry(val signature: ArtistSignature?)

    private val cache =
        object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
                size > CACHE_SIZE
        }

    private val binaryClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun cached(
        browseId: String,
        artistName: String,
    ): ArtistSignature? {
        val key = cacheKey(browseId, artistName) ?: return null
        return synchronized(cache) { cache[key] }?.signature
    }

    suspend fun signatureFor(
        browseId: String,
        artistName: String,
        youtubeChannelIds: Set<String> = emptySet(),
        appleArtistId: Long? = null,
    ): ArtistSignature? {
        val key = cacheKey(browseId, artistName) ?: return null
        synchronized(cache) { cache[key] }?.let { return it.signature }

        val settled =
            withContext(Dispatchers.IO) {
                try {
                    lookup(artistName, youtubeChannelIds, appleArtistId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            } ?: return null

        synchronized(cache) { cache[key] = settled }
        return settled.signature
    }

    private suspend fun lookup(
        artistName: String,
        youtubeChannelIds: Set<String>,
        appleArtistId: Long?,
    ): Entry? {
        val encodedName = URLEncoder.encode(artistName, "UTF-8")
        val searchResp =
            http.get(
                url = "https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$encodedName&language=en&format=json&limit=6",
                headers = WIKIMEDIA_HEADERS,
            )
        if (!searchResp.isSuccessful) return null
        val ids = ArtistSignatureParser.parseSearchIds(searchResp.body ?: return null)
        if (ids.isEmpty()) return Entry(null)

        val idsParam = ids.joinToString("|")
        val entitiesResp =
            http.get(
                url = "https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$idsParam&props=claims|labels|aliases&languages=en&format=json",
                headers = WIKIMEDIA_HEADERS,
            )
        if (!entitiesResp.isSuccessful) return null
        val fileName =
            ArtistSignatureParser.pickVerifiedSignatureFile(
                entitiesBody = entitiesResp.body ?: return null,
                candidateIds = ids,
                artistName = artistName,
                youtubeChannelIds = youtubeChannelIds,
                appleArtistId = appleArtistId,
            ) ?: return Entry(null)

        val encodedFile = URLEncoder.encode("File:$fileName", "UTF-8")
        val infoResp =
            http.get(
                url = "https://commons.wikimedia.org/w/api.php?action=query&titles=$encodedFile&prop=imageinfo&iiprop=url|size|mime&iiurlwidth=$RASTER_TARGET_WIDTH&format=json",
                headers = WIKIMEDIA_HEADERS,
            )
        if (!infoResp.isSuccessful) return null
        val asset = ArtistSignatureParser.parseWikimediaAsset(infoResp.body ?: return null) ?: return Entry(null)

        val decoded = decodeSignatureAsset(asset) ?: return null
        return Entry(decoded)
    }

    private fun decodeSignatureAsset(asset: WikimediaSignatureAsset): ArtistSignature? {
        if (asset.isSvg) {
            // Primary path: download the tiny ~2 KB raw SVG and rasterize crisply with AndroidSVG
            asset.originalUrl?.let { svgUrl ->
                val svgBytes = downloadBytes(svgUrl)
                if (svgBytes != null) {
                    rasterizeSvgToWhiteBitmap(svgBytes.toString(Charsets.UTF_8), asset.aspect)?.let { bmp ->
                        return ArtistSignature(
                            imageUrl = svgUrl,
                            aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.4f, 6f),
                            isSvg = true,
                            isRasterScan = false,
                            bitmap = bmp.asImageBitmap(),
                        )
                    }
                }
            }
            // Fallback path: Wikimedia's pre-rasterized transparent PNG thumbnail
            asset.thumbUrl?.let { pngUrl ->
                val pngBytes = downloadBytes(pngUrl)
                if (pngBytes != null) {
                    decodeRasterToWhiteBitmap(pngBytes, tintDirect = true)?.let { bmp ->
                        return ArtistSignature(
                            imageUrl = pngUrl,
                            aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.4f, 6f),
                            isSvg = true,
                            isRasterScan = false,
                            bitmap = bmp.asImageBitmap(),
                        )
                    }
                }
            }
            return null
        }

        val rasterUrl = asset.thumbUrl ?: asset.originalUrl ?: return null
        val bytes = downloadBytes(rasterUrl) ?: return null
        val bmp = decodeRasterToWhiteBitmap(bytes, tintDirect = false) ?: return null
        return ArtistSignature(
            imageUrl = rasterUrl,
            aspect = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.4f, 6f),
            isSvg = false,
            isRasterScan = true,
            bitmap = bmp.asImageBitmap(),
        )
    }

    private fun downloadBytes(url: String): ByteArray? =
        runCatching {
            val request =
                Request.Builder()
                    .url(url)
                    .header("User-Agent", WIKIMEDIA_USER_AGENT)
                    .header("Accept", "*/*")
                    .build()
            binaryClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body
                if (body.contentLength() > MAX_SIGNATURE_BYTES) throw IOException("Signature asset too large")
                body.bytes()
            }
        }.getOrNull()

    private fun rasterizeSvgToWhiteBitmap(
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
                    else -> rawW / fallbackAspect.coerceIn(0.4f, 6f)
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

            val pixels = IntArray(outW * outH)
            bitmap.getPixels(pixels, 0, outW, 0, 0, outW, outH)
            SignatureInkProcessor.tintOpaqueToWhiteInPlace(pixels)
            bitmap.setPixels(pixels, 0, outW, 0, 0, outW, outH)
            SignatureInkProcessor.trimTransparentMargins(bitmap)
        }.getOrNull()

    private fun decodeRasterToWhiteBitmap(
        bytes: ByteArray,
        tintDirect: Boolean,
    ): Bitmap? =
        runCatching {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            val working =
                if (decoded.config == Bitmap.Config.ARGB_8888 && decoded.isMutable) {
                    decoded
                } else {
                    decoded.copy(Bitmap.Config.ARGB_8888, true).also { decoded.recycle() }
                }
            val w = working.width
            val h = working.height
            val pixels = IntArray(w * h)
            working.getPixels(pixels, 0, w, 0, 0, w, h)
            if (tintDirect) {
                SignatureInkProcessor.tintOpaqueToWhiteInPlace(pixels)
            } else {
                val converted = SignatureInkProcessor.transformPixelsInPlace(pixels)
                if (!converted) {
                    working.recycle()
                    return null
                }
            }
            working.setPixels(pixels, 0, w, 0, 0, w, h)
            val trimmed = SignatureInkProcessor.trimTransparentMargins(working)
            if (trimmed !== working) working.recycle()
            trimmed
        }.getOrNull()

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
        private const val RASTER_TARGET_WIDTH = 1024
        private const val MAX_SIGNATURE_BYTES = 4L * 1024 * 1024
        internal const val WIKIMEDIA_USER_AGENT =
            "VibraMusic/2.0 (https://github.com/progettarsi/vibra-music; contact@vibra.music) OkHttp/4.12"
        private val WIKIMEDIA_HEADERS = mapOf("User-Agent" to WIKIMEDIA_USER_AGENT)

        val shared: ArtistSignatureRepository by lazy { ArtistSignatureRepository() }
    }
}
