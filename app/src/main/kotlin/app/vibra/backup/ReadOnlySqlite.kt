/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.Locale

/**
 * Lightweight row snapshot returned by [ReadOnlySqlite.query], decoupled from Android's [Cursor]
 * so backup adapters can be tested directly against real SQLite files on the JVM.
 */
class SqliteRow(
    private val columnsByLowerName: Map<String, Any?>,
) {
    fun text(column: String): String? =
        when (val value = columnsByLowerName[column.lowercase(Locale.ROOT)]) {
            null -> null
            is String -> value
            is ByteArray -> value.toString(Charsets.UTF_8)
            else -> value.toString()
        }

    fun long(column: String): Long? =
        when (val value = columnsByLowerName[column.lowercase(Locale.ROOT)]) {
            null -> null
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }

    fun int(column: String): Int? = long(column)?.toInt()

    fun bool(column: String): Boolean = (long(column) ?: 0L) != 0L
}

/**
 * Strictly read-only handle over a staged SQLite database file.
 */
interface ReadOnlySqlite : AutoCloseable {
    fun query(
        sql: String,
        args: Array<String> = emptyArray(),
    ): List<SqliteRow>

    fun tableNames(): Set<String> =
        query("SELECT name FROM sqlite_master WHERE type = 'table'")
            .mapNotNullTo(linkedSetOf()) { it.text("name")?.lowercase(Locale.ROOT) }

    fun tableColumns(table: String): Set<String> {
        val escaped = table.replace("`", "``")
        return query("PRAGMA table_info(`$escaped`)")
            .mapNotNullTo(linkedSetOf()) { it.text("name")?.lowercase(Locale.ROOT) }
    }
}

fun interface SqliteOpener {
    fun openReadOnly(file: File): ReadOnlySqlite
}

object AndroidSqliteOpener : SqliteOpener {
    override fun openReadOnly(file: File): ReadOnlySqlite {
        // Staged external backups often use WAL journal mode or ship a `-wal` / `-journal`
        // sidecar. Android's SQLite cannot run WAL recovery with OPEN_READONLY, so when the
        // staged copy is writable we open with OPEN_READWRITE to let SQLite replay any pending
        // WAL/journal frames cleanly, then immediately lock the connection via PRAGMA query_only.
        val db =
            if (file.canWrite()) {
                runCatching {
                    SQLiteDatabase.openDatabase(
                        file.path,
                        null,
                        SQLiteDatabase.OPEN_READWRITE,
                        DatabaseErrorHandler { },
                    )
                }.getOrElse {
                    SQLiteDatabase.openDatabase(
                        file.path,
                        null,
                        SQLiteDatabase.OPEN_READONLY,
                        DatabaseErrorHandler { },
                    )
                }
            } else {
                SQLiteDatabase.openDatabase(
                    file.path,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                    DatabaseErrorHandler { },
                )
            }
        runCatching { db.rawQuery("PRAGMA query_only = ON", null).use { it.moveToFirst() } }
        return AndroidReadOnlySqlite(db)
    }
}

private class AndroidReadOnlySqlite(
    private val db: SQLiteDatabase,
) : ReadOnlySqlite {
    override fun query(
        sql: String,
        args: Array<String>,
    ): List<SqliteRow> {
        val rows = ArrayList<SqliteRow>()
        db.rawQuery(sql, args).use { cursor ->
            val colCount = cursor.columnCount
            val colNames = Array(colCount) { idx -> cursor.getColumnName(idx).lowercase(Locale.ROOT) }
            while (cursor.moveToNext()) {
                val map = HashMap<String, Any?>(colCount * 2)
                for (i in 0 until colCount) {
                    map[colNames[i]] =
                        when (cursor.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                            Cursor.FIELD_TYPE_STRING -> cursor.getString(i)
                            Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(i)
                            else -> null
                        }
                }
                rows.add(SqliteRow(map))
            }
        }
        return rows
    }

    override fun close() {
        db.close()
    }
}
