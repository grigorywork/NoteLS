package com.notessync.desktop

import com.notessync.app.sync.core.SyncAcknowledgements
import com.notessync.app.sync.core.SyncVersion
import com.notessync.app.sync.protocol.NoteDto
import com.sun.management.OperatingSystemMXBean
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Test
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.sql.DriverManager
import java.util.HexFormat
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Diagnostic only. Times the production acknowledgement against disposable libraries. */
class DesktopDirtyAckBenchmark {
    private enum class Variant { baseline, treatment }
    private enum class Column { payload, dirty }
    private data class Timing(val wallNs: Long, val processCpuNs: Long)

    @Test fun markAcknowledgedOnLongNotes() = runBlocking {
        val source = requireNotNull(System.getProperty("notels.bench.source"))
        require(source.matches(Regex("[0-9a-f]{40}")))
        val variant = Variant.valueOf(requireNotNull(System.getProperty("notels.bench.variant")))
        val noteCount = integer("notes", 10_700, 1..10_700)
        val bodyChars = integer("body.chars", 24_000, 1_024..50_000)
        require(noteCount.toLong() * bodyChars <= 270_000_000L) { "Long-note fixture exceeds its allocation budget" }
        val sizes = System.getProperty("notels.bench.ack.sizes")?.split(',')?.map(String::toInt)
            ?: listOf(1, 64, 1_000, noteCount).filter { it <= noteCount }.distinct()
        require(sizes.isNotEmpty() && sizes.size <= 8 && sizes.distinct().size == sizes.size && sizes.all { it in 1..noteCount })
        val observers = Column.entries.filter { System.getProperty("notels.bench.observe.${it.name}", "false").toBooleanStrict() }
        val timing = observers.isEmpty()
        val repeats = integer("repeats", if (timing) 3 else 1, 1..9)
        val warmups = integer("warmups", if (timing) 1 else 0, 0..3)
        val cpu = if (timing) requireNotNull(ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)
            .also { check(it.processCpuTime >= 0) { "Expected the JVM process CPU counter" } } else null
        val report = Path.of(requireNotNull(System.getProperty("notels.bench.report"))).toAbsolutePath()
        Files.createDirectories(report.parent)
        val os = System.getProperty("os.name")
        Files.newBufferedWriter(report, CREATE_NEW, WRITE).use { log ->
            log.appendLine("source\tvariant\tos\tmode\tobservers\tlong_notes\tbody_chars\tvalid_ack_count\ttrial\t" +
                "wall_ns\tprocess_cpu_ns\tpayload_updates\tdirty_updates\tpayload_sha256\tdirty_remaining\tstale_kept")
            log.flush()
            val root = Files.createTempDirectory("notels-ack-benchmark-")
            try {
                val baseline = root.resolve("fixture")
                val payloadSha = seed(baseline, noteCount, bodyChars)
                for (count in sizes) for (trial in (1 - warmups)..repeats) {
                    val case = Files.createTempDirectory(root, "case-")
                    try {
                        Files.copy(database(baseline), database(case))
                        if (observers.isNotEmpty()) installObservers(case, observers)
                        val (stats, counts) = exercise(case, noteCount, count, payloadSha, observers, cpu)
                        val expectedPayloadUpdates = if (variant == Variant.baseline) count else 0
                        assertEquals(expectedPayloadUpdates.takeIf { Column.payload in observers }, counts[Column.payload])
                        assertEquals(count.takeIf { Column.dirty in observers }, counts[Column.dirty])
                        if (trial > 0) {
                            log.appendLine(listOf(source, variant, os, if (timing) "timing" else "observer", observers.joinToString(","),
                                noteCount, bodyChars, count, trial, stats?.wallNs ?: "", stats?.processCpuNs ?: "",
                                counts[Column.payload] ?: "", counts[Column.dirty] ?: "", payloadSha, noteCount - count + 1, true)
                                .joinToString("\t"))
                            log.flush()
                        }
                    } finally {
                        check(case.toFile().deleteRecursively()) { "Cannot clear disposable acknowledgement fixture" }
                    }
                }
            } finally {
                check(root.toFile().deleteRecursively()) { "Cannot clear disposable benchmark directory" }
            }
        }
    }

    private fun seed(library: Path, notes: Int, bodyChars: Int): String {
        DesktopStore(library).use { check(it.current.notes.isEmpty()) }
        val bodyPrefix = "Long synthetic document. Route the invoice, retain the edit, and check the attachment. "
        val body = bodyPrefix.repeat(bodyChars / bodyPrefix.length + 1).take(bodyChars - 12)
        val digest = MessageDigest.getInstance("SHA-256")
        connect(library).use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("INSERT INTO library_rows(kind,id,payload,dirty) VALUES (1,?,?,1)").use { insert ->
                var pending = 0
                for (index in 1..(notes + 1)) {
                    val canary = index > notes
                    val id = if (canary) STALE_ID else noteId(index)
                    val note = NoteDto(id, if (canary) STALE_TITLE else "Synthetic note $index",
                        if (canary) "A persisted newer edit." else body + index.toString().padStart(12, '0'),
                        false, false, EPOCH, if (canary) STALE_VERSION else EPOCH + index)
                    val payload = JSON.encodeToString(NoteDto.serializer(), note)
                    digestRow(digest, id, payload)
                    insert.setString(1, id)
                    insert.setString(2, payload)
                    insert.addBatch()
                    pending++
                    if (pending == INSERT_BATCH || canary) {
                        assertEquals(pending, insert.executeBatch().size)
                        insert.clearBatch()
                        pending = 0
                    }
                }
            }
            connection.commit()
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private suspend fun exercise(library: Path, notes: Int, count: Int, payloadSha: String, observers: List<Column>,
        cpu: OperatingSystemMXBean?): Pair<Timing?, Map<Column, Int>> {
        val versions = SyncAcknowledgements(notes = (1..count).map { SyncVersion(noteId(it), EPOCH + it) } +
            SyncVersion(STALE_ID, STALE_VERSION - 1))
        val expectedDirty = ((count + 1)..notes).mapTo(hashSetOf(), ::noteId).apply { add(STALE_ID) }
        val timing = DesktopStore(library).use { store ->
            val before = store.current.notes
            assertEquals(notes + 1, before.size)
            assertEquals(before.keys, store.current.dirtyNotes)
            val sync = DesktopSyncSource(store)
            val measurement = if (cpu != null) {
                val cpuStart = cpu.processCpuTime
                val wallStart = System.nanoTime()
                sync.markAcknowledged(versions)
                val wallEnd = System.nanoTime()
                val cpuEnd = cpu.processCpuTime
                check(wallEnd > wallStart && cpuStart >= 0 && cpuEnd >= cpuStart)
                Timing(wallEnd - wallStart, cpuEnd - cpuStart)
            } else {
                sync.markAcknowledged(versions)
                null
            }
            check(before === store.current.notes) { "Flag-only acknowledgement replaced the notes map" }
            assertEquals(expectedDirty, store.current.dirtyNotes)
            measurement
        }
        DesktopStore(library).use { store ->
            assertEquals(notes + 1, store.current.notes.size)
            assertEquals(expectedDirty, store.current.dirtyNotes)
            assertEquals(STALE_TITLE, store.current.notes.getValue(STALE_ID).title)
            assertEquals(STALE_VERSION, store.current.notes.getValue(STALE_ID).updatedAt)
        }
        return timing to inspectDatabase(library, notes, payloadSha, expectedDirty, observers)
    }

    private fun installObservers(library: Path, observers: List<Column>) {
        connect(library).use { connection ->
            connection.createStatement().use { query ->
                query.execute("CREATE TABLE bench_ack_observer (field TEXT PRIMARY KEY, updates INTEGER NOT NULL)")
                for (column in observers) {
                    val field = column.name
                    query.executeUpdate("INSERT INTO bench_ack_observer (field,updates) VALUES ('$field',0)")
                    query.execute("""CREATE TRIGGER bench_ack_$field AFTER UPDATE OF $field ON library_rows
                        WHEN NEW.kind=1 BEGIN UPDATE bench_ack_observer SET updates=updates+1 WHERE field='$field'; END""")
                }
            }
        }
    }

    private fun inspectDatabase(library: Path, notes: Int, payloadSha: String, dirty: Set<String>,
        observers: List<Column>): Map<Column, Int> = connect(library).use { connection ->
        connection.createStatement().use { query ->
            val digest = MessageDigest.getInstance("SHA-256")
            var visited = 0
            query.executeQuery("SELECT id,payload,dirty FROM library_rows WHERE kind=1 ORDER BY id").use { rows ->
                while (rows.next()) {
                    val id = rows.getString(1)
                    digestRow(digest, id, rows.getString(2))
                    assertEquals(if (id in dirty) 1 else 0, rows.getInt(3))
                    visited++
                }
            }
            assertEquals(notes + 1, visited)
            assertEquals(payloadSha, HexFormat.of().formatHex(digest.digest()))
            if (observers.isEmpty()) emptyMap() else buildMap {
                query.executeQuery("SELECT field,updates FROM bench_ack_observer").use { rows ->
                    while (rows.next()) put(Column.valueOf(rows.getString(1)), rows.getInt(2))
                }
                assertTrue(keys == observers.toSet())
            }
        }
    }

    private fun digestRow(digest: MessageDigest, id: String, payload: String) {
        digest.update(id.toByteArray(Charsets.US_ASCII))
        digest.update(payload.toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
    }

    private fun integer(name: String, fallback: Int, range: IntRange) =
        (System.getProperty("notels.bench.$name")?.toInt() ?: fallback).also { require(it in range) }

    private fun noteId(index: Int) = "a19e0000-0000-4000-8000-${index.toString(16).padStart(12, '0')}"
    private fun database(library: Path) = library.resolve("library.sqlite3")
    private fun connect(library: Path) = DriverManager.getConnection("jdbc:sqlite:${database(library)}")

    private companion object {
        const val INSERT_BATCH = 32
        const val EPOCH = 1_760_000_000_000L
        const val STALE_ID = "a19e0000-0000-4000-8000-ffffffffffff"
        const val STALE_VERSION = EPOCH + 100_000
        const val STALE_TITLE = "Newer canary title"
        val JSON = Json { encodeDefaults = true }
    }
}
