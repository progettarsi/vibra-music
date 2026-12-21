/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import moe.rukamori.archivetune.backup.BackupArchiveCategory
import moe.rukamori.archivetune.backup.BackupArchiveRepository
import moe.rukamori.archivetune.db.InternalDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.time.ZoneOffset
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExternalBackupImportTest {
    @get:Rule val temp = TemporaryFolder()

    private val jdbcOpener =
        SqliteOpener { file ->
            val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
            object : ReadOnlySqlite {
                override fun query(
                    sql: String,
                    args: Array<String>,
                ): List<SqliteRow> {
                    val out = mutableListOf<SqliteRow>()
                    conn.prepareStatement(sql).use { ps ->
                        args.forEachIndexed { idx, arg -> ps.setString(idx + 1, arg) }
                        ps.executeQuery().use { rs ->
                            val meta = rs.metaData
                            val colCount = meta.columnCount
                            val names = Array(colCount) { i -> meta.getColumnName(i + 1).lowercase() }
                            while (rs.next()) {
                                val map = HashMap<String, Any?>(colCount * 2)
                                for (i in 0 until colCount) {
                                    map[names[i]] = rs.getObject(i + 1)
                                }
                                out.add(SqliteRow(map))
                            }
                        }
                    }
                    return out
                }

                override fun close() = conn.close()
            }
        }

    @Test
    fun manifestRoundTripPreservesFieldsAndIgnoresUnknownKeys() {
        val original =
            VibraBackupManifest(
                appVersion = "2.0.0",
                dbVersion = 45,
                exportedAt = "2026-12-01T10:00:00Z",
                sections = listOf("library", "settings"),
            )
        val decoded = VibraBackupManifest.decodeOrNull(original.encodeToJson())
        assertEquals(original, decoded)

        val futureJson =
            """{"app":"vibra","formatVersion":3,"platform":"desktop","dbVersion":48,"algoWeightsVersion":1}"""
        val future = VibraBackupManifest.decodeOrNull(futureJson)
        assertNotNull(future)
        assertTrue(future!!.isVibraApp)
        assertEquals("desktop", future.platform)
        assertEquals(48, future.dbVersion)
    }

    @Test
    fun snifferRecognizesNativeVibraByManifestXmlOrVibraTables() {
        val work = temp.newFolder("work-native")

        // 1. Library-only Vibra backup with manifest (no settings.xml!)
        val db = createSqliteFile("vibra-only.db") { c ->
            c.exec("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT, liked INTEGER)")
            c.exec("CREATE TABLE playlist (id TEXT PRIMARY KEY, name TEXT)")
            c.exec("CREATE TABLE playlist_song_map (playlistId TEXT, songId TEXT, position INTEGER)")
        }
        val manifestZip =
            createZip("vibra-manifest.backup") { zip ->
                zip.putText(
                    VibraBackupManifest.FILENAME,
                    VibraBackupManifest(appVersion = "2.0.0", dbVersion = 45, sections = listOf("library")).encodeToJson(),
                )
                zip.putFile(InternalDatabase.DB_NAME, db)
            }
        val detectedManifest = ExternalBackupReader.inspect(manifestZip, work, jdbcOpener)
        assertTrue(detectedManifest is DetectedBackup.NativeVibra)
        assertEquals(
            setOf(BackupArchiveCategory.LIBRARY, BackupArchiveCategory.DOWNLOADS),
            (detectedManifest as DetectedBackup.NativeVibra).availableCategories,
        )

        // 2a. Legacy Vibra backup with settings.xml + Vibra-exclusive table -> NativeVibra
        val vibraTableDb = createSqliteFile("vibra-algo.db") { c ->
            c.exec("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT, liked INTEGER)")
            c.exec("CREATE TABLE playlist (id TEXT PRIMARY KEY, name TEXT)")
            c.exec("CREATE TABLE playlist_song_map (playlistId TEXT, songId TEXT, position INTEGER)")
            c.exec("CREATE TABLE algo_signal (id INTEGER PRIMARY KEY, songId TEXT)")
        }
        val legacyVibraXmlZip =
            createZip("legacy-vibra-xml.backup") { zip ->
                zip.putText(
                    BackupArchiveRepository.SETTINGS_XML_FILENAME,
                    """<?xml version="1.0" encoding="utf-8"?><ArchiveTuneBackup><Settings/></ArchiveTuneBackup>""",
                )
                zip.putFile(InternalDatabase.DB_NAME, vibraTableDb)
            }
        val detectedLegacyVibraXml = ExternalBackupReader.inspect(legacyVibraXmlZip, work, jdbcOpener)
        assertTrue(detectedLegacyVibraXml is DetectedBackup.NativeVibra)

        // 2b. Settings-only XML backup (no song.db) -> NativeVibra (settings/account only)
        val settingsOnlyXmlZip =
            createZip("settings-only-xml.backup") { zip ->
                zip.putText(
                    BackupArchiveRepository.SETTINGS_XML_FILENAME,
                    """<?xml version="1.0" encoding="utf-8"?><ArchiveTuneBackup><Settings/></ArchiveTuneBackup>""",
                )
            }
        val detectedSettingsOnly = ExternalBackupReader.inspect(settingsOnlyXmlZip, work, jdbcOpener)
        assertTrue(detectedSettingsOnly is DetectedBackup.NativeVibra)
        assertEquals(
            setOf(BackupArchiveCategory.SETTINGS, BackupArchiveCategory.ACCOUNT),
            (detectedSettingsOnly as DetectedBackup.NativeVibra).availableCategories,
        )

        // 2c. Upstream ArchiveTune backup (settings.xml + song.db WITHOUT Vibra tables) -> External(ARCHIVETUNE)
        val archiveTuneDb = createSqliteFile("archivetune-upstream.db") { c ->
            c.exec("CREATE TABLE artist (id TEXT PRIMARY KEY, name TEXT, thumbnailUrl TEXT, isLocal INTEGER DEFAULT 0)")
            c.exec("CREATE TABLE album (id TEXT PRIMARY KEY, title TEXT, inLibrary INTEGER, isLocal INTEGER DEFAULT 0)")
            c.exec("CREATE TABLE album_artist_map (albumId TEXT, artistId TEXT, `order` INTEGER)")
            c.exec("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT, albumId TEXT, liked INTEGER, inLibrary INTEGER)")
            c.exec("CREATE TABLE playlist (id TEXT PRIMARY KEY, name TEXT, browseId TEXT)")
            c.exec("CREATE TABLE playlist_song_map (playlistId TEXT, songId TEXT, position INTEGER)")
            c.exec("INSERT INTO artist VALUES ('UC_AT1', 'Nujabes', 'https://img/nuj.jpg', 0)")
            c.exec("INSERT INTO album VALUES ('MPREb_AT1', 'Modal Soul', 1700000000000, 0)")
            c.exec("INSERT INTO album_artist_map VALUES ('MPREb_AT1', 'UC_AT1', 0)")
            c.exec("INSERT INTO song VALUES ('atSong1', 'Feather', 'MPREb_AT1', 1, 1700000000000)")
            c.exec("INSERT INTO playlist VALUES ('LP_AT1', 'ArchiveTune Favs', NULL)")
            c.exec("INSERT INTO playlist_song_map VALUES ('LP_AT1', 'atSong1', 0)")
        }
        val archiveTuneZip =
            createZip("archivetune-upstream.backup") { zip ->
                zip.putText(
                    BackupArchiveRepository.SETTINGS_XML_FILENAME,
                    """<?xml version="1.0" encoding="utf-8"?><ArchiveTuneBackup><Settings/></ArchiveTuneBackup>""",
                )
                zip.putFile(InternalDatabase.DB_NAME, archiveTuneDb)
            }
        val detectedArchiveTune = ExternalBackupReader.inspect(archiveTuneZip, work, jdbcOpener)
        assertTrue(detectedArchiveTune is DetectedBackup.External)
        assertEquals(ExternalBackupSource.ARCHIVETUNE, (detectedArchiveTune as DetectedBackup.External).source)

        val archiveTuneSnap = ExternalBackupReader.readExternalSnapshot(archiveTuneZip, work, jdbcOpener)
        withVibraDb { conn, vdb ->
            val summary = ExternalLibraryMerger.merge(vdb, archiveTuneSnap, nowMs = 1_760_000_000_000L)
            assertEquals(1, summary.songsAdded)
            assertEquals(1, summary.albumsAdded)
            assertEquals(1, summary.playlistsImported)
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM album WHERE id = 'MPREb_AT1' AND bookmarkedAt IS NOT NULL"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM album_artist_map WHERE albumId = 'MPREb_AT1' AND artistId = 'UC_AT1'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM playlist WHERE name = 'ArchiveTune Favs' AND bookmarkedAt IS NOT NULL"))
        }

        // 3. Legacy library-only Vibra backup with algo_signal table (no manifest, no xml)
        val algoZip = createZip("legacy-algo.backup") { zip -> zip.putFile(InternalDatabase.DB_NAME, vibraTableDb) }
        val detectedAlgo = ExternalBackupReader.inspect(algoZip, work, jdbcOpener)
        assertTrue(detectedAlgo is DetectedBackup.NativeVibra)
    }

    @Test
    fun bitChordJsonImportsMonthlyPlayCountsDailyEventsAndSearchHistory() {
        val work = temp.newFolder("work-bitchord")
        val jsonFile = temp.newFile("bitchord-backup-2026-12-01.json")
        jsonFile.writeText(
            """
            {
              "app": "bitchord",
              "version": 1,
              "versionName": "1.5.0",
              "exportedAt": "2026-12-01T09:00:00Z",
              "settings": {
                "theme": { "type": "string", "value": "dark" },
                "search_history": { "type": "stringSet", "values": ["daft punk", "ambient"] }
              },
              "listening": [
                {
                  "version": 1,
                  "month": "2026-11",
                  "tracks": [
                    {
                      "id": "ytSong00001",
                      "title": "Instant Crush",
                      "artist": "Daft Punk",
                      "artistId": "UC_daft",
                      "album": "Random Access Memories",
                      "albumId": "MPREb_ram",
                      "art": "https://img/ram.jpg",
                      "ms": 337000,
                      "plays": 3,
                      "last": 1794700800000,
                      "days": {
                        "2026-11-10": { "ms": 200000, "plays": 2 },
                        "2026-11-12": { "ms": 137000, "plays": 1 }
                      }
                    }
                  ],
                  "artists": [{ "name": "Daft Punk", "id": "UC_daft", "art": "https://img/dp.jpg", "ms": 337000, "plays": 3 }],
                  "albums": [{ "name": "Random Access Memories", "id": "MPREb_ram", "art": "https://img/ram.jpg", "ms": 337000, "plays": 3 }]
                }
              ]
            }
            """.trimIndent(),
        )

        val detected = ExternalBackupReader.inspect(jsonFile, work, jdbcOpener)
        assertTrue(detected is DetectedBackup.External)
        val external = detected as DetectedBackup.External
        assertEquals(ExternalBackupSource.BITCHORD, external.source)
        assertEquals(1, external.preview.songCount)
        assertEquals(0, external.preview.playlistCount)
        assertEquals(3, external.preview.historyCount) // 2 daily events + 1 monthly playCount

        val snapshot = ExternalBackupReader.readExternalSnapshot(jsonFile, work, jdbcOpener)
        withVibraDb { conn, db ->
            val summary = ExternalLibraryMerger.merge(db, snapshot, nowMs = 1_700_000_000_000L)
            assertEquals(1, summary.songsAdded)
            assertEquals(2, summary.eventsAdded)
            assertEquals(1, summary.playCountsMerged)
            assertEquals(2, summary.searchesAdded)

            assertEquals(337000L, queryLong(conn, "SELECT totalPlayTime FROM song WHERE id = 'ytSong00001'"))
            assertEquals(3, queryInt(conn, "SELECT count FROM playCount WHERE song = 'ytSong00001' AND year = 2026 AND month = 11"))
            assertEquals(2, queryInt(conn, "SELECT COUNT(*) FROM event WHERE songId = 'ytSong00001'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM song_artist_map WHERE songId = 'ytSong00001'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM song_album_map WHERE songId = 'ytSong00001'"))

            // Idempotent re-import
            val second = ExternalLibraryMerger.merge(db, snapshot, nowMs = 1_700_000_000_000L)
            assertEquals(0, second.songsAdded)
            assertEquals(0, second.eventsAdded)
            assertEquals(0, second.playCountsMerged)
            assertEquals(0, second.searchesAdded)
            assertEquals(3, queryInt(conn, "SELECT count FROM playCount WHERE song = 'ytSong00001' AND year = 2026 AND month = 11"))
        }
    }

    @Test
    fun mochyTransferAndStandardBackupsDetectCleanlySkipLocalSongsAndPreserveVibraTables() {
        val work = temp.newFolder("work-mochy")
        val mochyDb = createSqliteFile("mochy-library.db") { c ->
            c.exec(
                "CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT NOT NULL, duration INTEGER NOT NULL, " +
                    "thumbnailUrl TEXT, liked INTEGER NOT NULL, likedDate INTEGER, totalPlayTime INTEGER NOT NULL, " +
                    "inLibrary INTEGER, isLocal INTEGER NOT NULL)",
            )
            c.exec("CREATE TABLE artist (id TEXT PRIMARY KEY, name TEXT NOT NULL, thumbnailUrl TEXT, isLocal INTEGER NOT NULL)")
            c.exec("CREATE TABLE song_artist_map (songId TEXT NOT NULL, artistId TEXT NOT NULL, position INTEGER NOT NULL)")
            c.exec("CREATE TABLE playlist (id TEXT PRIMARY KEY, name TEXT NOT NULL, browseId TEXT, isEditable INTEGER NOT NULL)")
            c.exec("CREATE TABLE playlist_song_map (id INTEGER PRIMARY KEY AUTOINCREMENT, playlistId TEXT NOT NULL, songId TEXT NOT NULL, position INTEGER NOT NULL)")
            c.exec("CREATE TABLE speed_dial_item (id TEXT PRIMARY KEY)")
            c.exec("CREATE TABLE recognition_history (id INTEGER PRIMARY KEY)")

            c.exec("INSERT INTO artist VALUES ('UC1', 'Boards of Canada', 'https://img/boc.jpg', 0)")
            c.exec("INSERT INTO song VALUES ('ytMochy1', 'Roygbiv', 151, 'https://img/r.jpg', 1, 1700000001000, 500000, 1700000000000, 0)")
            c.exec("INSERT INTO song VALUES ('LOCAL_99', 'Local MP3', 200, NULL, 1, 1700000002000, 1000, 1700000000000, 1)")
            c.exec("INSERT INTO song_artist_map VALUES ('ytMochy1', 'UC1', 0)")
            c.exec("INSERT INTO playlist VALUES ('LP_M1', 'Chill Mix', 'VL_CHILL', 1)")
            c.exec("INSERT INTO playlist VALUES ('LP_M2', 'Local Vibes', '', 1)")
            c.exec("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('LP_M1', 'ytMochy1', 0)")
            c.exec("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('LP_M2', 'ytMochy1', 0)")
            c.exec("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('LP_M2', 'LOCAL_99', 1)")
        }

        val transferZip =
            createZip("mochy-transfer.zip") { zip ->
                zip.putText("manifest.json", """{"format":"mochy-transfer","version":1}""")
                zip.putText("settings/settings.json", """{"darkMode":{"t":"b","v":true}}""")
                zip.putFile("database/library.db", mochyDb)
            }
        val detectedTransfer = ExternalBackupReader.inspect(transferZip, work, jdbcOpener)
        assertTrue(detectedTransfer is DetectedBackup.External)
        assertEquals(ExternalBackupSource.MOCHY, (detectedTransfer as DetectedBackup.External).source)

        val standardZip =
            createZip("mochy-standard.backup") { zip ->
                zip.putText("settings.preferences_pb", "binary-proto")
                zip.putFile("song.db", mochyDb)
            }
        val detectedStandard = ExternalBackupReader.inspect(standardZip, work, jdbcOpener)
        assertTrue(detectedStandard is DetectedBackup.External)
        assertEquals(ExternalBackupSource.MOCHY, (detectedStandard as DetectedBackup.External).source)

        val snapshot = ExternalBackupReader.readExternalSnapshot(transferZip, work, jdbcOpener)
        withVibraDb { conn, db ->
            // Seed existing Vibra data: an existing playlist with same browseId + an existing algo_signal row
            conn.exec("INSERT INTO playlist (id, name, browseId, isEditable) VALUES ('LP_EXISTING', 'Existing Chill', 'VL_CHILL', 1)")
            conn.exec("INSERT INTO algo_signal (songId, at, playedMs, durationMs, outcome, source, discovery, bucket, sessionId) VALUES ('existingSong', 1000, 180000, 200000, 1, 0, 0, 1, 1)")

            val summary = ExternalLibraryMerger.merge(db, snapshot, nowMs = 1_750_000_000_000L)
            assertEquals(1, summary.songsAdded) // LOCAL_99 skipped!
            assertEquals(2, summary.playlistsImported) // 1 existing updated + 1 new local created

            // Local song was skipped; online song imported
            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM song WHERE id = 'LOCAL_99'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM song WHERE id = 'ytMochy1' AND liked = 1"))

            // UNIQUE browseId respected: existing playlist reused and song appended
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM playlist WHERE browseId = 'VL_CHILL'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = 'LP_EXISTING' AND songId = 'ytMochy1'"))

            // Blank browseId normalized to NULL
            assertNull(queryStringOrNull(conn, "SELECT browseId FROM playlist WHERE name = 'Local Vibes'"))

            // Vibra-exclusive algo table untouched
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM algo_signal WHERE songId = 'existingSong'"))
        }
    }

    @Test
    fun metrolistV2SimpMusicKreateViMusicAndPrismAllDetectAndMergeWithoutConflicts() {
        val work = temp.newFolder("work-others")

        // 1. Metrolist v2 (backup.json + song.db + settings.json with likedSongsJson)
        val metrolistDb = createSqliteFile("metrolist.db") { c ->
            c.exec("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT, liked INTEGER, totalPlayTime INTEGER)")
            c.exec("CREATE TABLE playlist (id TEXT PRIMARY KEY, name TEXT, browseId TEXT)")
            c.exec("CREATE TABLE playlist_song_map (playlistId TEXT, songId TEXT, position INTEGER)")
            c.exec("INSERT INTO song VALUES ('mlSong1', 'Metrolist Track', 0, 90000)")
        }
        val metrolistZip =
            createZip("metrolist.backup") { zip ->
                zip.putText("backup.json", """{"formatVersion":2,"platform":"ANDROID","databaseVersion":46}""")
                zip.putText("settings.json", """{"entries":[{"key":"likedSongsJson","type":"STRING","value":"[\"mlSong1\"]"}]}""")
                zip.putFile("song.db", metrolistDb)
            }
        val mlDetected = ExternalBackupReader.inspect(metrolistZip, work, jdbcOpener) as DetectedBackup.External
        assertEquals(ExternalBackupSource.METROLIST, mlDetected.source)
        val mlSnapshot = ExternalBackupReader.readExternalSnapshot(metrolistZip, work, jdbcOpener)
        assertTrue(mlSnapshot.songs.single().liked)

        // 2. SimpMusic (`Music Database`, including ISO-8601 inLibrary timestamp)
        val simpDb = createSqliteFile("simp.db") { c ->
            c.exec("CREATE TABLE song (videoId TEXT PRIMARY KEY, title TEXT, artistName TEXT, artistId TEXT, durationSeconds INTEGER, liked INTEGER, inLibrary TEXT, totalPlayTime INTEGER)")
            c.exec("CREATE TABLE local_playlist (id INTEGER PRIMARY KEY, title TEXT, thumbnail TEXT)")
            c.exec("CREATE TABLE pair_song_local_playlist (playlistId INTEGER, songId TEXT, position INTEGER)")
            c.exec("""INSERT INTO song VALUES ('simp1', 'Simp Track', '["Artist A","Artist B"]', '["UC_A","UC_B"]', 215, 1, '2026-10-05T12:30:00Z', 45000)""")
            c.exec("INSERT INTO local_playlist VALUES (1, 'Simp Mix', NULL)")
            c.exec("INSERT INTO pair_song_local_playlist VALUES (1, 'simp1', 0)")
        }
        val simpZip = createZip("simpmusic.zip") { zip -> zip.putFile("Music Database", simpDb) }
        val simpDetected = ExternalBackupReader.inspect(simpZip, work, jdbcOpener) as DetectedBackup.External
        assertEquals(ExternalBackupSource.SIMPMUSIC, simpDetected.source)
        val simpSnap = ExternalBackupReader.readExternalSnapshot(simpZip, work, jdbcOpener)
        assertEquals(listOf("Artist A", "Artist B"), simpSnap.songs.single().artists.map { it.name })
        assertNotNull(simpSnap.songs.single().inLibrary)

        // 3. ViMusic raw `.db` (likedAt = -1 is DISLIKE, durationText = "3:45")
        val viDb = createSqliteFile("vimusic.db") { c ->
            c.exec("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT, artistsText TEXT, durationText TEXT, likedAt INTEGER, totalPlayTimeMs INTEGER)")
            c.exec("CREATE TABLE playlist (id INTEGER PRIMARY KEY, name TEXT, browseId TEXT)")
            c.exec("CREATE TABLE songplaylistmap (songId TEXT, playlistId INTEGER, position INTEGER)")
            c.exec("INSERT INTO song VALUES ('viLike', 'Liked One', 'Solo Artist', '3:45', 1700000000000, 120000)")
            c.exec("INSERT INTO song VALUES ('viDislike', 'Disliked One', 'Other', '2:10', -1, 5000)")
            c.exec("INSERT INTO playlist VALUES (1, 'Roadtrip', NULL)")
            c.exec("INSERT INTO songplaylistmap VALUES ('viLike', 1, 0)")
        }
        val viDetected = ExternalBackupReader.inspect(viDb, work, jdbcOpener) as DetectedBackup.External
        assertEquals(ExternalBackupSource.VIMUSIC, viDetected.source)
        val viSnap = ExternalBackupReader.readExternalSnapshot(viDb, work, jdbcOpener)
        val likedVi = viSnap.songs.first { it.id == "viLike" }
        val dislikedVi = viSnap.songs.first { it.id == "viDislike" }
        assertTrue(likedVi.liked)
        assertEquals(225, likedVi.durationSec)
        assertFalse(dislikedVi.liked)
        assertNull(dislikedVi.likedDate)

        // 4. Kreate v3 ZIP (`kreate.db`)
        val kreateDb = createSqliteFile("kreate.db") { c ->
            c.exec("CREATE TABLE songs (id TEXT PRIMARY KEY, title TEXT, artists_text TEXT, duration_text TEXT, liked_at INTEGER, total_playtime INTEGER)")
            c.exec("CREATE TABLE playlists (id INTEGER PRIMARY KEY, name TEXT, browse_id TEXT)")
            c.exec("CREATE TABLE song_playlist_map (song_id TEXT, playlist_id INTEGER, position INTEGER)")
            c.exec("INSERT INTO songs VALUES ('kr1', 'Kreate Song', 'Band', '4:00', 1710000000000, 240000)")
            c.exec("INSERT INTO playlists VALUES (1, 'Kreate List', NULL)")
            c.exec("INSERT INTO song_playlist_map VALUES ('kr1', 1, 0)")
        }
        val kreateZip =
            createZip("kreate.zip") { zip ->
                zip.putText("manifest.json", """{"format":1,"appVersion":100,"database":6}""")
                zip.putFile("kreate.db", kreateDb)
            }
        val krDetected = ExternalBackupReader.inspect(kreateZip, work, jdbcOpener) as DetectedBackup.External
        assertEquals(ExternalBackupSource.KREATE, krDetected.source)

        // 5. Prism ZIP (SQLite + files/library/prism.json)
        val prismDb = createSqliteFile("prism.db") { c ->
            c.exec("CREATE TABLE songs (id TEXT PRIMARY KEY, title TEXT, artistName TEXT, durationSec INTEGER, liked INTEGER, likedAt INTEGER, lastPlayed INTEGER)")
            c.exec("CREATE TABLE play_events (id INTEGER PRIMARY KEY, songId TEXT, timestamp INTEGER, playedMs INTEGER)")
            c.exec("INSERT INTO songs VALUES ('pr1', 'Prism Song', 'Prism Artist', 180, 1, 1720000000000, 1720000005000)")
            c.exec("INSERT INTO play_events VALUES (1, 'pr1', 1720000005000, 180000)")
        }
        val prismZip = createZip("prism.zip") { zip -> zip.putFile("databases/prism.db", prismDb) }
        val prDetected = ExternalBackupReader.inspect(prismZip, work, jdbcOpener) as DetectedBackup.External
        assertEquals(ExternalBackupSource.PRISM, prDetected.source)

        // Merge ALL 5 clients sequentially into one Vibra DB with foreign keys enabled
        withVibraDb { conn, db ->
            listOf(
                mlSnapshot,
                simpSnap,
                viSnap,
                ExternalBackupReader.readExternalSnapshot(kreateZip, work, jdbcOpener),
                ExternalBackupReader.readExternalSnapshot(prismZip, work, jdbcOpener),
            ).forEach { snap ->
                ExternalLibraryMerger.merge(db, snap, nowMs = 1_750_000_000_000L)
            }
            assertEquals(6, queryInt(conn, "SELECT COUNT(*) FROM song"))
            assertEquals(3, queryInt(conn, "SELECT COUNT(*) FROM playlist"))
            // Every imported playlist must have bookmarkedAt populated so Vibra's Library queries display it
            assertEquals(3, queryInt(conn, "SELECT COUNT(*) FROM playlist WHERE bookmarkedAt IS NOT NULL"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM event WHERE songId = 'pr1'"))
        }
    }

    @Test
    fun openTuneBackupWithWalSidecarAndBitChordV18PrimitiveSettingsImportCleanly() {
        val work = temp.newFolder("work-opentune-bitchord")

        // 1. OpenTune ZIP with WAL sidecar holding uncommitted rows (e.g. backup without checkpoint)
        val openTuneDb = temp.newFile("opentune-wal.db").apply { delete() }
        DriverManager.getConnection("jdbc:sqlite:${openTuneDb.absolutePath}").use { conn ->
            conn.exec("PRAGMA journal_mode = WAL")
            conn.exec("PRAGMA wal_autocheckpoint = 0")
            conn.exec("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT, liked INTEGER, totalPlayTime INTEGER)")
            conn.exec("CREATE TABLE playlist (id TEXT PRIMARY KEY, name TEXT, browseId TEXT)")
            conn.exec("CREATE TABLE playlist_song_map (playlistId TEXT, songId TEXT, position INTEGER)")
            conn.exec("INSERT INTO song VALUES ('otWal1', 'OpenTune WAL Track', 1, 60000)")
            conn.exec("INSERT INTO playlist VALUES ('LP_OT1', 'OpenTune Playlist', NULL)")
            conn.exec("INSERT INTO playlist_song_map VALUES ('LP_OT1', 'otWal1', 0)")

            // Snapshot main DB + WAL sidecar BEFORE closing (while frames live in -wal)
            val walFile = File("${openTuneDb.path}-wal")
            assertTrue("Expected SQLite WAL sidecar to exist", walFile.isFile && walFile.length() > 0L)
            val openTuneZip =
                createZip("opentune.backup") { zip ->
                    zip.putText("settings.preferences_pb", "\u000a\u0010opentune_version\u0012\u00031.0")
                    zip.putFile(InternalDatabase.DB_NAME, openTuneDb)
                    zip.putFile("${InternalDatabase.DB_NAME}-wal", walFile)
                }

            val detected = ExternalBackupReader.inspect(openTuneZip, work, jdbcOpener) as DetectedBackup.External
            assertEquals(ExternalBackupSource.OPENTUNE, detected.source)
            assertEquals(1, detected.preview.songCount)
            assertEquals(1, detected.preview.playlistCount)

            val snap = ExternalBackupReader.readExternalSnapshot(openTuneZip, work, jdbcOpener)
            withVibraDb { vConn, vDb ->
                val summary = ExternalLibraryMerger.merge(vDb, snap, nowMs = 1_760_000_000_000L)
                assertEquals(1, summary.songsAdded)
                assertEquals(1, summary.playlistsImported)
                assertEquals(1, queryInt(vConn, "SELECT COUNT(*) FROM song WHERE id = 'otWal1'"))
                assertEquals(1, queryInt(vConn, "SELECT COUNT(*) FROM playlist WHERE name = 'OpenTune Playlist' AND bookmarkedAt IS NOT NULL"))
            }
        }

        // 2. BitChord v1.8+ JSON with primitive settings values, wrapped inside a ZIP
        val bitChordV18Json =
            """
            {
              "app": "bitchord",
              "version": 2,
              "exportedAt": 1760000000000,
              "settings": {
                "dark_mode": true,
                "theme": "amoled",
                "search_history": ["boards of canada", "aphex twin"]
              },
              "listening": [
                {
                  "month": "2026-12",
                  "tracks": [
                    {
                      "id": "bcTrack2",
                      "title": "Xtal",
                      "artist": "Aphex Twin",
                      "ms": 291000,
                      "plays": 4,
                      "last": 1765000000000
                    }
                  ]
                }
              ]
            }
            """.trimIndent()
        val zippedBitChord = createZip("bitchord-export.zip") { zip -> zip.putText("bitchord-backup.json", bitChordV18Json) }
        val detectedBc = ExternalBackupReader.inspect(zippedBitChord, work, jdbcOpener) as DetectedBackup.External
        assertEquals(ExternalBackupSource.BITCHORD, detectedBc.source)
        assertEquals(1, detectedBc.preview.songCount)

        val bcSnap = ExternalBackupReader.readExternalSnapshot(zippedBitChord, work, jdbcOpener)
        assertEquals(listOf("boards of canada", "aphex twin"), bcSnap.searchHistory)
        withVibraDb { vConn, vDb ->
            val summary = ExternalLibraryMerger.merge(vDb, bcSnap, nowMs = 1_760_000_000_000L)
            assertEquals(1, summary.songsAdded)
            assertEquals(2, summary.searchesAdded)
            assertEquals(1, queryInt(vConn, "SELECT COUNT(*) FROM event WHERE songId = 'bcTrack2'"))
        }
    }

    @Test
    fun pathTraversalEntriesAreRejectedAndCorruptedFilesReturnInvalid() {
        assertNull(ExternalBackupReader.normalizeZipEntryName("../song.db"))
        assertNull(ExternalBackupReader.normalizeZipEntryName("foo/../../bar"))
        assertEquals("database/library.db", ExternalBackupReader.normalizeZipEntryName("database\\library.db"))

        val work = temp.newFolder("work-bad")
        val junk = temp.newFile("junk.bin").apply { writeText("not json, not zip, not sqlite") }
        val result = ExternalBackupReader.inspect(junk, work, jdbcOpener)
        assertTrue(result is DetectedBackup.Invalid)
        assertEquals(InvalidBackupReason.UNSUPPORTED_FORMAT, (result as DetectedBackup.Invalid).reason)
    }

    @Test
    fun onboardingAndIntentBackupPathsRouteThroughAutoDetectionHost() {
        val mainFile =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt"),
            ).firstOrNull { it.isFile }
                ?: error("Could not locate MainActivity.kt")
        val mainSource = mainFile.readText()
        assertTrue(
            "Onboarding must route picked backup URIs through VibraAutoBackupImportHost instead of calling restore() directly.",
            mainSource.contains("modalIdPrefix = \"onboarding_backup\"") &&
                !mainSource.contains("backupRestoreViewModel.restore("),
        )
        assertTrue(
            "MainActivity backup intents must route through VibraAutoBackupImportHost for automatic external vs native detection.",
            mainSource.contains("modalIdPrefix = \"intent_backup\""),
        )

        val restoreActivityFile =
            listOf(
                File("src/main/kotlin/moe/rukamori/archivetune/RestoreBackupFileActivity.kt"),
                File("app/src/main/kotlin/moe/rukamori/archivetune/RestoreBackupFileActivity.kt"),
            ).firstOrNull { it.isFile }
                ?: error("Could not locate RestoreBackupFileActivity.kt")
        val restoreActivitySource = restoreActivityFile.readText()
        assertTrue(
            "RestoreBackupFileActivity must route through VibraAutoBackupImportHost.",
            restoreActivitySource.contains("VibraAutoBackupImportHost("),
        )
        assertFalse(
            "RestoreBackupFileActivity must not use legacy DefaultDialog.",
            restoreActivitySource.contains("DefaultDialog"),
        )
    }

    @Test
    fun manifestSectionsControlNativeAvailableCategories() {
        val work = temp.newFolder("work-manifest-sections")
        val xmlContent = """<?xml version="1.0" encoding="utf-8"?><ArchiveTuneBackup><Settings/></ArchiveTuneBackup>"""

        val settingsOnlyZip =
            createZip("settings-only.backup") { zip ->
                zip.putText(
                    VibraBackupManifest.FILENAME,
                    VibraBackupManifest(appVersion = "2.0.0", sections = listOf("settings")).encodeToJson(),
                )
                zip.putText(BackupArchiveRepository.SETTINGS_XML_FILENAME, xmlContent)
            }
        val settingsOnly = ExternalBackupReader.inspect(settingsOnlyZip, work, jdbcOpener)
        assertTrue(settingsOnly is DetectedBackup.NativeVibra)
        assertEquals(
            setOf(BackupArchiveCategory.SETTINGS),
            (settingsOnly as DetectedBackup.NativeVibra).availableCategories,
        )

        val accountOnlyZip =
            createZip("account-only.backup") { zip ->
                zip.putText(
                    VibraBackupManifest.FILENAME,
                    VibraBackupManifest(appVersion = "2.0.0", sections = listOf("account")).encodeToJson(),
                )
                zip.putText(BackupArchiveRepository.SETTINGS_XML_FILENAME, xmlContent)
            }
        val accountOnly = ExternalBackupReader.inspect(accountOnlyZip, work, jdbcOpener)
        assertTrue(accountOnly is DetectedBackup.NativeVibra)
        assertEquals(
            setOf(BackupArchiveCategory.ACCOUNT),
            (accountOnly as DetectedBackup.NativeVibra).availableCategories,
        )

        val bothZip =
            createZip("settings-and-account.backup") { zip ->
                zip.putText(
                    VibraBackupManifest.FILENAME,
                    VibraBackupManifest(appVersion = "2.0.0", sections = listOf("settings", "account")).encodeToJson(),
                )
                zip.putText(BackupArchiveRepository.SETTINGS_XML_FILENAME, xmlContent)
            }
        val both = ExternalBackupReader.inspect(bothZip, work, jdbcOpener)
        assertTrue(both is DetectedBackup.NativeVibra)
        assertEquals(
            setOf(BackupArchiveCategory.SETTINGS, BackupArchiveCategory.ACCOUNT),
            (both as DetectedBackup.NativeVibra).availableCategories,
        )

        val missingEntryZip =
            createZip("account-missing-xml.backup") { zip ->
                zip.putText(
                    VibraBackupManifest.FILENAME,
                    VibraBackupManifest(appVersion = "2.0.0", sections = listOf("account")).encodeToJson(),
                )
            }
        val missing = ExternalBackupReader.inspect(missingEntryZip, work, jdbcOpener)
        assertTrue(missing is DetectedBackup.Invalid)
        assertEquals(InvalidBackupReason.MISSING_CONTENT, (missing as DetectedBackup.Invalid).reason)

        val db = createSqliteFile("manifest-library-only.db") { c ->
            c.exec("CREATE TABLE song (id TEXT PRIMARY KEY, title TEXT, liked INTEGER)")
        }
        val libraryOnlyZip =
            createZip("library-only-manifest.backup") { zip ->
                zip.putText(
                    VibraBackupManifest.FILENAME,
                    VibraBackupManifest(appVersion = "2.0.0", sections = listOf("library")).encodeToJson(),
                )
                zip.putFile(InternalDatabase.DB_NAME, db)
            }
        val libraryOnly = ExternalBackupReader.inspect(libraryOnlyZip, work, jdbcOpener)
        assertTrue(libraryOnly is DetectedBackup.NativeVibra)
        assertEquals(
            setOf(BackupArchiveCategory.LIBRARY, BackupArchiveCategory.DOWNLOADS),
            (libraryOnly as DetectedBackup.NativeVibra).availableCategories,
        )
    }

    @Test
    fun manifestFormatPreviewSubtitleHandlesFullPartialAndInvalidValues() {
        val full =
            VibraBackupManifest(
                appVersion = "2.1.0",
                platform = VibraBackupManifest.PLATFORM_ANDROID,
                exportedAt = "2026-12-21T15:30:00Z",
            )
        val fullFormatted =
            full.formatPreviewSubtitle(
                androidLabel = "Android",
                desktopLabel = "Desktop",
                zoneId = ZoneOffset.UTC,
                locale = Locale.US,
            )
        assertNotNull(fullFormatted)
        assertTrue(fullFormatted!!.contains("v2.1.0"))
        assertTrue(fullFormatted.contains("Android"))
        assertTrue(fullFormatted.contains("2026"))

        val prefixedVersionDesktop =
            VibraBackupManifest(
                appVersion = "v3.0.0",
                platform = VibraBackupManifest.PLATFORM_DESKTOP,
                exportedAt = "not-a-date",
            )
        assertEquals(
            "v3.0.0 · Desktop",
            prefixedVersionDesktop.formatPreviewSubtitle(
                androidLabel = "Android",
                desktopLabel = "Desktop",
                zoneId = ZoneOffset.UTC,
                locale = Locale.US,
            ),
        )

        val empty = VibraBackupManifest(appVersion = "", platform = "", exportedAt = "")
        assertNull(empty.formatPreviewSubtitle())
    }

    // =========================================================================
    // Test helpers (real SQLite via sqlite-jdbc)
    // =========================================================================

    private fun createSqliteFile(
        name: String,
        init: (Connection) -> Unit,
    ): File {
        val file = temp.newFile(name)
        file.delete()
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            init(conn)
        }
        return file
    }

    private fun createZip(
        name: String,
        build: (ZipBuilder) -> Unit,
    ): File {
        val file = temp.newFile(name)
        ZipOutputStream(file.outputStream().buffered()).use { zos ->
            build(ZipBuilder(zos))
        }
        return file
    }

    private class ZipBuilder(private val zos: ZipOutputStream) {
        fun putText(
            entry: String,
            content: String,
        ) {
            zos.putNextEntry(ZipEntry(entry))
            zos.write(content.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        fun putFile(
            entry: String,
            file: File,
        ) {
            zos.putNextEntry(ZipEntry(entry))
            file.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }

    private fun Connection.exec(sql: String) {
        createStatement().use { it.execute(sql) }
    }

    private fun withVibraDb(block: (Connection, SupportSQLiteDatabase) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.exec("PRAGMA foreign_keys = ON")
            conn.exec(
                """
                CREATE TABLE song (
                    id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, titleOverride INTEGER NOT NULL DEFAULT 0,
                    duration INTEGER NOT NULL, thumbnailUrl TEXT, albumId TEXT, albumName TEXT, albumArtist TEXT,
                    trackNumber INTEGER, discNumber INTEGER, explicit INTEGER NOT NULL DEFAULT 0, year INTEGER,
                    date INTEGER, dateModified INTEGER, liked INTEGER NOT NULL, likedDate INTEGER,
                    totalPlayTime INTEGER NOT NULL, inLibrary INTEGER, dateDownload INTEGER,
                    isMusicVideo INTEGER NOT NULL DEFAULT 0, isPodcast INTEGER NOT NULL DEFAULT 0,
                    isLocal INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE artist (
                    id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, thumbnailUrl TEXT, channelId TEXT,
                    lastUpdateTime INTEGER NOT NULL, bookmarkedAt INTEGER, blockedAt INTEGER,
                    isLocal INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE album (
                    id TEXT NOT NULL PRIMARY KEY, playlistId TEXT, title TEXT NOT NULL, year INTEGER,
                    thumbnailUrl TEXT, themeColor INTEGER, songCount INTEGER NOT NULL, duration INTEGER NOT NULL,
                    explicit INTEGER NOT NULL DEFAULT 0, lastUpdateTime INTEGER NOT NULL, bookmarkedAt INTEGER,
                    likedDate INTEGER, inLibrary INTEGER, isLocal INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE song_artist_map (
                    songId TEXT NOT NULL, artistId TEXT NOT NULL, position INTEGER NOT NULL,
                    PRIMARY KEY (songId, artistId),
                    FOREIGN KEY (songId) REFERENCES song(id) ON DELETE CASCADE,
                    FOREIGN KEY (artistId) REFERENCES artist(id) ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE song_album_map (
                    songId TEXT NOT NULL, albumId TEXT NOT NULL, `index` INTEGER NOT NULL,
                    PRIMARY KEY (songId, albumId),
                    FOREIGN KEY (songId) REFERENCES song(id) ON DELETE CASCADE,
                    FOREIGN KEY (albumId) REFERENCES album(id) ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE album_artist_map (
                    albumId TEXT NOT NULL, artistId TEXT NOT NULL, `order` INTEGER NOT NULL,
                    PRIMARY KEY (albumId, artistId),
                    FOREIGN KEY (albumId) REFERENCES album(id) ON DELETE CASCADE,
                    FOREIGN KEY (artistId) REFERENCES artist(id) ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE playlist (
                    id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, browseId TEXT, createdAt INTEGER,
                    lastUpdateTime INTEGER, isEditable INTEGER NOT NULL DEFAULT 1, bookmarkedAt INTEGER,
                    remoteSongCount INTEGER, playEndpointParams TEXT, thumbnailUrl TEXT,
                    shuffleEndpointParams TEXT, radioEndpointParams TEXT, customOrder INTEGER,
                    isLocal INTEGER NOT NULL DEFAULT 0, isAutoSync INTEGER NOT NULL DEFAULT 0,
                    songSortType TEXT, songSortDescending INTEGER, isHidden INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            conn.exec("CREATE UNIQUE INDEX index_playlist_browseId ON playlist (browseId)")
            conn.exec(
                """
                CREATE TABLE playlist_song_map (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, playlistId TEXT NOT NULL,
                    songId TEXT NOT NULL, position INTEGER NOT NULL, setVideoId TEXT,
                    FOREIGN KEY (playlistId) REFERENCES playlist(id) ON DELETE CASCADE,
                    FOREIGN KEY (songId) REFERENCES song(id) ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE event (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, songId TEXT NOT NULL,
                    timestamp INTEGER NOT NULL, playTime INTEGER NOT NULL,
                    FOREIGN KEY (songId) REFERENCES song(id) ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            conn.exec(
                """
                CREATE TABLE playCount (
                    song TEXT NOT NULL, year INTEGER NOT NULL, month INTEGER NOT NULL, count INTEGER NOT NULL,
                    PRIMARY KEY (song, year, month)
                )
                """.trimIndent(),
            )
            conn.exec("CREATE TABLE search_history (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, query TEXT NOT NULL)")
            conn.exec("CREATE UNIQUE INDEX index_search_history_query ON search_history (query)")
            conn.exec(
                """
                CREATE TABLE algo_signal (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, songId TEXT NOT NULL, artistId TEXT,
                    at INTEGER NOT NULL, playedMs INTEGER NOT NULL, durationMs INTEGER NOT NULL,
                    outcome INTEGER NOT NULL, source INTEGER NOT NULL, discovery INTEGER NOT NULL,
                    bucket INTEGER NOT NULL, sessionId INTEGER NOT NULL, prevSongId TEXT
                )
                """.trimIndent(),
            )
            block(conn, jdbcSupportDatabase(conn))
        }
    }

    private fun queryInt(conn: Connection, sql: String): Int =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> assertTrue(rs.next()); rs.getInt(1) } }

    private fun queryLong(conn: Connection, sql: String): Long =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> assertTrue(rs.next()); rs.getLong(1) } }

    private fun queryStringOrNull(conn: Connection, sql: String): String? =
        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> assertTrue(rs.next()); rs.getString(1) } }

    private fun jdbcSupportDatabase(conn: Connection): SupportSQLiteDatabase =
        Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            when (method.name) {
                "execSQL" -> {
                    val sql = args[0] as String
                    if (args.size == 1) {
                        conn.createStatement().use { it.execute(sql) }
                    } else {
                        val bindArgs = args[1] as Array<*>
                        conn.prepareStatement(sql).use { ps ->
                            bindArgs.forEachIndexed { idx, value -> ps.setObject(idx + 1, value) }
                            ps.executeUpdate()
                        }
                    }
                    null
                }

                "query" -> {
                    val sql = args[0] as String
                    val bindArgs = if (args.size >= 2) args[1] as? Array<*> else null
                    val rows = mutableListOf<Array<Any?>>()
                    val columnNames: List<String>
                    conn.prepareStatement(sql).use { statement ->
                        bindArgs?.forEachIndexed { idx, value -> statement.setObject(idx + 1, value) }
                        statement.executeQuery().use { rs ->
                            val meta = rs.metaData
                            val colCount = meta.columnCount
                            columnNames = (1..colCount).map { meta.getColumnName(it) }
                            while (rs.next()) {
                                rows.add(Array(colCount) { i -> rs.getObject(i + 1) })
                            }
                        }
                    }
                    inMemoryCursor(columnNames, rows)
                }

                else -> throw UnsupportedOperationException("Unexpected SupportSQLiteDatabase call: ${method.name}")
            }
        } as SupportSQLiteDatabase

    private fun inMemoryCursor(
        columnNames: List<String>,
        rows: List<Array<Any?>>,
    ): Cursor {
        var pos = -1
        return Proxy.newProxyInstance(
            Cursor::class.java.classLoader,
            arrayOf(Cursor::class.java),
        ) { _, method, args ->
            when (method.name) {
                "moveToFirst" -> {
                    pos = if (rows.isNotEmpty()) 0 else -1
                    rows.isNotEmpty()
                }

                "moveToNext" -> {
                    val next = pos + 1
                    if (next < rows.size) {
                        pos = next
                        true
                    } else {
                        pos = rows.size
                        false
                    }
                }

                "getColumnIndex" -> columnNames.indexOfFirst { it.equals(args[0] as String, ignoreCase = true) }
                "getString" -> rows[pos][args[0] as Int]?.toString()
                "getInt" -> (rows[pos][args[0] as Int] as Number).toInt()
                "getLong" -> (rows[pos][args[0] as Int] as Number).toLong()
                "isNull" -> rows[pos][args[0] as Int] == null
                "getCount" -> rows.size
                "close" -> null
                else -> throw UnsupportedOperationException("Unexpected Cursor call: ${method.name}")
            }
        } as Cursor
    }
}
