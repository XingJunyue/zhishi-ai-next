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
        val ds = (0..400).map { GemSpec.edgeThick(it / 400f, 3f, e) }
        assertTrue(ds.max() - ds.min() > 3f)                           // 不是等宽的线（dp）
        assertTrue(ds.all { it > 0f })
        assertEquals(GemSpec.edgeThick(0f, 3f, e), GemSpec.edgeThick(1f, 3f, e), 1e-3f) // 绕一圈首尾相接
        assertNotEquals(GemSpec.edgeThick(0.3f, 0f, e), GemSpec.edgeThick(0.3f, 2f, e), 1e-3f) // 在动
        assertTrue((0..400).maxOf { GemSpec.edgeThick(it / 400f, 3f, 1f) } > (0..400).maxOf { GemSpec.edgeThick(it / 400f, 3f, 0f) })
        assertTrue(ds.max() < GemSpec.EDGE_DP)                          // 最深处也在画的范围里
    }

    @Test fun bottomGlowRisesFromBottomAndFadesUp() {
        for (t in listOf(0f, 2f, 7f)) for (u in listOf(0.1f, 0.5f, 0.9f)) {
            val g = (0..40).map { GemSpec.field(u, it / 100f, t, 0.5f) }
            assertTrue(g.first() > 0.8f)                                // 底部最亮
            assertTrue(g.last() < 0.06f)                                // 40% 处基本没了（着色器只画下面 40%）
            assertTrue(GemSpec.glow(u, 0.2f, t, 0.5f) < GemSpec.field(u, 0.2f, t, 0.5f) + 1e-6f) // 实心光比点阵短
        }
        // 能量越高，波峰越高
        assertTrue(GemSpec.crest(0.5f, 1f, 1f) > GemSpec.crest(0.5f, 1f, 0f))
        // 波峰在走
        assertNotEquals(GemSpec.crest(0.3f, 0f, 0.5f), GemSpec.crest(0.3f, 3f, 0.5f), 1e-3f)
        // 文字区（屏幕中间往上）完全不受底部光影响
        assertTrue(GemSpec.field(0.5f, 0.5f, 3f, 1f) < 0.01f)
    }

    @Test fun particlesDriftUpwardAndRideTheWave() {
        // 着色器的格子模型：同一颗光点随时间往上走（30–60 dp/s 量级），还左右晃
        val o = FloatArray(2); var found = 0
        for (i in 0..30) for (L in 0 until GemSpec.P_LAYERS) {
            if (!GemSpec.cellParticle(L, i, -3, 1f, 0.5f, o)) continue
            val x0 = o[0]; val q0 = o[1]
            assertTrue(GemSpec.cellParticle(L, i, -3, 1.1f, 0.5f, o))
            assertEquals(GemSpec.pRise(L) * 0.1f, o[1] - q0, 1e-3f)          // 0.1 秒（动画时间）往上 pRise × 0.1 dp
            assertNotEquals(x0, o[0], 1e-4f)
            found++
        }
        assertTrue(found > 10)
        for (L in 0 until GemSpec.P_LAYERS) assertTrue(GemSpec.pRise(L) * GemSpec.speed(GemSpec.Mode.IDLE) in 30f..75f)
        // 粒子池（降级）：每颗位置随时间变，往上飘，飘到顶淡完后重新从光峰喷出
        val p = FloatArray(4); var moved = 0; var rose = 0
        for (k in 0 until 80) {
            GemSpec.particle(k, 2f, p); val q0 = p[1]; val x0 = p[0]
            GemSpec.particle(k, 2.15f, p)
            if (p[1] != q0 || p[0] != x0) moved++
            if (p[1] > q0) rose++
            assertTrue(p[2] in 0.3f..1.5f); assertTrue(p[3] in 0f..1f)
        }
        assertEquals(80, moved); assertTrue(rose > 60)
        // 越往上越淡：光峰附近最亮，P_TOP_DP 以上没有
        assertTrue(GemSpec.pFade(5f) > GemSpec.pFade(60f)); assertTrue(GemSpec.pFade(60f) > GemSpec.pFade(120f))
        assertEquals(0f, GemSpec.pFade(GemSpec.P_TOP_DP + 1f), 1e-6f); assertEquals(0f, GemSpec.pFade(-20f), 1e-6f)
        // 整片随一道横向传播的波上下起伏（振幅几 dp 以上，波在走）
        val wv = (0..100).map { GemSpec.pWave(it / 100f, 3f, 0.3f) }
        assertTrue(wv.max() - wv.min() > 10f)
        assertTrue(kotlin.math.abs(GemSpec.pWave(0.4f, 3f, 0.3f) - GemSpec.pWave(0.4f, 3.5f, 0.3f)) > 2f)
        assertTrue(GemSpec.pDensity(1f) > GemSpec.pDensity(0.2f))
    }

    @Test fun thinkingShowsOnlyTheWash() {
        assertEquals(0f, GemSpec.baseVisible(GemSpec.Mode.THINK), 0f)
        assertEquals(1f, GemSpec.baseVisible(GemSpec.Mode.IDLE), 0f); assertEquals(1f, GemSpec.baseVisible(GemSpec.Mode.LISTEN), 0f)
        // 进在想 ~0.5 秒淡出光边 / 粒子 / 底光，离开再淡回来
        var v = 1f; repeat(6) { v = GemSpec.baseFade(v, true, 1f / 60) }; assertTrue(v in 0.3f..0.95f)
        repeat(24) { v = GemSpec.baseFade(v, true, 1f / 60) }; assertTrue(v < 0.03f)
        repeat(30) { v = GemSpec.baseFade(v, false, 1f / 60) }; assertTrue(v > 0.97f)
        // 着色器里底部、光点、光边都乘 vis，vis 为 0 时不画那几块
        assertTrue(Gem.SRC.contains("uniform float vis;"))
        assertTrue(Gem.SRC.contains("yb < 0.42 && vis > 0.001")); assertTrue(Gem.SRC.contains("depth < maxD && vis > 0.001"))
    }

    @Test fun edgeBreathesWithNoiseBrighterLow() {
        // 噪声：绕一圈首尾相接、处处连续（没有接缝）
        for (t in listOf(0f, 3.3f, 17f)) {
            assertEquals(GemSpec.edgeBreath(0f, t), GemSpec.edgeBreath(1f, t), 1e-4f)
            for (k in 0..999) assertTrue(kotlin.math.abs(GemSpec.edgeBreath(k / 1000f, t) - GemSpec.edgeBreath((k + 1) / 1000f, t)) < 0.05f)
            for (k in 0..999) assertTrue(kotlin.math.abs(GemSpec.edgeHue(k / 1000f, t) - GemSpec.edgeHue((k + 1) / 1000f, t)) < 0.05f)
        }
        // 不是匀速的规则正弦：同一点的呼吸随时间变化，步长不恒定
        val series = (0..200).map { GemSpec.edgeBreath(0.3f, it * 0.25f) }
        val steps = series.zipWithNext { a, b -> b - a }
        assertTrue(series.max() - series.min() > 0.25f); assertTrue(steps.max() - steps.min() > 0.01f)
        // 越往下越亮越厚
        assertTrue(GemSpec.edgeLow(0f) > GemSpec.edgeLow(0.5f)); assertTrue(GemSpec.edgeLow(0.5f) > GemSpec.edgeLow(1f))
        assertTrue(GemSpec.edgeThick(0.3f, 2f, 0.5f, 0f) > GemSpec.edgeThick(0.3f, 2f, 0.5f, 1f))
    }

    @Test fun colorsArePureNeverMuddy() {
        val c = FloatArray(3)
        fun frac(h: Float) = h - kotlin.math.floor(h)
        // 粉彩但不发灰：明度满（最亮通道 = 1），只往白走；色彩仍看得出（最大最小通道差 >= 0.2）
        for (k in 0..500) for (t in listOf(0f, 5f, 13f)) for (dark in listOf(false, true)) for (line in listOf(false, true)) {
            GemSpec.hsv(GemSpec.edgeHue(k / 500f, t), GemSpec.edgeSat(dark, line), 1f, c)
            assertEquals(1f, c.max(), 1e-4f); assertTrue(c.max() - c.min() >= 0.2f)
        }
        for (k in 0..500) for (t in listOf(0f, 5f, 13f)) for (yb in listOf(0f, 0.01f, 0.05f, 0.2f)) {
            val f = GemSpec.glow(k / 500f, yb, t, 0.5f)
            GemSpec.hsv(GemSpec.bottomHue(k / 500f, yb, t), GemSpec.bottomSat(f, GemSpec.bottomStrip(k / 500f, yb, t)), 1f, c)
            assertEquals(1f, c.max(), 1e-4f)
        }
        // 光边几乎全是蓝紫 / 长春花紫（实测 239-256°）；点缀只有两小段：暖色、青；没有绿
        val hues = (0..2000).map { frac(GemSpec.edgeHue(it / 2000f, 2f)) }
        assertTrue(hues.count { it in 0.64f..0.74f } > 1500)
        assertTrue(hues.any { it < 0.1f || it > 0.95f }); assertTrue(hues.any { it in 0.5f..0.56f })
        assertTrue(hues.none { it in 0.22f..0.45f })
        // 光边不刺眼：柔光中等饱和，亮线更接近白，深色底更淡
        assertTrue(GemSpec.edgeSat(false, false) <= 0.6f); assertTrue(GemSpec.edgeSat(false, true) < GemSpec.edgeSat(false, false))
        assertTrue(GemSpec.edgeSat(true, true) < GemSpec.edgeSat(false, true))
        // 底部主体薰衣草紫，往上淡成奶白，最底下中等饱和
        assertEquals(0.695f, GemSpec.bottomHue(GemSpec.blobCenter(3f) + 0.5f, 0.3f, 3f), 0.04f)
        assertTrue(GemSpec.bottomSat(1f, 0f, dark = true) in 0.5f..0.7f); assertTrue(GemSpec.bottomSat(1f, 0f) in 0.35f..0.5f)
        assertTrue(GemSpec.bottomSat(0.3f, 0f) < 0.2f)
        // 彩色条只在最底下：贴边走到黄绿，屏高 5% 处已经回到紫
        assertTrue(GemSpec.bottomHue(GemSpec.blobCenter(3f), 0f, 3f) < 0.25f)
        assertTrue(GemSpec.bottomHue(GemSpec.blobCenter(3f), 0.05f, 3f) > 0.6f)
        assertEquals(0xFF4285F4L, GemSpec.BLUE)
        assertEquals(0xFF0000FF.toInt(), GemSpec.argb(2f / 3f, 1f, 1f))
    }

    @Test fun thinkingWashCyclesPastelFromTop() {
        val c = FloatArray(3)
        // 顶上最浓（粉彩：叠到白底上饱和度 ≈0.4），往下淡，屏高 45% 处已很淡，60% 以下没有
        val top = GemSpec.washAlpha(0.05f, 0.3f, 1f, false)
        assertTrue(top in 0.35f..0.5f)
        assertTrue(GemSpec.washAlpha(0.3f, 0.3f, 1f, false) < top * 0.5f)
        assertTrue(GemSpec.washAlpha(0.45f, 0.3f, 1f, false) < 0.1f)
        assertEquals(0f, GemSpec.washAlpha(0.6f, 0.3f, 1f, false), 1e-6f)
        assertEquals(0f, GemSpec.washAlpha(0.05f, 0.3f, 0f, false), 1e-6f)
        assertTrue(GemSpec.washAlpha(0.05f, 0.3f, 1f, true) < top)
        // 叠在白底上：结果明度高、不发灰（最亮通道 >= 0.95，最暗通道 >= 0.5）
        for (k in 0..200) {
            GemSpec.hsv(GemSpec.washHue(0.5f, k * 0.1f), 0.85f, 1f, c)
            val mixed = c.map { 1f - top + top * it }
            assertTrue(mixed.max() >= 0.95f); assertTrue(mixed.min() >= 0.5f)
        }
        // 色相一圈：蓝 → 青 → 绿 → 黄 → 粉 → 紫，回到蓝
        fun hue(t: Float) = GemSpec.washHue(0.5f, t).let { it - kotlin.math.floor(it) }
        assertEquals(0.595f, hue(0f), 1e-4f); assertEquals(hue(0f), hue(GemSpec.WASH_PERIOD), 1e-4f)
        val seen = (0..99).map { hue(it * GemSpec.WASH_PERIOD / 100f) }
        for (r in listOf(0.45f..0.55f, 0.25f..0.4f, 0.12f..0.2f, 0.8f..0.95f, 0.7f..0.8f)) assertTrue(seen.any { it in r })
        // 淡入淡出
        assertTrue(GemSpec.washFade(0f, true, 0.05f) in 0.01f..0.2f); assertTrue(GemSpec.washFade(1f, false, 0.05f) < 1f)
        var f = 0f; repeat(120) { f = GemSpec.washFade(f, true, 1f / 60) }; assertTrue(f > 0.95f)
    }

    @Test fun shaderMatchesSpec() {
        assertTrue(Gem.SRC.contains("think * (dark > 0.5 ? 0.22 : 0.48) * exp(-max(yt - 0.1, 0.0) / 0.21)"))
        assertTrue(Gem.SRC.contains("0.595 - t / 14.4"))
        // 着色器和 GemSpec 用同一组常数
        assertTrue(Gem.SRC.contains("(0.10 + 0.06 * e) + (0.02 + 0.035 * e)"))
        assertTrue(Gem.SRC.contains("dp * (4.0 + 10.0 * br) * (0.7 + 0.6 * e) * (0.55 + 0.75 * lo)"))
        assertTrue(Gem.SRC.contains("0.69 + 0.02 * (br - 0.5) + 0.36 * bump(s, accent(0.30, 0.012), 0.045) - 0.17 * bump(s, accent(0.80, 0.009), 0.035)"))
        assertTrue(Gem.SRC.contains("0.695 + 0.03 * sin")); assertTrue(Gem.SRC.contains("exp(-yb / 0.018)"))
        assertTrue(Gem.SRC.contains("0.65 * enoise(s, 0.11 * t, 7.0) + 0.35 * enoise(s + 0.37, 0.23 * t + 5.0, 17.0)"))
        assertTrue(Gem.SRC.contains("(7.0 + 9.0 * e) * (0.65 * sin(TAU * (1.4 * u - 0.45 * t)) + 0.35 * sin(TAU * (2.6 * u + 0.3 * t) + 2.1))"))
        assertTrue(Gem.SRC.contains("float cs = 9.0 + 3.5 * lf;")); assertTrue(Gem.SRC.contains("(50.0 + 18.0 * lf) * t"))
        assertTrue(Gem.SRC.contains("<= 0.30 + 0.45 * e"))
        assertTrue(Gem.SRC.contains("yb < 0.42"))
        assertTrue(GemSpec.BOTTOM_AREA <= 0.42f)
    }

    @Test fun calmIdleFasterThinking() {
        assertTrue(GemSpec.speed(GemSpec.Mode.IDLE) < GemSpec.speed(GemSpec.Mode.LISTEN))
        assertTrue(GemSpec.speed(GemSpec.Mode.LISTEN) < GemSpec.speed(GemSpec.Mode.THINK))
        for (e in listOf(0f, 0.5f, 1f)) assertTrue(GemSpec.gain(true, e) < GemSpec.gain(false, e))
        assertTrue(GemSpec.gain(false, 1f) > GemSpec.gain(false, 0f))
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
}
