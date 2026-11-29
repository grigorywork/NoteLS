package com.notessync.app.data.backup

import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Copies already validated immutable staging rows without placing an entire record in CursorWindow. */
internal object BackupTableCopy {
    private const val CHUNK = 4096
    fun copy(source: SupportSQLiteDatabase, target: SupportSQLiteDatabase, table: String, checkCancelled: () -> Unit) {
        fun quote(value: String) = "`" + value.replace("`", "``") + "`"
        val quotedTable = quote(table)
        val names = source.query("PRAGMA table_info($quotedTable)").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        require(names.isNotEmpty())
        val quoted = names.map(::quote)
        val lengths = quoted.joinToString(",") { "COALESCE(LENGTH(CAST($it AS BLOB)),0)" }
        val maxLength = if (quoted.size == 1) lengths else "MAX($lengths)"
        val projection = names.indices.joinToString(",") { index ->
            val col = quoted[index]
            "typeof($col) AS t$index," +
                "CASE WHEN typeof($col)='integer' THEN $col ELSE NULL END AS i$index," +
                "CASE WHEN typeof($col)='real' THEN $col ELSE NULL END AS r$index," +
                "CASE WHEN typeof($col) IN ('text','blob') THEN HEX(SUBSTR(CAST($col AS BLOB),part*$CHUNK+1,$CHUNK)) ELSE '' END AS b$index"
        }
        val query = "WITH RECURSIVE numbered AS (SELECT rowid AS sourceRow,*,MAX(1,($maxLength+${CHUNK-1})/$CHUNK) AS parts FROM $quotedTable), " +
            "series(part) AS (SELECT 0 UNION ALL SELECT part+1 FROM series WHERE part+1<(SELECT MAX(parts) FROM numbered)) " +
            "SELECT sourceRow,part,parts,$projection FROM numbered CROSS JOIN series WHERE part<parts ORDER BY sourceRow,part"
        val insertSql = "INSERT INTO $quotedTable (${quoted.joinToString(",")}) VALUES (${names.joinToString(",") { "?" }})"
        target.compileStatement(insertSql).use { insert ->
            source.query(query).use { rows ->
                while (rows.moveToNext()) {
                    checkCancelled()
                    val rowId = rows.getLong(0)
                    require(rows.getInt(1) == 0)
                    val count = rows.getInt(2)
                    require(count > 0)
                    val types = names.indices.map { rows.getString(3 + 4 * it) }
                    require(types.all { it in setOf("null", "integer", "real", "text", "blob") })
                    val integers = LongArray(names.size) { if (types[it] == "integer") rows.getLong(4 + 4 * it) else 0L }
                    val reals = DoubleArray(names.size) { if (types[it] == "real") rows.getDouble(5 + 4 * it) else 0.0 }
                    val buffers = types.map { if (it == "text" || it == "blob") ByteArrayOutputStream() else null }
                    for (part in 0 until count) {
                        checkCancelled()
                        if (part > 0) require(rows.moveToNext())
                        require(rows.getLong(0) == rowId && rows.getInt(1) == part && rows.getInt(2) == count)
                        for (col in names.indices) {
                            require(rows.getString(3 + 4 * col) == types[col])
                            buffers[col]?.let { buffer ->
                                val hex = rows.getString(6 + 4 * col)
                                require(hex.length % 2 == 0 && hex.length <= 2 * CHUNK)
                                val bytes = ByteArray(hex.length / 2)
                                for (i in bytes.indices) {
                                    val high = hex[2 * i].digitToIntOrNull(16) ?: error("Invalid backup fragment")
                                    val low = hex[2 * i + 1].digitToIntOrNull(16) ?: error("Invalid backup fragment")
                                    bytes[i] = ((high shl 4) or low).toByte()
                                }
                                buffer.write(bytes)
                            }
                        }
                    }
                    insert.clearBindings()
                    for (col in names.indices) when (types[col]) {
                        "null" -> insert.bindNull(col + 1)
                        "integer" -> insert.bindLong(col + 1, integers[col])
                        "real" -> insert.bindDouble(col + 1, reals[col])
                        "blob" -> insert.bindBlob(col + 1, buffers[col]!!.toByteArray())
                        "text" -> insert.bindString(col + 1, Charsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(buffers[col]!!.toByteArray())).toString())
                    }
                    checkCancelled()
                    insert.executeInsert()
                }
            }
        }
    }
}
