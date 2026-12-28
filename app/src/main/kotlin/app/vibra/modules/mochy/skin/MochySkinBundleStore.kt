/*
 * Vibra (2026) — Sandboxed private asset bundle store for Mochy player skin ZIP archives.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy.skin

import android.content.Context
import android.net.Uri
import app.vibra.modules.mochy.MochyArchiveStream
import app.vibra.modules.mochy.MochyPlayerSkinParser
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Extracts, validates, stores, and cleans up Mochy player skin bundles (`manifest.json`, `.ttf`/`.otf`
 * fonts, `.png`/`.jpg`/`.webp` images, `.agsl`/`.sksl` shaders) inside app-private storage:
 * `filesDir/vibra_modules/skins/<safeModuleId>/`.
 *
 * Security invariants:
 * - Strict extension allowlist (never extracts `.apk`, `.dex`, `.so`, `.py`, `.sh`, `.jar`).
 * - Filters `__MACOSX/`, AppleDouble `._*` entries, and `.DS_Store`.
 * - Anti-path-traversal + post-canonicalization containment check on every write and read.
 * - Counts real bytes read from `ZipInputStream` (never trusting `ZipEntry.size`) against hard
 *   per-type and total bundle caps to prevent Zip bombs.
 * - Atomic directory swap with rollback on Android overwrite (`target -> old`, `staging -> target`).
 */
object MochySkinBundleStore {
    private val storeLock = Any()

    private val FONT_EXTENSIONS = setOf("ttf", "otf")
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")
    private val SHADER_EXTENSIONS = setOf("agsl", "sksl")

    data class ExtractedBundle(
        val bundleDir: File,
        val manifestFile: File,
        val extractedRelativePaths: Set<String>,
        val totalBytes: Long,
    )

    fun skinsRoot(context: Context): File =
        File(context.filesDir, "vibra_modules/skins")

    fun bundleDir(
        context: Context,
        moduleId: String,
    ): File = File(skinsRoot(context), safeSegment(moduleId))

    fun installFromZip(
        context: Context,
        moduleId: String,
        zipUri: Uri,
        zipRoot: String = "",
    ): ExtractedBundle? =
        context.contentResolver.openInputStream(zipUri)?.use { input ->
            installFromZipStream(
                skinsRootDir = skinsRoot(context),
                moduleId = moduleId,
                zipStream = input,
                zipRoot = zipRoot,
            )
        }

    fun installManifestOnly(
        context: Context,
        moduleId: String,
        manifestJson: String,
    ): ExtractedBundle? =
        installManifestOnly(
            skinsRootDir = skinsRoot(context),
            moduleId = moduleId,
            manifestJson = manifestJson,
        )

    /** Pure JVM-testable installation from a [ZipInputStream] into [skinsRootDir]. */
    internal fun installFromZipStream(
        skinsRootDir: File,
        moduleId: String,
        zipStream: InputStream,
        zipRoot: String = "",
    ): ExtractedBundle? =
        synchronized(storeLock) {
            val safeId = safeSegment(moduleId)
            skinsRootDir.mkdirs()
            val stamp = "${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}"
            val stagingDir = File(skinsRootDir, "staging_${safeId}_$stamp")
            val targetDir = File(skinsRootDir, safeId)
            val oldDir = File(skinsRootDir, "old_${safeId}_$stamp")

            try {
                if (!stagingDir.mkdirs()) return null
                val extracted = extractZipIntoDir(zipStream, stagingDir, zipRoot) ?: return null
                if (!swapIntoTarget(stagingDir, targetDir, oldDir)) {
                    stagingDir.deleteRecursively()
                    return null
                }
                val finalManifest = File(targetDir, "manifest.json")
                if (!finalManifest.isFile) return null
                ExtractedBundle(
                    bundleDir = targetDir,
                    manifestFile = finalManifest,
                    extractedRelativePaths = extracted.first,
                    totalBytes = extracted.second,
                )
            } catch (_: Throwable) {
                null
            } finally {
                if (stagingDir.exists()) stagingDir.deleteRecursively()
                if (oldDir.exists()) oldDir.deleteRecursively()
            }
        }

    /** Pure JVM-testable installation of a JSON-only skin (e.g. HTTP manifest without ZIP). */
    internal fun installManifestOnly(
        skinsRootDir: File,
        moduleId: String,
        manifestJson: String,
    ): ExtractedBundle? =
        synchronized(storeLock) {
            val bytes = manifestJson.toByteArray(Charsets.UTF_8)
            if (bytes.size > MochySkinLimits.MAX_MANIFEST_BYTES) return null
            val safeId = safeSegment(moduleId)
            skinsRootDir.mkdirs()
            val stamp = "${System.currentTimeMillis()}_${System.nanoTime() and 0xFFFF}"
            val stagingDir = File(skinsRootDir, "staging_${safeId}_$stamp")
            val targetDir = File(skinsRootDir, safeId)
            val oldDir = File(skinsRootDir, "old_${safeId}_$stamp")

            try {
                if (!stagingDir.mkdirs()) return null
                val manifest = File(stagingDir, "manifest.json")
                manifest.writeBytes(bytes)
                if (!swapIntoTarget(stagingDir, targetDir, oldDir)) {
                    stagingDir.deleteRecursively()
                    return null
                }
                ExtractedBundle(
                    bundleDir = targetDir,
                    manifestFile = File(targetDir, "manifest.json"),
                    extractedRelativePaths = setOf("manifest.json"),
                    totalBytes = bytes.size.toLong(),
                )
            } catch (_: Throwable) {
                null
            } finally {
                if (stagingDir.exists()) stagingDir.deleteRecursively()
                if (oldDir.exists()) oldDir.deleteRecursively()
            }
        }

    fun loadManifestJson(
        context: Context,
        moduleId: String,
    ): String? = loadManifestJson(skinsRoot(context), moduleId)

    internal fun loadManifestJson(
        skinsRootDir: File,
        moduleId: String,
    ): String? {
        val dir = File(skinsRootDir, safeSegment(moduleId))
        val file = resolveAssetFile(dir, "manifest.json") ?: return null
        if (!file.isFile || file.length() > MochySkinLimits.MAX_MANIFEST_BYTES) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    /**
     * Resolves a manifest-relative asset path (e.g. `fonts/Regular.ttf`, `shaders/dots-bg.agsl`)
     * strictly inside [bundleDir] with canonical path containment re-verification.
     */
    fun resolveAssetFile(
        bundleDir: File,
        relativePath: String,
    ): File? {
        val clean = MochySkinDslParser.sanitizeRelativeAssetPath(relativePath) ?: return null
        val rootCanonical = runCatching { bundleDir.canonicalFile }.getOrNull() ?: return null
        val candidate = runCatching { File(rootCanonical, clean).canonicalFile }.getOrNull() ?: return null
        val prefix = rootCanonical.path + File.separator
        if (!candidate.path.startsWith(prefix)) return null
        return candidate.takeIf { it.isFile }
    }

    fun deleteBundle(
        context: Context,
        moduleId: String,
    ) = deleteBundle(skinsRoot(context), moduleId)

    internal fun deleteBundle(
        skinsRootDir: File,
        moduleId: String,
    ) = synchronized(storeLock) {
        File(skinsRootDir, safeSegment(moduleId)).deleteRecursively()
    }

    /** Removes stale skin bundle folders while ignoring active staging/rollback directories. */
    fun tidyBundles(
        context: Context,
        keepModuleIds: Set<String>,
    ) = tidyBundles(skinsRoot(context), keepModuleIds)

    internal fun tidyBundles(
        skinsRootDir: File,
        keepModuleIds: Set<String>,
    ) = synchronized(storeLock) {
        val keepDirs = keepModuleIds.mapTo(hashSetOf(), ::safeSegment)
        skinsRootDir.listFiles()?.forEach { child ->
            val name = child.name
            if (name.startsWith("staging_") || name.startsWith("old_")) return@forEach
            if (name !in keepDirs) {
                child.deleteRecursively()
            }
        }
    }

    private const val MAX_TOTAL_SKIPPED_BYTES = 16L * 1024L * 1024L

    private fun extractZipIntoDir(
        rawStream: InputStream,
        stagingDir: File,
        zipRoot: String,
    ): Pair<Set<String>, Long>? {
        val canonicalRoot = stagingDir.canonicalFile
        val canonicalPrefix = canonicalRoot.path + File.separator
        val normalizedRoot = zipRoot.trimStart('/').let { if (it.isNotEmpty() && !it.endsWith('/')) "$it/" else it }
        val extracted = linkedSetOf<String>()
        var totalBytes = 0L
        var totalSkippedBytes = 0L
        var entryCount = 0
        val buffer = ByteArray(16 * 1024)

        fun drainSkippedEntry(zip: ZipInputStream): Boolean {
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) return true
                totalSkippedBytes += read
                if (totalSkippedBytes > MAX_TOTAL_SKIPPED_BYTES) return false
            }
        }

        ZipInputStream(MochyArchiveStream.unwrap(rawStream)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > MochySkinLimits.MAX_ZIP_ENTRIES) return null
                if (entry.isDirectory) continue

                val rawName = entry.name.replace('\\', '/').trimStart('/')
                if (rawName.isEmpty() || '\u0000' in rawName) {
                    if (!drainSkippedEntry(zip)) return null
                    continue
                }

                val stripped =
                    if (normalizedRoot.isNotEmpty() && rawName.startsWith(normalizedRoot)) {
                        rawName.removePrefix(normalizedRoot)
                    } else if (normalizedRoot.isEmpty()) {
                        rawName
                    } else {
                        if (!drainSkippedEntry(zip)) return null
                        continue
                    }

                val segments = stripped.split('/')
                if (segments.any {
                        it.isEmpty() ||
                            it == "." ||
                            it == ".." ||
                            it == "__MACOSX" ||
                            it.startsWith("._") ||
                            it.equals(".DS_Store", ignoreCase = true)
                    }
                ) {
                    if (!drainSkippedEntry(zip)) return null
                    continue
                }

                val cleanRel = segments.joinToString("/")
                // Reject duplicate paths (defends against split-view manifest.json / asset overwrite attacks).
                if (cleanRel in extracted) return null
                val maxEntryBytes = maxBytesForAllowedPath(cleanRel)
                if (maxEntryBytes == null) {
                    if (!drainSkippedEntry(zip)) return null
                    continue
                }

                val targetFile = File(canonicalRoot, cleanRel)
                val canonicalTarget = targetFile.canonicalFile
                if (!canonicalTarget.path.startsWith(canonicalPrefix)) return null
                canonicalTarget.parentFile?.mkdirs()

                var entryBytes = 0L
                canonicalTarget.outputStream().use { out ->
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        totalBytes += read
                        if (entryBytes > maxEntryBytes || totalBytes > MochySkinLimits.MAX_TOTAL_EXTRACTED_BYTES) {
                            return null
                        }
                        out.write(buffer, 0, read)
                    }
                }
                extracted += cleanRel
            }
        }

        if ("manifest.json" !in extracted) return null
        return extracted to totalBytes
    }

    private fun maxBytesForAllowedPath(cleanRel: String): Long? {
        if (cleanRel == "manifest.json") return MochySkinLimits.MAX_MANIFEST_BYTES.toLong()
        val ext = cleanRel.substringAfterLast('.', "").lowercase()
        return when (ext) {
            in FONT_EXTENSIONS -> MochySkinLimits.MAX_FONT_BYTES
            in IMAGE_EXTENSIONS -> MochySkinLimits.MAX_IMAGE_BYTES
            in SHADER_EXTENSIONS -> MochySkinLimits.MAX_SHADER_BYTES.toLong()
            else -> null
        }
    }

    private fun swapIntoTarget(
        stagingDir: File,
        targetDir: File,
        oldDir: File,
    ): Boolean {
        val hadExisting = targetDir.exists()
        if (hadExisting) {
            if (!targetDir.renameTo(oldDir)) {
                return false
            }
        }
        if (stagingDir.renameTo(targetDir)) {
            return true
        }
        // Fallback copy when cross-filesystem rename fails; restore oldDir on failure.
        val copied =
            runCatching {
                stagingDir.copyRecursively(targetDir, overwrite = true)
                stagingDir.deleteRecursively()
                true
            }.getOrDefault(false)
        if (copied) return true
        targetDir.deleteRecursively()
        if (hadExisting && oldDir.exists()) {
            oldDir.renameTo(targetDir)
        }
        return false
    }

    internal fun safeSegment(moduleId: String): String =
        MochyPlayerSkinParser.sanitizeId(moduleId).ifEmpty { "mochy-skin" }
}
