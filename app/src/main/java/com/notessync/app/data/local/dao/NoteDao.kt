package com.notessync.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery
import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.data.local.entity.NotebookEntity
import com.notessync.app.data.local.model.CalendarNoteEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Choose three identities using the covering metadata index before reading bounded title/body previews.
internal const val COMPACT_WIDGET_SQL = "SELECT id, SUBSTR(syncId, 1, 160) AS syncId, SUBSTR(title, 1, 256) AS title, SUBSTR(content, 1, 256) AS content, isTask, isCompleted, isPinned, SUBSTR(taskColor, 1, 16) AS taskColor, SUBSTR(noteColor, 1, 16) AS noteColor FROM notes WHERE id IN (SELECT id FROM notes WHERE isDeleted = 0 AND isPurged = 0 AND isProtected = 0 AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1)) ORDER BY isPinned DESC, updatedAt DESC, id DESC LIMIT 3) ORDER BY isPinned DESC, updatedAt DESC, id DESC"

internal const val WIDGET_DAY_SNIPPETS_SQL = "SELECT id, dayKey, SUBSTR(title, 1, 256) AS title, isTask, isCompleted, SUBSTR(taskColor, 1, 16) AS taskColor, calendarMinute FROM notes WHERE id IN (SELECT id FROM notes INDEXED BY index_notes_dayKey WHERE dayKey = :day AND isDeleted = 0 AND isPurged = 0 AND isProtected = 0 AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1)) ORDER BY isTask DESC, isCompleted ASC, createdAt ASC, id ASC LIMIT 3) ORDER BY isTask DESC, isCompleted ASC, createdAt ASC, id ASC"

// The existing task_due index narrows to unfinished live tasks before bounded scalar reads.
internal const val RUNNING_TASK_SELECT = "SELECT notes.id, notes.syncId, NULL AS subtaskId, NULL AS subtaskFinishedAt, CASE WHEN notes.isProtected = 1 OR COALESCE(notebooks.isProtected, 0) = 1 OR COALESCE(notebooks.isDiary, 0) = 1 THEN '' ELSE SUBSTR(notes.title, 1, 256) END AS title, (notes.isProtected = 1 OR COALESCE(notebooks.isProtected, 0) = 1 OR COALESCE(notebooks.isDiary, 0) = 1) AS hidden, notes.taskElapsedMillis, notes.taskTimerStartedAt, notes.taskCountdownMillis, notes.taskCountdownEndAt FROM notes LEFT JOIN notebooks ON notebooks.id = notes.notebookId WHERE notes.isDeleted = 0 AND notes.isPurged = 0 AND notes.isTask = 1 AND notes.isCompleted = 0 AND COALESCE(notebooks.isDeleted, 0) = 0 AND LENGTH(notes.syncId) BETWEEN 1 AND 160 AND TRIM(notes.syncId) != '' "
internal const val RUNNING_TASKS_SQL = RUNNING_TASK_SELECT + "AND (notes.taskTimerStartedAt IS NOT NULL OR notes.taskCountdownEndAt > :now) ORDER BY notes.id LIMIT 20"

private const val EDITOR_DATES_SELECT = "SELECT n.id, n.syncId, n.isDeleted, n.isPurged, n.isProtected, n.notebookId, COALESCE((b.isProtected OR b.isDiary), 0) AS notebookProtected, COALESCE(b.isDiary, 0) AS notebookDiary, n.createdAt, n.updatedAt, n.dayKey, n.calendarMinute, COALESCE(b.isDeleted, 0) AS notebookDeleted, (n.notebookId IS NOT NULL AND b.id IS NULL) AS notebookMissing FROM notes n LEFT JOIN notebooks b ON b.id = n.notebookId"
internal const val EDITOR_DATES_SQL = EDITOR_DATES_SELECT + " WHERE n.id = :id"

private const val SYNC_NOTE_SNAPSHOT = """SELECT notes.*, notebooks.syncId AS linkedNotebookSyncId,
    COALESCE(notebooks.isDiary, 0) AS linkedNotebookDiary,
    CASE WHEN notes.isPurged THEN '' ELSE COALESCE(note_drawings.data, '') END AS linkedDrawingData
    FROM notes LEFT JOIN notebooks ON notebooks.id = notes.notebookId
    LEFT JOIN note_drawings ON note_drawings.noteId = notes.id"""

@Dao
interface NoteDao {
    @androidx.room.Transaction
    @RawQuery
    suspend fun readFragmentRows(query: SupportSQLiteQuery): List<NoteFragment>

    @androidx.room.Transaction
    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class])
    fun observeFragmentRows(query: SupportSQLiteQuery): Flow<List<NoteFragment>>

    @Query(EDITOR_DATES_SQL)
    fun observeEditorDates(id: Long): Flow<com.notessync.app.data.local.model.EditorDatesSnapshot?>

    @Query(EDITOR_DATES_SQL)
    suspend fun getEditorDates(id: Long): com.notessync.app.data.local.model.EditorDatesSnapshot?

    @Query(EDITOR_DATES_SELECT + " WHERE n.syncId = :syncId ORDER BY n.id LIMIT 1")
    fun observeEditorDatesBySyncId(syncId: String): Flow<com.notessync.app.data.local.model.EditorDatesSnapshot?>

    @Query("SELECT n.id,n.syncId,n.isProtected,n.isDeleted,n.isPurged,n.isTask,n.isCompleted,n.notebookId,b.syncId AS notebookSyncId,COALESCE(b.isProtected,0) AS notebookProtected,COALESCE(b.isDeleted,0) AS notebookDeleted,COALESCE(b.isDiary,0) AS diary FROM notes n LEFT JOIN notebooks b ON b.id=n.notebookId WHERE n.id IN (:ids) ORDER BY n.id")
    fun observeSubtaskAlertPrivacy(ids: List<Long>): Flow<List<com.notessync.app.data.subtasks.SubtaskAlertPrivacy>>


    @Query("SELECT id, syncId, isTask, isCompleted, taskElapsedMillis, taskTimerStartedAt, taskCountdownMillis, taskCountdownEndAt, taskCompletedAt, reminderAt, taskDueAt FROM notes WHERE id = :id")
    fun observeTaskMetadata(id: Long): Flow<com.notessync.app.data.local.model.TaskMetadataSnapshot?>

    @Query("SELECT id, syncId, isTask, isCompleted, taskElapsedMillis, taskTimerStartedAt, taskCountdownMillis, taskCountdownEndAt, taskCompletedAt, reminderAt, taskDueAt FROM notes WHERE id = :id")
    suspend fun getTaskMetadata(id: Long): com.notessync.app.data.local.model.TaskMetadataSnapshot?

    @Query(
        """UPDATE notes SET taskCountdownMillis = :remaining, taskCountdownEndAt = :target,
           taskDueAt = COALESCE(:newDeadline, taskDueAt),
           updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :now) ELSE updatedAt END,
           dirty = 1 WHERE id = :id AND syncId = :syncId AND notebookId = :notebookId
           AND isTask = 1 AND isCompleted = 0 AND isDeleted = 0 AND isPurged = 0
           AND (:newDeadline IS NULL OR taskDueAt IS :expectedDeadline)"""
    )
    suspend fun setBoardCountdown(id: Long, syncId: String, notebookId: Long, remaining: Long, target: Long?,
        now: Long, expectedDeadline: Long?, newDeadline: Long?): Int

    @Query(
        """UPDATE notes SET taskElapsedMillis = :elapsed, taskTimerStartedAt = :started,
           updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :now) ELSE updatedAt END,
           dirty = 1 WHERE id = :id AND syncId = :syncId AND notebookId = :notebookId
           AND isTask = 1 AND isDeleted = 0 AND isPurged = 0 AND (isCompleted = 0 OR taskTimerStartedAt IS NOT NULL)"""
    )
    suspend fun setBoardStopwatch(id: Long, syncId: String, notebookId: Long, elapsed: Long, started: Long?, now: Long): Int

    @Query(
        """UPDATE notes SET isCompleted = :completed, taskCompletedAt = :completedAt, reminderAt = :reminder,
           taskElapsedMillis = :elapsed, taskTimerStartedAt = :started,
           taskCountdownMillis = :remaining, taskCountdownEndAt = :end,
           updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :now) ELSE updatedAt END,
           dirty = 1 WHERE id = :id AND syncId = :syncId AND notebookId = :notebookId
           AND isTask = 1 AND isDeleted = 0 AND isPurged = 0 AND isCompleted != :completed"""
    )
    suspend fun setBoardCompletion(id: Long, syncId: String, notebookId: Long, completed: Boolean,
        completedAt: Long?, reminder: Long?, elapsed: Long, started: Long?, remaining: Long, end: Long?, now: Long): Int

    @Query(RUNNING_TASKS_SQL)
    fun observeRunningTasks(now: Long): Flow<List<com.notessync.app.tasks.running.RunningTaskEntry>>

    @Query(RUNNING_TASKS_SQL)
    suspend fun getRunningTasks(now: Long): List<com.notessync.app.tasks.running.RunningTaskEntry>

    @Query(RUNNING_TASK_SELECT + "AND notes.id = :id")
    suspend fun getRunningTask(id: Long): com.notessync.app.tasks.running.RunningTaskEntry?

    @Query("UPDATE notes SET taskElapsedMillis = :elapsed, taskTimerStartedAt = :started, taskCountdownMillis = :remaining, taskCountdownEndAt = :end, isCompleted = :completed, taskCompletedAt = :completedAt, reminderAt = CASE WHEN :completed THEN NULL ELSE reminderAt END, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :now) ELSE updatedAt END, dirty = 1 WHERE id = :id AND syncId = :syncId AND isTask = 1 AND isCompleted = 0 AND isDeleted = 0 AND isPurged = 0")
    suspend fun updateRunningTask(id: Long, syncId: String, elapsed: Long, started: Long?, remaining: Long, end: Long?, completed: Boolean, completedAt: Long?, now: Long): Int

    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class])
    fun diaryRows(query: SupportSQLiteQuery): Flow<List<com.notessync.app.notes.diary.DiaryRow>>

    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class, com.notessync.app.data.local.entity.TagEntity::class, com.notessync.app.data.local.entity.NoteTagCrossRef::class])
    fun diaryCandidates(query: SupportSQLiteQuery): Flow<List<com.notessync.app.notes.diary.DiaryCandidate>>

    fun observeAll(): Flow<List<NoteEntity>> =
        observeFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE isDeleted = 0 ORDER BY updatedAt DESC", emptyArray(), "updatedAt DESC")).map { rows -> withContext(Dispatchers.Default) { NoteFragments.assemble(rows).map { it.note } } }

    // Фильтры (блокнот/избранное/тег) + сортировка собираются в один запрос (Этап 2).
    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class, com.notessync.app.data.local.entity.TagEntity::class, com.notessync.app.data.local.entity.NoteTagCrossRef::class])
    fun rawCards(query: SupportSQLiteQuery): Flow<List<com.notessync.app.data.local.model.NoteCardEntry>>

    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class])
    fun rawBoardCards(query: SupportSQLiteQuery): Flow<List<com.notessync.app.data.local.model.NoteCardEntry>>

    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class,
        com.notessync.app.data.local.entity.NotebookObjectAssignmentEntity::class,
        com.notessync.app.data.local.entity.NotebookObjectEntity::class,
        com.notessync.app.data.local.entity.NotebookObjectModeEntity::class])
    fun rawObjectCards(query: SupportSQLiteQuery): Flow<List<com.notessync.app.data.local.model.NoteCardEntry>>

    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class])
    fun rawLockedTaskTargets(query: SupportSQLiteQuery): Flow<List<com.notessync.app.data.local.model.TaskUnlockTarget>>

    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class, com.notessync.app.data.local.entity.TagEntity::class, com.notessync.app.data.local.entity.NoteTagCrossRef::class])
    fun rawQuery(query: SupportSQLiteQuery): Flow<List<NoteEntity>>

    @RawQuery(observedEntities = [NoteEntity::class, NotebookEntity::class, com.notessync.app.data.local.entity.TagEntity::class, com.notessync.app.data.local.entity.NoteTagCrossRef::class])
    fun observeNextTaskDue(query: SupportSQLiteQuery): Flow<Long?>

    @Query("SELECT id, syncId, isTask, isDeleted, isPurged, isProtected, passwordHash, passwordSalt FROM notes WHERE id = :id")
    suspend fun getTaskProtection(id: Long): com.notessync.app.data.local.model.TaskProtectionSnapshot?

    @androidx.room.Transaction
    suspend fun getById(id: Long): NoteEntity? =
        NoteFragments.assemble(readFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE id = ?", arrayOf(id), "id"))).firstOrNull()?.note

    @androidx.room.Transaction
    suspend fun getByIds(ids: List<Long>): List<NoteEntity> {
        if (ids.isEmpty()) return emptyList()
        val query = NoteFragments.ordinary("SELECT * FROM notes WHERE id IN (${ids.joinToString(",") { "?" }})", ids.toTypedArray())
        return NoteFragments.assemble(readFragmentRows(query)).map { it.note }
    }

    @androidx.room.Transaction
    suspend fun getBySyncId(syncId: String): NoteEntity? =
        NoteFragments.assemble(readFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE syncId = ?", arrayOf(syncId), "id"))).firstOrNull()?.note

    @Query("SELECT id, updatedAt, isPurged FROM notes WHERE syncId = :syncId ORDER BY id LIMIT 1")
    suspend fun getSyncNoteState(syncId: String): SyncNoteState?

    // Match getBySyncId's first row even for legacy duplicate sync IDs.
    @Query("SELECT CASE WHEN isPurged = 0 THEN id END FROM notes WHERE syncId = :syncId ORDER BY id LIMIT 1")
    suspend fun findUnpurgedNoteId(syncId: String): Long?

    // Copy document fields inside SQLite, preserving formatting and unknown table payloads.
    @Query(
        """INSERT INTO notes (
               syncId, title, content, textFormat, tablesData, notebookId, isFavorite, isDeleted, isPurged, isPinned,
               noteColor, createdAt, reminderAt, taskDueAt, dayKey, calendarMinute, isTask, isCompleted, taskColor, taskPriority,
               taskElapsedMillis, taskTimerStartedAt, taskCountdownMillis, taskCountdownEndAt, taskCompletedAt,
               isProtected, passwordHash, passwordSalt, updatedAt, dirty
           ) SELECT :copySyncId, title, content, textFormat, tablesData, notebookId, isFavorite, isDeleted, isPurged, isPinned,
               noteColor, :now, NULL, taskDueAt, COALESCE(:destinationDay, dayKey),
               COALESCE(:destinationMinute, calendarMinute), isTask, 0, taskColor, taskPriority,
               0, NULL, 0, NULL, NULL, isProtected, passwordHash, passwordSalt, :now, 1
           FROM notes WHERE id = :sourceId AND syncId = :sourceSyncId AND notebookId IS :notebookId
               AND isDeleted = 0 AND isPurged = 0"""
    )
    suspend fun copyNote(sourceId: Long, sourceSyncId: String, notebookId: Long?, copySyncId: String,
        now: Long, destinationDay: Long?, destinationMinute: Int?): Long

    @Query("SELECT dayKey FROM notes WHERE id = :id")
    suspend fun getCalendarDay(id: Long): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: NoteEntity): Long

    @Update
    suspend fun updateRow(note: NoteEntity)

    @androidx.room.Transaction
    suspend fun update(note: NoteEntity) {
        updateRow(note)
        if (note.isPurged) { clearSubtasks(note.id); clearDrawing(note.id) }
        else if (note.isDeleted || (note.isTask && note.isCompleted)) pauseSubtasks(note.id, System.currentTimeMillis())
    }

    @Query("DELETE FROM note_subtasks WHERE noteId = :id")
    suspend fun clearSubtasks(id: Long)

    @Query("DELETE FROM note_drawings WHERE noteId = :id")
    suspend fun clearDrawing(id: Long)

    @Query("UPDATE note_subtasks SET elapsedMillis = CASE WHEN startedAt > 0 AND startedAt < :now THEN CASE WHEN elapsedMillis > 9223372036854775807 - (:now - startedAt) THEN 9223372036854775807 ELSE elapsedMillis + (:now - startedAt) END ELSE elapsedMillis END, startedAt = NULL, countdownMillis = CASE WHEN countdownEndAt IS NULL THEN countdownMillis WHEN countdownEndAt > :now THEN countdownEndAt - :now ELSE 0 END, countdownEndAt = NULL WHERE noteId = :id AND (startedAt IS NOT NULL OR countdownEndAt IS NOT NULL)")
    suspend fun pauseSubtasks(id: Long, now: Long)

    @Query("UPDATE notes SET isProtected = :isProtected, passwordHash = :hash, passwordSalt = :salt, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :timestamp) ELSE updatedAt END, dirty = 1 WHERE id = :id")
    suspend fun updateTaskProtection(id: Long, isProtected: Boolean, hash: String?, salt: String?, timestamp: Long)

    // Attachment changes affect sync metadata only; never rewrite a stale document snapshot.
    @Query("UPDATE notes SET dirty = 1, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :timestamp) ELSE updatedAt END WHERE id = :id")
    suspend fun markContentChanged(id: Long, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE notes SET reminderAt = NULL, dirty = 1, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :timestamp) ELSE updatedAt END WHERE id = :id AND syncId = :syncId AND reminderAt = :expected AND isDeleted = 0")
    suspend fun clearFailedReminder(id: Long, expected: Long, syncId: String, timestamp: Long = System.currentTimeMillis()): Int

    // Мягкое удаление: запись помечается, чтобы удаление могло синхронизироваться (Этап 5).
    @Query("UPDATE notes SET isDeleted = 1, taskElapsedMillis = MAX(0, taskElapsedMillis) + CASE WHEN taskTimerStartedAt IS NULL THEN 0 ELSE MAX(0, :timestamp - taskTimerStartedAt) END, taskTimerStartedAt = NULL, taskCountdownMillis = CASE WHEN taskCountdownEndAt IS NULL THEN taskCountdownMillis ELSE MAX(0, taskCountdownEndAt - :timestamp) END, taskCountdownEndAt = NULL, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :timestamp) ELSE updatedAt END, dirty = 1 WHERE id = :id AND isPurged = 0")
    suspend fun softDelete(id: Long, timestamp: Long = System.currentTimeMillis())

    @androidx.room.Transaction
    suspend fun getTrashBatch(afterId: Long): List<NoteEntity> =
        NoteFragments.assemble(readFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE isDeleted = 1 AND isPurged = 0 AND id > ? ORDER BY id LIMIT 400", arrayOf(afterId), "id"))).map { it.note }

    @androidx.room.Transaction
    suspend fun getTrash(): List<NoteEntity> =
        NoteFragments.assemble(readFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE isDeleted = 1 AND isPurged = 0", emptyArray(), "id"))).map { it.note }

    @Query("UPDATE notes SET dirty = 0 WHERE syncId = :syncId AND updatedAt = :timestamp AND :timestamp < 9223372036854775807 AND dirty = 1")
    suspend fun markVersionSynced(syncId: String, timestamp: Long)

    // Отмена удаления (Snackbar «Отменить», Этап 1).
    @Query("UPDATE notes SET isDeleted = 0, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :timestamp) ELSE updatedAt END, dirty = 1 WHERE id = :id AND isPurged = 0")
    suspend fun restore(id: Long, timestamp: Long = System.currentTimeMillis())

    // Изменённые с последней синхронизации — основа дельта-синхронизации (Этап 5).
    @androidx.room.Transaction
    suspend fun getDirty(): List<NoteEntity> =
        NoteFragments.assemble(readFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE dirty = 1", emptyArray(), "id"))).map { it.note }

    @androidx.room.Transaction
    suspend fun getChangedSince(since: Long): List<NoteEntity> =
        NoteFragments.assemble(readFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE dirty = 1 OR updatedAt > ?", arrayOf(since), "id"))).map { it.note }

    @androidx.room.Transaction
    suspend fun getSyncSnapshotSince(since: Long): List<SyncNoteRow> =
        NoteFragments.assemble(readFragmentRows(NoteFragments.query(
            "$SYNC_NOTE_SNAPSHOT WHERE notes.dirty = 1 OR notes.updatedAt > ?", arrayOf(since))))

    @Query("""SELECT notes.id, notes.updatedAt, notes.notebookId, notebooks.syncId AS linkedNotebookSyncId,
        COALESCE(notebooks.isDiary, 0) AS linkedNotebookDiary,
        LENGTH(CAST(notes.title AS BLOB)) + LENGTH(CAST(notes.content AS BLOB)) +
        LENGTH(CAST(notes.tablesData AS BLOB)) + LENGTH(CAST(notes.textFormat AS BLOB)) +
        COALESCE(LENGTH(CAST(note_drawings.data AS BLOB)), 0) AS textBytes
        FROM notes LEFT JOIN notebooks ON notebooks.id = notes.notebookId
        LEFT JOIN note_drawings ON note_drawings.noteId = notes.id
        WHERE notes.dirty = 1 OR notes.updatedAt > :since ORDER BY notes.id LIMIT :limit""")
    suspend fun getSyncPageKeys(since: Long, limit: Int): List<SyncNotePageKey>

    suspend fun getSyncSnapshotByIds(ids: List<Long>): List<SyncNoteRow> {
        require(ids.isNotEmpty())
        val placeholders = ids.joinToString(",") { "?" }
        return NoteFragments.assemble(readFragmentRows(NoteFragments.query(
            "$SYNC_NOTE_SNAPSHOT WHERE notes.id IN ($placeholders)", ids.toTypedArray())))
    }

    @Query("UPDATE notes SET dirty = 0 WHERE syncId IN (:syncIds)")
    suspend fun markSyncedBySyncId(syncIds: List<String>)

    @Query("UPDATE notes SET dirty = 0 WHERE id IN (:ids)")
    suspend fun markSynced(ids: List<Long>)

    // Записи без syncId (например, после миграции со старой версии) получают UUID.
    @Query("SELECT id FROM notes WHERE syncId = '' LIMIT 128")
    suspend fun idsWithoutSyncId(): List<Long>

    @Query("UPDATE notes SET syncId = :syncId, dirty = 1, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :timestamp) ELSE updatedAt END WHERE id = :id AND syncId = ''")
    suspend fun assignSyncId(id: Long, syncId: String, timestamp: Long): Int

    // При удалении блокнота его заметки переходят в «Все заметки» (Этап 2).
    @Query("UPDATE notes SET notebookId = NULL, updatedAt = CASE WHEN updatedAt < 9223372036854775807 THEN MAX(updatedAt + 1, :timestamp) ELSE updatedAt END, dirty = 1 WHERE notebookId = :notebookId")
    suspend fun clearNotebook(notebookId: Long, timestamp: Long = System.currentTimeMillis())

    // Canonical effect of a received parent tombstone; the note's own version and dirty flag stay intact.
    @Query("UPDATE notes SET notebookId = NULL WHERE notebookId = :notebookId AND EXISTS (SELECT 1 FROM notebooks WHERE id = :notebookId AND isDeleted = 1)")
    suspend fun detachDeletedNotebook(notebookId: Long)

    @Query(com.notessync.app.data.local.model.NOTE_ALARM_SELECT + "WHERE n.id IN (:ids)")
    suspend fun getAlarmSnapshots(ids: List<Long>): List<com.notessync.app.data.local.model.NoteAlarmSnapshot>

    @Query(com.notessync.app.data.local.model.NOTE_ALARM_SELECT + "WHERE n.id = :id")
    suspend fun getAlarmSnapshot(id: Long): com.notessync.app.data.local.model.NoteAlarmSnapshot?

    @Query(com.notessync.app.data.local.model.NOTE_ALARM_SELECT + "WHERE n.id > :afterId AND n.isDeleted = 0 AND n.isPurged = 0 " +
        "AND (n.isTask = 0 OR n.isCompleted = 0) AND (n.reminderAt > :now OR (n.isTask = 1 AND n.taskCountdownEndAt > :now)) ORDER BY n.id LIMIT 200")
    suspend fun getAlarmPage(afterId: Long, now: Long): List<com.notessync.app.data.local.model.NoteAlarmSnapshot>

    @Query("SELECT notes.id, notes.syncId, notes.isDeleted, notes.isPurged, notes.isProtected, notes.notebookId, COALESCE((notebooks.isProtected OR notebooks.isDiary), 0) AS notebookProtected, notes.updatedAt, COALESCE(notebooks.updatedAt, 0) AS notebookUpdatedAt FROM notes LEFT JOIN notebooks ON notebooks.id = notes.notebookId WHERE notes.id = :id")
    suspend fun getTransformAccess(id: Long): com.notessync.app.data.local.model.TransformAccess?

    @Query("SELECT notes.id, notes.syncId, notes.isDeleted, notes.isPurged, notes.isProtected, notes.notebookId, COALESCE((notebooks.isProtected OR notebooks.isDiary), 0) AS notebookProtected, notes.updatedAt, COALESCE(notebooks.updatedAt, 0) AS notebookUpdatedAt FROM notes LEFT JOIN notebooks ON notebooks.id = notes.notebookId WHERE notes.id = :id")
    fun observeTransformAccess(id: Long): Flow<com.notessync.app.data.local.model.TransformAccess?>

    @Query("SELECT notes.id, notes.syncId, notes.isDeleted, notes.isPurged, notes.isProtected, notes.notebookId, COALESCE((notebooks.isProtected OR notebooks.isDiary), 0) AS notebookProtected, COALESCE(notebooks.isDiary, 0) AS notebookDiary FROM notes LEFT JOIN notebooks ON notebooks.id = notes.notebookId WHERE notes.id = :id")
    suspend fun getAccess(id: Long): com.notessync.app.data.local.model.NoteAccess?

    @Query("SELECT notes.id, notes.syncId, notes.isDeleted, notes.isPurged, notes.isProtected, notes.notebookId, COALESCE((notebooks.isProtected OR notebooks.isDiary), 0) AS notebookProtected, COALESCE(notebooks.isDiary, 0) AS notebookDiary FROM notes LEFT JOIN notebooks ON notebooks.id = notes.notebookId WHERE notes.id = :id")
    fun observeAccess(id: Long): Flow<com.notessync.app.data.local.model.NoteAccess?>

    @Query(COMPACT_WIDGET_SQL)
    fun observeCompactWidget(): Flow<List<com.notessync.app.data.local.model.CompactWidgetEntry>>

    @Query(
        """SELECT id, syncId, SUBSTR(title, 1, 180) AS title, SUBSTR(content, 1, 400) AS preview
           FROM notes
           WHERE id IN (
               SELECT n.id FROM notes n
               WHERE n.isDeleted = 0 AND n.isPurged = 0 AND n.isProtected = 0 AND n.isTask = 0
                 AND LENGTH(n.syncId) BETWEEN 1 AND 160 AND TRIM(n.syncId) != ''
                 AND (n.notebookId IS NULL OR EXISTS (
                     SELECT 1 FROM notebooks b WHERE b.id = n.notebookId
                         AND b.isDeleted = 0 AND b.isProtected = 0 AND b.isDiary = 0
                 ))
               ORDER BY n.updatedAt DESC, n.id DESC LIMIT 30
           )
           ORDER BY updatedAt DESC, id DESC"""
    )
    suspend fun getRecentWidgetNotes(): List<com.notessync.app.data.local.model.RecentWidgetNote>

    @Query("SELECT dayKey, COUNT(*) AS total FROM notes INDEXED BY index_notes_dayKey WHERE dayKey BETWEEN :fromDay AND :toDay AND isDeleted = 0 AND isPurged = 0 AND isProtected = 0 AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1)) GROUP BY dayKey")
    suspend fun getWidgetDayCounts(fromDay: Long, toDay: Long): List<com.notessync.app.data.local.model.WidgetDayCount>

    @Query(WIDGET_DAY_SNIPPETS_SQL)
    suspend fun getWidgetDaySnippets(day: Long): List<com.notessync.app.data.local.model.WidgetDaySnippet>

    // Lightweight statistics, including ordinary notes. No bodies, tables, formatting or attachment paths.
    @Query("SELECT id, CASE WHEN isTask = 1 THEN SUBSTR(title, 1, 256) ELSE '' END AS title, notebookId, isTask, isCompleted, updatedAt, taskCompletedAt, taskElapsedMillis, taskColor, isDeleted, isPurged, isProtected, taskDueAt, syncId FROM notes WHERE isDeleted = 0 AND isPurged = 0 AND isProtected = 0 AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1))")
    fun observeForAnalytics(): Flow<List<com.notessync.app.data.local.model.AnalyticsEntry>>

    // Аналитика (Этап 31): все задачи без защищённых — статистика не раскрывает секреты.
    fun observeTasksForAnalytics(): Flow<List<NoteEntity>> =
        observeFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE isDeleted = 0 AND isTask = 1 AND isProtected = 0 AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1)) ORDER BY updatedAt DESC", emptyArray(), "updatedAt DESC")).map { rows -> withContext(Dispatchers.Default) { NoteFragments.assemble(rows).map { it.note } } }

    // Заметки конкретного дня (Этап 8): календарь и быстрые заметки.
    fun observeByDay(dayKey: Long): Flow<List<NoteEntity>> =
        observeFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE isDeleted = 0 AND isPurged = 0 AND dayKey = ? AND isProtected = 0 AND (notebookId IS NULL OR notebookId IN (SELECT id FROM notebooks WHERE isProtected = 0 AND isDiary = 0 AND isDeleted = 0)) ORDER BY createdAt ASC", arrayOf(dayKey), "createdAt ASC")).map { rows -> withContext(Dispatchers.Default) { NoteFragments.assemble(rows).map { it.note } } }

    // Keep the day-range visibility and the calendar's stable sort without reading document fields.
    @Query("""SELECT id, syncId, dayKey, SUBSTR(title, 1, 256) AS title, isTask, isCompleted,
            SUBSTR(taskColor, 1, 16) AS taskColor, calendarMinute, '' AS content, '' AS textFormat
        FROM notes INDEXED BY index_notes_dayKey
        WHERE isDeleted = 0 AND isPurged = 0 AND dayKey BETWEEN :fromDay AND :toDay AND isProtected = 0
          AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1))
        ORDER BY dayKey, COALESCE(calendarMinute, -1), isTask DESC, isCompleted, createdAt, id""")
    fun observeCalendarMonth(fromDay: Long, toDay: Long): Flow<List<CalendarNoteEntry>>

    @androidx.room.Transaction
    suspend fun getForDayRange(fromDay: Long, toDay: Long): List<NoteEntity> =
        NoteFragments.assemble(readFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE isDeleted = 0 AND isPurged = 0 AND dayKey IS NOT NULL AND dayKey BETWEEN ? AND ? AND isProtected = 0 AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1)) ORDER BY isTask DESC, isCompleted ASC, createdAt ASC", arrayOf(fromDay,toDay), "isTask DESC, isCompleted ASC, createdAt ASC"))).map { it.note }

    fun observeForDayRange(fromDay: Long, toDay: Long): Flow<List<NoteEntity>> =
        observeFragmentRows(NoteFragments.ordinary("SELECT * FROM notes WHERE isDeleted = 0 AND isPurged = 0 AND dayKey IS NOT NULL AND dayKey BETWEEN ? AND ? AND isProtected = 0 AND (notebookId IS NULL OR notebookId NOT IN (SELECT id FROM notebooks WHERE isProtected = 1 OR isDiary = 1)) ORDER BY isTask DESC, isCompleted ASC, createdAt ASC", arrayOf(fromDay,toDay), "isTask DESC, isCompleted ASC, createdAt ASC")).map { rows -> withContext(Dispatchers.Default) { NoteFragments.assemble(rows).map { it.note } } }
}
