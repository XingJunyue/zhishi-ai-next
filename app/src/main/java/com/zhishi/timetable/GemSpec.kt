package com.zhishi.timetable

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// AI 助手全屏动效（gem-v3：底部发光波浪 + 波浪里的半调点阵 + 四周细亮光边）的纯数值部分，界面在 GemStyle.kt，单测 GemStyleTest。
// 着色器（Gem.SRC）里的波峰、光场、色相、光边厚度和这里是同一套公式（同样的常数），改一边要改另一边。
//
// 颜色一律用「色相 → 满饱和」算（hsv），不在两种颜色之间做低透明度的线性混合：蓝和黄 / 绿混在象牙底上会发灰发霉。
// 色相从蓝紫往绿 / 黄走时一定经过青，往红 / 黄走时经过品红、红、橙 —— 每一段都是纯色。

/** 纯数值：能量、周长坐标、底部光场、色相、光边厚度、点阵、音量映射。不依赖 Android / Compose，方便单测。 */
object GemSpec {
    /** 主色（蓝），只给降级 / 单测参考；实际颜色由色相算。 */
    const val BLUE = 0xFF4285F4L

    /** 底部光波 + 点阵占屏幕下面多少（着色器只在这块和四条边带里跑）。 */
    const val BOTTOM_AREA = 0.40f
    /** 点阵间距（dp，六角错位排列）。 */
    const val PITCH_DP = 4.4f
    /** 光边从边往里最多画多深（dp）。 */
    const val EDGE_DP = 44f

    enum class Mode { IDLE, LISTEN, THINK }

    /** 动效的「能量」0..1：空闲平静、在听跟音量、在想更活跃。 */
    fun energyTarget(mode: Mode, level: Float): Float = when (mode) {
        Mode.IDLE -> 0.2f
        Mode.LISTEN -> 0.5f + 0.5f * level.coerceIn(0f, 1f)
        Mode.THINK -> 0.8f
    }

    /** 时间流速：在想的时候波走得更快（动画时间按这个倍数累加）。 */
    fun speed(mode: Mode): Float = when (mode) { Mode.IDLE -> 0.7f; Mode.LISTEN -> 1f; Mode.THINK -> 1.8f }

    /** 每帧往目标靠：起得快、落得慢。dt 秒。 */
    fun approach(cur: Float, target: Float, dt: Float): Float {
        val k = if (target > cur) 9f else 2.5f
        return cur + (target - cur) * (1f - exp(-k * dt.coerceIn(0f, 0.1f)))
    }

    private const val TAU = (2.0 * PI).toFloat()
    private fun fract(x: Float) = x - floor(x)
    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    // ---------------- 底部光波 ----------------

    /** 波峰高度（占屏高的比例，从底往上）。u = 横向 0..1，t 秒，e 能量。 */
    fun crest(u: Float, t: Float, e: Float): Float =
        (0.10f + 0.06f * e) + (0.02f + 0.035f * e) * (0.6f * sin(TAU * (0.8f * u + 0.07f * t)) + 0.4f * sin(TAU * (1.25f * u - 0.11f * t) + 1.3f)) +
            0.012f * sin(TAU * (3.1f * u + 0.17f * t) + 0.5f)

    /** 点阵用的光场 0..1（尾巴长，往上渐隐）。yb = 离底部的高度 / 屏高。 */
    fun field(u: Float, yb: Float, t: Float, e: Float): Float {
        val h = yb / max(crest(u, t, e), 0.02f)
        return exp(-h * h * 1.1f) * (0.88f + 0.12f * sin(TAU * (2.3f * u - 0.6f * yb + 0.13f * t)))
    }

    /** 实心光（比点阵的光场短，最亮处在输入区下面）。 */
    fun glow(u: Float, yb: Float, t: Float, e: Float): Float { val h = yb / max(crest(u, t, e), 0.02f); return exp(-h * h * 1.5f) }

    /** 底部那团会走的彩色（绿→黄）的中心，0..1 横向。 */
    fun blobCenter(t: Float): Float = 0.55f + 0.25f * sin(0.05f * TAU * t)

    /** 底边那条彩色的强度 0..1：只贴着最底下（约屏高 2%），横向一团。 */
    fun bottomStrip(u: Float, yb: Float, t: Float): Float {
        val d = fract(u - blobCenter(t) + 0.5f) - 0.5f
        return exp(-(d / 0.24f).pow(2)) * exp(-yb / 0.018f)
    }

    /** 底部光的色相：主体薰衣草 / 长春花紫（0.695 ≈ 250°），最底下那条沿「青→绿→黄」走（色相往下减，不穿过灰）。 */
    fun bottomHue(u: Float, yb: Float, t: Float): Float =
        0.695f + 0.03f * sin(TAU * (1.3f * u + 0.05f * t)) - 0.50f * bottomStrip(u, yb, t)

    /** 底部光的饱和度：上面淡成奶白，只在最底下到中等；浅色底更粉彩（≈0.46，白底录屏实测 0.35-0.5），深色底 ≈0.6。彩色条再加一点。fill = glow。 */
    fun bottomSat(fill: Float, strip: Float, dark: Boolean = false): Float =
        ((if (dark) 0.10f + 0.50f * fill * fill else 0.08f + 0.38f * fill * fill) + 0.25f * strip).coerceIn(0f, 0.85f)

    // ---------------- 在想：顶上的粉彩 ----------------

    /** 粉彩色相转一圈要多少动画时间（在想时时间流速 1.8 → 约 8 秒一圈）。 */
    const val WASH_PERIOD = 14.4f

    /** 顶上那层的色相：从蓝（0.595）往下走 蓝→青→绿→黄→粉→紫→蓝；横向只差一点。 */
    fun washHue(u: Float, t: Float): Float = 0.595f - t / WASH_PERIOD - 0.06f * (u - 0.5f)

    /** 顶上那层的不透明度（颜色饱和 0.85）：顶上 ≈0.48，往下指数淡，屏高 60% 处归零。yt = 离顶的高度 / 屏高，think 0..1 淡入淡出。 */
    fun washAlpha(yt: Float, u: Float, think: Float, dark: Boolean): Float =
        think.coerceIn(0f, 1f) * (if (dark) 0.22f else 0.48f) * exp(-max(yt - 0.1f, 0f) / 0.17f) * (1f - 0.15f * u) * (1f - ss(0.45f, 0.6f, yt))

    /** 在想的粉彩淡入淡出（约 1.5 秒）。 */
    fun washFade(cur: Float, on: Boolean, dt: Float): Float {
        val target = if (on) 1f else 0f
        return cur + (target - cur) * (1f - exp(-2f * dt.coerceIn(0f, 0.1f)))
    }

    /** 点阵：六角错位格子里离 (x, y) 最近那个点的中心（像素）。 */
    fun dotCenter(x: Float, y: Float, pitch: Float, out: FloatArray) {
        val ph = pitch * 0.866f
        val row = floor(y / ph); val xo = if (row.toInt() % 2 != 0) 0.5f * pitch else 0f
        out[0] = (floor((x - xo) / pitch) + 0.5f) * pitch + xo
        out[1] = (row + 0.5f) * ph
    }

    /** 点的半径（像素）：跟光场走，光越强点越大。 */
    fun dotRadius(g: Float, pitch: Float): Float = pitch * (0.07f + 0.17f * ss(0.04f, 0.85f, g))

    /** 点的不透明度倍数：光场太弱的地方没有点。 */
    fun dotAlpha(g: Float): Float = ss(0.03f, 0.22f, g)

    // ---------------- 四周光边 ----------------

    /**
     * 周长坐标 0..1（从左上角顺时针）：点 (x, y) 投到一个圆角半径 r0 的圆角矩形上（r0 > 光带最深处），按真实弧长算位置。
     * 光带里处处连续（只在左上角从 1 回到 0），跨过角落也没有接缝。和着色器里的 perim 是同一个公式。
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
        return f - floor(f)
    }

    /** 光边往里的光晕厚度（dp）：几道正弦 + 偶尔的鼓包，沿边走；整数波数，绕一圈首尾相接。s = 周长坐标。 */
    fun edgeThick(s: Float, t: Float, e: Float): Float {
        val wv = 0.5f + 0.3f * sin(TAU * (5f * s + 0.11f * t)) + 0.2f * sin(TAU * (9f * s - 0.07f * t) + 1.7f)
        val bul = max(0f, sin(TAU * (2f * s - 0.05f * t))).pow(8) * (0.5f + 1.2f * e)
        return (4f + 7f * (wv + bul)) * (0.7f + 0.6f * e)
    }

    private fun bump(s: Float, c: Float, w: Float): Float { val d = fract(s - c + 0.5f) - 0.5f; return exp(-(d / w).pow(2)) }

    /** 光边色相：几乎全是蓝紫 / 长春花紫（0.69 ≈ 248°，录屏实测 239-256°），两小段点缀沿边慢慢走：暖色（经玫瑰到琥珀）、青。 */
    fun edgeHue(s: Float, t: Float): Float =
        0.69f + 0.025f * sin(TAU * (2f * s + 0.06f * t)) + 0.36f * bump(s, 0.30f + 0.03f * t, 0.018f) -
            0.17f * bump(s, 0.80f + 0.025f * t, 0.015f)

    /** 光边饱和度（柔光 / 亮线）：中等，亮线更接近白；深色底更淡。 */
    fun edgeSat(dark: Boolean, line: Boolean): Float = if (line) (if (dark) 0.25f else 0.35f) else (if (dark) 0.50f else 0.45f)

    /** 整体强度：深色背景上同样的光更刺眼，稍压；能量越高越亮。 */
    fun gain(dark: Boolean, e: Float): Float = (if (dark) 0.9f else 1f) * (0.75f + 0.25f * e.coerceIn(0f, 1f))

    /** 色相 / 饱和 / 明度 → RGB（0..1）。 */
    fun hsv(h: Float, s: Float, v: Float, out: FloatArray) {
        val hh = fract(h)
        for ((i, k) in floatArrayOf(1f, 2f / 3f, 1f / 3f).withIndex()) {
            val p = abs(fract(hh + k) * 6f - 3f)
            out[i] = v * ((1f - s) + s * (p - 1f).coerceIn(0f, 1f))
        }
    }

    fun argb(h: Float, s: Float, v: Float, a: Float = 1f): Int {
        val o = FloatArray(3); hsv(h, s, v, o)
        fun b(x: Float) = (x.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (b(a) shl 24) or (b(o[0]) shl 16) or (b(o[1]) shl 8) or b(o[2])
    }

    // ---------------- 音量 ----------------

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
