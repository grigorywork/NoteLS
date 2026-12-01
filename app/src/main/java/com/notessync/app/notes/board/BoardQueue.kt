package com.notessync.app.notes.board

internal sealed interface QueueTarget {
    data object First : QueueTarget
    data object Last : QueueTarget
    data class Before(val noteId: String) : QueueTarget
    data class After(val noteId: String) : QueueTarget
}

private const val POSITION_STEP = 1024L
private const val DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz"
internal const val MAX_QUEUE_RANK_LENGTH = 256

internal val queuePlacementOrder = compareBy<BoardPlacement>(
    BoardPlacement::position, BoardPlacement::orderRank, BoardPlacement::noteId
)

internal fun BoardPlacement.orderRank() = queueRank ?: "i" + noteId.replace("-", "") + "1"

internal fun ObjectBoard.moveInQueue(
    noteId: String,
    columnId: String,
    target: QueueTarget,
    revision: BoardRevision
): ObjectBoard {
    val column = columns[columnId]?.takeUnless { it.deleted } ?: return this
    if (column.role != BoardColumnRole.QUEUE) return this
    val rest = placements.values.filter {
        it.noteId != noteId && !it.deleted && it.columnId == columnId
    }.sortedWith(queuePlacementOrder)
    val index = when (target) {
        QueueTarget.First -> 0
        QueueTarget.Last -> rest.size
        is QueueTarget.Before -> rest.indexOfFirst { it.noteId == target.noteId }.takeIf { it >= 0 }
        is QueueTarget.After -> rest.indexOfFirst { it.noteId == target.noteId }.takeIf { it >= 0 }?.plus(1)
    } ?: return this
    val old = placements[noteId]
    if (old != null && old.columnId == columnId && !old.deleted &&
        rest.count { queuePlacementOrder.compare(it, old) < 0 } == index) {
        return this
    }
    val left = rest.getOrNull(index - 1)
    val right = rest.getOrNull(index)
    val integer = freePosition(left?.position, right?.position)
    val order = when {
        integer != null -> rankBetween(null, null, noteId)
        left == null -> rankBetween(null, requireNotNull(right).orderRank(), noteId)
        right == null || left.position < right.position -> rankBetween(left.orderRank(), null, noteId)
        else -> rankBetween(left.orderRank(), right.orderRank(), noteId)
    } ?: return this
    return putPlacement(BoardPlacement(
        noteId = noteId,
        columnId = columnId,
        position = integer ?: (left ?: requireNotNull(right)).position,
        revision = revision,
        queueRank = order
    ))
}

private fun freePosition(left: Long?, right: Long?): Long? = when {
    left == null && right == null -> 0L
    left == null -> right!!.takeIf { it > Long.MIN_VALUE }
        ?.let { maxOf(Long.MIN_VALUE + POSITION_STEP, it) - POSITION_STEP }
    right == null -> left.takeIf { it < Long.MAX_VALUE }
        ?.let { minOf(Long.MAX_VALUE - POSITION_STEP, it) + POSITION_STEP }
    right > Long.MIN_VALUE && left < right - 1 -> (left and right) + ((left xor right) shr 1)
    else -> null
}

/** The suffix makes independently inserted notes at one position sort in a stable order. */
private fun rankBetween(lower: String?, upper: String?, noteId: String): String? {
    if (upper != null && lower.orEmpty() >= upper) return null
    val suffix = noteId.replace("-", "") + "1"
    val maxPrefix = MAX_QUEUE_RANK_LENGTH - suffix.length
    var upperBound = upper
    val prefix = StringBuilder()
    for (index in 0 until maxPrefix) {
        val low = lower?.getOrNull(index)?.let { DIGITS.indexOf(it) } ?: 0
        val high = upperBound?.let { it.getOrNull(index)?.let { digit -> DIGITS.indexOf(digit) } ?: 0 } ?: DIGITS.length
        if (high - low > 1) {
            return prefix.append(DIGITS[low + (high - low) / 2]).append(suffix).toString()
        }
        prefix.append(DIGITS[low])
        if (low < high) upperBound = null
    }
    return null
}
