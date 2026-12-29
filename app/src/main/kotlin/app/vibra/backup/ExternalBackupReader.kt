/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import moe.rukamori.archivetune.backup.BackupArchiveCategory
import moe.rukamori.archivetune.backup.BackupArchiveRepository
import moe.rukamori.archivetune.db.InternalDatabase
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Inspects any user-selected backup file and autonomously determines whether it is:
 * 1. A native Vibra / ArchiveTune backup (restore path), or
 * 2. A backup exported by another MD3 music client (BitChord JSON, Mochy standard/transfer,
 *    Metrolist v1/v2, OuterTune, InnerTune, Vivi, SimpMusic, Kreate, ViMusic/RiMusic, Prism),
 *    which is parsed into a canonical [ExternalLibrarySnapshot] for conflict-free merging.
 */
object ExternalBackupReader {
    private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val ZIP_EMPTY_MAGIC = byteArrayOf(0x50, 0x4B, 0x05, 0x06)

    private const val SETTINGS_PB_FILENAME = "settings.preferences_pb"
    private const val MOCHY_MANIFEST_ENTRY = "manifest.json"
    private const val MOCHY_LIBRARY_ENTRY = "database/library.db"
    private const val METROLIST_MANIFEST_ENTRY = "backup.json"
    private const val METROLIST_SETTINGS_ENTRY = "settings.json"
    private const val SIMPMUSIC_DB_ENTRY = "Music Database"
    private const val KREATE_DB_ENTRY = "kreate.db"
    private const val PRISM_LOCAL_LIBRARY_ENTRY = "files/library/prism.json"
    private const val PRISM_REMOTE_LIBRARY_ENTRY = "files/offline/library.json"

    private const val MAX_ZIP_ENTRIES = 4096
    private const val MAX_SQLITE_BYTES = 512L * 1024L * 1024L
    private const val MAX_JSON_BYTES = 64L * 1024L * 1024L
    private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 600L * 1024L * 1024L

    private val VIBRA_EXCLUSIVE_TABLES =
        setOf(
            "library_mutation",
            "playlist_edit",
            "algo_signal",
            "algo_affinity",
            "algo_explore",
            "algo_song_feature",
            "algo_song_tag",
            "algo_candidate",
            "dj_track_profile",
            "spotify_import",
            "spotify_import_map",
            "spotify_playlist_link",
            "spotify_remote_state",
            "spotify_match_cache",
            "spotify_library_outbox",
            "spotify_playlist_outbox",
            "external_top_stat",
            "metadata_enrichment",
            "hybrid_album",
            "hybrid_track_resolution",
        )

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    fun inspect(
        file: File,
        workDir: File,
        sqliteOpener: SqliteOpener = AndroidSqliteOpener,
    ): DetectedBackup {
        if (!file.isFile || file.length() <= 0L) {
            return DetectedBackup.Invalid(InvalidBackupReason.FILE_NOT_FOUND)
        }
        val stageDir = File(workDir, "inspect-${UUID.randomUUID()}")
        return try {
            when (detectContainer(file)) {
                ContainerKind.SQLITE -> inspectRawSqlite(file, sqliteOpener)
                ContainerKind.JSON -> inspectJsonFile(file)
                ContainerKind.ZIP -> inspectZipFile(file, stageDir, sqliteOpener)
                ContainerKind.UNKNOWN -> DetectedBackup.Invalid(InvalidBackupReason.UNSUPPORTED_FORMAT)
            }
        } catch (e: BackupLimitExceededException) {
            DetectedBackup.Invalid(InvalidBackupReason.TOO_LARGE, e.message)
        } catch (e: Exception) {
            DetectedBackup.Invalid(InvalidBackupReason.CORRUPTED, e.message)
        } finally {
            stageDir.deleteRecursively()
        }
    }

    fun readExternalSnapshot(
        file: File,
        workDir: File,
        sqliteOpener: SqliteOpener = AndroidSqliteOpener,
    ): ExternalLibrarySnapshot {
        require(file.isFile && file.length() > 0L) { "Backup file not found" }
        val stageDir = File(workDir, "read-${UUID.randomUUID()}")
        try {
            return when (detectContainer(file)) {
                ContainerKind.SQLITE -> readSqliteSnapshot(file, hintedSource = null, sqliteOpener = sqliteOpener)
                    ?: throw IllegalArgumentException("Unsupported SQLite backup schema")

                ContainerKind.JSON -> readBitChordJson(file)
                    ?: throw IllegalArgumentException("Unsupported JSON backup format")

                ContainerKind.ZIP -> readZipExternalSnapshot(file, stageDir, sqliteOpener)
                    ?: throw IllegalArgumentException("Unsupported ZIP backup format")

                ContainerKind.UNKNOWN -> throw IllegalArgumentException("Unsupported backup file format")
            }
        } finally {
            stageDir.deleteRecursively()
        }
    }

    private enum class ContainerKind { SQLITE, ZIP, JSON, UNKNOWN }

    private fun detectContainer(file: File): ContainerKind {
        val header = ByteArray(64)
        val read = file.inputStream().use { it.read(header) }
        if (read <= 0) return ContainerKind.UNKNOWN
        if (read >= SQLITE_HEADER.size && header.copyOf(SQLITE_HEADER.size).contentEquals(SQLITE_HEADER)) {
            return ContainerKind.SQLITE
        }
        if (read >= 4 &&
            (header.copyOf(4).contentEquals(ZIP_MAGIC) || header.copyOf(4).contentEquals(ZIP_EMPTY_MAGIC))
        ) {
            return ContainerKind.ZIP
        }
        // Check UTF-8 JSON object (allowing optional UTF-8 BOM and leading whitespace)
        var offset = 0
        if (read >= 3 && header[0] == 0xEF.toByte() && header[1] == 0xBB.toByte() && header[2] == 0xBF.toByte()) {
            offset = 3
        }
        while (offset < read && header[offset].toInt().toChar().isWhitespace()) {
            offset++
        }
        if (offset < read && header[offset].toInt().toChar() == '{') {
            return ContainerKind.JSON
        }
        return ContainerKind.UNKNOWN
    }

    private fun inspectRawSqlite(
        file: File,
        sqliteOpener: SqliteOpener,
    ): DetectedBackup {
        if (file.length() > MAX_SQLITE_BYTES) {
            return DetectedBackup.Invalid(InvalidBackupReason.TOO_LARGE)
        }
        val snapshot = readSqliteSnapshot(file, hintedSource = null, sqliteOpener = sqliteOpener)
            ?: return DetectedBackup.Invalid(InvalidBackupReason.UNSUPPORTED_FORMAT)
        val preview = snapshot.toPreview()
        if (preview.isEmpty) {
            return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
        }
        return DetectedBackup.External(source = snapshot.source, preview = preview)
    }

    private fun inspectJsonFile(file: File): DetectedBackup {
        if (file.length() > MAX_JSON_BYTES) {
            return DetectedBackup.Invalid(InvalidBackupReason.TOO_LARGE)
        }
        val snapshot = readBitChordJson(file)
            ?: return DetectedBackup.Invalid(InvalidBackupReason.UNSUPPORTED_FORMAT)
        val preview = snapshot.toPreview()
        if (preview.isEmpty) {
            return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
        }
        return DetectedBackup.External(source = snapshot.source, preview = preview)
    }

    private fun inspectZipFile(
        file: File,
        stageDir: File,
        sqliteOpener: SqliteOpener,
    ): DetectedBackup {
        val entries = scanZipEntries(file)
        if (entries.isEmpty()) {
            return DetectedBackup.Invalid(InvalidBackupReason.CORRUPTED)
        }

        // 1. Explicit Vibra manifest -> always NativeVibra
        if (VibraBackupManifest.FILENAME in entries) {
            val manifestText = readZipTextEntry(file, VibraBackupManifest.FILENAME, VibraBackupManifest.MAX_BYTES)
            val manifest = manifestText?.let(VibraBackupManifest::decodeOrNull)
            if (manifest != null && manifest.isVibraApp) {
                val categories = nativeCategoriesFromEntries(entries, manifest)
                if (categories.isEmpty()) return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
                return DetectedBackup.NativeVibra(availableCategories = categories, manifest = manifest)
            }
        }

        // 2. ArchiveTune / legacy Vibra XML settings
        if (BackupArchiveRepository.SETTINGS_XML_FILENAME in entries) {
            val xmlHead = readZipTextEntry(file, BackupArchiveRepository.SETTINGS_XML_FILENAME, 4096L)
            if (xmlHead != null && xmlHead.contains("<ArchiveTuneBackup")) {
                if (InternalDatabase.DB_NAME !in entries) {
                    val categories = nativeCategoriesFromEntries(entries)
                    if (categories.isEmpty()) return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
                    return DetectedBackup.NativeVibra(availableCategories = categories)
                }
                stageDir.mkdirs()
                val stagedDb =
                    extractSqliteEntryWithSidecars(
                        file = file,
                        entries = entries,
                        entryName = InternalDatabase.DB_NAME,
                        destination = File(stageDir, "probe_xml.db"),
                        maxBytes = MAX_SQLITE_BYTES,
                    )
                if (stagedDb != null && hasSqliteHeader(stagedDb)) {
                    val isVibraDb =
                        runCatching {
                            sqliteOpener.openReadOnly(stagedDb).use { db ->
                                db.tableNames().any { it in VIBRA_EXCLUSIVE_TABLES }
                            }
                        }.getOrDefault(false)
                    if (isVibraDb) {
                        val categories = nativeCategoriesFromEntries(entries)
                        if (categories.isNotEmpty()) {
                            return DetectedBackup.NativeVibra(availableCategories = categories)
                        }
                    }
                    // Upstream ArchiveTune backup (no Vibra manifest and no Vibra-exclusive tables):
                    // import via conflict-free external merge so schema/version differences never fail.
                    val snapshot =
                        readSqliteSnapshot(
                            stagedDb,
                            hintedSource = ExternalBackupSource.ARCHIVETUNE,
                            sqliteOpener = sqliteOpener,
                        )
                    if (snapshot != null) {
                        val preview = snapshot.toPreview()
                        if (preview.isEmpty) {
                            return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
                        }
                        return DetectedBackup.External(source = snapshot.source, preview = preview)
                    }
                }
                val categories = nativeCategoriesFromEntries(entries)
                if (categories.isEmpty()) return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
                return DetectedBackup.NativeVibra(availableCategories = categories)
            }
        }

        // 3. Library-only legacy Vibra/ArchiveTune backup: song.db without external markers/pb
        val hasExternalMarkers =
            MOCHY_MANIFEST_ENTRY in entries ||
                METROLIST_MANIFEST_ENTRY in entries ||
                SETTINGS_PB_FILENAME in entries ||
                METROLIST_SETTINGS_ENTRY in entries ||
                PRISM_LOCAL_LIBRARY_ENTRY in entries
        if (!hasExternalMarkers && InternalDatabase.DB_NAME in entries) {
            stageDir.mkdirs()
            val stagedDb =
                extractSqliteEntryWithSidecars(
                    file = file,
                    entries = entries,
                    entryName = InternalDatabase.DB_NAME,
                    destination = File(stageDir, "probe.db"),
                    maxBytes = MAX_SQLITE_BYTES,
                )
            if (stagedDb != null && hasSqliteHeader(stagedDb)) {
                val isVibraDb =
                    runCatching {
                        sqliteOpener.openReadOnly(stagedDb).use { db ->
                            db.tableNames().any { it in VIBRA_EXCLUSIVE_TABLES }
                        }
                    }.getOrDefault(false)
                if (isVibraDb) {
                    val categories = nativeCategoriesFromEntries(entries)
                    if (categories.isNotEmpty()) {
                        return DetectedBackup.NativeVibra(availableCategories = categories)
                    }
                }
                // Reuse the already-staged song.db instead of re-scanning and re-extracting the ZIP.
                val snapshot =
                    readSqliteSnapshot(
                        stagedDb,
                        hintedSource = null,
                        sqliteOpener = sqliteOpener,
                    )
                if (snapshot != null) {
                    val preview = snapshot.toPreview()
                    if (preview.isEmpty) {
                        return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
                    }
                    return DetectedBackup.External(source = snapshot.source, preview = preview)
                }
            }
        }

        // 4. Everything else -> try external client adapters
        val snapshot = readZipExternalSnapshot(file, stageDir, sqliteOpener)
            ?: return DetectedBackup.Invalid(InvalidBackupReason.UNSUPPORTED_FORMAT)
        val preview = snapshot.toPreview()
        if (preview.isEmpty) {
            return DetectedBackup.Invalid(InvalidBackupReason.MISSING_CONTENT)
        }
        return DetectedBackup.External(source = snapshot.source, preview = preview)
    }

    internal fun nativeCategoriesFromEntries(
        entries: Set<String>,
        manifest: VibraBackupManifest? = null,
    ): Set<BackupArchiveCategory> {
        val categories = linkedSetOf<BackupArchiveCategory>()
        val hasSettings =
            BackupArchiveRepository.SETTINGS_XML_FILENAME in entries ||
                SETTINGS_PB_FILENAME in entries
        val hasDb = InternalDatabase.DB_NAME in entries
        val manifestSections =
            manifest
                ?.sections
                ?.mapNotNull { it.trim().lowercase().takeIf(String::isNotEmpty) }
                ?.toSet()
                .orEmpty()

        if (manifestSections.isNotEmpty()) {
            if (hasSettings && "settings" in manifestSections) {
                categories.add(BackupArchiveCategory.SETTINGS)
            }
            if (hasSettings && "account" in manifestSections) {
                categories.add(BackupArchiveCategory.ACCOUNT)
            }
            if (hasDb && "library" in manifestSections) {
                categories.add(BackupArchiveCategory.LIBRARY)
            }
            if (hasDb && ("downloads" in manifestSections || "library" in manifestSections)) {
                categories.add(BackupArchiveCategory.DOWNLOADS)
            }
            return categories
        }

        if (hasSettings) {
            categories.add(BackupArchiveCategory.SETTINGS)
            categories.add(BackupArchiveCategory.ACCOUNT)
        }
        if (hasDb) {
            categories.add(BackupArchiveCategory.LIBRARY)
            categories.add(BackupArchiveCategory.DOWNLOADS)
        }
        return categories
    }

    private fun readZipExternalSnapshot(
        file: File,
        stageDir: File,
        sqliteOpener: SqliteOpener,
    ): ExternalLibrarySnapshot? {
        val entries = scanZipEntries(file)
        if (entries.isEmpty()) return null
        stageDir.mkdirs()

        // A0. Upstream ArchiveTune backup (`settings.xml` with `<ArchiveTuneBackup` + `song.db`)
        if (BackupArchiveRepository.SETTINGS_XML_FILENAME in entries && InternalDatabase.DB_NAME in entries) {
            val xmlHead = readZipTextEntry(file, BackupArchiveRepository.SETTINGS_XML_FILENAME, 4096L)
            if (xmlHead != null && xmlHead.contains("<ArchiveTuneBackup")) {
                val dbFile =
                    extractSqliteEntryWithSidecars(
                        file = file,
                        entries = entries,
                        entryName = InternalDatabase.DB_NAME,
                        destination = File(stageDir, "archivetune.db"),
                        maxBytes = MAX_SQLITE_BYTES,
                    )
                if (dbFile != null && hasSqliteHeader(dbFile)) {
                    return readSqliteSnapshot(
                        dbFile,
                        hintedSource = ExternalBackupSource.ARCHIVETUNE,
                        sqliteOpener = sqliteOpener,
                    )
                }
            }
        }

        // A. Mochy Transfer (`manifest.json` with mochy format/app + `database/library.db`)
        if (MOCHY_MANIFEST_ENTRY in entries && MOCHY_LIBRARY_ENTRY in entries) {
            val manifestText = readZipTextEntry(file, MOCHY_MANIFEST_ENTRY, MAX_JSON_BYTES)
            val manifestObj = manifestText?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
            val format = manifestObj?.get("format")?.jsonPrimitive?.contentOrNull
            val app = manifestObj?.get("app")?.jsonPrimitive?.contentOrNull
            val isMochyManifest =
                format?.startsWith("mochy", ignoreCase = true) == true ||
                    app?.contains("mochy", ignoreCase = true) == true
            if (isMochyManifest) {
                val dbFile =
                    extractSqliteEntryWithSidecars(
                        file = file,
                        entries = entries,
                        entryName = MOCHY_LIBRARY_ENTRY,
                        destination = File(stageDir, "mochy.db"),
                        maxBytes = MAX_SQLITE_BYTES,
                    )
                if (dbFile != null && hasSqliteHeader(dbFile)) {
                    return readSqliteSnapshot(dbFile, hintedSource = ExternalBackupSource.MOCHY, sqliteOpener = sqliteOpener)
                }
            }
        }

        // B. Metrolist v2 (`backup.json` + `song.db` + optional `settings.json` with `likedSongsJson`)
        if (METROLIST_MANIFEST_ENTRY in entries && InternalDatabase.DB_NAME in entries) {
            val dbFile =
                extractSqliteEntryWithSidecars(
                    file = file,
                    entries = entries,
                    entryName = InternalDatabase.DB_NAME,
                    destination = File(stageDir, "metrolist.db"),
                    maxBytes = MAX_SQLITE_BYTES,
                )
            if (dbFile != null && hasSqliteHeader(dbFile)) {
                val base = readSqliteSnapshot(dbFile, hintedSource = ExternalBackupSource.METROLIST, sqliteOpener = sqliteOpener)
                if (base != null) {
                    val likedFromSettings =
                        if (METROLIST_SETTINGS_ENTRY in entries) {
                            readZipTextEntry(file, METROLIST_SETTINGS_ENTRY, MAX_JSON_BYTES)
                                ?.let(::extractMetrolistLikedSongIds)
                                .orEmpty()
                        } else {
                            emptySet()
                        }
                    return if (likedFromSettings.isEmpty()) {
                        base
                    } else {
                        base.copy(
                            songs =
                                base.songs.map { song ->
                                    if (song.id in likedFromSettings && !song.liked) {
                                        song.copy(liked = true)
                                    } else {
                                        song
                                    }
                                },
                        )
                    }
                }
            }
        }

        // C. Kreate v3 (`kreate.db` or `profiles/<n>/data.db`)
        val kreateDbEntry =
            when {
                KREATE_DB_ENTRY in entries -> KREATE_DB_ENTRY
                else -> entries.firstOrNull { it.startsWith("profiles/") && it.endsWith("/data.db") }
            }
        if (kreateDbEntry != null) {
            val dbFile =
                extractSqliteEntryWithSidecars(
                    file = file,
                    entries = entries,
                    entryName = kreateDbEntry,
                    destination = File(stageDir, "kreate.db"),
                    maxBytes = MAX_SQLITE_BYTES,
                )
            if (dbFile != null && hasSqliteHeader(dbFile)) {
                return readSqliteSnapshot(dbFile, hintedSource = ExternalBackupSource.KREATE, sqliteOpener = sqliteOpener)
            }
        }

        // D. SimpMusic (`Music Database`)
        if (SIMPMUSIC_DB_ENTRY in entries) {
            val dbFile =
                extractSqliteEntryWithSidecars(
                    file = file,
                    entries = entries,
                    entryName = SIMPMUSIC_DB_ENTRY,
                    destination = File(stageDir, "simpmusic.db"),
                    maxBytes = MAX_SQLITE_BYTES,
                )
            if (dbFile != null && hasSqliteHeader(dbFile)) {
                return readSqliteSnapshot(dbFile, hintedSource = ExternalBackupSource.SIMPMUSIC, sqliteOpener = sqliteOpener)
            }
        }

        // E. Standard `song.db` (Mochy standard, OpenTune, OuterTune, InnerTune, Vivi, Metrolist v1)
        if (InternalDatabase.DB_NAME in entries) {
            val dbFile =
                extractSqliteEntryWithSidecars(
                    file = file,
                    entries = entries,
                    entryName = InternalDatabase.DB_NAME,
                    destination = File(stageDir, "song.db"),
                    maxBytes = MAX_SQLITE_BYTES,
                )
            if (dbFile != null && hasSqliteHeader(dbFile)) {
                val prefsHint =
                    if (SETTINGS_PB_FILENAME in entries) {
                        detectSourceHintFromPreferencesPb(file)
                    } else {
                        null
                    }
                return readSqliteSnapshot(dbFile, hintedSource = prefsHint, sqliteOpener = sqliteOpener)
            }
        }

        // F. Prism (SQLite database + optional JSON library files) & any other nested SQLite DB
        val hasPrismJson = PRISM_LOCAL_LIBRARY_ENTRY in entries || PRISM_REMOTE_LIBRARY_ENTRY in entries
        val candidateSqliteEntries =
            entries.filter { name ->
                val lower = name.lowercase()
                !lower.endsWith("-wal") &&
                    !lower.endsWith("-shm") &&
                    !lower.endsWith("-journal") &&
                    !lower.contains("exoplayer") &&
                    !lower.endsWith("media.db") &&
                    (lower.endsWith(".db") || lower.endsWith(".sqlite") || lower.endsWith(".sqlite3") || lower.contains("database"))
            }
        var prismSnapshot: ExternalLibrarySnapshot? = null
        for ((index, entryName) in candidateSqliteEntries.withIndex()) {
            val candidate =
                extractSqliteEntryWithSidecars(
                    file = file,
                    entries = entries,
                    entryName = entryName,
                    destination = File(stageDir, "candidate_$index.db"),
                    maxBytes = MAX_SQLITE_BYTES,
                )
            if (candidate != null && hasSqliteHeader(candidate)) {
                val snapshot =
                    readSqliteSnapshot(
                        candidate,
                        hintedSource = if (hasPrismJson) ExternalBackupSource.PRISM else null,
                        sqliteOpener = sqliteOpener,
                    )
                if (snapshot != null) {
                    if (snapshot.source == ExternalBackupSource.PRISM) {
                        prismSnapshot = snapshot
                        break
                    }
                    return snapshot
                }
            }
        }
        if (hasPrismJson) {
            return mergePrismJsonEntries(file, entries, prismSnapshot)
        }
        if (prismSnapshot != null) return prismSnapshot

        // G. Zipped BitChord JSON fallback (e.g. user zipped a bitchord-backup.json)
        val jsonEntries = entries.filter { it.lowercase().endsWith(".json") }
        for (entryName in jsonEntries) {
            val text = readZipTextEntry(file, entryName, MAX_JSON_BYTES) ?: continue
            val snapshot = parseBitChordJson(text)
            if (snapshot != null) return snapshot
        }
        return null
    }

    // =========================================================================
    // BitChord JSON adapter (`kushagrasinghx/BitChord`)
    // =========================================================================

    @Serializable
    private data class BitChordBackupFile(
        val app: String = "",
        val version: Int = 1,
        val settings: Map<String, JsonElement> = emptyMap(),
        val listening: List<BitChordStoredBucket> = emptyList(),
    )

    @Serializable
    private data class BitChordStoredBucket(
        val month: String = "",
        val tracks: List<BitChordTrackEntry> = emptyList(),
        val artists: List<BitChordNameEntry> = emptyList(),
        val albums: List<BitChordNameEntry> = emptyList(),
    )

    @Serializable
    private data class BitChordTrackEntry(
        val id: String = "",
        val title: String = "",
        val artist: String = "",
        val album: String? = null,
        val albumId: String? = null,
        val artistId: String? = null,
        val art: String? = null,
        val ms: Long = 0L,
        val plays: Int = 0,
        val last: Long = 0L,
        val days: Map<String, BitChordDayStats> = emptyMap(),
    )

    @Serializable
    private data class BitChordDayStats(
        val ms: Long = 0L,
        val plays: Int = 0,
    )

    @Serializable
    private data class BitChordNameEntry(
        val name: String = "",
        val id: String? = null,
        val art: String? = null,
        val ms: Long = 0L,
        val plays: Int = 0,
    )

    private fun readBitChordJson(file: File): ExternalLibrarySnapshot? =
        parseBitChordJson(file.readText(Charsets.UTF_8))

    private fun parseBitChordJson(rawText: String): ExternalLibrarySnapshot? {
        val text = rawText.trimStart('\uFEFF')
        val parsed =
            runCatching { json.decodeFromString(BitChordBackupFile.serializer(), text) }
                .getOrNull() ?: return null
        if (!parsed.app.equals("bitchord", ignoreCase = true)) return null

        val songsById = LinkedHashMap<String, ExternalSong>()
        val artistsByKey = LinkedHashMap<String, ExternalArtist>()
        val albumsById = LinkedHashMap<String, ExternalAlbum>()
        val playCountsByKey = LinkedHashMap<Triple<String, Int, Int>, Int>()
        val eventsByKey = LinkedHashMap<Pair<String, Long>, Long>()

        fun registerArtist(
            id: String?,
            name: String,
            art: String? = null,
        ): ExternalArtist? {
            val cleanName = name.trim()
            if (cleanName.isEmpty()) return null
            val cleanId = id?.trim()?.takeIf { it.isNotEmpty() }
            val key = cleanId ?: "name:${cleanName.lowercase()}"
            val existing = artistsByKey[key]
            val merged =
                if (existing == null) {
                    ExternalArtist(id = cleanId, name = cleanName, thumbnailUrl = art)
                } else {
                    existing.copy(
                        id = existing.id ?: cleanId,
                        thumbnailUrl = existing.thumbnailUrl ?: art,
                    )
                }
            artistsByKey[key] = merged
            return merged
        }

        for (bucket in parsed.listening) {
            val yearMonth = parseYearMonth(bucket.month)
            for (artist in bucket.artists) {
                registerArtist(artist.id, artist.name, artist.art)
            }
            for (album in bucket.albums) {
                val albumId = album.id?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val albumTitle = album.name.trim().ifEmpty { continue }
                val existing = albumsById[albumId]
                albumsById[albumId] =
                    existing?.copy(thumbnailUrl = existing.thumbnailUrl ?: album.art)
                        ?: ExternalAlbum(id = albumId, title = albumTitle, thumbnailUrl = album.art)
            }
            for (track in bucket.tracks) {
                val songId = track.id.trim()
                if (songId.isEmpty()) continue
                val title = track.title.trim().ifEmpty { songId }
                val trackArtists =
                    if (track.artist.isNotBlank()) {
                        val split =
                            if (track.artistId.isNullOrBlank()) {
                                track.artist.split(",", "&", ";").map { it.trim() }.filter { it.isNotEmpty() }
                            } else {
                                listOf(track.artist.trim())
                            }
                        split.mapIndexedNotNull { idx, artistName ->
                            registerArtist(
                                id = if (idx == 0) track.artistId else null,
                                name = artistName,
                            )
                        }
                    } else {
                        emptyList()
                    }
                val cleanAlbumId = track.albumId?.trim()?.takeIf { it.isNotEmpty() }
                val cleanAlbumName = track.album?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanAlbumId != null && cleanAlbumName != null && cleanAlbumId !in albumsById) {
                    albumsById[cleanAlbumId] =
                        ExternalAlbum(
                            id = cleanAlbumId,
                            title = cleanAlbumName,
                            thumbnailUrl = track.art,
                        )
                }

                val existing = songsById[songId]
                songsById[songId] =
                    if (existing == null) {
                        ExternalSong(
                            id = songId,
                            title = title,
                            artists = trackArtists,
                            albumId = cleanAlbumId,
                            albumName = cleanAlbumName,
                            thumbnailUrl = track.art?.trim()?.takeIf { it.isNotEmpty() },
                            totalPlayTimeMs = track.ms.coerceAtLeast(0L),
                        )
                    } else {
                        existing.copy(
                            title = existing.title.ifBlank { title },
                            artists = existing.artists.ifEmpty { trackArtists },
                            albumId = existing.albumId ?: cleanAlbumId,
                            albumName = existing.albumName ?: cleanAlbumName,
                            thumbnailUrl = existing.thumbnailUrl ?: track.art?.trim()?.takeIf { it.isNotEmpty() },
                            totalPlayTimeMs = existing.totalPlayTimeMs + track.ms.coerceAtLeast(0L),
                        )
                    }

                if (yearMonth != null && track.plays > 0) {
                    val key = Triple(songId, yearMonth.first, yearMonth.second)
                    playCountsByKey[key] = (playCountsByKey[key] ?: 0) + track.plays
                }

                if (track.days.isNotEmpty()) {
                    for ((dateKey, stats) in track.days) {
                        if (stats.ms <= 0L) continue
                        val dayEpochMs = parseDateToNoonUtcMs(dateKey) ?: continue
                        val eventKey = songId to dayEpochMs
                        eventsByKey[eventKey] = (eventsByKey[eventKey] ?: 0L) + stats.ms
                    }
                } else if (track.last > 0L && track.ms > 0L) {
                    val eventKey = songId to track.last
                    eventsByKey[eventKey] = maxOf(eventsByKey[eventKey] ?: 0L, track.ms)
                }
            }
        }

        val searchHistory = extractBitChordSearchHistory(parsed.settings)

        return ExternalLibrarySnapshot(
            source = ExternalBackupSource.BITCHORD,
            songs = songsById.values.toList(),
            artists = artistsByKey.values.toList(),
            albums = albumsById.values.toList(),
            playlists = emptyList(),
            events = eventsByKey.map { (key, ms) -> ExternalEvent(key.first, key.second, ms) },
            playCounts =
                playCountsByKey.map { (key, count) ->
                    ExternalPlayCount(songId = key.first, year = key.second, month = key.third, count = count)
                },
            searchHistory = searchHistory,
        )
    }

    private fun extractBitChordSearchHistory(settings: Map<String, JsonElement>): List<String> {
        val candidate =
            settings["search_history"]
                ?: settings["recent_searches"]
                ?: return emptyList()
        return when (candidate) {
            is JsonArray ->
                candidate.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }.filter { it.isNotEmpty() }

            is JsonPrimitive -> {
                val raw = candidate.contentOrNull?.trim().orEmpty()
                if (raw.startsWith("[")) {
                    runCatching {
                        json.parseToJsonElement(raw).jsonArray
                            .mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                            .filter { it.isNotEmpty() }
                    }.getOrDefault(emptyList())
                } else {
                    raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
                }
            }

            is JsonObject -> {
                val type = candidate["type"]?.jsonPrimitive?.contentOrNull
                when (type) {
                    "stringSet" ->
                        (candidate["values"] as? JsonArray)
                            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                            ?.filter { it.isNotEmpty() }
                            .orEmpty()

                    "string" -> {
                        val raw = candidate["value"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (raw.startsWith("[")) {
                            runCatching {
                                json.parseToJsonElement(raw).jsonArray
                                    .mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                                    .filter { it.isNotEmpty() }
                            }.getOrDefault(emptyList())
                        } else {
                            raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        }
                    }

                    else -> emptyList()
                }
            }
        }
    }

    // =========================================================================
    // SQLite family detection & readers
    // =========================================================================

    private enum class SqliteSchemaFamily {
        INNERTUNE,
        SIMPMUSIC,
        VIMUSIC,
        KREATE,
        PRISM,
    }

    private fun readSqliteSnapshot(
        file: File,
        hintedSource: ExternalBackupSource?,
        sqliteOpener: SqliteOpener,
    ): ExternalLibrarySnapshot? =
        sqliteOpener.openReadOnly(file).use { db ->
            val tables = db.tableNames()
            val columnsByTable = tables.associateWith { db.tableColumns(it) }
            val family = detectSqliteFamily(columnsByTable) ?: return null
            when (family) {
                SqliteSchemaFamily.INNERTUNE -> {
                    val source = hintedSource ?: refineInnerTuneSource(columnsByTable)
                    readInnerTuneFamily(db, columnsByTable, source)
                }

                SqliteSchemaFamily.SIMPMUSIC -> readSimpMusic(db, columnsByTable)
                SqliteSchemaFamily.VIMUSIC -> readViMusicOrKreate(db, columnsByTable, isKreate = false, source = hintedSource ?: ExternalBackupSource.VIMUSIC)
                SqliteSchemaFamily.KREATE -> readViMusicOrKreate(db, columnsByTable, isKreate = true, source = hintedSource ?: ExternalBackupSource.KREATE)
                SqliteSchemaFamily.PRISM -> readPrismSqlite(db, columnsByTable)
            }
        }

    private fun detectSqliteFamily(columnsByTable: Map<String, Set<String>>): SqliteSchemaFamily? {
        fun has(
            table: String,
            vararg cols: String,
        ): Boolean = columnsByTable[table.lowercase()]?.containsAll(cols.map(String::lowercase)) == true

        return when {
            has("song", "id", "title", "liked") &&
                has("playlist", "id", "name") &&
                has("playlist_song_map", "playlistid", "songid", "position") -> SqliteSchemaFamily.INNERTUNE

            has("song", "videoid", "title", "liked") &&
                has("local_playlist", "id", "title") &&
                has("pair_song_local_playlist", "playlistid", "songid") -> SqliteSchemaFamily.SIMPMUSIC

            has("songs", "id", "title", "liked_at", "total_playtime") &&
                has("playlists", "id", "name") &&
                has("song_playlist_map", "song_id", "playlist_id", "position") -> SqliteSchemaFamily.KREATE

            has("song", "id", "title", "likedat", "totalplaytimems") &&
                has("playlist", "id", "name") &&
                has("songplaylistmap", "songid", "playlistid", "position") -> SqliteSchemaFamily.VIMUSIC

            has("songs", "id", "title", "artistname", "durationsec", "liked") &&
                has("play_events", "id", "songid", "timestamp", "playedms") -> SqliteSchemaFamily.PRISM

            else -> null
        }
    }

    private fun refineInnerTuneSource(columnsByTable: Map<String, Set<String>>): ExternalBackupSource {
        val tables = columnsByTable.keys
        val songCols = columnsByTable["song"].orEmpty()
        return when {
            "speed_dial_item" in tables && "recognition_history" in tables -> ExternalBackupSource.MOCHY
            "speed_dial" in tables || "recognition_history" in tables -> ExternalBackupSource.METROLIST
            "queue" in tables || "queue_song_map" in tables || "localpath" in songCols -> ExternalBackupSource.OUTERTUNE
            else -> ExternalBackupSource.INNERTUNE
        }
    }

    private fun readInnerTuneFamily(
        db: ReadOnlySqlite,
        columnsByTable: Map<String, Set<String>>,
        source: ExternalBackupSource,
    ): ExternalLibrarySnapshot {
        val artists =
            if ("artist" in columnsByTable) {
                val cols = columnsByTable.getValue("artist")
                db.query("SELECT * FROM artist").mapNotNull { row ->
                    val isLocal = "islocal" in cols && row.bool("isLocal")
                    if (isLocal) return@mapNotNull null
                    val id = row.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val name = row.text("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    ExternalArtist(
                        id = id,
                        name = name,
                        thumbnailUrl = if ("thumbnailurl" in cols) sanitizePortableUrl(row.text("thumbnailUrl")) else null,
                        channelId = if ("channelid" in cols) row.text("channelId") else null,
                        bookmarkedAt = if ("bookmarkedat" in cols) parseEpochMillis(row, "bookmarkedAt") else null,
                    )
                }
            } else {
                emptyList()
            }

        val albumArtistsByAlbumId = HashMap<String, MutableList<ExternalArtist>>()
        if ("album_artist_map" in columnsByTable && "artist" in columnsByTable) {
            val mapCols = columnsByTable.getValue("album_artist_map")
            if ("albumid" in mapCols && "artistid" in mapCols) {
                val orderClause =
                    when {
                        "order" in mapCols -> " ORDER BY m.albumId, m.`order`"
                        "position" in mapCols -> " ORDER BY m.albumId, m.position"
                        else -> ""
                    }
                db.query(
                    "SELECT m.albumId AS albumId, a.id AS artistId, a.name AS artistName " +
                        "FROM album_artist_map m JOIN artist a ON a.id = m.artistId$orderClause",
                ).forEach { row ->
                    val albumId = row.text("albumId")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                    val artistName = row.text("artistName")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                    val artistId = row.text("artistId")?.trim()?.takeIf { it.isNotEmpty() }
                    albumArtistsByAlbumId.getOrPut(albumId) { mutableListOf() }.add(
                        ExternalArtist(id = artistId, name = artistName),
                    )
                }
            }
        }

        val albums =
            if ("album" in columnsByTable) {
                val cols = columnsByTable.getValue("album")
                db.query("SELECT * FROM album").mapNotNull { row ->
                    val isLocal = "islocal" in cols && row.bool("isLocal")
                    if (isLocal) return@mapNotNull null
                    val id = row.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val title = row.text("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    ExternalAlbum(
                        id = id,
                        title = title,
                        artists = albumArtistsByAlbumId[id].orEmpty(),
                        playlistId = if ("playlistid" in cols) row.text("playlistId") else null,
                        year = if ("year" in cols) row.int("year") else null,
                        thumbnailUrl = if ("thumbnailurl" in cols) sanitizePortableUrl(row.text("thumbnailUrl")) else null,
                        songCount = if ("songcount" in cols) row.int("songCount") ?: 0 else 0,
                        durationSec = if ("duration" in cols) row.int("duration") ?: 0 else 0,
                        explicit = "explicit" in cols && row.bool("explicit"),
                        bookmarkedAt = if ("bookmarkedat" in cols) parseEpochMillis(row, "bookmarkedAt") else null,
                        likedDate = if ("likeddate" in cols) parseEpochMillis(row, "likedDate") else null,
                        inLibrary = if ("inlibrary" in cols) parseEpochMillis(row, "inLibrary") else null,
                    )
                }
            } else {
                emptyList()
            }

        val songArtistsBySongId = HashMap<String, MutableList<ExternalArtist>>()
        if ("song_artist_map" in columnsByTable && "artist" in columnsByTable) {
            val mapCols = columnsByTable.getValue("song_artist_map")
            if ("songid" in mapCols && "artistid" in mapCols) {
                val orderClause = if ("position" in mapCols) " ORDER BY m.songId, m.position" else ""
                db.query(
                    "SELECT m.songId AS songId, a.id AS artistId, a.name AS artistName " +
                        "FROM song_artist_map m JOIN artist a ON a.id = m.artistId$orderClause",
                ).forEach { row ->
                    val songId = row.text("songId")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                    val artistName = row.text("artistName")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                    val artistId = row.text("artistId")?.trim()?.takeIf { it.isNotEmpty() }
                    songArtistsBySongId.getOrPut(songId) { mutableListOf() }.add(
                        ExternalArtist(id = artistId, name = artistName),
                    )
                }
            }
        }

        val songCols = columnsByTable.getValue("song")
        val songs =
            db.query("SELECT * FROM song").mapNotNull { row ->
                val isLocal = "islocal" in songCols && row.bool("isLocal")
                if (isLocal) return@mapNotNull null
                val id = row.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val title = row.text("title")?.trim().orEmpty().ifEmpty { id }
                val isVideo =
                    ("ismusicvideo" in songCols && row.bool("isMusicVideo")) ||
                        ("isvideo" in songCols && row.bool("isVideo"))
                val isPodcast =
                    ("ispodcast" in songCols && row.bool("isPodcast")) ||
                        ("isepisode" in songCols && row.bool("isEpisode"))
                ExternalSong(
                    id = id,
                    title = title,
                    artists = songArtistsBySongId[id].orEmpty(),
                    albumId = if ("albumid" in songCols) row.text("albumId")?.trim()?.takeIf { it.isNotEmpty() } else null,
                    albumName = if ("albumname" in songCols) row.text("albumName")?.trim()?.takeIf { it.isNotEmpty() } else null,
                    durationSec = if ("duration" in songCols) row.int("duration") ?: -1 else -1,
                    thumbnailUrl = if ("thumbnailurl" in songCols) sanitizePortableUrl(row.text("thumbnailUrl")) else null,
                    explicit = "explicit" in songCols && row.bool("explicit"),
                    year = if ("year" in songCols) row.int("year") else null,
                    liked = row.bool("liked"),
                    likedDate = if ("likeddate" in songCols) parseEpochMillis(row, "likedDate") else null,
                    inLibrary = if ("inlibrary" in songCols) parseEpochMillis(row, "inLibrary") else null,
                    totalPlayTimeMs = if ("totalplaytime" in songCols) (row.long("totalPlayTime") ?: 0L).coerceAtLeast(0L) else 0L,
                    isLocal = false,
                    isMusicVideo = isVideo,
                    isPodcast = isPodcast,
                )
            }

        val playlistSongsByPlaylistId = HashMap<String, MutableList<String>>()
        if ("playlist_song_map" in columnsByTable) {
            db.query("SELECT playlistId, songId FROM playlist_song_map ORDER BY playlistId, position").forEach { row ->
                val playlistId = row.text("playlistId") ?: return@forEach
                val songId = row.text("songId")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                playlistSongsByPlaylistId.getOrPut(playlistId) { mutableListOf() }.add(songId)
            }
        }

        val playlistCols = columnsByTable.getValue("playlist")
        val playlists =
            db.query("SELECT * FROM playlist").mapNotNull { row ->
                val id = row.text("id") ?: return@mapNotNull null
                val name = row.text("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val browseId = if ("browseid" in playlistCols) row.text("browseId")?.trim()?.takeIf { it.isNotEmpty() } else null
                ExternalPlaylist(
                    name = name,
                    browseId = browseId,
                    songIds = playlistSongsByPlaylistId[id].orEmpty(),
                    isEditable = if ("iseditable" in playlistCols) row.bool("isEditable") else true,
                    createdAt = if ("createdat" in playlistCols) parseEpochMillis(row, "createdAt") else null,
                    lastUpdateTime = if ("lastupdatetime" in playlistCols) parseEpochMillis(row, "lastUpdateTime") else null,
                    bookmarkedAt = if ("bookmarkedat" in playlistCols) parseEpochMillis(row, "bookmarkedAt") else null,
                    thumbnailUrl = if ("thumbnailurl" in playlistCols) sanitizePortableUrl(row.text("thumbnailUrl")) else null,
                )
            }

        val events =
            if ("event" in columnsByTable) {
                val cols = columnsByTable.getValue("event")
                if ("songid" in cols && "timestamp" in cols && "playtime" in cols) {
                    db.query("SELECT songId, timestamp, playTime FROM event").mapNotNull { row ->
                        val songId = row.text("songId")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        val ts = parseEpochMillis(row, "timestamp") ?: return@mapNotNull null
                        val pt = (row.long("playTime") ?: 0L).coerceAtLeast(0L)
                        ExternalEvent(songId = songId, timestampMs = ts, playTimeMs = pt)
                    }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

        val playCounts =
            if ("playcount" in columnsByTable) {
                val cols = columnsByTable.getValue("playcount")
                if ("song" in cols && "year" in cols && "month" in cols && "count" in cols) {
                    db.query("SELECT song, year, month, count FROM playCount").mapNotNull { row ->
                        val songId = row.text("song")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        val year = row.int("year") ?: return@mapNotNull null
                        val month = row.int("month") ?: return@mapNotNull null
                        val count = row.int("count") ?: return@mapNotNull null
                        if (year <= 0 || month !in 1..12 || count <= 0) return@mapNotNull null
                        ExternalPlayCount(songId = songId, year = year, month = month, count = count)
                    }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

        val searchHistory =
            if ("search_history" in columnsByTable && "query" in columnsByTable.getValue("search_history")) {
                db.query("SELECT query FROM search_history").mapNotNull { it.text("query")?.trim()?.takeIf { q -> q.isNotEmpty() } }
            } else {
                emptyList()
            }

        return ExternalLibrarySnapshot(
            source = source,
            songs = songs,
            artists = artists,
            albums = albums,
            playlists = playlists,
            events = events,
            playCounts = playCounts,
            searchHistory = searchHistory,
        )
    }

    private fun readSimpMusic(
        db: ReadOnlySqlite,
        columnsByTable: Map<String, Set<String>>,
    ): ExternalLibrarySnapshot {
        val songCols = columnsByTable.getValue("song")
        val songs =
            db.query("SELECT * FROM song").mapNotNull { row ->
                val id = row.text("videoId")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val title = row.text("title")?.trim().orEmpty().ifEmpty { id }
                val artistNames = parseJsonStringList(if ("artistname" in songCols) row.text("artistName") else null)
                val artistIds = parseJsonStringList(if ("artistid" in songCols) row.text("artistId") else null)
                val artists =
                    artistNames.mapIndexed { idx, name ->
                        ExternalArtist(id = artistIds.getOrNull(idx)?.takeIf { it.isNotBlank() }, name = name)
                    }
                val duration =
                    when {
                        "durationseconds" in songCols -> row.int("durationSeconds") ?: -1
                        "duration" in songCols -> parseDurationSeconds(row.text("duration")) ?: -1
                        else -> -1
                    }
                val thumb =
                    sanitizePortableUrl(
                        when {
                            "thumbnails" in songCols -> row.text("thumbnails")
                            "thumbnailurl" in songCols -> row.text("thumbnailUrl")
                            else -> null
                        },
                    )
                val totalPlayTime =
                    when {
                        "totalplaytime" in songCols -> (row.long("totalPlayTime") ?: 0L).coerceAtLeast(0L)
                        else -> 0L
                    }
                ExternalSong(
                    id = id,
                    title = title,
                    artists = artists,
                    albumId = if ("albumid" in songCols) row.text("albumId")?.trim()?.takeIf { it.isNotEmpty() } else null,
                    albumName = if ("album" in songCols) row.text("album")?.trim()?.takeIf { it.isNotEmpty() } else null,
                    durationSec = duration,
                    thumbnailUrl = thumb,
                    liked = row.bool("liked"),
                    inLibrary = if ("inlibrary" in songCols) parseEpochMillis(row, "inLibrary") else null,
                    totalPlayTimeMs = totalPlayTime,
                )
            }

        val playlistSongs = HashMap<String, MutableList<String>>()
        val pairCols = columnsByTable["pair_song_local_playlist"].orEmpty()
        val pairOrderClause = if ("position" in pairCols) " ORDER BY playlistId, position" else ""
        db.query("SELECT playlistId, songId FROM pair_song_local_playlist$pairOrderClause").forEach { row ->
            val pid = row.text("playlistId") ?: return@forEach
            val sid = row.text("songId")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            playlistSongs.getOrPut(pid) { mutableListOf() }.add(sid)
        }

        val lpCols = columnsByTable.getValue("local_playlist")
        val playlists =
            db.query("SELECT * FROM local_playlist").mapNotNull { row ->
                val id = row.text("id") ?: return@mapNotNull null
                val title = row.text("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val browseId = if ("youtubeplaylistid" in lpCols) row.text("youtubePlaylistId")?.trim()?.takeIf { it.isNotEmpty() } else null
                ExternalPlaylist(
                    name = title,
                    browseId = browseId,
                    songIds = playlistSongs[id].orEmpty(),
                    thumbnailUrl = if ("thumbnail" in lpCols) sanitizePortableUrl(row.text("thumbnail")) else null,
                    localCopy = browseId != null,
                )
            }

        val searchHistory =
            if ("search_history" in columnsByTable && "query" in columnsByTable.getValue("search_history")) {
                db.query("SELECT query FROM search_history").mapNotNull { it.text("query")?.trim()?.takeIf { q -> q.isNotEmpty() } }
            } else {
                emptyList()
            }

        return ExternalLibrarySnapshot(
            source = ExternalBackupSource.SIMPMUSIC,
            songs = songs,
            playlists = playlists,
            searchHistory = searchHistory,
        )
    }

    private fun readViMusicOrKreate(
        db: ReadOnlySqlite,
        columnsByTable: Map<String, Set<String>>,
        isKreate: Boolean,
        source: ExternalBackupSource,
    ): ExternalLibrarySnapshot {
        val songTable = if (isKreate) "songs" else "song"
        val playlistTable = if (isKreate) "playlists" else "playlist"
        val mapTable = if (isKreate) "song_playlist_map" else "songplaylistmap"
        val eventTable = if (isKreate) "events" else "event"
        val searchTable = if (isKreate) "search_queries" else "searchquery"

        val songCols = columnsByTable.getValue(songTable)
        val songs =
            db.query("SELECT * FROM $songTable").mapNotNull { row ->
                val id = row.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                // ViMusic/Kreate prefix local files with "LOCAL:" or similar
                if (id.startsWith("LOCAL", ignoreCase = true)) return@mapNotNull null
                val title = row.text("title")?.trim().orEmpty().ifEmpty { id }
                val artistsText =
                    row.text(if (isKreate) "artists_text" else "artistsText")
                        ?.trim()
                        .orEmpty()
                val artists =
                    if (artistsText.isNotEmpty()) {
                        artistsText.split(",", ";", "&").map { it.trim() }.filter { it.isNotEmpty() }
                            .map { ExternalArtist(id = null, name = it) }
                    } else {
                        emptyList()
                    }
                val durationSec =
                    row.text(if (isKreate) "duration_text" else "durationText")?.let(::parseDurationSeconds)
                        ?: row.int("duration")
                        ?: -1
                val likedAt = parseEpochMillis(row, if (isKreate) "liked_at" else "likedAt")
                // In ViMusic / RiMusic / Kreate, likedAt == -1 indicates a dislike, NOT a like.
                val liked = likedAt != null && likedAt > 0L
                val totalPlayTimeMs = (row.long(if (isKreate) "total_playtime" else "totalPlayTimeMs") ?: 0L).coerceAtLeast(0L)
                val thumbnailUrl = sanitizePortableUrl(row.text(if (isKreate) "thumbnail_url" else "thumbnailUrl"))
                ExternalSong(
                    id = id,
                    title = title,
                    artists = artists,
                    durationSec = durationSec,
                    thumbnailUrl = thumbnailUrl,
                    liked = liked,
                    likedDate = if (liked) likedAt else null,
                    totalPlayTimeMs = totalPlayTimeMs,
                )
            }

        val mapPlaylistCol = if (isKreate) "playlist_id" else "playlistId"
        val mapSongCol = if (isKreate) "song_id" else "songId"
        val playlistSongs = HashMap<String, MutableList<String>>()
        db.query("SELECT $mapPlaylistCol AS pid, $mapSongCol AS sid FROM $mapTable ORDER BY $mapPlaylistCol, position")
            .forEach { row ->
                val pid = row.text("pid") ?: return@forEach
                val sid = row.text("sid")?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                playlistSongs.getOrPut(pid) { mutableListOf() }.add(sid)
            }

        val playlistCols = columnsByTable.getValue(playlistTable)
        val browseIdCol = if (isKreate) "browse_id" else "browseId"
        val playlists =
            db.query("SELECT * FROM $playlistTable").mapNotNull { row ->
                val id = row.text("id") ?: return@mapNotNull null
                val name = row.text("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val browseId = if (browseIdCol.lowercase() in playlistCols) row.text(browseIdCol)?.trim()?.takeIf { it.isNotEmpty() } else null
                ExternalPlaylist(
                    name = name,
                    browseId = browseId,
                    songIds = playlistSongs[id].orEmpty(),
                    localCopy = browseId != null,
                )
            }

        val events =
            if (eventTable in columnsByTable) {
                val cols = columnsByTable.getValue(eventTable)
                val songCol = if ("song_id" in cols) "song_id" else "songId"
                val timeCol = if ("play_time" in cols) "play_time" else "playTime"
                if (songCol.lowercase() in cols && "timestamp" in cols && timeCol.lowercase() in cols) {
                    db.query("SELECT $songCol AS sid, timestamp, $timeCol AS pt FROM $eventTable").mapNotNull { row ->
                        val sid = row.text("sid")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        val ts = row.long("timestamp") ?: return@mapNotNull null
                        val pt = (row.long("pt") ?: 0L).coerceAtLeast(0L)
                        ExternalEvent(songId = sid, timestampMs = ts, playTimeMs = pt)
                    }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

        val searchHistory =
            if (searchTable in columnsByTable && "query" in columnsByTable.getValue(searchTable)) {
                db.query("SELECT query FROM $searchTable").mapNotNull { it.text("query")?.trim()?.takeIf { q -> q.isNotEmpty() } }
            } else {
                emptyList()
            }

        return ExternalLibrarySnapshot(
            source = source,
            songs = songs,
            playlists = playlists,
            events = events,
            searchHistory = searchHistory,
        )
    }

    private fun readPrismSqlite(
        db: ReadOnlySqlite,
        columnsByTable: Map<String, Set<String>>,
    ): ExternalLibrarySnapshot {
        val songCols = columnsByTable.getValue("songs")
        val songs =
            db.query("SELECT * FROM songs").mapNotNull { row ->
                val id = row.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val title = row.text("title")?.trim().orEmpty().ifEmpty { id }
                val artistName = row.text("artistName")?.trim().orEmpty()
                val artists =
                    if (artistName.isNotEmpty()) {
                        artistName.split(",", ";", "&").map { it.trim() }.filter { it.isNotEmpty() }
                            .map { ExternalArtist(id = null, name = it) }
                    } else {
                        emptyList()
                    }
                val liked = row.bool("liked")
                val likedAt = if ("likedat" in songCols) row.long("likedAt") else null
                ExternalSong(
                    id = id,
                    title = title,
                    artists = artists,
                    albumName = if ("albumname" in songCols) row.text("albumName") else null,
                    durationSec = row.int("durationSec") ?: -1,
                    thumbnailUrl = if ("thumbnailurl" in songCols) row.text("thumbnailUrl") else null,
                    liked = liked,
                    likedDate = if (liked) likedAt else null,
                )
            }

        val events =
            db.query("SELECT songId, timestamp, playedMs FROM play_events").mapNotNull { row ->
                val songId = row.text("songId")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val ts = row.long("timestamp") ?: return@mapNotNull null
                val pt = (row.long("playedMs") ?: 0L).coerceAtLeast(0L)
                ExternalEvent(songId = songId, timestampMs = ts, playTimeMs = pt)
            }

        return ExternalLibrarySnapshot(
            source = ExternalBackupSource.PRISM,
            songs = songs,
            events = events,
        )
    }

    private fun mergePrismJsonEntries(
        file: File,
        entries: Set<String>,
        base: ExternalLibrarySnapshot?,
    ): ExternalLibrarySnapshot? {
        val songsById = (base?.songs.orEmpty()).associateByTo(LinkedHashMap()) { it.id }
        val playlists = (base?.playlists.orEmpty()).toMutableList()
        val jsonEntries = listOf(PRISM_LOCAL_LIBRARY_ENTRY, PRISM_REMOTE_LIBRARY_ENTRY).filter { it in entries }
        for (entryName in jsonEntries) {
            val raw = readZipTextEntry(file, entryName, MAX_JSON_BYTES) ?: continue
            val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
            val playlistArray = root["playlists"] as? JsonArray ?: continue
            for (item in playlistArray) {
                val obj = item as? JsonObject ?: continue
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val browseId = obj["browseId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                val memberIds = mutableListOf<String>()
                val songArr = obj["songs"] as? JsonArray
                songArr?.forEach { songEl ->
                    val s = songEl as? JsonObject ?: return@forEach
                    val sid = s["id"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                    memberIds.add(sid)
                    if (sid !in songsById) {
                        val artistName = s["artist"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        songsById[sid] =
                            ExternalSong(
                                id = sid,
                                title = s["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { sid },
                                artists = if (artistName.isNotEmpty()) listOf(ExternalArtist(null, artistName)) else emptyList(),
                                durationSec = s["durationSec"]?.jsonPrimitive?.intOrNull ?: -1,
                                thumbnailUrl = s["thumbnailUrl"]?.jsonPrimitive?.contentOrNull,
                                liked = s["liked"]?.jsonPrimitive?.booleanOrNull == true,
                            )
                    }
                }
                playlists.add(ExternalPlaylist(name = name, browseId = browseId, songIds = memberIds, localCopy = browseId != null))
            }
        }
        if (songsById.isEmpty() && playlists.isEmpty() && base == null) return null
        return ExternalLibrarySnapshot(
            source = ExternalBackupSource.PRISM,
            songs = songsById.values.toList(),
            artists = base?.artists.orEmpty(),
            albums = base?.albums.orEmpty(),
            playlists = playlists,
            events = base?.events.orEmpty(),
            playCounts = base?.playCounts.orEmpty(),
            searchHistory = base?.searchHistory.orEmpty(),
        )
    }

    // =========================================================================
    // Helpers & ZIP safety
    // =========================================================================

    private fun extractMetrolistLikedSongIds(settingsJson: String): Set<String> {
        val root = runCatching { json.parseToJsonElement(settingsJson).jsonObject }.getOrNull() ?: return emptySet()
        val rawLikedElement: JsonElement? =
            (root["entries"] as? JsonArray)
                ?.firstOrNull { el ->
                    (el as? JsonObject)?.get("key")?.jsonPrimitive?.contentOrNull == "likedSongsJson"
                }
                ?.let { (it as? JsonObject)?.get("value") }
                ?: root["likedSongsJson"]
        val likedArray: JsonArray =
            when (rawLikedElement) {
                is JsonArray -> rawLikedElement
                is JsonPrimitive -> {
                    val rawValue = rawLikedElement.contentOrNull ?: return emptySet()
                    runCatching { json.parseToJsonElement(rawValue).jsonArray }.getOrNull() ?: return emptySet()
                }
                else -> return emptySet()
            }
        return likedArray.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                is JsonObject ->
                    (item["id"] ?: item["videoId"])
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                else -> null
            }
        }.toSet()
    }

    private fun extractSqliteEntryWithSidecars(
        file: File,
        entries: Set<String>,
        entryName: String,
        destination: File,
        maxBytes: Long,
    ): File? {
        val dbFile = extractZipEntryToFile(file, entryName, destination, maxBytes) ?: return null
        val walEntry = "$entryName-wal"
        if (walEntry in entries) {
            extractZipEntryToFile(file, walEntry, File("${destination.path}-wal"), maxBytes)
        }
        val journalEntry = "$entryName-journal"
        if (journalEntry in entries) {
            extractZipEntryToFile(file, journalEntry, File("${destination.path}-journal"), maxBytes)
        }
        return dbFile
    }

    private fun detectSourceHintFromPreferencesPb(file: File): ExternalBackupSource? {
        val raw =
            runCatching {
                readZipBytesEntry(file, SETTINGS_PB_FILENAME, 256L * 1024L)
                    ?.toString(Charsets.ISO_8859_1)
                    ?.lowercase()
            }.getOrNull() ?: return null
        return when {
            "opentune" in raw -> ExternalBackupSource.OPENTUNE
            "outertune" in raw -> ExternalBackupSource.OUTERTUNE
            "metrolist" in raw -> ExternalBackupSource.METROLIST
            "mochy" in raw -> ExternalBackupSource.MOCHY
            else -> null
        }
    }

    private fun parseEpochMillis(
        row: SqliteRow,
        column: String,
    ): Long? {
        row.long(column)?.let { raw ->
            return when {
                raw in 1_000_000_000L..9_999_999_999L -> raw * 1000L
                else -> raw
            }
        }
        val text = row.text(column)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    private fun sanitizePortableUrl(raw: String?): String? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = clean.lowercase()
        if (lower.startsWith("content://") || lower.startsWith("file://")) return null
        return clean
    }

    private fun scanZipEntries(file: File): Set<String> {
        val randomAccess =
            try {
                ZipFile(file).use { zip ->
                    if (zip.size() > MAX_ZIP_ENTRIES) {
                        throw BackupLimitExceededException("Archive contains too many entries")
                    }
                    val entries = LinkedHashSet<String>(zip.size().coerceAtMost(MAX_ZIP_ENTRIES))
                    val enumEntries = zip.entries()
                    var count = 0
                    while (enumEntries.hasMoreElements()) {
                        count++
                        if (count > MAX_ZIP_ENTRIES) {
                            throw BackupLimitExceededException("Archive contains too many entries")
                        }
                        val entry = enumEntries.nextElement()
                        val normalized = normalizeZipEntryName(entry.name)
                        if (normalized != null && !entry.isDirectory) {
                            entries.add(normalized)
                        }
                    }
                    entries
                }
            } catch (e: BackupLimitExceededException) {
                throw e
            } catch (_: ZipException) {
                null
            } catch (_: IOException) {
                null
            }
        if (randomAccess != null) return randomAccess

        val entries = LinkedHashSet<String>()
        ZipInputStream(file.inputStream().buffered()).use { zip ->
            var count = 0
            var entry = zip.nextEntry
            while (entry != null) {
                count++
                if (count > MAX_ZIP_ENTRIES) {
                    throw BackupLimitExceededException("Archive contains too many entries")
                }
                val normalized = normalizeZipEntryName(entry.name)
                if (normalized != null && !entry.isDirectory) {
                    entries.add(normalized)
                }
                entry = zip.nextEntry
            }
        }
        return entries
    }

    private fun findZipEntry(
        zip: ZipFile,
        targetName: String,
    ): ZipEntry? {
        zip.getEntry(targetName)?.let { direct ->
            if (!direct.isDirectory && normalizeZipEntryName(direct.name) == targetName) {
                return direct
            }
        }
        val enumEntries = zip.entries()
        while (enumEntries.hasMoreElements()) {
            val entry = enumEntries.nextElement()
            if (!entry.isDirectory && normalizeZipEntryName(entry.name) == targetName) {
                return entry
            }
        }
        return null
    }

    private fun readZipBytesEntry(
        file: File,
        targetName: String,
        maxBytes: Long,
    ): ByteArray? {
        try {
            return ZipFile(file).use { zip ->
                val entry = findZipEntry(zip, targetName) ?: return@use null
                zip.getInputStream(entry).use { input ->
                    readBoundedBytes(input, maxBytes)
                }
            }
        } catch (e: BackupLimitExceededException) {
            throw e
        } catch (_: ZipException) {
            // Fall back to sequential stream scan for non-standard archives.
        } catch (_: IOException) {
            // Fall back to sequential stream scan.
        }
        ZipInputStream(file.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && normalizeZipEntryName(entry.name) == targetName) {
                    return readBoundedBytes(zip, maxBytes)
                }
                entry = zip.nextEntry
            }
        }
        return null
    }

    private fun readZipTextEntry(
        file: File,
        targetName: String,
        maxBytes: Long,
    ): String? = readZipBytesEntry(file, targetName, maxBytes)?.toString(Charsets.UTF_8)

    private fun extractZipEntryToFile(
        file: File,
        targetName: String,
        destination: File,
        maxBytes: Long,
    ): File? {
        try {
            return ZipFile(file).use { zip ->
                val entry = findZipEntry(zip, targetName) ?: return@use null
                destination.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    destination.outputStream().buffered().use { out ->
                        copyBounded(input, out, maxBytes)
                    }
                }
                destination
            }
        } catch (e: BackupLimitExceededException) {
            throw e
        } catch (_: ZipException) {
            // Fall back to sequential stream scan for non-standard archives.
        } catch (_: IOException) {
            // Fall back to sequential stream scan.
        }
        ZipInputStream(file.inputStream().buffered()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && normalizeZipEntryName(entry.name) == targetName) {
                    destination.parentFile?.mkdirs()
                    destination.outputStream().buffered().use { out ->
                        copyBounded(zip, out, maxBytes)
                    }
                    return destination
                }
                entry = zip.nextEntry
            }
        }
        return null
    }

    internal fun normalizeZipEntryName(rawName: String): String? {
        val cleaned = rawName.replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty()) return null
        val segments = cleaned.split('/')
        if (segments.any { it == ".." || it == "." || it.isEmpty() }) return null
        return cleaned
    }

    private fun readBoundedBytes(
        input: InputStream,
        maxBytes: Long,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        copyBounded(input, out, maxBytes)
        return out.toByteArray()
    }

    private fun copyBounded(
        input: InputStream,
        output: java.io.OutputStream,
        maxBytes: Long,
    ) {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes || total > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                throw BackupLimitExceededException("Backup entry exceeds maximum allowed size")
            }
            output.write(buffer, 0, read)
        }
    }

    private fun hasSqliteHeader(file: File): Boolean {
        if (!file.isFile || file.length() < SQLITE_HEADER.size) return false
        val header = ByteArray(SQLITE_HEADER.size)
        file.inputStream().use { if (it.read(header) != header.size) return false }
        return header.contentEquals(SQLITE_HEADER)
    }

    private fun parseYearMonth(monthStr: String): Pair<Int, Int>? {
        val parts = monthStr.trim().split('-')
        if (parts.size != 2) return null
        val year = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        if (year !in 1970..2200 || month !in 1..12) return null
        return year to month
    }

    private fun parseDateToNoonUtcMs(dateKey: String): Long? =
        runCatching {
            LocalDate.parse(dateKey.trim()).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        }.getOrNull()

    private fun parseDurationSeconds(text: String?): Int? {
        val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toIntOrNull()?.let { return it }
        val parts = raw.split(':').map { it.trim().toIntOrNull() ?: return null }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> null
        }
    }

    private fun parseJsonStringList(raw: String?): List<String> {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        if (text.startsWith("[")) {
            val parsed =
                runCatching {
                    json.parseToJsonElement(text).jsonArray
                        .mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                        .filter { it.isNotEmpty() }
                }.getOrNull()
            if (parsed != null) return parsed
        }
        return text.split(",", ";").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private class BackupLimitExceededException(message: String) : IOException(message)
}
