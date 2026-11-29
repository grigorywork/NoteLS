package com.notessync.app.ui.analytics.audit

import com.notessync.app.ui.analytics.AnalyticsMath
import com.notessync.app.ui.analytics.TaskStatPoint
import java.math.BigInteger
import org.junit.Assert.*
import org.junit.Test

/** Independent integer reference; no clock duration or physical performance claim. */
class AnalyticsOverflowAuditTest {
    private fun points(vararg elapsed:Long)=elapsed.mapIndexed { index,value ->
        TaskStatPoint(index.toLong(),"Audit task $index",1_700_000_000_000L,value,"violet",null)
    }
    @Test fun `representable mean stays exact when the intermediate elapsed total exceeds Long`() {
        for(values in listOf(longArrayOf(Long.MAX_VALUE,Long.MAX_VALUE),longArrayOf(Long.MAX_VALUE,1L),
            longArrayOf(Long.MAX_VALUE,Long.MAX_VALUE,1L))) {
            val expected=values.fold(BigInteger.ZERO){sum,value->sum+BigInteger.valueOf(value)}
                .divide(BigInteger.valueOf(values.size.toLong())).longValueExact()
            assertEquals("Representable mean must not inherit an overflowing sum",expected,AnalyticsMath.averageElapsed(points(*values)))
        }
    }
    @Test fun `nonnegative accumulated elapsed total saturates instead of wrapping below a single member`() {
        val values=points(Long.MAX_VALUE,1L)
        val total=AnalyticsMath.totalElapsed(values)
        assertTrue("Total of nonnegative durations cannot be negative",total>=0)
        assertEquals("Long-valued totals use the existing saturated timer ceiling",Long.MAX_VALUE,total)
    }
    @Test fun `ordinary elapsed totals means and tracked bounds retain their current meaning`() {
        val values=points(1000,3000,0,-100)
        assertEquals(4000L,AnalyticsMath.totalElapsed(values))
        assertEquals(2000L,AnalyticsMath.averageElapsed(values))
        assertEquals(1000L,AnalyticsMath.fastest(values)!!.elapsedMillis)
        assertEquals(3000L,AnalyticsMath.slowest(values)!!.elapsedMillis)
    }
}
