package com.notessync.app.notes.drawing

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable
data class InkPoint(val x: Int, val y: Int)

@Serializable
data class InkStroke(val id: String, val points: List<InkPoint>, val color: Long = 0xff202124L, val width: Int = 60)

/** Both dimensions share a fixed coordinate scale, so enlarging the paper does not resize ink. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class InkDocument(
    val version: Int = 1,
    val height: Int = 7_500,
    val strokes: List<InkStroke> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val width: Int = Drawings.WIDTH
) {
    val minimumHeight: Int get() = minimumExtent(Drawings.MIN_HEIGHT) { it.y }
    val minimumWidth: Int get() = minimumExtent(Drawings.WIDTH) { it.x }

    private fun minimumExtent(base: Int, coordinate: (InkPoint) -> Int): Int {
        val maximum = strokes.maxOfOrNull { it.points.maxOfOrNull(coordinate) ?: 0 } ?: 0
        val step = Drawings.SIZE_STEP
        return maxOf(base, (maximum + step - 1) / step * step)
    }
}

data class DrawingState(val document: InkDocument? = null, val unsupported: String = "") {
    init { require(document == null || unsupported.isEmpty()) }
    val present: Boolean get() = document != null || unsupported.isNotEmpty()
    val estimatedBytes: Long get() = 128L + 2L * unsupported.length + (document?.strokes?.sumOf {
        160L + 2L * it.id.length + 32L * it.points.size
    } ?: 0L)
}

enum class DrawingProblem { INVALID, LIMIT, CONFLICT }
class DrawingException(val problem: DrawingProblem) : IllegalArgumentException("Drawing: $problem")

object Drawings {
    const val WIDTH = 10_000
    const val MAX_WIDTH = 25_000
    const val SIZE_STEP = 2_500
    const val MIN_HEIGHT = 5_000
    const val MAX_HEIGHT = 25_000
    const val MAX_STROKES = 256
    const val MAX_STROKE_POINTS = 2_048
    const val MAX_POINTS = 8_000
    const val MAX_BYTES = 256 * 1024
    const val MAX_LIBRARY_BYTES = 16L * 1024 * 1024
    const val MAX_DRAWINGS = 10_000
    private val identity = Regex("[A-Za-z0-9_-]{1,80}")
    private val strokeKeys = setOf("id", "points", "color", "width")
    private val pointKeys = setOf("x", "y")
    private val json = Json { encodeDefaults = true }
    private val compatible = Json { ignoreUnknownKeys = true }
    private fun check(value: Boolean, problem: DrawingProblem = DrawingProblem.INVALID) {
        if (!value) throw DrawingException(problem)
    }

    fun checked(value: InkDocument): InkDocument {
        check(value.height in MIN_HEIGHT..MAX_HEIGHT)
        check(value.width in WIDTH..MAX_WIDTH && value.version == if (value.width == WIDTH) 1 else 2)
        check(value.strokes.size <= MAX_STROKES && value.strokes.sumOf { it.points.size.toLong() } <= MAX_POINTS,
            DrawingProblem.LIMIT)
        check(value.strokes.map { it.id }.toSet().size == value.strokes.size)
        for (stroke in value.strokes) {
            check(identity.matches(stroke.id) && stroke.width in 10..300 && stroke.color in 0xff000000L..0xffffffffL)
            check(stroke.points.isNotEmpty())
            check(stroke.points.size <= MAX_STROKE_POINTS, DrawingProblem.LIMIT)
            check(stroke.points.all { it.x in 0..value.width && it.y in 0..value.height })
        }
        return value
    }

    private fun bounded(raw: String) {
        check(raw.length <= MAX_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES, DrawingProblem.LIMIT)
        var depth = 0; var quoted = false; var escaped = false
        for (c in raw) {
            if (quoted) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{', '[' -> { depth++; check(depth <= 12, DrawingProblem.LIMIT) }
                '}', ']' -> { depth--; check(depth >= 0) }
            }
        }
        check(!quoted && depth == 0)
    }

    /** Future bounded payloads remain read-only and byte-exact; they are never silently rewritten. */
    fun decode(raw: String): DrawingState {
        if (raw.isEmpty()) return DrawingState()
        bounded(raw)
        try {
            val root = json.parseToJsonElement(raw) as? JsonObject ?: throw DrawingException(DrawingProblem.INVALID)
            val version = root["version"]?.jsonPrimitive?.intOrNull ?: if ("version" !in root) 1 else 0
            check(version > 0)
            if (version > 2 || (version == 2 && "width" !in root)) return DrawingState(unsupported = raw)
            val knownKeys = if (version == 2) setOf("version", "height", "strokes", "width")
                else setOf("version", "height", "strokes")
            var extended = root.keys.any { it !in knownKeys }
            val rows = root["strokes"] as? JsonArray
            if (rows != null) check(rows.size <= MAX_STROKES, DrawingProblem.LIMIT)
            var pointCount = 0L
            if (rows != null) for (row in rows) {
                val stroke = row as? JsonObject ?: throw DrawingException(DrawingProblem.INVALID)
                if (stroke.keys.any { it !in strokeKeys }) extended = true
                val points = stroke["points"] as? JsonArray
                if (points != null) {
                    pointCount += points.size
                    check(points.size <= MAX_STROKE_POINTS && pointCount <= MAX_POINTS, DrawingProblem.LIMIT)
                }
                if (points != null && points.any { point -> (point as? JsonObject)?.keys?.any { it !in pointKeys } == true })
                    extended = true
            }
            val documentData = if (version == 1 && "width" in root) JsonObject(root - "width") else root
            val document = checked(compatible.decodeFromJsonElement<InkDocument>(documentData))
            return if (extended) DrawingState(unsupported = raw) else DrawingState(document)
        } catch (error: DrawingException) { throw error }
        catch (_: Exception) { throw DrawingException(DrawingProblem.INVALID) }
    }

    fun encode(state: DrawingState): String {
        if (state.unsupported.isNotEmpty()) { decode(state.unsupported); return state.unsupported }
        val document = state.document ?: return ""
        return json.encodeToString(checked(document)).also(::bounded)
    }

    /** Same parent identity only. Preserve unrelated peer additions; never revive an external removal. */
    fun merge(local: DrawingState, baseline: DrawingState, fresh: DrawingState): DrawingState {
        if (local == baseline) return fresh
        if (fresh == baseline || fresh == local) return local
        if (!fresh.present) return fresh
        check(local.document != null && fresh.document != null && baseline.unsupported.isEmpty(), DrawingProblem.CONFLICT)
        val before = baseline.document ?: InkDocument()
        val next = local.document!!; val current = fresh.document!!
        val old = before.strokes.associateBy { it.id }; val remote = current.strokes.associateBy { it.id }
        val rows = next.strokes.mapNotNull { row ->
            if (row.id in old && row.id !in remote) null
            else if (row == old[row.id]) remote[row.id] ?: row else row
        } +
            current.strokes.filter { it.id !in old && next.strokes.none { localRow -> localRow.id == it.id } }
        val height = if (next.height == before.height) current.height else next.height
        val required = rows.maxOfOrNull { it.points.maxOfOrNull { p -> p.y } ?: 0 } ?: 0
        val width = if (next.width == before.width) current.width else next.width
        val requiredWidth = rows.maxOfOrNull { it.points.maxOfOrNull { p -> p.x } ?: 0 } ?: 0
        val mergedWidth = maxOf(width, requiredWidth)
        return DrawingState(checked(next.copy(
            version = if (mergedWidth == WIDTH) 1 else 2,
            height = maxOf(height, required), width = mergedWidth, strokes = rows
        )))
    }
}
