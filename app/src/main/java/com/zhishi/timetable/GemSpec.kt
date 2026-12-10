package com.zhishi.timetable

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// AI 助手全屏动效（next-19：四周波浪走马灯光边 + 底部粒子波浪）的纯数值部分，界面在 GemStyle.kt，单测 GemStyleTest。
// 着色器（GemStyle.EDGE_SRC）里的周长坐标、波浪厚度和这里是同一套公式，改一边要改另一边。

/** 纯数值：颜色、能量、周长坐标、光边厚度、粒子位置、音量映射。不依赖 Android / Compose，方便单测。 */
object GemSpec {
    // 蓝为主（往青偏），红 / 黄 / 绿点缀；next-19 比 next-18 更鲜艳
    const val BLUE = 0xFF4285F4L
    const val BLUE_VIVID = 0xFF2F7BFFL
    const val CYAN = 0xFF1FC8F0L
    const val RED = 0xFFFF3B3BL
    const val YELLOW = 0xFFFFC107L
    const val GREEN = 0xFF1DB954L

    /** 粒子上限（性能），= 行数 × 每行个数。 */
    const val ROWS = 6
    const val PER_ROW = 48
    const val PARTICLES = ROWS * PER_ROW
    /** 粒子占屏幕下面多少（往上渐隐）。 */
    const val PARTICLE_AREA = 0.46f

    enum class Mode { IDLE, LISTEN, THINK }

    /** 动效的「能量」0..1：空闲平静、在听跟音量、在想更活跃。 */
    fun energyTarget(mode: Mode, level: Float): Float = when (mode) {
        Mode.IDLE -> 0.28f
        Mode.LISTEN -> 0.5f + 0.5f * level.coerceIn(0f, 1f)
        Mode.THINK -> 0.85f
    }

    /** 每帧往目标靠：起得快、落得慢。dt 秒。 */
    fun approach(cur: Float, target: Float, dt: Float): Float {
        val k = if (target > cur) 9f else 2.5f
        return cur + (target - cur) * (1f - exp(-k * dt.coerceIn(0f, 0.1f)))
    }

    /**
     * 周长坐标 0..1（从左上角顺时针）：点 (x, y) 投到一个圆角半径 r0 的圆角矩形上（r0 > 光带最深处），按真实弧长算位置。
     * 光带里处处连续（只在左上角从 1 回到 0），跨过角落也没有接缝，所以沿边的波浪不会被切断。和着色器里的 perim 是同一个公式。
     */
    fun perimeter(x: Float, y: Float, w: Float, h: Float, r0In: Float): Float {
        val r0 = minOf(r0In, minOf(w, h) / 2f - 1f)
        val qx = x.coerceIn(r0, w - r0); val qy = y.coerceIn(r0, h - r0)
        val dx = x - qx; val dy = y - qy
        val lw = w - 2 * r0; val lh = h - 2 * r0; val qa = (PI / 2).toFloat() * r0
        val s = when {
            dx == 0f && dy <= 0f -> x - r0
            dx > 0f && dy == 0f -> lw + qa + (y - r0)
            dx == 0f && dy > 0f -> 2 * qa + lw + lh + (w - r0 - x)
            dx < 0f && dy == 0f -> 3 * qa + 2 * lw + lh + (h - r0 - y)
            else -> {
                var a = kotlin.math.atan2(dx, -dy); if (a < 0f) a += (2 * PI).toFloat()
                val hp = (PI / 2).toFloat()
                when {
                    a <= hp -> lw + a * r0
                    a <= 2 * hp -> lw + lh + qa + (a - hp) * r0
                    a <= 3 * hp -> 2 * lw + lh + 2 * qa + (a - 2 * hp) * r0
                    else -> 2 * lw + 2 * lh + 3 * qa + (a - 3 * hp) * r0
                }
            }
        }
        val f = s / (2 * (lw + lh) + 4 * qa)
        return f - kotlin.math.floor(f)
    }

    private const val TAU = (2.0 * PI).toFloat()

    private fun wave(x: Float, t: Float, k1: Float, s1: Float, k2: Float, s2: Float, ph: Float) =
        0.5f + 0.3f * sin(TAU * (k1 * x + s1 * t) + ph) + 0.2f * sin(TAU * (k2 * x - s2 * t) + ph * 1.7f)

    /** 偶尔伸得更深的「鼓包」，跟着时间沿边走。 */
    fun bulge(x: Float, t: Float, e: Float): Float = max(0f, sin(TAU * (2f * x - 0.05f * t))).pow(8) * (0.6f + 1.6f * e)

    /** 主层（蓝 / 青）往里伸多深，以「光带宽度」为单位。x = 周长坐标，t 秒，e = 能量。整数波数，绕一圈首尾相接。 */
    fun edgeDepth(x: Float, t: Float, e: Float): Float = (0.55f + 0.45f * e) * (wave(x, t, 5f, 0.11f, 9f, 0.07f, 0f) + bulge(x, t, e))

    /** 光从边往里的衰减：深度 / 厚度 → 透明度倍数。 */
    fun falloff(depth: Float, thick: Float): Float = exp(-max(depth, 0f) / max(thick, 1e-3f) * 2f)

    /** 光边整体透明度：深色背景上同样的颜色更刺眼，压低一点；能量越高越亮。 */
    fun edgeAlpha(dark: Boolean, e: Float): Float = (if (dark) 0.78f else 0.9f) * (0.62f + 0.38f * e.coerceIn(0f, 1f))

    /** 粒子整体透明度（在文字后面，保持低）。 */
    fun particleAlpha(dark: Boolean, e: Float): Float = (if (dark) 0.5f else 0.6f) * (0.42f + 0.58f * e.coerceIn(0f, 1f))

    /**
     * 第 i 个粒子在 t 秒、能量 e 时的位置：out[0] = x（0..1，屏宽）、out[1] = y（0..1，粒子区域内，0 = 区域顶）、
     * out[2] = 透明度倍数（越靠上越淡、轻微闪烁）、out[3] = 半径倍数、out[4] = 颜色序号（0 蓝 1 青 2 亮蓝 3 红 4 黄 5 绿）。
     */
    fun particle(i: Int, t: Float, e: Float, out: FloatArray) {
        val row = i / PER_ROW; val k = i % PER_ROW
        val golden = (i * 0.618034f) % 1f
        val speed = 0.018f + 0.012f * row
        var u = (k + 0.5f + 0.35f * sin(i * 2.17f)) / PER_ROW + speed * t * (if (row % 2 == 0) 1f else -1f)
        u -= kotlin.math.floor(u)
        val ph = row * 1.37f
        val amp = 0.05f + 0.13f * e
        val base = 0.26f + 0.135f * row
        val y = base + amp * (0.55f * sin(TAU * (1.2f * u + (0.10f + 0.03f * row) * t) + ph) +
                0.45f * sin(TAU * (2.6f * u - 0.07f * t) + ph * 2f)) + 0.012f * sin(t * 1.7f + i)
        val fade = ((y - 0.02f) / 0.5f).coerceIn(0f, 1f)          // 往上渐隐
        val edge = (minOf(u, 1f - u) / 0.08f).coerceIn(0f, 1f)    // 左右两头也淡一点
        val twinkle = 0.65f + 0.35f * sin(t * (1.5f + golden) + i * 1.3f)
        out[0] = u; out[1] = y.coerceIn(0f, 1.05f)
        out[2] = fade * fade * (0.4f + 0.6f * edge) * twinkle
        out[3] = (0.7f + 0.9f * golden) * (0.85f + 0.35f * e)
        out[4] = when (row) { 0 -> 1f; 1 -> 0f; 2 -> (3 + k % 3).toFloat(); 3 -> 2f; 4 -> if (k % 5 == 0) (3 + (k / 5) % 3).toFloat() else 1f; else -> 0f }
    }

    /** 一段录音的 RMS（-1..1 的浮点样本）。 */
    fun rms(f: FloatArray, n: Int = f.size): Float {
        if (n <= 0) return 0f
        var s = 0.0
        for (i in 0 until n) s += f[i] * f[i]
        return sqrt(s / n).toFloat()
    }

    /** RMS → 0..1 的音量：-50 dBFS 以下算静音，-12 dBFS 以上算满。 */
    fun levelOf(rms: Float): Float {
        if (rms <= 0f) return 0f
        val db = 20f * log10(rms)
        return ((db + 50f) / 38f).coerceIn(0f, 1f)
    }

    /** 音量平滑：起得快、落得慢。 */
    fun smooth(prev: Float, now: Float): Float = if (now > prev) prev + (now - prev) * 0.6f else prev + (now - prev) * 0.18f

    fun animate(reduced: Boolean): Boolean = !reduced
    /** 系统「去除动画」：动画时长缩放为 0。 */
    fun reduced(animatorScale: Float): Boolean = animatorScale == 0f
    /** AGSL 着色器只在 API 33+。 */
    fun canShade(sdk: Int): Boolean = sdk >= 33
}
