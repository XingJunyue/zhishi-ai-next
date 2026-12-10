package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test

class GemStyleTest {
    private val M = GemSpec.Mode.values()

    @Test fun darkGlowIsSofterAndActiveIsBrighter() {
        for (m in M) assertTrue(GemSpec.glowAlpha(true, m) < GemSpec.glowAlpha(false, m))
        for (d in listOf(true, false)) {
            assertTrue(GemSpec.glowAlpha(d, GemSpec.Mode.IDLE) < GemSpec.glowAlpha(d, GemSpec.Mode.THINK))
            assertTrue(GemSpec.glowAlpha(d, GemSpec.Mode.THINK) <= GemSpec.glowAlpha(d, GemSpec.Mode.LISTEN))
            for (m in M) assertTrue(GemSpec.glowAlpha(d, m) in 0f..0.7f)
        }
    }

    @Test fun listeningStartsFourColourThenSettlesToBlue() {
        val start = GemSpec.hintWeight(GemSpec.Mode.LISTEN, 0f)
        val end = GemSpec.hintWeight(GemSpec.Mode.LISTEN, 1f)
        assertEquals(1f, start, 1e-6f)
        assertTrue(end < 0.25f)
        assertTrue(GemSpec.hintWeight(GemSpec.Mode.IDLE, 0f) < 0.2f)
    }

    @Test fun breathNeverGoesDark() {
        for (m in M) {
            assertTrue(GemSpec.breath(0f, m) >= 0.7f)
            assertEquals(1f, GemSpec.breath(1f, m), 1e-6f)
        }
        assertEquals(2500, GemSpec.BREATH_MS)
    }

    @Test fun micLevelFromRms() {
        assertEquals(0f, GemSpec.levelOf(0f), 0f)
        assertEquals(0f, GemSpec.levelOf(0.001f), 1e-6f)    // -60 dB = 静音
        assertEquals(1f, GemSpec.levelOf(0.5f), 1e-6f)      // -6 dB = 满
        val mid = GemSpec.levelOf(0.03f)
        assertTrue(mid > 0.2f && mid < 0.8f)
        val tone = FloatArray(1600) { if (it % 2 == 0) 0.1f else -0.1f }
        assertEquals(0.1f, GemSpec.rms(tone), 1e-5f)
        assertEquals(0f, GemSpec.rms(FloatArray(0)), 0f)
        assertTrue(GemSpec.scaleFor(1f) > GemSpec.scaleFor(0f))
        assertEquals(1f, GemSpec.scaleFor(-3f), 0f)
    }

    @Test fun levelRisesFastFallsSlow() {
        val up = GemSpec.smooth(0f, 1f); val down = GemSpec.smooth(1f, 0f)
        assertTrue(up > 0.5f); assertTrue(down > 0.75f)
    }

    @Test fun shimmerSweepsLeftToRightThenPauses() {
        assertEquals(0f, GemSpec.sweepHead(0f)!!, 1e-6f)
        var prev = -1f
        val sweepEnd = GemSpec.SWEEP_MS.toFloat() / (GemSpec.SWEEP_MS + GemSpec.PAUSE_MS)
        var t = 0f
        while (t <= sweepEnd) { val h = GemSpec.sweepHead(t)!!; assertTrue(h >= prev); prev = h; t += 0.01f }
        assertEquals(1f + GemSpec.TAIL, GemSpec.sweepHead(sweepEnd)!!, 1e-4f)
        assertNull(GemSpec.sweepHead(0.95f))
    }

    @Test fun reduceMotionAndBlurGates() {
        assertTrue(GemSpec.reduced(0f)); assertFalse(GemSpec.reduced(1f)); assertFalse(GemSpec.reduced(0.5f))
        assertFalse(GemSpec.animate(true)); assertTrue(GemSpec.animate(false))
        assertFalse(GemSpec.canBlur(30)); assertTrue(GemSpec.canBlur(31))
    }

    @Test fun blueIsThePrimaryNoPurplePink() {
        val all = listOf(GemSpec.BLUE, GemSpec.BLUE_LIGHT, GemSpec.CYAN, GemSpec.RED, GemSpec.RED_LIGHT, GemSpec.YELLOW, GemSpec.YELLOW_LIGHT, GemSpec.GREEN, GemSpec.GREEN_LIGHT)
        assertFalse(all.contains(0xFF9B72CBL)); assertFalse(all.contains(0xFFD96570L))
        assertEquals(0xFF4285F4L, GemSpec.BLUE)
    }
}
