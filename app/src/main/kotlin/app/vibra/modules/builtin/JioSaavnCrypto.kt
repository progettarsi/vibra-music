/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.builtin

import app.vibra.modules.security.ModuleUrlGuard
import app.vibra.modules.security.SecretGuard
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Pure JVM cryptographic, URL normalization, HTML decoding, and Unicode title helpers
 * for the built-in JioSaavn module.
 */
object JioSaavnCrypto {

    private val DES_KEY_BYTES = "38346591".toByteArray(Charsets.UTF_8)
    private const val DES_TRANSFORMATION = "DES/ECB/PKCS5Padding"

    private val httpPrefixRegex = Regex("^http://", RegexOption.IGNORE_CASE)
    private val bitrateSuffixRegex = Regex("_(12|48|96|160|320)(?:_p)?(?=\\.(?:mp4|m4a)$)", RegexOption.IGNORE_CASE)
    private val artworkSizeRegex = Regex("([-_])(?:50x50|150x150)(?=\\.[a-zA-Z0-9]+$)", RegexOption.IGNORE_CASE)
    private val htmlEntityRegex = Regex("&(?:#[xX]([0-9a-fA-F]+)|#([0-9]+)|([a-zA-Z]+));")
    private val soundtrackParenRegex = Regex("\\s*\\(\\s*from\\s+[^)]+\\)", RegexOption.IGNORE_CASE)
    private val soundtrackBracketRegex = Regex("\\s*\\[\\s*from\\s+[^]]+]", RegexOption.IGNORE_CASE)
    private val multiSpaceRegex = Regex("\\s+")
    private val unicodeTokenRegex = Regex("[\\p{L}\\p{M}\\p{N}]+")

    /**
     * Decrypts a JioSaavn `encrypted_media_url` (Base64 DES-ECB with static key `38346591`).
     * Instantiates a fresh [Cipher] per call for thread safety and validates the resulting URL.
     */
    fun decryptMediaUrl(encryptedBase64: String): String? {
        val cleaned = encryptedBase64.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        val cipherBytes = runCatching { Base64.getDecoder().decode(cleaned) }.getOrNull() ?: return null
        if (cipherBytes.isEmpty() || cipherBytes.size % 8 != 0) return null

        val plain = runCatching {
            val cipher = Cipher.getInstance(DES_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(DES_KEY_BYTES, "DES"))
            cipher.doFinal(cipherBytes).toString(Charsets.UTF_8).trim()
        }.getOrNull() ?: return null

        if (plain.isEmpty()) return null
        val httpsUrl = plain.replaceFirst(httpPrefixRegex, "https://")
        if (!ModuleUrlGuard.isSafeRemoteUrl(httpsUrl) || SecretGuard.containsSecret(httpsUrl)) {
            return null
        }
        return httpsUrl
    }

    /** Returns true if [url] points to JioSaavn's 30-second preview CDN (`preview.*`). */
    fun isPreviewHost(url: String): Boolean =
        url.toHttpUrlOrNull()?.host?.startsWith("preview.", ignoreCase = true) == true

    /** Extracts the bitrate in kbps encoded in the last path segment (e.g. `_320.mp4`), if present. */
    fun extractBitrateKbps(url: String): Int? {
        val last = url.toHttpUrlOrNull()?.encodedPathSegments?.lastOrNull() ?: return null
        return bitrateSuffixRegex.find(last)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    /**
     * Rewrites the bitrate suffix strictly on the last path segment (preserving host and query),
     * skipping `preview.*` hosts whose 30 s clips return HTTP 404 on bitrate rewrites.
     */
    fun applyBitrate(url: String, targetBitrateKbps: Int): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        if (parsed.host.startsWith("preview.", ignoreCase = true)) return url
        val segments = parsed.encodedPathSegments
        val last = segments.lastOrNull()?.takeIf { it.isNotEmpty() } ?: return url
        val rewrittenLast = bitrateSuffixRegex.replace(last, "_$targetBitrateKbps")
        if (rewrittenLast == last) return url

        val rebuilt = parsed.newBuilder()
            .setEncodedPathSegment(segments.lastIndex, rewrittenLast)
            .build()
            .toString()
        return if (ModuleUrlGuard.isSafeRemoteUrl(rebuilt)) rebuilt else url
    }

    /** Upgrades standard 50x50 / 150x150 JioSaavn thumbnails strictly on the last path segment to 500x500 HTTPS URLs. */
    fun upgradeArtworkUrl(url: String?): String? {
        val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val httpsUrl = raw.replaceFirst(httpPrefixRegex, "https://")
        val parsed = httpsUrl.toHttpUrlOrNull() ?: return null
        val segments = parsed.encodedPathSegments
        val last = segments.lastOrNull()
        val upgraded = if (!last.isNullOrEmpty()) {
            val rewrittenLast = artworkSizeRegex.replace(last) { "${it.groupValues[1]}500x500" }
            if (rewrittenLast != last) {
                parsed.newBuilder().setEncodedPathSegment(segments.lastIndex, rewrittenLast).build().toString()
            } else {
                httpsUrl
            }
        } else {
            httpsUrl
        }
        return upgraded.takeIf { ModuleUrlGuard.isSafeRemoteUrl(it) && !SecretGuard.containsSecret(it) }
    }

    /**
     * Single-pass HTML entity decoder preventing double-decoding (e.g. `&amp;quot;` -> `&quot;`).
     * Rejects control characters and UTF-16 surrogate code points in numeric references.
     */
    fun unescapeHtml(raw: String): String {
        if ('&' !in raw) return raw
        return htmlEntityRegex.replace(raw) { match ->
            val hex = match.groupValues[1]
            val dec = match.groupValues[2]
            val named = match.groupValues[3]
            when {
                hex.isNotEmpty() -> decodeCodePoint(hex.toIntOrNull(16)) ?: match.value
                dec.isNotEmpty() -> decodeCodePoint(dec.toIntOrNull(10)) ?: match.value
                else -> when (named.lowercase(Locale.ROOT)) {
                    "quot" -> "\""
                    "apos" -> "'"
                    "amp" -> "&"
                    "lt" -> "<"
                    "gt" -> ">"
                    "nbsp" -> " "
                    else -> match.value
                }
            }
        }
    }

    /** Strips soundtrack qualifiers such as `(From "Brahmastra")` for symmetric track matching. */
    fun stripSoundtrackSuffix(title: String): String =
        title
            .replace(soundtrackParenRegex, " ")
            .replace(soundtrackBracketRegex, " ")
            .replace(multiSpaceRegex, " ")
            .trim()

    /** Returns true if [text] contains any non-Latin alphabetic script (e.g. Devanagari, Tamil, Punjabi). */
    fun hasNonLatinLetters(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isLetter(cp)) {
                val script = Character.UnicodeScript.of(cp)
                if (script != Character.UnicodeScript.LATIN &&
                    script != Character.UnicodeScript.COMMON &&
                    script != Character.UnicodeScript.INHERITED
                ) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Tokenizes Unicode text keeping Indic combining marks/matras (`\p{M}`) attached to base letters.
     */
    fun unicodeTokens(text: String): List<String> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        return unicodeTokenRegex.findAll(normalized).map { it.value }.toList()
    }

    private fun decodeCodePoint(cp: Int?): String? {
        if (cp == null) return null
        if (!Character.isValidCodePoint(cp)) return null
        if (cp < 0x20 || cp in 0x7F..0x9F || cp in 0xD800..0xDFFF) return null
        return String(Character.toChars(cp))
    }
}
