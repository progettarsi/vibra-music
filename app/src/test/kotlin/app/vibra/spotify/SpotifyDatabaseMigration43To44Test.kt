/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.spotify

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.vibra.spotify.db.SPOTIFY_BILATERAL_SYNC_MIGRATION_43_44
import app.vibra.spotify.db.SPOTIFY_BILATERAL_SYNC_SCHEMA_44
import app.vibra.spotify.db.clearPendingSyncStateAfterRestore
import moe.rukamori.archivetune.backup.BackupArchiveRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

class SpotifyDatabaseMigration43To44Test {
    @Test
    fun migration43To44_createsAllFiveTablesAndIndicesIdempotently() {
        withInMemorySqlite { conn, db ->
            // Simulate existing v43 tables.
            db.execSQL("CREATE TABLE playlist (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, browseId TEXT)")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('p1', 'Roadtrip', 'VL123')")
            db.execSQL("CREATE TABLE library_mutation (account TEXT NOT NULL, target TEXT NOT NULL, targetId TEXT NOT NULL, localId TEXT NOT NULL, desired INTEGER NOT NULL, revision TEXT NOT NULL, createdAt INTEGER NOT NULL, completedAt INTEGER, rejected INTEGER NOT NULL, nextAttemptAt INTEGER, PRIMARY KEY(account, target, targetId))")
            db.execSQL("CREATE TABLE playlist_edit (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, account TEXT NOT NULL, playlistId TEXT NOT NULL, kind TEXT NOT NULL)")

            // Run 43 -> 44 twice to prove idempotency.
            SPOTIFY_BILATERAL_SYNC_MIGRATION_43_44.migrate(db)
            SPOTIFY_BILATERAL_SYNC_MIGRATION_43_44.migrate(db)

            val expectedTables =
                listOf(
                    "spotify_playlist_link",
                    "spotify_remote_state",
                    "spotify_match_cache",
                    "spotify_library_outbox",
                    "spotify_playlist_outbox",
                )
            for (table in expectedTables) {
                val sql = queryString(conn, "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = '$table'")
                assertTrue("Expected $table to exist", sql.contains(table))
                assertFalse("$table must NOT declare ON DELETE CASCADE", sql.contains("ON DELETE CASCADE", ignoreCase = true))
            }

            // Prove duplicate tracks in the same Spotify playlist do not collide on PK (different remoteKey).
            db.execSQL(
                "INSERT INTO spotify_remote_state (accountId, kind, parentId, remoteKey, remoteId, localId, position, remoteExtra, lastSeenSyncId, updatedAt) " +
                    "VALUES ('acc1', 'playlist_item', 'sp_pl1', 'uid_1', 'sp_t1', 'yt_s1', 0, 'uid_1', 100, 1000)",
            )
            db.execSQL(
                "INSERT INTO spotify_remote_state (accountId, kind, parentId, remoteKey, remoteId, localId, position, remoteExtra, lastSeenSyncId, updatedAt) " +
                    "VALUES ('acc1', 'playlist_item', 'sp_pl1', 'uid_2', 'sp_t1', 'yt_s1', 3, 'uid_2', 100, 1000)",
            )
            assertEquals(2, queryInt(conn, "SELECT COUNT(*) FROM spotify_remote_state WHERE parentId = 'sp_pl1'"))

            // Prove deleting a playlist does NOT cascade-delete pending spotify_playlist_outbox rows.
            db.execSQL(
                "INSERT INTO spotify_playlist_outbox (accountId, localPlaylistId, spotifyPlaylistId, action, toEnd, revision, createdAt, attemptCount, blocked) " +
                    "VALUES ('acc1', 'p1', 'sp_pl1', 'delete', 0, 'rev1', 1000, 0, 0)",
            )
            db.execSQL("DELETE FROM playlist WHERE id = 'p1'")
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM spotify_playlist_outbox WHERE localPlaylistId = 'p1'"))
        }
    }

    @Test
    fun clearPendingSyncStateAfterRestore_wipesOutboxesAndResetsCursors() {
        withInMemorySqlite { conn, db ->
            db.execSQL("CREATE TABLE library_mutation (id TEXT PRIMARY KEY)")
            db.execSQL("INSERT INTO library_mutation (id) VALUES ('m1')")
            db.execSQL("CREATE TABLE playlist_edit (id INTEGER PRIMARY KEY)")
            db.execSQL("INSERT INTO playlist_edit (id) VALUES (1)")
            SPOTIFY_BILATERAL_SYNC_MIGRATION_43_44.migrate(db)

            db.execSQL(
                "INSERT INTO spotify_library_outbox (accountId, kind, localId, desired, revision, createdAt, attemptCount, blocked) " +
                    "VALUES ('acc1', 'liked_track', 's1', 0, 'r1', 1000, 0, 0)",
            )
            db.execSQL(
                "INSERT INTO spotify_playlist_outbox (accountId, localPlaylistId, action, toEnd, revision, createdAt, attemptCount, blocked) " +
                    "VALUES ('acc1', 'p1', 'delete', 0, 'r2', 1000, 0, 0)",
            )
            db.execSQL(
                "INSERT INTO spotify_match_cache (sourceKind, sourceId, localId, confidence, unmatchedUntil, updatedAt) " +
                    "VALUES ('track', 'sp_miss', NULL, 0.0, 999999999, 1000)",
            )
            db.execSQL(
                "INSERT INTO spotify_playlist_link (accountId, spotifyPlaylistId, localPlaylistId, ownerId, writable, snapshotId, lastSyncedTrackCount, lastSeenSyncId, unlinkedByUser, updatedAt) " +
                    "VALUES ('acc1', 'sp1', 'p1', 'acc1', 1, 'snap_old', 42, 555, 0, 1000)",
            )
            db.execSQL(
                "INSERT INTO spotify_remote_state (accountId, kind, parentId, remoteKey, remoteId, localId, position, lastSeenSyncId, updatedAt) " +
                    "VALUES ('acc1', 'liked_track', '', 'sp_t1', 'sp_t1', 's1', 0, 555, 1000)",
            )

            clearPendingSyncStateAfterRestore(db)

            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM library_mutation"))
            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM playlist_edit"))
            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM spotify_library_outbox"))
            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM spotify_playlist_outbox"))
            assertEquals(0, queryInt(conn, "SELECT unmatchedUntil FROM spotify_match_cache WHERE sourceId = 'sp_miss'"))
            assertNull(queryNullableString(conn, "SELECT snapshotId FROM spotify_playlist_link WHERE spotifyPlaylistId = 'sp1'"))
            assertEquals(0, queryInt(conn, "SELECT lastSeenSyncId FROM spotify_playlist_link WHERE spotifyPlaylistId = 'sp1'"))
            assertEquals(0, queryInt(conn, "SELECT lastSeenSyncId FROM spotify_remote_state WHERE remoteKey = 'sp_t1'"))
        }
    }

    @Test
    fun backupExcludesSpotifyAccountCursorsCooldownsAndSessionsButKeepsSettings() {
        val excluded = BackupArchiveRepository.ACCOUNT_PREFERENCE_KEYS
        assertTrue(BackupArchiveRepository.isExcludedPreference("spotify_sync_completed_u1", excluded))
        assertTrue(BackupArchiveRepository.isExcludedPreference("spotify_sync_likes_head_u1", excluded))
        assertTrue(BackupArchiveRepository.isExcludedPreference("spotify_cooldown_until_u1", excluded))
        assertTrue(BackupArchiveRepository.isExcludedPreference("spotify_hash_cache", excluded))
        assertTrue(BackupArchiveRepository.isExcludedPreference("spotify_session_account_id", excluded))
        assertTrue(BackupArchiveRepository.isExcludedPreference("spotify_session_expired", excluded))

        // User-facing toggles live under SETTINGS and must NOT be excluded as credentials.
        assertFalse(BackupArchiveRepository.isExcludedPreference("vibra_spotify_bilateral_sync", excluded))
        assertFalse(BackupArchiveRepository.isExcludedPreference("vibra_spotify_mirror_removals", excluded))
    }

    @Test
    fun exportedSchema44MatchesMigrationSql() {
        val candidates =
            listOf(
                File("schemas/moe.rukamori.archivetune.db.InternalDatabase/44.json"),
                File("app/schemas/moe.rukamori.archivetune.db.InternalDatabase/44.json"),
            )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Expected Room exported schema 44.json to exist", schemaFile)
        val json = schemaFile!!.readText()
        val expectedTables =
            listOf(
                "spotify_playlist_link",
                "spotify_remote_state",
                "spotify_match_cache",
                "spotify_library_outbox",
                "spotify_playlist_outbox",
            )
        for (table in expectedTables) {
            assertTrue("44.json must declare $table", json.contains("\"tableName\": \"$table\""))
            assertTrue(
                "SPOTIFY_BILATERAL_SYNC_SCHEMA_44 must create $table",
                SPOTIFY_BILATERAL_SYNC_SCHEMA_44.any { it.contains("`$table`") },
            )
        }
        val expectedIndices =
            listOf(
                "index_spotify_playlist_link_accountId_localPlaylistId",
                "index_spotify_playlist_link_accountId_lastSeenSyncId",
                "index_spotify_remote_state_accountId_kind_parentId_lastSeenSyncId",
                "index_spotify_remote_state_accountId_kind_localId",
                "index_spotify_match_cache_sourceKind_localId",
                "index_spotify_library_outbox_accountId_completedAt",
                "index_spotify_playlist_outbox_accountId_localPlaylistId",
                "index_spotify_playlist_outbox_accountId_completedAt",
            )
        for (idx in expectedIndices) {
            assertTrue("44.json must declare index $idx", json.contains(idx))
        }
    }

    private fun withInMemorySqlite(block: (Connection, SupportSQLiteDatabase) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            block(conn, jdbcSupportDatabase(conn))
        }
    }

    private fun queryInt(conn: Connection, sql: String): Int =
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                assertTrue(rs.next())
                rs.getInt(1)
            }
        }

    private fun queryString(conn: Connection, sql: String): String =
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                assertTrue(rs.next())
                rs.getString(1)
            }
        }

    private fun queryNullableString(conn: Connection, sql: String): String? =
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                assertTrue(rs.next())
                rs.getString(1)
            }
        }

    private fun jdbcSupportDatabase(conn: Connection): SupportSQLiteDatabase =
        Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            when (method.name) {
                "execSQL" -> {
                    val sql = args[0] as String
                    conn.createStatement().use { it.execute(sql) }
                    null
                }
                "query" -> {
                    val sql = args[0] as String
                    val bindArgs = if (args.size > 1 && args[1] is Array<*>) args[1] as Array<*> else emptyArray<Any?>()
                    val rows = mutableListOf<Array<Any?>>()
                    val cols: List<String>
                    conn.prepareStatement(sql).use { ps ->
                        bindArgs.forEachIndexed { idx, value -> ps.setObject(idx + 1, value) }
                        ps.executeQuery().use { rs ->
                            val meta = rs.metaData
                            cols = (1..meta.columnCount).map { meta.getColumnName(it) }
                            while (rs.next()) rows.add(Array(meta.columnCount) { i -> rs.getObject(i + 1) })
                        }
                    }
                    inMemoryCursor(cols, rows)
                }
                else -> throw UnsupportedOperationException("Unexpected call: ${method.name}")
            }
        } as SupportSQLiteDatabase

    private fun inMemoryCursor(cols: List<String>, rows: List<Array<Any?>>): Cursor {
        var pos = -1
        return Proxy.newProxyInstance(
            Cursor::class.java.classLoader,
            arrayOf(Cursor::class.java),
        ) { _, method, args ->
            when (method.name) {
                "moveToFirst" -> { pos = if (rows.isNotEmpty()) 0 else -1; rows.isNotEmpty() }
                "moveToNext" -> { if (pos + 1 < rows.size) { pos++; true } else { pos = rows.size; false } }
                "getColumnIndex" -> cols.indexOfFirst { it.equals(args[0] as String, ignoreCase = true) }
                "getString" -> rows[pos][args[0] as Int]?.toString()
                "getInt" -> (rows[pos][args[0] as Int] as Number).toInt()
                "isNull" -> rows[pos][args[0] as Int] == null
                "getCount" -> rows.size
                "close" -> null
                else -> throw UnsupportedOperationException("Unexpected cursor call: ${method.name}")
            }
        } as Cursor
    }
}
