package com.notessync.app.data.board

import android.content.Context
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.notessync.app.data.json.JsonDepth
import com.notessync.app.data.local.AppDatabase
import com.notessync.app.data.local.dao.BoardTemplateEntity
import com.notessync.app.notes.board.BoardRevision
import com.notessync.app.notes.board.BoardTemplate
import com.notessync.app.notes.board.BoardTemplateColumn
import com.notessync.app.sync.auto.SyncIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.UUID

internal class BoardTemplateStore(private val context: Context, private val db: AppDatabase) {
    private val dao = db.boardTemplateDao()

    fun observe() = dao.observeAll().map { rows ->
        rows.map { BoardTemplatePayload.decode(it.id, it.payload) }
            .filterNot { it.deleted }.sortedWith(compareBy({ it.name }, { it.id }))
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    suspend fun save(
        previous: BoardTemplate?,
        name: String,
        columns: List<BoardTemplateColumn>,
        active: () -> Boolean
    ): Boolean {
        val replica = withContext(Dispatchers.IO) { SyncIdentity.id(context) }
        val id = previous?.id ?: UUID.randomUUID().toString()
        val counter = previous?.revision?.counter ?: 0L
        if (counter == Long.MAX_VALUE) return false
        val desired = BoardTemplate(id, name.trim(), columns, BoardRevision(counter + 1, replica))
        if (!desired.valid()) return false
        val payload = BoardTemplatePayload.encode(desired)
        return db.withTransaction {
            val stored = dao.get(id)?.let { BoardTemplatePayload.decode(id, it.payload) }
            if (!active() || stored != previous) return@withTransaction false
            dao.put(BoardTemplateEntity(id, payload))
            true
        }
    }
}

internal object BoardTemplatePayload {
    const val MAX_BYTES = 128 * 1024
    private val json = Json { encodeDefaults = true }

    fun encode(template: BoardTemplate): String {
        require(template.valid())
        return json.encodeToString(BoardTemplate.serializer(), template).also { require(bounded(it)) }
    }

    fun decode(id: String, raw: String): BoardTemplate {
        require(bounded(raw))
        return json.decodeFromString(BoardTemplate.serializer(), JsonDepth.bounded(raw)).also {
            require(it.id == id && it.valid())
        }
    }

    private fun bounded(raw: String) = raw.isNotEmpty() && raw.length <= MAX_BYTES && raw.encodeToByteArray().size <= MAX_BYTES
}

internal fun validateBoardTemplates(db: SupportSQLiteDatabase, cancelled: () -> Unit) {
    db.query(
        """SELECT 1 FROM board_templates
           WHERE typeof(id) != 'text' OR length(id) != 36 OR typeof(payload) != 'text'
              OR length(CAST(payload AS BLOB)) NOT BETWEEN 1 AND ${BoardTemplatePayload.MAX_BYTES}
           LIMIT 1"""
    ).use { require(!it.moveToFirst()) }
    db.query("SELECT id, payload FROM board_templates").use { cursor ->
        while (cursor.moveToNext()) {
            cancelled()
            BoardTemplatePayload.decode(cursor.getString(0), cursor.getString(1))
        }
    }
}
