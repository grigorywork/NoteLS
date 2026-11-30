package com.notessync.app.notes.board

import com.notessync.app.data.json.JsonDepth
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull

internal sealed interface BoardPayload {
    data class Editable(val board: ObjectBoard) : BoardPayload
    data class Unsupported(val version: Int, val raw: String) : BoardPayload
}

internal object BoardPayloads {
    const val MAX_BYTES = 256 * 1024
    private const val VERSION = 1
    private val json = Json { encodeDefaults = true }

    @Serializable
    private data class Document(val version: Int, val board: ObjectBoard)

    fun decode(raw: String): BoardPayload {
        require(raw.length <= MAX_BYTES && raw.encodeToByteArray().size <= MAX_BYTES)
        val root = json.parseToJsonElement(JsonDepth.bounded(raw)) as? JsonObject
            ?: throw IllegalArgumentException("Invalid board document")
        val version = (root["version"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: throw IllegalArgumentException("Invalid board version")
        require(version >= VERSION)
        if (version > VERSION) return BoardPayload.Unsupported(version, raw)
        val board = json.decodeFromJsonElement<Document>(root).board
        require(board.isValid())
        return BoardPayload.Editable(board)
    }

    fun encode(board: ObjectBoard): String {
        require(board.isValid())
        val ordered = board.copy(
            columns = board.columns.entries.sortedBy { it.key }.associate { it.key to it.value },
            placements = board.placements.entries.sortedBy { it.key }.associate { it.key to it.value }
        )
        return json.encodeToString(Document.serializer(), Document(VERSION, ordered)).also {
            require(it.length <= MAX_BYTES && it.encodeToByteArray().size <= MAX_BYTES)
        }
    }

    fun merge(local: String, incoming: String): String {
        val first = decode(local)
        val second = decode(incoming)
        return when {
            first is BoardPayload.Editable && second is BoardPayload.Editable -> encode(first.board.merge(second.board))
            first is BoardPayload.Unsupported && second is BoardPayload.Unsupported ->
                if (first.version == second.version) maxOf(first.raw, second.raw)
                else if (first.version > second.version) first.raw else second.raw
            first is BoardPayload.Unsupported -> first.raw
            else -> incoming
        }
    }
}
