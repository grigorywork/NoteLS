package com.notessync.app.notes.board

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * A logical counter advances past every revision observed for this board.
 * The replica UUID breaks ties between concurrent writes at the same counter.
 */
@Serializable
data class BoardRevision(val counter: Long, val replicaId: String) : Comparable<BoardRevision> {
    override fun compareTo(other: BoardRevision): Int =
        compareValuesBy(this, other, BoardRevision::counter, BoardRevision::replicaId)
}

@Serializable
enum class BoardColumnRole { QUEUE, SIGNED, HANDOVER }

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BoardColumn(
    val id: String,
    val name: String,
    val position: Long,
    val revision: BoardRevision,
    val deleted: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val color: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val role: BoardColumnRole? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val templateColumnId: String? = null
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BoardPlacement(
    val noteId: String,
    val columnId: String?,
    val position: Long,
    val revision: BoardRevision,
    val deleted: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val queueRank: String? = null
)

/** The enclosing notebook owns this board. Note membership stays in the note record. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ObjectBoard(
    val columns: Map<String, BoardColumn> = emptyMap(),
    val placements: Map<String, BoardPlacement> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val facts: Map<String, BoardStageFact> = emptyMap()
) {
    fun visibleColumns(): List<BoardColumn> =
        columns.values.filterNot { it.deleted }.sortedWith(compareBy(BoardColumn::position, BoardColumn::id))

    fun visibleColumnId(noteId: String): String? =
        placements[noteId]?.takeUnless { it.deleted }?.columnId
            ?.takeIf { columns[it]?.deleted == false }

    fun orderedNoteIds(memberIds: Collection<String>, columnId: String?): List<String> =
        memberIds.filter { visibleColumnId(it) == columnId }
            .sortedWith(compareBy(
                { placements[it]?.takeUnless(BoardPlacement::deleted)?.position ?: Long.MAX_VALUE },
                { placements[it]?.takeUnless(BoardPlacement::deleted)?.let { placement ->
                    if (columnId != null && columns[columnId]?.role == BoardColumnRole.QUEUE) placement.orderRank()
                    else placement.queueRank
                }.orEmpty() },
                { it }
            ))

    fun nextRevision(replicaId: String): BoardRevision {
        require(isBoardUuid(replicaId))
        val counter = maxOf(
            columns.values.maxOfOrNull { it.revision.counter } ?: 0L,
            placements.values.maxOfOrNull { it.revision.counter } ?: 0L,
            facts.values.maxOfOrNull { it.revision.counter } ?: 0L
        )
        check(counter < Long.MAX_VALUE)
        return BoardRevision(counter + 1, replicaId)
    }

    fun putColumn(column: BoardColumn): ObjectBoard {
        require(column.isValid())
        return copy(columns = columns + (column.id to preferredColumn(column, columns[column.id])))
    }

    fun putPlacement(placement: BoardPlacement): ObjectBoard {
        require(placement.isValid() && (placement.columnId == null || columns[placement.columnId]?.deleted == false))
        return copy(placements = placements + (placement.noteId to preferredPlacement(placement, placements[placement.noteId])))
    }

    fun placeAtEnd(noteId: String, columnId: String?, revision: BoardRevision): ObjectBoard {
        if (columnId != null && columns[columnId]?.role == BoardColumnRole.QUEUE) {
            return moveInQueue(noteId, columnId, QueueTarget.Last, revision)
        }
        val last = placements.values.asSequence().filter { !it.deleted && visibleColumnId(it.noteId) == columnId }
            .maxOfOrNull { it.position } ?: -1L
        val position = if (last == Long.MAX_VALUE) last else last + 1
        return putPlacement(BoardPlacement(noteId, columnId, position, revision))
    }

    fun merge(other: ObjectBoard): ObjectBoard = ObjectBoard(
        columns = columns + other.columns.mapValues { (id, value) -> preferredColumn(value, columns[id]) },
        placements = placements + other.placements.mapValues { (id, value) -> preferredPlacement(value, placements[id]) },
        facts = facts + other.facts.mapValues { (id, value) ->
            facts[id]?.let { maxOf(it, value, boardFactOrder) } ?: value
        }
    )

    fun isValid(): Boolean =
        columns.all { (id, column) -> id == column.id && column.isValid() } &&
            placements.all { (id, placement) -> id == placement.noteId && placement.isValid() } &&
            facts.all { (key, fact) -> key == fact.key && fact.valid() }
}

// A deleted column UUID is never reused. Restore is expressed as a new column.
private val columnOrder = compareBy(BoardColumn::deleted, BoardColumn::revision, BoardColumn::position,
    BoardColumn::name, BoardColumn::color, BoardColumn::role, BoardColumn::templateColumnId)
private val placementOrder = compareBy(
    BoardPlacement::revision, BoardPlacement::deleted, BoardPlacement::position, BoardPlacement::columnId,
    BoardPlacement::queueRank
)

private fun preferredColumn(candidate: BoardColumn, current: BoardColumn?): BoardColumn =
    if (current == null || columnOrder.compare(candidate, current) > 0) candidate else current

private fun preferredPlacement(candidate: BoardPlacement, current: BoardPlacement?): BoardPlacement =
    if (current == null || placementOrder.compare(candidate, current) > 0) candidate else current

private val boardUuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private val boardColor = Regex("[a-z][a-z0-9_-]{0,15}")
private val queueRankCharacters = Regex("[0-9a-z]+")
internal fun isBoardUuid(value: String): Boolean = boardUuid.matches(value)
internal fun BoardRevision.isValid(): Boolean = counter > 0 && isBoardUuid(replicaId)
private fun BoardColumn.isValid(): Boolean = isBoardUuid(id) && name.isNotBlank() && name.length <= 120 &&
    (color.isNullOrEmpty() || boardColor.matches(color)) &&
    (templateColumnId == null || isBoardUuid(templateColumnId)) && revision.isValid()
private fun BoardPlacement.isValid(): Boolean =
    isBoardUuid(noteId) && (columnId == null || isBoardUuid(columnId)) && revision.isValid() &&
        (queueRank == null || (queueRank.length <= MAX_QUEUE_RANK_LENGTH && !queueRank.endsWith('0') &&
            queueRankCharacters.matches(queueRank)))
