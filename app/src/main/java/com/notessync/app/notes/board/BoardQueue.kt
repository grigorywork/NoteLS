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

/** Rank a batch at the tail with the same spacing and overflow rules as a single queue move. */
internal fun ObjectBoard.appendQueuePlacements(
    noteIds: List<String>,
    columnId: String,
    revision: BoardRevision
): List<BoardPlacement>? {
    var tail = placements.values.asSequence().filter { !it.deleted && it.columnId == columnId }
        .maxWithOrNull(queuePlacementOrder)
    val appended = ArrayList<BoardPlacement>(noteIds.size)
    for (id in noteIds) {
        val previous = tail
        val position = freePosition(previous?.position, null) ?: requireNotNull(previous).position
        val placement = BoardPlacement(id, columnId, position, revision)
            .between(previous, null, previous = null, newCardFromLeft = false) ?: return null
        appended += placement
        tail = placement
    }
    return appended
}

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
    val previous = old?.takeIf { it.columnId == columnId && !it.deleted }
    val position = freePosition(left?.position, right?.position) ?: (left ?: requireNotNull(right)).position
    val candidate = BoardPlacement(noteId, columnId, position, revision)
    val fromLeft = target is QueueTarget.Before
    val placement = candidate.between(left, right, previous, fromLeft)
        ?: right?.takeIf { it.position != position }?.let {
            // Adjacent positions can still have room at the beginning of the right one.
            candidate.copy(position = it.position).between(left, it, previous, fromLeft)
        }
        ?: error("No ordering rank available for the selected queue position")
    return putPlacement(placement)
}

private fun BoardPlacement.between(
    left: BoardPlacement?,
    right: BoardPlacement?,
    previous: BoardPlacement?,
    newCardFromLeft: Boolean
): BoardPlacement? {
    val lower = left?.takeIf { it.position == position }
    val upper = right?.takeIf { it.position == position }
    val lowerRank = lower?.orderRank()
    val upperRank = upper?.orderRank()
    val fromLeft = if (previous == null) newCardFromLeft
        else lower != null && queuePlacementOrder.compare(previous, lower) < 0
    val rank = rankBetween(lowerRank, upperRank, noteId, fromLeft)
    if (rank != null) return copy(queueRank = rank)

    // The existing note ID tie-break can still fit a card when both rank bounds are tight.
    for (tiedRank in listOfNotNull(lowerRank, upperRank)) {
        val tied = copy(queueRank = tiedRank)
        if ((lower == null || queuePlacementOrder.compare(lower, tied) < 0) &&
            (upper == null || queuePlacementOrder.compare(tied, upper) < 0)) return tied
    }
    return null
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

/** Normally use an ID suffix so independently inserted notes have distinct ranks. */
private fun rankBetween(lower: String?, upper: String?, noteId: String, fromLeft: Boolean): String? {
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
    // Use the nearest rank on the side the card came from, leaving room for repeated moves.
    return when {
        lower != null && (fromLeft || upper == null) -> rankAfter(lower)?.takeIf { upper == null || it < upper }
        upper != null -> rankBefore(upper)?.takeIf { it > lower.orEmpty() }
        else -> null
    }
}

private fun rankBefore(upper: String): String? {
    val prefix = upper.dropLast(1)
    val previous = DIGITS[DIGITS.indexOf(upper.last()) - 1]
    val remaining = MAX_QUEUE_RANK_LENGTH - upper.length
    return when {
        remaining > 0 -> prefix + previous + "z".repeat(remaining)
        previous != '0' -> prefix + previous
        else -> prefix.trimEnd('0').takeIf { it.isNotEmpty() }
    }
}

private fun rankAfter(lower: String): String? {
    if (lower.length < MAX_QUEUE_RANK_LENGTH) return lower + "0".repeat(MAX_QUEUE_RANK_LENGTH - lower.length - 1) + '1'
    val index = lower.indexOfLast { it != DIGITS.last() }
    if (index < 0) return null
    return lower.take(index) + DIGITS[DIGITS.indexOf(lower[index]) + 1]
}
