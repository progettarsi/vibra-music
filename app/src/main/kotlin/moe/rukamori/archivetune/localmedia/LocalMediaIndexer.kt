/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.localmedia

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber

@Singleton
class LocalMediaIndexer @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Volatile
    private var lastWalkedVersion: String? = null

    // Vibra: skip synchronous full external-storage walk on automatic screen-open scans unless
    // explicitly requested or MediaStore version/generation changed since the last walk.
    suspend fun indexMissingAudio(forceFullWalk: Boolean = false) {
        withContext(Dispatchers.IO) {
            val currentVersion = currentMediaStoreVersion()
            val knownVersion = lastWalkedVersion ?: prefs.getString(KEY_LAST_VERSION, null).also { lastWalkedVersion = it }
            if (!forceFullWalk && currentVersion != null && currentVersion == knownVersion) {
                return@withContext
            }
            val indexed = indexedPaths()
            val missing = findAudioFiles().filter { it.absolutePath !in indexed }.map(File::getAbsolutePath)
            if (missing.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val failed = scan(missing)
                if (failed > 0) Timber.tag(LogTag).w("MediaStore did not index %d of %d audio files", failed, missing.size)
            }
            val updatedVersion = currentMediaStoreVersion() ?: currentVersion
            if (updatedVersion != null) {
                lastWalkedVersion = updatedVersion
                prefs.edit().putString(KEY_LAST_VERSION, updatedVersion).apply()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun currentMediaStoreVersion(): String? =
        runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    "${MediaStore.getVersion(context, MediaStore.VOLUME_EXTERNAL)}:${MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL)}"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    MediaStore.getVersion(context, MediaStore.VOLUME_EXTERNAL)
                else ->
                    MediaStore.getVersion(context)
            }
        }.getOrNull()

    @Suppress("DEPRECATION")
    private suspend fun indexedPaths(): Set<String> {
        val paths = HashSet<String>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media.DATA),
            null,
            null,
            null,
        )?.use { cursor ->
            val dataIndex = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                cursor.getString(dataIndex)?.let(paths::add)
            }
        }
        return paths
    }

    @Suppress("DEPRECATION")
    private suspend fun findAudioFiles(): List<File> {
        val root = Environment.getExternalStorageDirectory()
        val androidDirectory = File(root, "Android")
        val files = mutableListOf<File>()
        root.walkTopDown()
            .onEnter { directory ->
                directory != androidDirectory &&
                    (directory == root || !directory.name.startsWith('.')) &&
                    !File(directory, NoMediaFileName).exists()
            }
            .forEach { file ->
                currentCoroutineContext().ensureActive()
                if (file.isFile && file.extension.lowercase(Locale.ROOT) in IndexableExtensions && file.length() > 0L) {
                    files += file
                }
            }
        return files
    }

    private suspend fun scan(paths: List<String>): Int = suspendCancellableCoroutine { continuation ->
        val remaining = AtomicInteger(paths.size)
        val failed = AtomicInteger()
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { path, uri ->
            if (uri == null) {
                failed.incrementAndGet()
                Timber.tag(LogTag).w("Unable to index audio file: %s", path)
            }
            if (remaining.decrementAndGet() == 0 && continuation.isActive) continuation.resume(failed.get())
        }
    }

    private companion object {
        const val LogTag = "LocalMediaIndexer"
        const val NoMediaFileName = ".nomedia"
        const val PREFS_NAME = "local_media_indexer"
        const val KEY_LAST_VERSION = "last_walked_mediastore_version"
        val IndexableExtensions = setOf("aac", "amr", "flac", "m4a", "m4b", "mp3", "oga", "ogg", "opus", "wav", "3ga")
    }
}
