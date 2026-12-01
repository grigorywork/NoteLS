package com.notessync.app.notes.board

import kotlinx.serialization.Serializable

@Serializable
data class BoardStageFact(
    val noteId: String,
    val columnId: String,
    val dateEpochDay: Long?,
    val recipient: String,
    val comment: String,
    val revision: BoardRevision
) {
    val key get() = "$noteId/$columnId"
}

internal const val BOARD_RECIPIENT_LIMIT = 256
internal const val BOARD_COMMENT_LIMIT = 2000

internal val boardFactOrder = compareBy(
    BoardStageFact::revision, BoardStageFact::dateEpochDay, BoardStageFact::recipient, BoardStageFact::comment
)

internal fun ObjectBoard.putFact(fact: BoardStageFact): ObjectBoard {
    require(fact.valid() && columns[fact.columnId]?.deleted == false)
    val current = facts[fact.key]
    return if (current != null && boardFactOrder.compare(fact, current) <= 0) this
    else copy(facts = facts + (fact.key to fact))
}

internal fun BoardStageFact.valid(): Boolean =
    isBoardUuid(noteId) && isBoardUuid(columnId) && revision.isValid() &&
        (dateEpochDay == null || dateEpochDay in -365243219162L..365241780471L) &&
        recipient.length <= BOARD_RECIPIENT_LIMIT && comment.length <= BOARD_COMMENT_LIMIT
