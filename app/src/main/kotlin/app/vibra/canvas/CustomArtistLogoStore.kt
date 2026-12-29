/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.asImageBitmap
import com.caverock.androidsvg.SVG
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Local device-only storage for user-imported artist logos / signatures.
 *
 * Imported images (PNG, WebP, JPG, SVG) are processed into trimmed transparent PNGs (when
 * applicable, preserving opaque user images as a fallback), persisted under
 * `filesDir/custom_artist_logos/<sha256>.png`, and kept in an in-memory LRU cache for instant
 * hero display across app restarts.
 */
@Singleton
class CustomArtistLogoStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val logosDir: File = File(context.filesDir, DIRECTORY_NAME)
        private val revision = AtomicLong(0L)

        private val cache =
            object : LinkedHashMap<String, TitleLogo>(CACHE_SIZE, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TitleLogo>): Boolean =
                    size > CACHE_SIZE
            }

        fun cached(artistId: String): TitleLogo? {
            val key = artistKey(artistId) ?: return null
            return synchronized(cache) { cache[key] }
        }

        suspend fun load(artistId: String): TitleLogo? {
            val key = artistKey(artistId) ?: return null
            synchronized(cache) { cache[key] }?.let { return it }

            val loaded =
                withContext(Dispatchers.IO) {
                    val file = logoFile(logosDir, key)
                    if (!file.isFile) return@withContext null
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@withContext null
                    if (bmp.width <= 0 || bmp.height <= 0) {
                        bmp.recycle()
                        return@withContext null
                    }
                    TitleLogo(
                        imageUrl = "${file.toURI()}?v=${file.lastModified()}",
                        aspect = computeAspect(bmp.width, bmp.height),
                        isSvg = false,
                        bitmap = bmp.asImageBitmap(),
                    )
                } ?: return null

            synchronized(cache) { cache[key] = loaded }
            return loaded
        }

        suspend fun saveFromUri(
            artistId: String,
            uri: Uri,
        ): TitleLogo? =
            withContext(Dispatchers.IO) {
                val key = artistKey(artistId) ?: return@withContext null
                val rawBytes = readBoundedBytes(uri) ?: return@withContext null
                val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.ROOT)
                val isSvg =
                    mime == "image/svg+xml" ||
                        uri.toString().lowercase(Locale.ROOT).endsWith(".svg") ||
                        looksLikeSvg(rawBytes)

                val prepared =
                    if (isSvg) {
                        decodeSvg(rawBytes)
                    } else {
                        decodeRaster(rawBytes)
                    } ?: return@withContext null

                if (!logosDir.exists() && !logosDir.mkdirs()) {
                    prepared.recycle()
                    return@withContext null
                }

                val targetFile = logoFile(logosDir, key)
                val tempFile = File(logosDir, "$key.tmp")
                val written =
                    runCatching {
                        FileOutputStream(tempFile).use { out ->
                            if (!prepared.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                                throw IOException("Failed to encode custom artist logo PNG")
                            }
                            out.fd.sync()
                        }
                        if (targetFile.exists() && !targetFile.delete()) {
                            // Fall through to renameTo which may overwrite on POSIX
                        }
                        if (!tempFile.renameTo(targetFile)) {
                            tempFile.copyTo(targetFile, overwrite = true)
                            tempFile.delete()
                        }
                    }.isSuccess

                if (!written) {
                    tempFile.delete()
                    prepared.recycle()
                    return@withContext null
                }

                val logo =
                    TitleLogo(
                        imageUrl = "${targetFile.toURI()}?v=${revision.incrementAndGet()}",
                        aspect = computeAspect(prepared.width, prepared.height),
                        isSvg = false,
                        bitmap = prepared.asImageBitmap(),
                    )
                synchronized(cache) { cache[key] = logo }
                logo
            }

        suspend fun remove(artistId: String): Boolean =
            withContext(Dispatchers.IO) {
                val key = artistKey(artistId) ?: return@withContext false
                synchronized(cache) { cache.remove(key) }
                val file = logoFile(logosDir, key)
                !file.exists() || file.delete()
            }

        private fun readBoundedBytes(uri: Uri): ByteArray? =
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        total += read
                        if (total > MAX_IMPORT_BYTES) return null
                        buffer.write(chunk, 0, read)
                    }
                    buffer.toByteArray().takeIf { it.isNotEmpty() }
                }
            }.getOrNull()

        private fun decodeSvg(bytes: ByteArray): Bitmap? =
            runCatching {
                val svg = SVG.getFromString(bytes.toString(Charsets.UTF_8))
                val viewBox = svg.documentViewBox
                val rawW =
                    when {
                        viewBox != null && viewBox.width() > 0f -> viewBox.width()
                        svg.documentWidth > 0f -> svg.documentWidth
                        else -> TARGET_MAX_DIM.toFloat()
                    }
                val rawH =
                    when {
                        viewBox != null && viewBox.height() > 0f -> viewBox.height()
                        svg.documentHeight > 0f -> svg.documentHeight
                        else -> rawW / 2.5f
                    }
                val aspect = (rawW / rawH.coerceAtLeast(1f)).coerceIn(0.35f, 6f)
                val outW = TARGET_MAX_DIM
                val outH = (outW / aspect).roundToInt().coerceIn(120, TARGET_MAX_DIM)

                if (viewBox == null) {
                    svg.setDocumentViewBox(0f, 0f, rawW, rawH)
                }
                svg.setDocumentWidth(outW.toFloat())
                svg.setDocumentHeight(outH.toFloat())

                val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                svg.renderToCanvas(Canvas(bitmap))
                val processed = TitleLogoProcessor.processBitmap(bitmap, allowDarkMonochromeTint = true)
                if (processed != null) {
                    if (processed !== bitmap) bitmap.recycle()
                    processed
                } else {
                    bitmap
                }
            }.getOrNull()

        private fun decodeRaster(bytes: ByteArray): Bitmap? =
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

                val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, TARGET_MAX_DIM * 2)
                val decodeOpts =
                    BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
                val oriented = applyExifOrientation(decoded, bytes)
                val scaled = downscaleIfNeeded(oriented, TARGET_MAX_DIM)

                val processed = TitleLogoProcessor.processBitmap(scaled, allowDarkMonochromeTint = true)
                if (processed != null) {
                    if (processed !== scaled) scaled.recycle()
                    processed
                } else {
                    // User intentionally picked an image with a non-uniform opaque background:
                    // preserve it instead of rejecting like automated Wikimedia logos.
                    scaled
                }
            }.getOrNull()

        private fun applyExifOrientation(
            bitmap: Bitmap,
            bytes: ByteArray,
        ): Bitmap {
            val orientation =
                runCatching {
                    ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val matrix =
                Matrix().apply {
                    when (orientation) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                        ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                        ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                        ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                        ExifInterface.ORIENTATION_TRANSPOSE -> {
                            postRotate(90f)
                            postScale(-1f, 1f)
                        }
                        ExifInterface.ORIENTATION_TRANSVERSE -> {
                            postRotate(270f)
                            postScale(-1f, 1f)
                        }
                        else -> return bitmap
                    }
                }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            return rotated
        }

        private fun downscaleIfNeeded(
            bitmap: Bitmap,
            maxDim: Int,
        ): Bitmap {
            val longest = max(bitmap.width, bitmap.height)
            if (longest <= maxDim) return bitmap
            val scale = maxDim.toFloat() / longest.toFloat()
            val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
            if (scaled !== bitmap) bitmap.recycle()
            return scaled
        }

        companion object {
            private const val DIRECTORY_NAME = "custom_artist_logos"
            private const val CACHE_SIZE = 32
            private const val TARGET_MAX_DIM = 1024
            private const val MAX_IMPORT_BYTES = 15L * 1024 * 1024

            internal fun artistKey(artistId: String): String? {
                val trimmed = artistId.trim()
                if (trimmed.isEmpty()) return null
                val digest = MessageDigest.getInstance("SHA-256").digest(trimmed.toByteArray(Charsets.UTF_8))
                return buildString(digest.size * 2) {
                    for (byte in digest) {
                        append(HEX_CHARS[(byte.toInt() ushr 4) and 0x0F])
                        append(HEX_CHARS[byte.toInt() and 0x0F])
                    }
                }
            }

            internal fun logoFile(
                directory: File,
                key: String,
            ): File = File(directory, "$key.png")

            internal fun computeInSampleSize(
                width: Int,
                height: Int,
                maxDim: Int,
            ): Int {
                if (width <= 0 || height <= 0 || maxDim <= 0) return 1
                var sample = 1
                while (max(width / sample, height / sample) > maxDim * 2) {
                    sample *= 2
                }
                return sample
            }

            internal fun computeAspect(
                width: Int,
                height: Int,
            ): Float = (width.toFloat() / height.coerceAtLeast(1)).coerceIn(0.45f, 6f)

            internal fun looksLikeSvg(bytes: ByteArray): Boolean {
                val head = bytes.copyOfRange(0, minOf(bytes.size, 512)).toString(Charsets.UTF_8).trimStart()
                return head.startsWith("<svg", ignoreCase = true) ||
                    (head.startsWith("<?xml", ignoreCase = true) && head.contains("<svg", ignoreCase = true))
            }

            private const val HEX_CHARS = "0123456789abcdef"
        }
    }
