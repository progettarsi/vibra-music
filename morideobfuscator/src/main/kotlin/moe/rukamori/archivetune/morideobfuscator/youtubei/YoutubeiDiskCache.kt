/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */
package moe.rukamori.archivetune.morideobfuscator.youtubei

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

internal class YoutubeiDiskCache internal constructor(
    private val directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(File(context.noBackupFilesDir, CACHE_DIRECTORY))

    private val mutex = Mutex()
    private val manifestFile: File
        get() = File(directory, MANIFEST_FILENAME)

    @Volatile
    private var activePlayerId: String? = null

    @Volatile
    private var manifestSnapshot: CacheManifest = loadManifestUnchecked()

    init {
        directory.mkdirs()
    }

    fun latestValidPlayerIdSnapshot(): String? =
        manifestSnapshot.validPlayerIds.firstOrNull { isUsablePlayerFile(it) }

    fun isValidPlayerSnapshot(playerId: String): Boolean =
        playerId in manifestSnapshot.validPlayerIds && isUsablePlayerFile(playerId)

    fun activePlayerId(): String? = activePlayerId

    /**
     * Marks which [playerId] the Primary worker is currently using so pruning never deletes it.
     * If a previously active player had already been evicted from the manifest, it is cleaned up
     * once Primary moves away from it.
     */
    fun setActivePlayerId(playerId: String?) {
        val normalized = playerId?.trim()?.takeIf { it.isNotEmpty() }
        val previous = activePlayerId
        activePlayerId = normalized
        if (previous != null && previous != normalized && previous !in manifestSnapshot.validPlayerIds) {
            runCatching { fileForKey(previous).delete() }
        }
    }

    suspend fun read(key: String): String? =
        readBytes(key)?.let { Base64.getEncoder().encodeToString(it) }

    suspend fun readBytes(key: String): ByteArray? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val file = fileForKey(key)
                if (!file.isFile || file.length() !in 1L..MAX_ENTRY_BYTES) return@withLock null
                val bytes = runCatching { file.readBytes() }.getOrElse {
                    file.delete()
                    return@withLock null
                }
                file.setLastModified(clock())
                bytes
            }
        }

    /**
     * Atomically writes a raw cache entry to disk (.tmp + fsync + atomic rename).
     * Does NOT register [key] in the player manifest; validated/extracted player IDs must be
     * explicitly registered via [registerValidPlayer] or [promoteValidPlayer].
     */
    suspend fun write(requestJson: String) {
        val request = JSONObject(requestJson)
        val key = request.getString("key")
        val bytes = Base64.getMimeDecoder().decode(request.getString("value"))
        writeBytes(key, bytes)
    }

    suspend fun writeBytes(
        key: String,
        bytes: ByteArray,
    ) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                require(bytes.isNotEmpty() && bytes.size <= MAX_ENTRY_BYTES)
                directory.mkdirs()
                val destination = fileForKey(key)
                writeFileAtomically(destination, bytes)
            }
        }
    }

    suspend fun remove(key: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                fileForKey(key).delete()
                val manifest = loadManifestLocked()
                if (key in manifest.validPlayerIds) {
                    val updated = manifest.copy(validPlayerIds = manifest.validPlayerIds.filterNot { it == key })
                    persistManifestLocked(updated)
                }
            }
        }
    }

    suspend fun hasRawEntry(playerId: String): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock { isUsablePlayerFile(playerId) }
        }

    suspend fun hasValidPlayer(playerId: String): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val manifest = loadManifestLocked()
                playerId in manifest.validPlayerIds && isUsablePlayerFile(playerId)
            }
        }

    suspend fun latestValidPlayerId(): String? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val manifest = loadManifestLocked()
                manifest.validPlayerIds.firstOrNull { isUsablePlayerFile(it) }
            }
        }

    suspend fun validPlayerIds(): List<String> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val manifest = loadManifestLocked()
                manifest.validPlayerIds.filter { isUsablePlayerFile(it) }
            }
        }

    suspend fun shouldPerformSilentCheck(nowMs: Long = clock()): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val manifest = loadManifestLocked()
                val valid = manifest.validPlayerIds.filter { isUsablePlayerFile(it) }
                if (valid.isEmpty()) return@withLock true
                val lastChecked = manifest.lastRemoteCheckAtMs
                if (lastChecked <= 0L) return@withLock true
                if (nowMs < lastChecked) return@withLock true
                (nowMs - lastChecked) >= PLAYER_CHECK_TTL_MS
            }
        }

    suspend fun lastRemoteCheckAtMs(): Long =
        withContext(Dispatchers.IO) {
            mutex.withLock { loadManifestLocked().lastRemoteCheckAtMs }
        }

    suspend fun recordRemoteCheckSuccess(checkedAtMs: Long = clock()) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val manifest = loadManifestLocked()
                val cleanedIds = manifest.validPlayerIds.filter { isUsablePlayerFile(it) }.take(MAX_VALID_PLAYERS)
                persistManifestLocked(
                    manifest.copy(
                        lastRemoteCheckAtMs = checkedAtMs,
                        validPlayerIds = cleanedIds,
                    ),
                )
            }
        }
    }

    /**
     * Explicitly registers or promotes a validated/extracted [playerId] as the newest valid player,
     * optionally updating [checkedAtMs], and prunes older players beyond [MAX_VALID_PLAYERS]
     * without removing [activePlayerId].
     */
    suspend fun registerValidPlayer(
        playerId: String,
        checkedAtMs: Long? = null,
    ): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val normalized = playerId.trim()
                if (!PLAYER_ID_REGEX.matches(normalized) || !isUsablePlayerFile(normalized)) {
                    return@withLock false
                }
                val manifest = loadManifestLocked()
                val existingOthers =
                    manifest.validPlayerIds
                        .filter { it != normalized && isUsablePlayerFile(it) }
                val updatedIds = (listOf(normalized) + existingOthers).take(MAX_VALID_PLAYERS)
                val updated =
                    manifest.copy(
                        lastRemoteCheckAtMs = checkedAtMs ?: manifest.lastRemoteCheckAtMs,
                        validPlayerIds = updatedIds,
                    )
                persistManifestLocked(updated)
                pruneLocked(updatedIds)
                true
            }
        }

    suspend fun promoteValidPlayer(
        playerId: String,
        checkedAtMs: Long = clock(),
    ): Boolean = registerValidPlayer(playerId = playerId, checkedAtMs = checkedAtMs)

    suspend fun markInvalid(playerId: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val normalized = playerId.trim()
                if (normalized.isEmpty()) return@withLock
                val manifest = loadManifestLocked()
                val updatedIds = manifest.validPlayerIds.filterNot { it == normalized }
                if (updatedIds != manifest.validPlayerIds) {
                    persistManifestLocked(manifest.copy(validPlayerIds = updatedIds))
                }
                if (activePlayerId != normalized) {
                    fileForKey(normalized).delete()
                }
            }
        }
    }

    private fun isUsablePlayerFile(playerId: String): Boolean {
        val file = fileForKey(playerId)
        return file.isFile && file.length() in 1L..MAX_ENTRY_BYTES
    }

    private fun fileForKey(key: String): File = File(directory, key.sha256())

    private fun loadManifestUnchecked(): CacheManifest =
        runCatching { parseManifest(manifestFile) }.getOrDefault(CacheManifest.EMPTY)

    private fun loadManifestLocked(): CacheManifest {
        val loaded = runCatching { parseManifest(manifestFile) }.getOrDefault(CacheManifest.EMPTY)
        manifestSnapshot = loaded
        return loaded
    }

    private fun parseManifest(file: File): CacheManifest {
        if (!file.isFile || file.length() !in 1L..MAX_MANIFEST_BYTES) return CacheManifest.EMPTY
        var lastCheck = 0L
        val ids = LinkedHashSet<String>()
        file.readLines(Charsets.UTF_8).forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val separator = line.indexOf('=')
            if (separator <= 0) return@forEach
            val key = line.substring(0, separator).trim()
            val value = line.substring(separator + 1).trim()
            when (key) {
                KEY_LAST_CHECK_MS -> lastCheck = value.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                KEY_PLAYER_IDS -> {
                    value
                        .split(',')
                        .map(String::trim)
                        .filter { it.isNotEmpty() && PLAYER_ID_REGEX.matches(it) }
                        .forEach { ids.add(it) }
                }
            }
        }
        return CacheManifest(
            lastRemoteCheckAtMs = lastCheck,
            validPlayerIds = ids.take(MAX_VALID_PLAYERS),
        )
    }

    private fun persistManifestLocked(manifest: CacheManifest) {
        directory.mkdirs()
        val serialized =
            buildString {
                append(KEY_VERSION).append('=').append(MANIFEST_VERSION).append('\n')
                append(KEY_LAST_CHECK_MS).append('=').append(manifest.lastRemoteCheckAtMs).append('\n')
                append(KEY_PLAYER_IDS).append('=').append(manifest.validPlayerIds.joinToString(",")).append('\n')
            }.toByteArray(Charsets.UTF_8)
        writeFileAtomically(manifestFile, serialized)
        manifestSnapshot = manifest
    }

    private fun writeFileAtomically(
        destination: File,
        bytes: ByteArray,
    ) {
        val temporary = File.createTempFile("${destination.name}.", TEMP_SUFFIX, directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            runCatching {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }.getOrElse { atomicError ->
                runCatching {
                    Files.move(
                        temporary.toPath(),
                        destination.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }.getOrElse { replaceError ->
                    if (destination.exists() && !destination.delete()) {
                        replaceError.addSuppressed(atomicError)
                        throw replaceError
                    }
                    if (!temporary.renameTo(destination)) {
                        replaceError.addSuppressed(atomicError)
                        throw replaceError
                    }
                }
            }
            destination.setLastModified(clock())
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun pruneLocked(validIds: List<String>) {
        val protectedNames = HashSet<String>(validIds.size + 2)
        protectedNames.add(MANIFEST_FILENAME)
        validIds.forEach { protectedNames.add(it.sha256()) }
        activePlayerId?.let { protectedNames.add(it.sha256()) }

        val files = directory.listFiles()?.filter(File::isFile).orEmpty()
        files.forEach { file ->
            if (file.name !in protectedNames) {
                file.delete()
            }
        }
    }

    private fun String.sha256(): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private data class CacheManifest(
        val lastRemoteCheckAtMs: Long,
        val validPlayerIds: List<String>,
    ) {
        companion object {
            val EMPTY = CacheManifest(lastRemoteCheckAtMs = 0L, validPlayerIds = emptyList())
        }
    }

    internal companion object {
        const val CACHE_DIRECTORY = "youtubei/18.0.0"
        const val MANIFEST_FILENAME = "player-cache-index.dat"
        const val TEMP_SUFFIX = ".tmp"
        const val MAX_VALID_PLAYERS = 2
        const val PLAYER_CHECK_TTL_MS = 6L * 60L * 60L * 1000L
        const val MAX_ENTRY_BYTES = 8L * 1024L * 1024L
        private const val MAX_MANIFEST_BYTES = 64L * 1024L
        private const val MANIFEST_VERSION = 1
        private const val KEY_VERSION = "version"
        private const val KEY_LAST_CHECK_MS = "lastRemoteCheckAtMs"
        private const val KEY_PLAYER_IDS = "validPlayerIds"
        private val PLAYER_ID_REGEX = Regex("^[A-Za-z0-9._-]{4,64}$")
    }
}
