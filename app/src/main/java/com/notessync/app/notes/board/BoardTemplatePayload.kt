package com.notessync.app.notes.board

import com.notessync.app.data.json.JsonDepth
import kotlinx.serialization.json.Json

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
