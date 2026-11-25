/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj.db

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import app.vibra.dj.TrackWindowAnalysis
import app.vibra.dj.analysis.BeatGrid
import org.junit.Assert.assertArrayEquals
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

class DjDatabaseMigration42To43Test {
    @Test
    fun migration42To43_createsDjTrackProfileTableAndIndexIdempotently() {
        withInMemorySqlite { conn, db ->
            // Pre-existing v42 tables
            db.execSQL("CREATE TABLE playlist (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, browseId TEXT)")
            db.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('p1', 'Club Mix', 'VL42')")
            app.vibra.algo.db.ALGO_SCHEMA.forEach(db::execSQL)

            // Run 42 -> 43 twice to prove idempotency
            DJ_TRACK_PROFILE_MIGRATION_42_43.migrate(db)
            DJ_TRACK_PROFILE_MIGRATION_42_43.migrate(db)

            // Verify table and index exist
            val tableSql =
                queryString(conn, "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'dj_track_profile'")
            assertTrue("Expected dj_track_profile table, got: $tableSql", tableSql.contains("mediaId"))
            assertTrue("Expected tailVocalCurve column", tableSql.contains("tailVocalCurve"))
            assertTrue("Expected camelotKey column", tableSql.contains("camelotKey"))

            val idxSql =
                queryString(
                    conn,
                    "SELECT sql FROM sqlite_master WHERE type = 'index' AND name = 'index_dj_track_profile_analyzedAt'",
                )
            assertTrue("Expected analyzedAt index, got: $idxSql", idxSql.contains("analyzedAt"))

            // Verify insert + query + existing v42 data preserved
            conn.prepareStatement(
                """
                INSERT INTO dj_track_profile (
                    mediaId, schemaVersion, analyzedAt, durationMs, bpm, tailBpm, headBpm,
                    tailBeatCount, headBeatCount, beatConfidence, gridJitterMs,
                    tailFirstBeatSec, headFirstBeatSec, tailDownbeatMod4, headDownbeatMod4,
                    firstAudibleMs, inVocalEntryMs, inFullDropMs, lastVocalEndMs, outMixableStartMs,
                    tailQuietStartMs, naturalFadeSlopeDb, headLufs, tailLufs, camelotKey, keyConfidence,
                    tailCurveStartMs, headCurveStartMs, tailChroma12, headChroma12,
                    tailEnergyCurve, tailVocalCurve, tailPercCurve, headEnergyCurve, headVocalCurve, headPercCurve
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """.trimIndent(),
            ).use { ps ->
                ps.setString(1, "track_128")
                ps.setInt(2, DjTrackProfileEntity.CURRENT_SCHEMA_VERSION)
                ps.setLong(3, 1_700_000_000_000L)
                ps.setLong(4, 240_000L)
                ps.setDouble(5, 128.0)
                ps.setDouble(6, 128.0)
                ps.setDouble(7, 128.0)
                ps.setInt(8, 64)
                ps.setInt(9, 48)
                ps.setFloat(10, 0.85f)
                ps.setFloat(11, 2.1f)
                ps.setDouble(12, 180.5)
                ps.setDouble(13, 0.25)
                ps.setInt(14, 0)
                ps.setInt(15, 0)
                ps.setLong(16, 100L)
                ps.setLong(17, 16_000L)
                ps.setLong(18, 8_000L)
                ps.setLong(19, 195_000L)
                ps.setLong(20, 196_000L)
                ps.setLong(21, 238_000L)
                ps.setFloat(22, -0.15f)
                ps.setFloat(23, -10.5f)
                ps.setFloat(24, -11.2f)
                ps.setInt(25, 7)
                ps.setFloat(26, 0.82f)
                ps.setLong(27, 180_000L)
                ps.setLong(28, 0L)
                ps.setBytes(29, ByteArray(12) { it.toByte() })
                ps.setBytes(30, ByteArray(12) { (11 - it).toByte() })
                ps.setBytes(31, byteArrayOf(10, 20, 30))
                ps.setBytes(32, byteArrayOf(1, 2, 3))
                ps.setBytes(33, byteArrayOf(40, 50, 60))
                ps.setBytes(34, byteArrayOf(70, 80, 90))
                ps.setBytes(35, byteArrayOf(4, 5, 6))
                ps.setBytes(36, byteArrayOf(100, 110, 120))
                ps.executeUpdate()
            }

            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM dj_track_profile WHERE mediaId = 'track_128'"))
            assertEquals(1, queryInt(conn, "SELECT COUNT(*) FROM playlist WHERE id = 'p1'"))
        }
    }

    @Test
    fun exportedSchema43MatchesDjProfileMigrationSql() {
        // Locate app/schemas/.../43.json relative to Gradle module or repo root.
        val candidates =
            listOf(
                File("schemas/moe.rukamori.archivetune.db.InternalDatabase/43.json"),
                File("app/schemas/moe.rukamori.archivetune.db.InternalDatabase/43.json"),
            )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Expected Room exported schema 43.json to exist", schemaFile)
        val json = schemaFile!!.readText()
        assertTrue("43.json must declare dj_track_profile", json.contains("\"tableName\": \"dj_track_profile\""))
        assertTrue("43.json must declare analyzedAt index", json.contains("index_dj_track_profile_analyzedAt"))
        // Verify every column declared in DJ_PROFILE_SCHEMA appears in 43.json.
        val expectedColumns =
            listOf(
                "mediaId", "schemaVersion", "analyzedAt", "durationMs", "bpm", "tailBpm", "headBpm",
                "tailBeatCount", "headBeatCount", "beatConfidence", "gridJitterMs",
                "tailFirstBeatSec", "headFirstBeatSec", "tailDownbeatMod4", "headDownbeatMod4",
                "firstAudibleMs", "inVocalEntryMs", "inFullDropMs", "lastVocalEndMs", "outMixableStartMs",
                "tailQuietStartMs", "naturalFadeSlopeDb", "headLufs", "tailLufs", "camelotKey", "keyConfidence",
                "tailCurveStartMs", "headCurveStartMs", "tailChroma12", "headChroma12",
                "tailEnergyCurve", "tailVocalCurve", "tailPercCurve", "headEnergyCurve", "headVocalCurve", "headPercCurve",
            )
        for (col in expectedColumns) {
            assertTrue("Missing column $col in 43.json", json.contains("\"columnName\": \"$col\""))
            assertTrue("Missing column $col in DJ_PROFILE_SCHEMA", DJ_PROFILE_SCHEMA[0].contains("`$col`"))
        }
    }

    @Test
    fun profileMapper_roundTripsTailAndHeadWithoutOverwritingOppositeHalf() {
        val tailGrid =
            BeatGrid(
                bpm = 124.0,
                firstBeatSec = 180.25,
                beatsSec = DoubleArray(40) { 180.25 + it * (60.0 / 124.0) },
                gridJitterMs = 2.5,
                confidence = 0.80,
                downbeat = 2,
            )
        val headGrid =
            BeatGrid(
                bpm = 124.0,
                firstBeatSec = 0.50,
                beatsSec = DoubleArray(36) { 0.50 + it * (60.0 / 124.0) },
                gridJitterMs = 2.0,
                confidence = 0.85,
                downbeat = 0,
            )

        val tail =
            TrackWindowAnalysis(
                beatGrid = tailGrid,
                tailQuietStartMs = 237_500L,
                lastVocalEndMs = 198_000L,
                outMixableStartMs = 199_000L,
                naturalFadeSlopeDb = -0.35f,
                lufs = -10.2f,
                camelotKey = 7,
                keyConfidence = 0.78f,
                chroma12 = ByteArray(12) { (it * 17).toByte() },
                energyCurve = byteArrayOf(120, 110, 90),
                vocalCurve = byteArrayOf(200.toByte(), 10, 5),
                percCurve = byteArrayOf(180.toByte(), 170.toByte(), 160.toByte()),
                curveStartMs = 180_000L,
            )
        val head =
            TrackWindowAnalysis(
                beatGrid = headGrid,
                firstAudibleMs = 200L,
                inVocalEntryMs = 16_000L,
                inFullDropMs = 8_000L,
                lufs = -9.8f,
                camelotKey = 7,
                keyConfidence = 0.84f,
                chroma12 = ByteArray(12) { (it * 19).toByte() },
                energyCurve = byteArrayOf(50, 100, 200.toByte()),
                vocalCurve = byteArrayOf(5, 10, 220.toByte()),
                percCurve = byteArrayOf(120, 180.toByte(), 210.toByte()),
                curveStartMs = 0L,
            )

        // First persist tail only -> head must still report absent
        val afterTail = DjTrackProfileMapper.merge("m1", 240_000L, 1_000L, existing = null, tail = tail)
        assertTrue(afterTail.hasTailProfile)
        assertFalse(afterTail.hasHeadProfile)
        assertNull(DjTrackProfileMapper.toHeadAnalysis(afterTail))

        // Then merge head -> tail data must survive intact
        val merged = DjTrackProfileMapper.merge("m1", 240_000L, 2_000L, existing = afterTail, head = head)
        assertTrue(merged.hasTailProfile)
        assertTrue(merged.hasHeadProfile)

        val restoredTail = DjTrackProfileMapper.toTailAnalysis(merged)!!
        val restoredHead = DjTrackProfileMapper.toHeadAnalysis(merged)!!
        val tailBeatGrid = restoredTail.beatGrid!!
        assertEquals(124.0, tailBeatGrid.bpm, 1e-6)
        assertEquals(2, tailBeatGrid.downbeat)
        assertTrue(tailBeatGrid.isBeatMatchable)
        assertEquals(198_000L, restoredTail.lastVocalEndMs)
        assertEquals(199_000L, restoredTail.outMixableStartMs)
        assertEquals(-0.35f, restoredTail.naturalFadeSlopeDb, 1e-4f)
        assertArrayEquals(tail.vocalCurve, restoredTail.vocalCurve)

        val headBeatGrid = restoredHead.beatGrid!!
        assertEquals(124.0, headBeatGrid.bpm, 1e-6)
        assertEquals(0, headBeatGrid.downbeat)
        assertEquals(200L, restoredHead.firstAudibleMs)
        assertEquals(16_000L, restoredHead.inVocalEntryMs)
        assertEquals(8_000L, restoredHead.inFullDropMs)
        assertArrayEquals(head.energyCurve, restoredHead.energyCurve)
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
                    val rows = mutableListOf<Array<Any?>>()
                    val cols: List<String>
                    conn.createStatement().use { st ->
                        st.executeQuery(sql).use { rs ->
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
