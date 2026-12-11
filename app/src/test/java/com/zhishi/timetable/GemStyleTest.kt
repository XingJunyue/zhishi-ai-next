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

    @Test fun edgeBreathesWithNoiseBrighterLow() {
        // 噪声：绕一圈首尾相接、处处连续（没有接缝）
        for (t in listOf(0f, 3.3f, 17f)) {
            assertEquals(GemSpec.edgeBreath(0f, t), GemSpec.edgeBreath(1f, t), 1e-4f)
            for (k in 0..999) assertTrue(kotlin.math.abs(GemSpec.edgeBreath(k / 1000f, t) - GemSpec.edgeBreath((k + 1) / 1000f, t)) < 0.05f)
        }
        // 不是匀速的规则正弦：同一点的呼吸随时间变化，步长不恒定
        val series = (0..200).map { GemSpec.edgeBreath(0.3f, it * 0.25f) }
        val steps = series.zipWithNext { a, b -> b - a }
        assertTrue(series.max() - series.min() > 0.25f); assertTrue(steps.max() - steps.min() > 0.01f)
        // 越往下越亮越厚
        assertTrue(GemSpec.edgeLow(0f) > GemSpec.edgeLow(0.5f)); assertTrue(GemSpec.edgeLow(0.5f) > GemSpec.edgeLow(1f))
        assertTrue(GemSpec.edgeThick(0.3f, 2f, 0.5f, 0f) > GemSpec.edgeThick(0.3f, 2f, 0.5f, 1f))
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

    @Test fun haloIsAUShapeAtTheBottomOnly() {
        for (t in listOf(0f, 3f, 11f)) for (sr in listOf(1f, 1.3f)) {
            // 屏幕中间（离底 40% 以上）一点光都没有
            for (k in 0..20) for (yb in listOf(0.40f, 0.5f, 0.8f)) assertEquals(0f, GemSpec.halo(k / 20f, yb, t, sr), 0f)
            // 正中贴底最亮；整条底边都亮
            assertTrue(GemSpec.halo(0.5f, 0f, t, sr) > 0.95f)
            for (k in 0..20) assertTrue(GemSpec.halo(k / 20f, 0.005f, t, sr) > 0.7f)
            // U 形：在 ~20% 屏高处（鼓起来时 24%，波峰随波起伏最高也在这以下），两个下角沿边还亮，正中已经很淡
            val yq = if (sr > 1.1f) 0.24f else 0.2f
            for (tt in listOf(t, t + 0.37f, t + 1.9f)) {
                val side = GemSpec.halo(0.01f, yq, tt, sr); val mid = GemSpec.halo(0.5f, yq, tt, sr)
                assertTrue("side $side mid $mid", side > 0.3f && mid < 0.15f && side > 3 * mid)
            }
            // 往上淡、外缘柔
            assertTrue(GemSpec.halo(0.5f, 0.05f, t, sr) > GemSpec.halo(0.5f, 0.12f, t, sr))
        }
        // 音量让光晕鼓起来
        assertTrue(GemSpec.halo(0.3f, 0.1f, 2f, GemSpec.swell(1f)) > GemSpec.halo(0.3f, 0.1f, 2f, GemSpec.swell(0.2f)))
        assertEquals(1f, GemSpec.swell(0.2f), 1e-6f); assertTrue(GemSpec.swell(1f) in 1.2f..1.35f)
        assertTrue(GemSpec.dustBoost(1f) > GemSpec.dustBoost(0.2f))
        // 光边只在下半段
        assertEquals(1f, GemSpec.edgeVis(0.1f), 1e-6f); assertEquals(0f, GemSpec.edgeVis(GemSpec.HALO_TOP), 1e-6f)
    }

    @Test fun glowBreathesOrganicallyAndCrestFlows() {
        // 呼吸：不规则（不是匀速正弦），起伏够大，左右不同步
        val series = (0..400).map { GemSpec.glowBreath(0.5f, it * 0.1f) }
        val steps = series.zipWithNext { a, b -> b - a }
        assertTrue(series.max() - series.min() > 0.3f); assertTrue(steps.max() - steps.min() > 0.01f)
        assertTrue((0..100).any { kotlin.math.abs(GemSpec.glowBreath(0.1f, it * 0.3f) - GemSpec.glowBreath(0.9f, it * 0.3f)) > 0.2f })
        for (k in 0..999) assertTrue(kotlin.math.abs(GemSpec.glowBreath(k / 1000f, 3f) - GemSpec.glowBreath((k + 1) / 1000f, 3f)) < 0.05f)
        // 同一点的光晕亮度 / 厚度随呼吸明显变化（不是静止的雾）
        val pt = (0..200).map { GemSpec.halo(0.25f, 0.09f, it * 0.1f, 1f) }
        assertTrue("halo breath ${pt.max() - pt.min()}", pt.max() - pt.min() > 0.1f)
        assertTrue(GemSpec.breathGlow(1f) > GemSpec.breathGlow(0f) + 0.2f); assertTrue(GemSpec.breathSize(1f) > GemSpec.breathSize(0f) + 0.3f)
        assertTrue(GemSpec.haloAlpha(1f, 0.2f, 1f) > GemSpec.haloAlpha(1f, 0.2f, 0f))
        // 波峰：沿横向起伏（看得见：峰谷差 >= 屏高 4%），整体往前流（峰的位置随时间移动），一直在 HALO_TOP 下面
        for (t in listOf(0f, 2f, 9f)) {
            val cs = (0..200).map { GemSpec.crestY(it / 200f, t, 1f) }
            assertTrue("crest swing ${cs.max() - cs.min()}", cs.max() - cs.min() > 0.04f)
            assertTrue(cs.min() > 0.04f)
            for (sr in listOf(1f, 1.3f)) for (k in 0..200) assertTrue(GemSpec.crestY(k / 200f, t, sr) < 0.22f)
        }
        fun peakAt(t: Float) = (0..400).maxBy { GemSpec.wave(it / 400f, t) } / 400f
        assertTrue(kotlin.math.abs(peakAt(0f) - peakAt(0.4f)) > 0.02f)
        assertTrue((0..100).all { kotlin.math.abs(GemSpec.wave(it / 100f, 3f)) <= 1f })
        // 光体在波峰下面实、上面空；亮线贴着波峰
        val c = GemSpec.crestY(0.4f, 1f, 1f)
        assertTrue(GemSpec.waveBody(c - 0.06f, c) > 0.99f); assertEquals(0f, GemSpec.waveBody(c + 0.01f, c), 1e-6f)
        assertEquals(1f, GemSpec.crestRim(c, c), 1e-6f); assertTrue(GemSpec.crestRim(c + 0.08f, c) < 0.05f)
        // 浅色底上亮线更重、更带色；明度满不发灰
        assertTrue(GemSpec.rimAlpha(false) > GemSpec.rimAlpha(true)); assertTrue(GemSpec.rimSat(false) > GemSpec.rimSat(true))
        val rgb = FloatArray(3)
        for (k in 0..20) { GemSpec.hsv(GemSpec.haloHue(k / 20f, 1f), GemSpec.rimSat(false), 1f, rgb); assertEquals(1f, rgb.max(), 1e-4f); assertTrue(rgb.max() - rgb.min() >= 0.45f) }
        // 星尘随波起伏：整列跟着波峰上下（屏高 760 dp 时峰谷差 > 20 dp），波峰附近星尘更多
        val rides = (0..200).map { GemSpec.ride(it / 200f, 2f, 1f, 760f) }
        assertTrue(rides.max() - rides.min() > 20f)
        assertEquals((GemSpec.crestY(0.3f, 2f, 1f) / GemSpec.crestBreath(GemSpec.glowBreath(0.3f, 2f)) - GemSpec.CREST) * 760f, GemSpec.ride(0.3f, 2f, 1f, 760f), 1e-2f)
        assertNotEquals(GemSpec.ride(0.3f, 0f, 1f, 760f), GemSpec.ride(0.3f, 1f, 1f, 760f), 1e-3f)
        val cr = GemSpec.crestY(0.3f, 2f, 1.25f)
        assertTrue(GemSpec.dustMask(0.3f, cr, 2f, 1f, 0f, 0f) > 0.5f)
    }

    @Test fun surgeRisesFastThenDeceleratesNearAThird() {
        assertEquals(0f, GemSpec.front(0f), 0f)
        assertEquals(GemSpec.FRONT, GemSpec.front(GemSpec.SURGE_S), 1e-6f)
        assertTrue(GemSpec.FRONT in 0.3f..0.36f)
        // 开头很快（前 0.1 秒就走了 ~40%），到 1/3 屏高附近明显减速：后半段速度不到开头的 1/10
        val v0 = (GemSpec.front(0.05f) - GemSpec.front(0f)) / 0.05f
        val vLate = (GemSpec.front(0.5f) - GemSpec.front(0.45f)) / 0.05f
        assertTrue(GemSpec.front(0.1f) > 0.3f * GemSpec.FRONT); assertTrue(vLate < v0 / 10f)
        // 单调往上
        for (k in 0..69) assertTrue(GemSpec.front((k + 1) / 100f) >= GemSpec.front(k / 100f))
        // 亮带：涌的时候有，结束后没有；流光拉伸跟速度走
        assertTrue(GemSpec.pulse(0.1f) > 0.3f); assertEquals(0f, GemSpec.pulse(GemSpec.SURGE_S + 0.01f), 0f)
        assertTrue(GemSpec.streak(0f) > GemSpec.streak(0.3f)); assertEquals(0f, GemSpec.streak(GemSpec.SURGE_S), 1e-6f)
        // 光晕大小：打开时从 0 长到 1；在听时从当前大小接着（不缩回去）；之后一直保持完整
        assertEquals(0f, GemSpec.reach(0f, 0f), 0f); assertEquals(1f, GemSpec.reach(5f, 0f), 1e-6f)
        assertEquals(1f, GemSpec.reach(0f, 1f), 1e-6f)
        assertEquals(1f, GemSpec.reach(60f, 0f), 1e-6f)
        // 前沿亮带只在前沿附近、只在 HALO_TOP 以下
        assertTrue(GemSpec.frontBand(0.2f, 0.2f, 1f) > 0.9f); assertTrue(GemSpec.frontBand(0.05f, 0.2f, 1f) < 0.01f)
        assertEquals(0f, GemSpec.frontBand(0.45f, 0.45f, 1f), 0f)
    }

    @Test fun stardustIsDenseTinyAndFloatsUp() {
        // 格子模型：同一颗尘粒随时间慢慢往上（10–20 dp/s，空闲时间流速 0.7），涌出时跟着前沿冲上去（视差），左右轻晃
        val o = FloatArray(2); var found = 0
        for (i in 0..40) for (L in 0 until GemSpec.D_LAYERS) {
            if (!GemSpec.cellDust(L, i, 5, 1f, 0f, 0.3f, o)) continue
            val x0 = o[0]; val y0 = o[1]
            assertTrue(GemSpec.cellDust(L, i, 5, 1.1f, 0f, 0.3f, o))
            assertEquals(GemSpec.dRise(L) * 0.1f, o[1] - y0, 1e-3f); assertNotEquals(x0, o[0], 1e-5f)
            assertTrue(GemSpec.cellDust(L, i, 5, 1f, 100f, 0.3f, o)); assertEquals(GemSpec.dPar(L) * 100f, o[1] - y0, 1e-3f)
            found++
        }
        assertTrue(found > 40)
        for (L in 0 until GemSpec.D_LAYERS) {
            assertTrue(GemSpec.dRise(L) * GemSpec.speed(GemSpec.Mode.IDLE) in 9f..22f)
            assertTrue(GemSpec.dCell(L) <= 14f)                                  // 格子小 = 很多
        }
        // 极细：半径 0.25–0.95 dp
        for (k in 0..10) for (e in listOf(0f, 1f)) assertTrue(GemSpec.dRadius(k / 10f, e) in 0.25f..0.96f)
        // 只在光晕里看得见；屏幕中间没有
        assertTrue(GemSpec.dustMask(0.5f, 0.03f, 1f, 1f, 0f, 0f) > 0.9f)
        assertEquals(0f, GemSpec.dustMask(0.5f, 0.5f, 1f, 1f, 0f, 0f), 0f)
        assertTrue(GemSpec.dustMask(0.5f, 0.25f, 1f, 1f, 0.25f, 1f) > 0.9f)     // 涌出时前沿带着星尘
        // 闪烁
        val tw = (0..200).map { GemSpec.twinkle(it * 0.05f, 0.3f, 0.5f) }
        assertTrue(tw.min() < 0.4f && tw.max() > 0.95f)
        // 降级尘粒池：慢慢往上、在 0..topDp 之间循环
        val p = FloatArray(5); var rose = 0
        for (k in 0 until 100) {
            GemSpec.dust(k, 2f, 0f, 300f, p); val y0 = p[1]
            assertTrue(y0 in 0f..300f); assertTrue(p[2] in 0.3f..1f); assertTrue(p[3] in 0.3f..1f)
            GemSpec.dust(k, 2.1f, 0f, 300f, p); if (p[1] > y0) rose++
        }
        assertTrue(rose > 90)
        assertTrue(GemSpec.dDensity(1f) > GemSpec.dDensity(0.2f))
    }

    @Test fun thinkingHandsOffSmoothly() {
        assertEquals(0f, GemSpec.baseVisible(GemSpec.Mode.THINK), 0f)
        assertEquals(1f, GemSpec.baseVisible(GemSpec.Mode.IDLE), 0f); assertEquals(1f, GemSpec.baseVisible(GemSpec.Mode.LISTEN), 0f)
        // 约 0.9 秒的交接：光晕淡出和粉彩淡入同时进行（重叠），缓入缓出
        var v = 1f; var w = 0f
        repeat(27) { v = GemSpec.baseFade(v, true, 1f / 60); w = GemSpec.washFade(w, true, 1f / 60) }
        assertEquals(0.5f, v, 0.03f); assertEquals(0.5f, w, 0.03f)
        assertTrue(GemSpec.eased(v) in 0.3f..0.7f); assertTrue(GemSpec.eased(w) in 0.3f..0.7f)
        repeat(30) { v = GemSpec.baseFade(v, true, 1f / 60) }; assertEquals(0f, v, 0f)
        repeat(56) { v = GemSpec.baseFade(v, false, 1f / 60) }; assertEquals(1f, v, 1e-4f)
        assertTrue(GemSpec.eased(0.1f) < 0.1f); assertTrue(GemSpec.eased(0.9f) > 0.9f)
        // 往下沉：光晕缩到 35%
        assertEquals(0.35f, GemSpec.sink(0f), 1e-6f); assertEquals(1f, GemSpec.sink(1f), 1e-6f)
        assertTrue(GemSpec.halo(0.02f, 0.2f, 1f, GemSpec.sink(0.2f)) < GemSpec.halo(0.02f, 0.2f, 1f, 1f))
        assertTrue(Gem.SRC.contains("uniform float vis;")); assertTrue(Gem.SRC.contains("yb < 0.42 && vis > 0.001"))
    }

    @Test fun coolNeonLeftToRightNeverMuddy() {
        val c = FloatArray(3)
        fun frac(h: Float) = h - kotlin.math.floor(h)
        fun deg(h: Float) = frac(h) * 360f
        // 左下粉紫（#C084FC 270° – #E879F9 292°），正中蓝（#3B82F6 / #60A5FA ≈ 213–217°），右下青绿（#34D399 158° – #2DD4BF 173°）
        for (t in listOf(0f, 7f, 23f, 61f)) {
            assertTrue(deg(GemSpec.haloHue(0f, t)) in 265f..295f)
            assertTrue(deg(GemSpec.haloHue(0.5f, t)) in 200f..235f)
            assertTrue(deg(GemSpec.haloHue(1f, t)) in 155f..185f)
            // 从左到右一路过去（紫 → 蓝 → 青），不跳、不绕到暖色
            for (k in 0..199) {
                val a = GemSpec.haloHue(k / 200f, t); val b = GemSpec.haloHue((k + 1) / 200f, t)
                assertTrue(kotlin.math.abs(a - b) < 0.02f); assertTrue(deg(a) in 150f..300f)
            }
        }
        // 彩色团在漂
        assertNotEquals(GemSpec.haloHue(0.3f, 0f), GemSpec.haloHue(0.3f, 5f), 1e-3f)
        // 正中冰白（饱和度很低），往外到低饱和霓虹；不发灰：明度满，最亮通道 = 1
        assertTrue(GemSpec.haloSat(0f, true) < 0.06f); assertTrue(GemSpec.haloSat(0f, false) < 0.15f)
        for (dark in listOf(true, false)) { assertTrue(GemSpec.haloSat(1f, dark) in 0.4f..0.62f); assertTrue(GemSpec.haloSat(1f, dark) > GemSpec.haloSat(0.1f, dark)) }
        for (k in 0..100) for (d in listOf(0f, 0.5f, 1f)) for (dark in listOf(true, false)) {
            GemSpec.hsv(GemSpec.haloHue(k / 100f, 3f), GemSpec.haloSat(d, dark), 1f, c); assertEquals(1f, c.max(), 1e-4f)
        }
        // 浅色底上也看得出：两个下角颜色明显（最大最小通道差 >= 0.4）
        GemSpec.hsv(GemSpec.haloHue(0f, 0f), GemSpec.haloSat(GemSpec.haloDist(0f, 0f, 1f), false), 1f, c); assertTrue(c.max() - c.min() >= 0.4f)
        GemSpec.hsv(GemSpec.haloHue(1f, 0f), GemSpec.haloSat(GemSpec.haloDist(1f, 0f, 1f), false), 1f, c); assertTrue(c.max() - c.min() >= 0.4f)
        // 尘粒：一半纯白，另一半取所在位置光晕的颜色（淡）
        val dc = FloatArray(2); var white = 0
        for (k in 0 until 1000) {
            val hh = GemSpec.hash(k * 1.1f, 3f); GemSpec.dustColor(hh, 0.1f, 2f, false, dc)
            if (dc[1] == 0f) white++ else { assertEquals(GemSpec.haloHue(0.1f, 2f), dc[0], 1e-6f); assertTrue(dc[1] in 0.2f..0.5f) }
        }
        assertTrue(white in 400..600)
        assertTrue(GemSpec.gain(true, 0.5f) < GemSpec.gain(false, 0.5f))
        // 深色底上正中也要够亮（不是灰）：满光晕时不透明度 >= 0.8
        assertTrue(GemSpec.haloAlpha(1f, 0.2f) >= 0.8f); assertTrue(GemSpec.haloAlpha(1f, 1f) > GemSpec.haloAlpha(1f, 0.2f))
        assertTrue(Gem.SRC.contains("pow(clamp(hh + 0.5 * fb, 0.0, 1.0), 0.85) * 0.97 * (0.82 + 0.18 * e) * (0.8 + 0.28 * gb)"))
        assertEquals(0xFF0000FF.toInt(), GemSpec.argb(2f / 3f, 1f, 1f))
    }

    @Test fun shaderMatchesSpec() {
        val src = Gem.SRC
        assertTrue(src.contains("think * (dark > 0.5 ? 0.22 : 0.48) * exp(-max(yt - 0.1, 0.0) / 0.21)"))
        assertTrue(src.contains("0.595 - t / 14.4"))
        // 光晕 / 色相 / 星尘 / 光边和 GemSpec 用同一组常数
        assertTrue(src.contains("float und = 1.0 + 0.04 * wv;"))
        assertTrue(src.contains("float cy = yb / (0.10 * s * und); float core = exp(-((x / 0.40) * (x / 0.40) + cy * cy));"))
        assertTrue(src.contains("float band = exp(-yb / (0.045 * s * (0.8 + 0.4 * b) * (1.0 + 0.15 * wv)));"))
        assertTrue(src.contains("float ay = yb / (0.27 * s * (0.9 + 0.2 * b)); float arm = exp(-(0.5 - abs(x)) / 0.085) * exp(-ay * ay);"))
        assertTrue(src.contains("float body = 1.0 - smoothstep(c - 0.05, c + 0.008, yb);"))
        assertTrue(src.contains("(1.0 - 0.8 * arm) * (1.0 - 0.45 * body)"))
        // 呼吸 / 波 / 波峰 / 亮线 / 星尘随波
        assertTrue(src.contains("0.6 * enoise(u, 0.35 * t, 3.0) + 0.4 * enoise(u + 0.37, 0.8 * t + 5.0, 5.0)"))
        assertTrue(src.contains("0.6 * sin(TAU * (1.4 * u - 0.45 * t)) + 0.4 * sin(TAU * (2.6 * u + 0.3 * t) + 2.1)"))
        assertTrue(src.contains("0.135 * sqrt(max(s0, 0.03)) * (0.85 + 0.3 * b) * (1.0 + 0.28 * wv)"))
        assertEquals(0.135f, GemSpec.CREST, 0f); assertEquals(0.28f, GemSpec.WAVE_A, 0f)
        assertTrue(src.contains("0.7 * exp(-(dcr / 0.010) * (dcr / 0.010)) + 0.3 * exp(-(dcr / 0.03) * (dcr / 0.03))"))
        assertTrue(src.contains("(dark > 0.5 ? 0.30 : 0.42) * (0.8 + 0.28 * gb)")); assertTrue(src.contains("hsv(hue, dark > 0.5 ? 0.30 : 0.50, 1.0) * rma"))
        assertTrue(src.contains("- 0.135 * sqrt(max(sr, 0.03)) * 0.28 * wv * size.y / dp"))
        assertTrue(src.contains("0.5 * exp(-dcm * dcm)"))
        assertTrue(src.contains("0.79 + (0.595 - 0.79) * smoothstep(0.06, 0.5, h) : 0.595 + (0.47 - 0.595) * smoothstep(0.5, 0.94, h)"))
        assertTrue(src.contains("u + 0.06 * sin(TAU * 0.05 * t) + 0.04 * sin(TAU * (1.7 * u - 0.07 * t))"))
        assertTrue(src.contains("0.04 + 0.46 * smoothstep(0.12, 0.8, dd0) : 0.12 + 0.48 * smoothstep(0.10, 0.75, dd0)"))
        assertTrue(src.contains("float cs = 6.0 + 2.5 * lf;")); assertTrue(src.contains("(14.0 + 5.0 * lf) * t - (0.8 + 0.15 * lf) * riseDp"))
        assertTrue(src.contains("<= 0.35 + 0.3 * e")); assertTrue(src.contains("0.22 * cs * sin(TAU * (0.11 * t + h3))"))
        assertTrue(src.contains("float r = 0.25 + 0.6 * h4 * h4 + 0.1 * e;"))
        assertTrue(src.contains("h5 < 0.5 ? float3(1.0)"))
        assertTrue(src.contains("float d = (yb - front) / 0.035;"))
        assertTrue(src.contains("(1.0 - smoothstep(0.16, 0.40, yb))"))
        assertTrue(src.contains("dp * (4.0 + 10.0 * br) * (0.7 + 0.6 * e) * (0.55 + 0.75 * lo)"))
        assertTrue(src.contains("0.65 * enoise(s, 0.11 * t, 7.0) + 0.35 * enoise(s + 0.37, 0.23 * t + 5.0, 17.0)"))
        assertTrue(src.contains("if (yb >= 0.40) return 0.0;")); assertEquals(0.40f, GemSpec.HALO_TOP, 0f)
        assertTrue(GemSpec.BOTTOM_AREA <= 0.42f)
        // 不点名外部产品
        assertFalse(src.contains("Gemini"))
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
