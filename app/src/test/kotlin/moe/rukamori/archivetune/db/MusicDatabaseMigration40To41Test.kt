/*
 * Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package moe.rukamori.archivetune.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

class MusicDatabaseMigration40To41Test {
    @Test
    fun migration40To41_replacesPartialIndexDeduplicatesAndAllowsMultipleNullBrowseIds() {
        withInMemorySqlite { conn, db ->
            db.execSQL(
                """
                CREATE TABLE playlist (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    browseId TEXT
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE playlist_song_map (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    playlistId TEXT NOT NULL,
                    songId TEXT NOT NULL,
                    position INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE playlist_tag_map (
                    playlistId TEXT NOT NULL,
                    tagId TEXT NOT NULL,
                    PRIMARY KEY (playlistId, tagId)
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE playlist_edit (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    account TEXT NOT NULL,
                    playlistId TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    toEnd INTEGER NOT NULL,
                    blocked INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            // Legacy v40 partial index created by DatabaseCallback.onOpen
            db.execSQL("CREATE UNIQUE INDEX index_playlist_browseId ON playlist (browseId) WHERE browseId IS NOT NULL")

            // Local playlists (NULL, empty string, whitespace-only)
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('local_null_1', 'Local 1', NULL)")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('local_null_2', 'Local 2', NULL)")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('local_empty', 'Local Empty', '')")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('local_blank', 'Local Blank', '   ')")

            // Drop legacy partial index temporarily to simulate pre-existing duplicate browseIds from legacy backups
            db.execSQL("DROP INDEX index_playlist_browseId")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('dup_fewer', 'Remote Fewer', 'VL123')")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('dup_more', 'Remote More', 'VL123')")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('tie_first', 'Tie First', 'VL999')")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('tie_second', 'Tie Second', 'VL999')")
            // Recreate partial index on a clean subset is skipped; test both duplicate cleanup and index creation.
            db.execSQL("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('dup_fewer', 's1', 0)")
            db.execSQL("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('dup_more', 's1', 0)")
            db.execSQL("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('dup_more', 's2', 1)")
            db.execSQL("INSERT INTO playlist_tag_map (playlistId, tagId) VALUES ('dup_fewer', 't1')")
            db.execSQL("INSERT INTO playlist_tag_map (playlistId, tagId) VALUES ('dup_more', 't1')")
            db.execSQL("INSERT INTO playlist_edit (account, playlistId, kind, toEnd, blocked) VALUES ('a', 'dup_fewer', 'ADD', 1, 0)")
            db.execSQL("INSERT INTO playlist_edit (account, playlistId, kind, toEnd, blocked) VALUES ('a', 'dup_more', 'ADD', 1, 0)")

            PLAYLIST_BROWSE_ID_INDEX_MIGRATION.migrate(db)

            val playlists = queryPairs(conn, "SELECT id, browseId FROM playlist ORDER BY id")
            assertEquals(
                mapOf(
                    "dup_more" to "VL123",
                    "local_blank" to null,
                    "local_empty" to null,
                    "local_null_1" to null,
                    "local_null_2" to null,
                    "tie_first" to "VL999",
                ),
                playlists,
            )
            assertNull(playlists["local_empty"])
            assertNull(playlists["local_blank"])

            // Orphan rows for losing duplicate playlist are cleaned up across all child tables
            assertEquals(2, queryInt(conn, "SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = 'dup_more'"))
            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM playlist_song_map WHERE playlistId = 'dup_fewer'"))
            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM playlist_tag_map WHERE playlistId = 'dup_fewer'"))
            assertEquals(0, queryInt(conn, "SELECT COUNT(*) FROM playlist_edit WHERE playlistId = 'dup_fewer'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM playlist_tag_map WHERE playlistId = 'dup_more'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM playlist_edit WHERE playlistId = 'dup_more'"))

            // New index is declared as non-partial UNIQUE index matching Room's @Entity
            val indexSql = queryString(conn, "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = 'index_playlist_browseId'")
            assertTrue("Expected UNIQUE index, got: $indexSql", indexSql.contains("UNIQUE INDEX", ignoreCase = true))
            assertFalse("Legacy partial WHERE clause must be replaced: $indexSql", indexSql.contains("WHERE", ignoreCase = true))

            // Multiple NULL browseIds remain allowed
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('local_null_3', 'Local 3', NULL)")
            assertEquals(7, queryInt(conn, "SELECT COUNT(*) FROM playlist"))

            // Duplicate non-null browseId is now rejected by SQLite UNIQUE constraint
            try {
                conn.createStatement().use {
                    it.execute("INSERT INTO playlist (id, name, browseId) VALUES ('dup_new', 'Duplicate', 'VL123')")
                }
                fail("Expected UNIQUE constraint violation for duplicate browseId")
            } catch (e: SQLException) {
                assertTrue("Expected UNIQUE constraint error, got: ${e.message}", e.message?.contains("UNIQUE", ignoreCase = true) == true)
            }
        }
    }

    @Test
    fun migration40To41_replacesExistingPartialIndexCleanly() {
        withInMemorySqlite { conn, db ->
            db.execSQL("CREATE TABLE playlist (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, browseId TEXT)")
            db.execSQL("CREATE UNIQUE INDEX index_playlist_browseId ON playlist (browseId) WHERE browseId IS NOT NULL")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('p1', 'One', 'VL1')")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('p2', 'Local', NULL)")

            PLAYLIST_BROWSE_ID_INDEX_MIGRATION.migrate(db)

            val indexSql = queryString(conn, "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = 'index_playlist_browseId'")
            assertFalse("Partial WHERE clause should be dropped and recreated: $indexSql", indexSql.contains("WHERE", ignoreCase = true))
            assertEquals(2, queryInt(conn, "SELECT COUNT(*) FROM playlist"))
        }
    }

    @Test
    fun cleanupDuplicatePlaylists_isSafeOnLegacySchemaWithoutBrowseIdOrOutboxTables() {
        withInMemorySqlite { conn, db ->
            // Legacy v1..v5 playlist table had no browseId column and no playlist_edit / playlist_tag_map tables
            db.execSQL("CREATE TABLE playlist (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL)")
            db.execSQL("INSERT INTO playlist (id, name) VALUES ('p1', 'Legacy')")

            cleanupDuplicatePlaylists(db)

            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM playlist"))
        }
    }

    @Test
    fun migration41To42_preservesExistingBeta2AlgoDataAndAddsUniquePlaylistIndex() {
        withInMemorySqlite { conn, db ->
            db.execSQL("CREATE TABLE playlist (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, browseId TEXT)")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('p1', 'Mix', 'VL100')")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('p2', 'Local', NULL)")
            // Simulate an existing beta1/beta2 v41 DB that already has algo_* tables populated
            app.vibra.algo.db.ALGO_SCHEMA.forEach(db::execSQL)
            db.execSQL(
                "INSERT INTO algo_signal (songId, artistId, at, playedMs, durationMs, outcome, source, discovery, bucket, sessionId, prevSongId) " +
                    "VALUES ('s1', 'a1', 1000, 180000, 200000, 1, 0, 0, 1, 1, NULL)",
            )
            db.execSQL("INSERT INTO algo_explore (bucket, alpha, beta, updatedAt) VALUES (101, 2.5, 4.0, 1000)")

            ALGO_AND_PLAYLIST_INDEX_MIGRATION_41_42.migrate(db)

            // All learned algo_* rows must survive the v41 -> v42 upgrade untouched
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM algo_signal WHERE songId = 's1'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM algo_explore WHERE bucket = 101"))
            val indexSql = queryString(conn, "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = 'index_playlist_browseId'")
            assertTrue("Expected UNIQUE index on playlist(browseId), got: $indexSql", indexSql.contains("UNIQUE INDEX", ignoreCase = true))
        }
    }

    @Test
    fun cleanupDuplicatePlaylists_worksWithoutMappingTables() {
        withInMemorySqlite { conn, db ->
            db.execSQL("CREATE TABLE playlist (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, browseId TEXT)")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('first', 'First', 'VL7')")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('second', 'Second', 'VL7')")

            cleanupDuplicatePlaylists(db)

            assertEquals(mapOf("first" to "VL7"), queryPairs(conn, "SELECT id, browseId FROM playlist"))
        }
    }

    @Test
    fun schemaToolsReconcile_rebuildsParentTableWithoutBreakingChildForeignKeys() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { legacyConn ->
            DriverManager.getConnection("jdbc:sqlite::memory:").use { expectedConn ->
                val legacyDb = jdbcSupportDatabase(legacyConn)
                val expectedDb = jdbcSupportDatabase(expectedConn)

                // Legacy schema: `song` lacks newer columns; child tables reference `song(id)`.
                legacyDb.execSQL("CREATE TABLE `song` (`id` TEXT NOT NULL PRIMARY KEY, `title` TEXT NOT NULL)")
                legacyDb.execSQL("CREATE TABLE `playlist` (`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL)")
                legacyDb.execSQL(
                    """
                    CREATE TABLE `playlist_song_map` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `playlistId` TEXT NOT NULL,
                        `songId` TEXT NOT NULL,
                        `position` INTEGER NOT NULL,
                        FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                legacyDb.execSQL("INSERT INTO `song` (`id`, `title`) VALUES ('s1', 'Song One')")
                legacyDb.execSQL("INSERT INTO `playlist` (`id`, `name`) VALUES ('p1', 'Mix')")
                legacyDb.execSQL("INSERT INTO `playlist_song_map` (`playlistId`, `songId`, `position`) VALUES ('p1', 's1', 0)")

                // Expected schema: `song` adds `liked` column; child table columns stay identical.
                expectedDb.execSQL(
                    "CREATE TABLE `song` (`id` TEXT NOT NULL PRIMARY KEY, `title` TEXT NOT NULL, `liked` INTEGER NOT NULL DEFAULT 0)",
                )
                expectedDb.execSQL("CREATE TABLE `playlist` (`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL)")
                expectedDb.execSQL(
                    """
                    CREATE TABLE `playlist_song_map` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `playlistId` TEXT NOT NULL,
                        `songId` TEXT NOT NULL,
                        `position` INTEGER NOT NULL,
                        FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )

                SchemaTools.reconcileDatabase(db = legacyDb, expectedDb = expectedDb)

                val childDdl = queryString(legacyConn, "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'playlist_song_map'")
                assertFalse("Child FK must never point to _old_song: $childDdl", childDdl.contains("_old_song", ignoreCase = true))
                assertFalse("Child FK must never point to _new_song: $childDdl", childDdl.contains("_new_song", ignoreCase = true))
                assertTrue("Child FK must still reference song: $childDdl", childDdl.contains("REFERENCES `song`", ignoreCase = true))

                // Real write with PRAGMA foreign_keys = ON must succeed!
                legacyDb.execSQL("PRAGMA foreign_keys = ON")
                legacyDb.execSQL("INSERT INTO `song` (`id`, `title`, `liked`) VALUES ('s2', 'Song Two', 1)")
                legacyDb.execSQL("INSERT INTO `playlist_song_map` (`playlistId`, `songId`, `position`) VALUES ('p1', 's2', 1)")
                assertEquals(2, queryInt(legacyConn, "SELECT COUNT(*) FROM playlist_song_map"))
            }
        }
    }

    @Test
    fun schemaToolsReconcile_healsPreviouslyBrokenOldTableForeignKeys() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { brokenConn ->
            DriverManager.getConnection("jdbc:sqlite::memory:").use { expectedConn ->
                val brokenDb = jdbcSupportDatabase(brokenConn)
                val expectedDb = jdbcSupportDatabase(expectedConn)

                brokenDb.execSQL("PRAGMA foreign_keys = OFF")
                brokenDb.execSQL("CREATE TABLE `song` (`id` TEXT NOT NULL PRIMARY KEY, `title` TEXT NOT NULL)")
                brokenDb.execSQL(
                    """
                    CREATE TABLE `playlist_song_map` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `songId` TEXT NOT NULL,
                        FOREIGN KEY(`songId`) REFERENCES `_old_song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                brokenDb.execSQL("INSERT INTO `song` (`id`, `title`) VALUES ('s1', 'One')")
                brokenDb.execSQL("INSERT INTO `playlist_song_map` (`songId`) VALUES ('s1')")

                expectedDb.execSQL("CREATE TABLE `song` (`id` TEXT NOT NULL PRIMARY KEY, `title` TEXT NOT NULL)")
                expectedDb.execSQL(
                    """
                    CREATE TABLE `playlist_song_map` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `songId` TEXT NOT NULL,
                        FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )

                SchemaTools.reconcileDatabase(db = brokenDb, expectedDb = expectedDb)

                val healedDdl = queryString(brokenConn, "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'playlist_song_map'")
                assertFalse("Broken _old_song FK must be healed: $healedDdl", healedDdl.contains("_old_song", ignoreCase = true))
                brokenDb.execSQL("PRAGMA foreign_keys = ON")
                brokenDb.execSQL("INSERT INTO `song` (`id`, `title`) VALUES ('s2', 'Two')")
                brokenDb.execSQL("INSERT INTO `playlist_song_map` (`songId`) VALUES ('s2')")
                assertEquals(2, queryInt(brokenConn, "SELECT COUNT(*) FROM playlist_song_map"))
            }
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

    private fun queryPairs(conn: Connection, sql: String): Map<String, String?> {
        val result = linkedMapOf<String, String?>()
        conn.createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                while (rs.next()) {
                    result[rs.getString(1)] = rs.getString(2)
                }
            }
        }
        return result
    }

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
                    val ps = conn.prepareStatement(sql)
                    ps.use { statement ->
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
                "isNull" -> rows[pos][args[0] as Int] == null
                "getCount" -> rows.size
                "close" -> null
                else -> throw UnsupportedOperationException("Unexpected Cursor call: ${method.name}")
            }
        } as Cursor
    }
}
