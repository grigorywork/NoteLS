package com.notessync.app.notes.board

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BoardReplicaAuditTest {
    private val colors = listOf("", "slate", "blue", "violet", "pink", "mint", "amber")
    private val noteIds = List(48) { identity(it + 1_000) }
    private val columns = List(7) { identity(it + 100) }

    @Test fun boardMergesOfTaskMovesColumnTombstonesAndColorsConverge() {
        val firstReplica = identity(1)
        val base = columns.fold(ObjectBoard()) { board, id ->
            board.putColumn(BoardColumn(id, "Site column ${columns.indexOf(id)}", columns.indexOf(id).toLong(),
                board.nextRevision(firstReplica)))
        }
        repeat(96) { seed ->
            val replicas = List(3) { address -> editsOnReplica(base, identity(address + 2), Random(seed * 19 + address)) }
            val (one, two, three) = replicas
            val merged = one.merge(two).merge(three)
            assertTrue("seed=$seed", merged.isValid())
            assertEquals("associativity seed=$seed", merged, one.merge(two.merge(three)))
            assertEquals("order seed=$seed", merged, three.merge(two).merge(one))
            assertEquals("idempotence seed=$seed", merged, merged.merge(merged))
            val wire = BoardPayloads.encode(merged)
            assertEquals("payload order seed=$seed", wire, BoardPayloads.encode(two.merge(three).merge(one)))
            assertEquals("decode seed=$seed", BoardPayload.Editable(merged), BoardPayloads.decode(wire))
            val deleted = replicas.flatMap { it.columns.values }.filter { it.deleted }.map { it.id }.toSet()
            assertFalse(merged.visibleColumns().any { it.id in deleted })
            val membership = noteIds.filterIndexed { index, _ -> index % 4 != 0 }
            val grouped = (listOf(null) + merged.visibleColumns().map(BoardColumn::id)).flatMap {
                merged.orderedNoteIds(membership, it)
            }
            assertEquals(membership.size, grouped.size)
            assertEquals(membership.toSet(), grouped.toSet())
        }
    }

    private fun editsOnReplica(from: ObjectBoard, replica: String, sample: Random): ObjectBoard {
        var board = from
        repeat(180) {
            val revision = board.nextRevision(replica)
            val current = board.visibleColumns().randomOrNull(sample)
            board = when (sample.nextInt(7)) {
                0 -> current?.let { board.putColumn(it.copy(color = colors.random(sample), revision = revision)) } ?: board
                1 -> current?.let { board.putColumn(it.copy(name = "Column-${sample.nextInt(100)}", revision = revision)) } ?: board
                2 -> current?.let { board.putColumn(it.copy(position = sample.nextLong(-10, 10), revision = revision)) } ?: board
                3 -> if (sample.nextInt(10) == 0 && current != null) board.putColumn(current.copy(deleted = true, revision = revision))
                    else board.placeAtEnd(noteIds.random(sample), current?.id, revision)
                4 -> board.placeAtEnd(noteIds.random(sample), null, revision)
                else -> board.placeAtEnd(noteIds.random(sample), current?.id, revision)
            }
        }
        return board
    }

    private fun identity(id: Int) = "00000000-0000-0000-0000-${id.toString().padStart(12, '0')}"
}
