package com.motogeek.telemetry.launcher

import com.motogeek.telemetry.launcher.ui.VStromStartupTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VStromStartupTimelineTest {
    @Test
    fun startIsDarkAndNotFinished() {
        val f = VStromStartupTimeline.evaluate(0L)
        assertEquals(0f, f.heroAlpha, 0.001f)
        assertEquals(0f, f.sweepProgress, 0.001f)
        assertEquals(0, f.checkStage)
        assertEquals(1f, f.exitAlpha, 0.001f)
        assertFalse(f.finished)
    }

    @Test
    fun heroFullyVisibleAt450() {
        assertEquals(1f, VStromStartupTimeline.evaluate(450L).heroAlpha, 0.001f)
    }

    @Test
    fun checkStagesAdvance() {
        assertEquals(1, VStromStartupTimeline.evaluate(800L).checkStage)
        assertEquals(2, VStromStartupTimeline.evaluate(1300L).checkStage)
        assertEquals(3, VStromStartupTimeline.evaluate(1800L).checkStage)
    }

    @Test
    fun sweepCompletesByAt1500() {
        assertEquals(1f, VStromStartupTimeline.evaluate(1800L).sweepProgress, 0.001f)
    }

    @Test
    fun fadesOutAndFinishes() {
        val mid = VStromStartupTimeline.evaluate(2550L)
        assertTrue(mid.exitAlpha in 0.01f..0.99f)
        assertFalse(mid.finished)
        val end = VStromStartupTimeline.evaluate(2800L)
        assertEquals(0f, end.exitAlpha, 0.001f)
        assertTrue(end.finished)
    }
}
