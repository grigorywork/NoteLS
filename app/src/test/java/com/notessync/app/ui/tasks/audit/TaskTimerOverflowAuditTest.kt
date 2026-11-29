package com.notessync.app.ui.tasks.audit

import com.notessync.app.data.local.entity.NoteEntity
import com.notessync.app.ui.tasks.TaskCompletion
import com.notessync.app.ui.tasks.TaskTimer
import java.math.BigInteger
import org.junit.Assert.*
import org.junit.Test

/** Imported/boundary metadata, not physical multi-million-year timing. */
class TaskTimerOverflowAuditTest {
    private fun clamp(value:BigInteger)=value.max(BigInteger.ZERO).min(BigInteger.valueOf(Long.MAX_VALUE)).longValueExact()
    @Test fun `primary stopwatch agrees with exact saturated elapsed arithmetic at Long boundaries`() {
        for((stored,start,now) in listOf(Triple(Long.MAX_VALUE,1L,2L),Triple(10L,Long.MIN_VALUE,Long.MAX_VALUE))) {
            val delta=(BigInteger.valueOf(now)-BigInteger.valueOf(start)).max(BigInteger.ZERO)
            val expected=clamp(BigInteger.valueOf(stored.coerceAtLeast(0))+delta)
            assertEquals("Elapsed duration must not wrap to zero",expected,TaskTimer.elapsedAt(stored,start,now))
        }
    }
    @Test fun `expired or future countdown endpoints are classified before overflow-prone subtraction`() {
        assertEquals("A past endpoint stays expired",0L,TaskTimer.countdownRemaining(100,Long.MIN_VALUE,1))
        assertEquals("A mathematically distant future endpoint saturates",Long.MAX_VALUE,TaskTimer.countdownRemaining(100,Long.MAX_VALUE,Long.MIN_VALUE))
    }
    @Test fun `task completion keeps saturated stored elapsed instead of replacing it with zero`() {
        val before=NoteEntity(title="Audit task",content="Unchanged body",notebookId=42,isTask=true,
            taskElapsedMillis=Long.MAX_VALUE,taskTimerStartedAt=1,createdAt=7,updatedAt=8)
        val after=TaskCompletion.toggle(before,2)
        assertTrue(after.isCompleted);assertNull(after.taskTimerStartedAt)
        assertEquals(before.syncId,after.syncId);assertEquals(before.notebookId,after.notebookId)
        assertEquals(before.content,after.content);assertEquals(before.createdAt,after.createdAt)
        assertEquals("Completion must not discard the accrued stopwatch",Long.MAX_VALUE,after.taskElapsedMillis)
    }
    @Test fun `starting a positive countdown cannot wrap its future endpoint into the past`() {
        assertEquals(Long.MAX_VALUE, TaskTimer.countdownStart(100, Long.MAX_VALUE - 1))
        assertEquals(-50L, TaskTimer.countdownStart(50, -100))
        assertNull(TaskTimer.countdownStart(0, Long.MAX_VALUE))
    }
    @Test fun `ordinary elapsed countdown and completion retain current behavior`() {
        assertEquals(5100L,TaskTimer.elapsedAt(5000,100,200))
        assertEquals(0L,TaskTimer.elapsedAt(-1,null,200))
        assertEquals(10L,TaskTimer.countdownRemaining(100,50,40))
        assertEquals(0L,TaskTimer.countdownRemaining(100,30,40))
        val before=NoteEntity(content="Control",notebookId=42,isTask=true,taskElapsedMillis=5000,taskTimerStartedAt=100)
        val after=TaskCompletion.toggle(before,200)
        assertEquals(5100L,after.taskElapsedMillis);assertEquals(before.content,after.content);assertEquals(before.notebookId,after.notebookId)
    }
}
