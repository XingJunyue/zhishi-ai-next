package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test

class GemStyleTest {
    private val W = 1200f; private val H = 2670f

    @Test fun energyCalmIdleFollowsMicBusyThinking() {
        val idle = GemSpec.energyTarget(GemSpec.Mode.IDLE, 1f)
        val quiet = GemSpec.energyTarget(GemSpec.Mode.LISTEN, 0f)
        val loud = GemSpec.energyTarget(GemSpec.Mode.LISTEN, 1f)
        val think = GemSpec.energyTarget(GemSpec.Mode.THINK, 0f)
        assertTrue(idle < quiet); assertTrue(quiet < loud); assertTrue(idle < think)
        assertEquals(1f, loud, 1e-6f)
        assertEquals(loud, GemSpec.energyTarget(GemSpec.Mode.LISTEN, 5f), 0f)
        // 起得快、落得慢，不越过目标
        val up = GemSpec.approach(0f, 1f, 1f / 60); val down = GemSpec.approach(1f, 0f, 1f / 60)
        assertTrue(up > 1f - down); assertTrue(up in 0f..1f); assertTrue(down in 0f..1f)
        assertEquals(0.5f, GemSpec.approach(0.5f, 0.5f, 0.016f), 1e-6f)
    }

    @Test fun perimeterIsClockwiseAndContinuous() {
        val r0 = 400f
        // 沿着屏幕边走一圈（顺时针），坐标单调增加，最后回到起点附近
        val walk = ArrayList<Pair<Float, Float>>()
        for (i in 0..100) walk += (r0 + (W - 2 * r0) * i / 100f) to 0f
        for (i in 0..100) walk += W to (H * i / 100f)
        for (i in 0..100) walk += (W - W * i / 100f) to H
        for (i in 0..100) walk += 0f to (H - (H - r0) * i / 100f)
        var prev = -1f
        for ((x, y) in walk.dropLast(1)) { val s = GemSpec.perimeter(x, y, W, H, r0); assertTrue("($x,$y) $s < $prev", s >= prev - 1e-5f); prev = s }
        assertEquals(0f, GemSpec.perimeter(r0, 0f, W, H, r0), 1e-5f)
        // 光带里（离边 < r0）任意相邻两点差得很小：跨角、跨对角线都没有接缝
        val total = 2 * (W + H)
        var y = 0f
        while (y < H) {
            var x = 0f
            while (x < W) {
                val inBand = minOf(x, y, W - x, H - y) < r0 * 0.6f
                if (inBand) {
                    val a = GemSpec.perimeter(x, y, W, H, r0); val b = GemSpec.perimeter(x + 3f, y + 3f, W, H, r0)
                    var d = kotlin.math.abs(a - b); if (d > 0.5f) d = 1f - d
                    assertTrue("seam at $x,$y: $d", d * total < 30f)
                }
                x += 7f
            }
            y += 7f
        }
    }

    @Test fun edgeIsWavyAndWrapsAround() {
        val e = 0.6f
        val ds = (0..400).map { GemSpec.edgeDepth(it / 400f, 3f, e) }
        assertTrue(ds.max() - ds.min() > 0.5f)                         // 不是等宽的线
        assertTrue(ds.all { it >= 0f })
        assertEquals(GemSpec.edgeDepth(0f, 3f, e), GemSpec.edgeDepth(1f, 3f, e), 1e-3f) // 绕一圈首尾相接
        assertNotEquals(GemSpec.edgeDepth(0.3f, 0f, e), GemSpec.edgeDepth(0.3f, 2f, e), 1e-3f) // 在动
        // 能量越高伸得越深（鼓包）
        assertTrue((0..400).maxOf { GemSpec.edgeDepth(it / 400f, 3f, 1f) } > (0..400).maxOf { GemSpec.edgeDepth(it / 400f, 3f, 0f) })
        assertTrue(GemSpec.falloff(0f, 10f) == 1f)
        assertTrue(GemSpec.falloff(10f, 10f) < 0.2f)
    }

    @Test fun particlesCappedAndFadeUpward() {
        assertTrue(GemSpec.PARTICLES in 150..300)
        val o = FloatArray(5)
        var low = 0f; var high = 0f; var nl = 0; var nh = 0
        val seen = HashSet<Int>()
        for (i in 0 until GemSpec.PARTICLES) {
            GemSpec.particle(i, 2.5f, 0.5f, o)
            assertTrue(o[0] in 0f..1f); assertTrue(o[2] in 0f..1f); assertTrue(o[3] > 0f)
            seen += o[4].toInt()
            if (o[1] < 0.35f) { high += o[2]; nh++ } else if (o[1] > 0.7f) { low += o[2]; nl++ }
        }
        assertTrue(nl > 0 && nh > 0)
        assertTrue(low / nl > high / nh)                 // 越往上越淡
        assertEquals(setOf(0, 1, 2, 3, 4, 5), seen)      // 蓝青为主，红黄绿都在
        // 能量越高波越大
        fun spread(e: Float): Float { var mn = 9f; var mx = -9f; for (t in 0..40) { GemSpec.particle(10, t * 0.1f, e, o); mn = minOf(mn, o[1]); mx = maxOf(mx, o[1]) }; return mx - mn }
        assertTrue(spread(1f) > spread(0f))
    }

    @Test fun alphaStaysLowBehindTextAndDarkIsSofter() {
        for (e in listOf(0f, 0.5f, 1f)) {
            assertTrue(GemSpec.particleAlpha(false, e) <= 0.6f)
            assertTrue(GemSpec.particleAlpha(true, e) < GemSpec.particleAlpha(false, e))
            assertTrue(GemSpec.edgeAlpha(true, e) < GemSpec.edgeAlpha(false, e))
        }
        assertTrue(GemSpec.edgeAlpha(false, 1f) > GemSpec.edgeAlpha(false, 0f))
    }

    @Test fun micLevelFromRms() {
        assertEquals(0f, GemSpec.levelOf(0f), 0f)
        assertEquals(0f, GemSpec.levelOf(0.001f), 1e-6f)
        assertEquals(1f, GemSpec.levelOf(0.5f), 1e-6f)
        val mid = GemSpec.levelOf(0.03f)
        assertTrue(mid > 0.2f && mid < 0.8f)
        val tone = FloatArray(1600) { if (it % 2 == 0) 0.1f else -0.1f }
        assertEquals(0.1f, GemSpec.rms(tone), 1e-5f)
        assertEquals(0f, GemSpec.rms(FloatArray(0)), 0f)
        assertTrue(GemSpec.smooth(0f, 1f) > 0.5f); assertTrue(GemSpec.smooth(1f, 0f) > 0.75f)
    }

    @Test fun reduceMotionAndShaderGates() {
        assertTrue(GemSpec.reduced(0f)); assertFalse(GemSpec.reduced(1f)); assertFalse(GemSpec.reduced(0.5f))
        assertFalse(GemSpec.animate(true)); assertTrue(GemSpec.animate(false))
        assertFalse(GemSpec.canShade(32)); assertTrue(GemSpec.canShade(33))
    }

    @Test fun blueIsPrimaryAndShaderMatchesSpec() {
        assertEquals(0xFF4285F4L, GemSpec.BLUE)
        val all = listOf(GemSpec.BLUE, GemSpec.BLUE_VIVID, GemSpec.CYAN, GemSpec.RED, GemSpec.YELLOW, GemSpec.GREEN)
        assertFalse(all.contains(0xFF9B72CBL)); assertFalse(all.contains(0xFFD96570L))
        // 着色器里的主层波浪和 GemSpec.edgeDepth 用同一组参数
        assertTrue(Gem.EDGE_SRC.contains("wv(x, 5.0, 0.11, 9.0, 0.07, 0.0) + bul1"))
        assertTrue(Gem.EDGE_SRC.contains("(0.55 + 0.45 * e)"))
    }
}
