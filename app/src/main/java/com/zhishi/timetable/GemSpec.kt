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

// AI 助手全屏动效（星尘微光：底部 U 形冷色光晕 + 光晕里的细碎星尘 + 只在下半段的光边；在想时顶上粉彩）的纯数值部分，
// 界面在 GemStyle.kt，单测 GemStyleTest。着色器（Gem.SRC）里的光晕、星尘、涌出曲线、光边和这里是同一套公式（同样的常数），改一边要改另一边。
//
// 颜色一律用「色相 → 满饱和」算（hsv），不在两种颜色之间做低透明度的线性混合：蓝和黄 / 绿混在象牙底上会发灰发霉。
// 色相从蓝紫往绿 / 黄走时一定经过青，往红 / 黄走时经过品红、红、橙 —— 每一段都是纯色。

/** 纯数值：能量、周长坐标、底部光场、色相、光边厚度、粒子、音量映射。不依赖 Android / Compose，方便单测。 */
object GemSpec {
    /** 参考蓝（只给单测 / 降级参考；实际颜色由色相算）。 */
    const val BLUE = 0xFF4285F4L

    /** 底部光晕 + 星尘占屏幕下面多少（着色器只在这块里跑；在想时另画顶上粉彩）。 */
    const val BOTTOM_AREA = 0.42f
    /** 光晕 / 星尘 / 光边的硬上限（离底 / 屏高）：再往上（屏幕中间）一点光都没有。 */
    const val HALO_TOP = 0.40f
    /** 光边从边往里最多画多深（dp）。 */
    const val EDGE_DP = 44f

    enum class Mode { IDLE, LISTEN, THINK }

    /** 动效的「能量」0..1：空闲平静、在听跟音量、在想更活跃。 */
    fun energyTarget(mode: Mode, level: Float): Float = when (mode) {
        Mode.IDLE -> 0.2f
        Mode.LISTEN -> 0.5f + 0.5f * level.coerceIn(0f, 1f)
        Mode.THINK -> 0.8f
    }

    /** 时间流速（动画时间按这个倍数累加）：星尘的慢速上浮、闪烁、光边呼吸都按它走。 */
    fun speed(mode: Mode): Float = when (mode) { Mode.IDLE -> 0.7f; Mode.LISTEN -> 1f; Mode.THINK -> 1.8f }

    /** 每帧往目标靠：起得快、落得慢。dt 秒。 */
    fun approach(cur: Float, target: Float, dt: Float): Float {
        val k = if (target > cur) 9f else 2.5f
        return cur + (target - cur) * (1f - exp(-k * dt.coerceIn(0f, 0.1f)))
    }

    private const val TAU = (2.0 * PI).toFloat()
    private fun fract(x: Float) = x - floor(x)
    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    // ---------------- 涌出：打开面板 / 开始听时，光晕和星尘从最底边快速往上涌，到约 1/3 屏高明显减速 ----------------

    /** 涌出用多少秒（真实时间，不随状态的时间流速变）。 */
    const val SURGE_S = 0.7f
    /** 涌出的前沿最后停在多高（屏高的比例，约 1/3）。 */
    const val FRONT = 0.34f

    /** 涌出进度 0..1：开头最快，按四次方减速（前沿到 ~1/3 屏高时速度只剩开头的零头）。tau = 触发后多少秒。 */
    fun surgeP(tau: Float): Float { val x = (tau / SURGE_S).coerceIn(0f, 1f); return 1f - (1f - x).pow(4) }
    /** 前沿高度（屏高比例）。 */
    fun front(tau: Float): Float = FRONT * surgeP(tau)
    /** 前沿的速度占开头速度的比例 0..1（星尘被拉成短短的流光用）。 */
    fun streak(tau: Float): Float { val x = (tau / SURGE_S).coerceIn(0f, 1f); return (1f - x).pow(3) }
    /** 前沿那道亮带的强度：涌的时候亮，减速后淡掉。 */
    fun pulse(tau: Float): Float = if (tau >= SURGE_S) 0f else (1f - surgeP(tau)).pow(0.7f) * ss(0f, 0.04f, tau)
    /** 光晕的大小 0..1：打开面板从 0 长出来（from = 0）；开始听时从当前大小接着（from ≈ 1，只有亮带和星尘往上涌）。 */
    fun reach(tau: Float, from: Float): Float = from + (1f - from) * surgeP(tau)

    /** 在听时音量让光晕轻轻鼓起来：空闲 1，在听最大约 1.3。 */
    fun swell(e: Float): Float = 1f + 0.3f * ((e - 0.2f) / 0.8f).coerceIn(0f, 1f)
    /** 星尘亮度随音量：空闲 0.85，满音量约 1.2。 */
    fun dustBoost(e: Float): Float = 0.85f + 0.35f * ((e - 0.2f) / 0.8f).coerceIn(0f, 1f)

    // ---------------- 光晕：U 形，托住底部输入区 ----------------

    // ---------------- 呼吸 + 流动的波峰（next-38：把 next-26 / 29 的有机呼吸和波浪起伏叠回 U 形光晕里） ----------------

    /**
     * 光晕的呼吸 0..1：横向 × 时间的二维 value noise 两层合成（和光边呼吸同一个 edgeNoise），
     * 所以忽深忽浅、忽快忽慢，左右也不同步 —— 不是规则的正弦脉动。真机空闲约 3–4 秒一口气。
     */
    fun glowBreath(u: Float, t: Float): Float = 0.6f * edgeNoise(u, 0.35f * t, 3f) + 0.4f * edgeNoise(u + 0.37f, 0.8f * t + 5f, 5f)
    /** 呼吸 → 厚度倍数（底边光、波峰）0.8..1.2。 */
    fun breathSize(b: Float): Float = 0.8f + 0.4f * b
    /** 呼吸 → 亮度倍数 0.8..1.08。 */
    fun breathGlow(b: Float): Float = 0.8f + 0.28f * b

    /** 流动的波 -1..1：两道横向传播的正弦（主波慢慢往右走，副波往左），叠出不规则的起伏（和 next-29 的粒子波同一组参数）。 */
    fun wave(u: Float, t: Float): Float = 0.6f * sin(TAU * (1.4f * u - 0.45f * t)) + 0.4f * sin(TAU * (2.6f * u + 0.3f * t) + 2.1f)

    /** 波峰的平均高度（离底 / 屏高；刚好在底部输入胶囊上沿，波露得出来）和起伏幅度（相对）。 */
    const val CREST = 0.135f
    const val WAVE_A = 0.28f

    /** 波峰高度（离底 / 屏高）：随呼吸变厚变薄、随波起伏；大小 sr 只开平方跟着（鼓起来也到不了屏幕中间）。 */
    fun crestY(u: Float, t: Float, sr: Float): Float =
        CREST * sqrt(max(sr, 0.03f)) * crestBreath(glowBreath(u, t)) * (1f + WAVE_A * wave(u, t))
    /** 呼吸 → 波峰高度倍数 0.85..1.15。 */
    fun crestBreath(b: Float): Float = 0.85f + 0.3f * b

    /** 波峰以下的光体 0..1：波峰下面实、到波峰柔柔地收住（这条起伏的上沿就是看得见的波浪）。c = crestY。 */
    fun waveBody(yb: Float, c: Float): Float = 1f - ss(c - 0.05f, c + 0.008f, yb)

    /** 波峰上那道亮线 0..1（细线 + 一点柔光）。c = crestY。 */
    fun crestRim(yb: Float, c: Float): Float { val d = yb - c; return 0.7f * exp(-(d / 0.010f) * (d / 0.010f)) + 0.3f * exp(-(d / 0.03f) * (d / 0.03f)) }
    /** 亮线饱和度：浅色底上要带色才看得出（明度满，不会发灰）；深色底淡一些。 */
    fun rimSat(dark: Boolean): Float = if (dark) 0.30f else 0.50f
    /** 亮线不透明度：浅色底上加重一点（真机浅色下原来几乎看不出动）。 */
    fun rimAlpha(dark: Boolean): Float = if (dark) 0.30f else 0.42f

    /** 星尘随波起伏（dp，往上为正）：所在那一列的波峰比平均高 / 低多少。hDp = 屏高（dp）。 */
    fun ride(u: Float, t: Float, sr: Float, hDp: Float): Float = CREST * sqrt(max(sr, 0.03f)) * WAVE_A * wave(u, t) * hDp

    /**
     * 光晕强度 0..1。u = 横向 0..1，yb = 离底 / 屏高，sr = 大小（reach × swell）。四块柔光叠起来（1 − ∏(1 − x)）：
     * 底部正中一团（最亮、冰白）+ 整条底边一层薄光（随呼吸变厚变薄）+ 左下 / 右下角沿边往上的两道「臂」（约到 1/3 屏高）
     * + 波峰以下的光体（上沿随波起伏）→ U 形；外缘自然淡透，HALO_TOP 以上为 0（屏幕中间永远不亮）。
     */
    fun halo(u: Float, yb: Float, t: Float, sr: Float): Float {
        if (yb >= HALO_TOP) return 0f
        val s = max(sr, 0.03f); val x = u - 0.5f
        val b = glowBreath(u, t); val w = wave(u, t)
        val und = 1f + 0.04f * w
        val cy = yb / (0.10f * s * und); val core = exp(-((x / 0.40f) * (x / 0.40f) + cy * cy))
        val band = exp(-yb / (0.045f * s * breathSize(b) * (1f + 0.15f * w)))
        val ay = yb / (0.27f * s * (0.9f + 0.2f * b)); val arm = exp(-(0.5f - abs(x)) / 0.085f) * exp(-ay * ay)
        val body = waveBody(yb, crestY(u, t, sr))
        val h = 1f - (1f - core) * (1f - 0.75f * band) * (1f - 0.8f * arm) * (1f - 0.45f * body)
        return h * (1f - ss(0.30f, HALO_TOP, yb))
    }

    /** 离「底部正中」有多远（0 = 正中贴底，≈1 = 两个下角 / 光晕外缘）：决定颜色从冰白往天蓝、淡紫走。 */
    fun haloDist(u: Float, yb: Float, sr: Float): Float {
        val a = (u - 0.5f) / 0.5f; val b = yb / (0.30f * max(sr, 0.03f)); return sqrt(a * a + b * b)
    }

    /** 颜色团横向漂移后的「颜色坐标」：u 加两道很慢的偏移（彩色团轻轻左右漂），仍是 0..1 左右。 */
    fun hueU(u: Float, t: Float): Float = u + 0.06f * sin(TAU * 0.05f * t) + 0.04f * sin(TAU * (1.7f * u - 0.07f * t))

    /** 左下粉紫 / 薰衣草品红（0.79 ≈ 285°，#E879F9 / #C084FC 之间）。 */
    const val HUE_L = 0.79f
    /** 正中天蓝 / 亮蓝（0.595 ≈ 214°，#3B82F6 / #60A5FA）。 */
    const val HUE_C = 0.595f
    /** 右下青绿 / 薄荷（0.47 ≈ 169°，#2DD4BF / #34D399 之间）。 */
    const val HUE_R = 0.47f

    /**
     * 光晕色相：从左到右 粉紫 → 蓝 → 青绿，按色相走（中间经过紫、蓝、青这些纯色，不在两色之间做透明混合，不发灰）；
     * 彩色团随 hueU 慢慢漂。
     */
    fun haloHue(u: Float, t: Float): Float {
        val h = hueU(u, t)
        return if (h < 0.5f) HUE_L + (HUE_C - HUE_L) * ss(0.06f, 0.5f, h) else HUE_C + (HUE_R - HUE_C) * ss(0.5f, 0.94f, h)
    }

    /** 光晕饱和度（低饱和的霓虹）：正中贴底是冰白（深色 0.04 / 浅色 0.12，浅色底上带一点冷色才看得出），往外到深色 ≤0.50、浅色 ≤0.60。d = haloDist。 */
    fun haloSat(d: Float, dark: Boolean): Float =
        if (dark) 0.04f + 0.46f * ss(0.12f, 0.8f, d) else 0.12f + 0.48f * ss(0.10f, 0.75f, d)

    /** 光晕不透明度（颜色明度满，颜色在 hsv 里）：深浅两种底一样高——深色底上透明度低了冰白会变成灰。能量高一点更亮；随呼吸 b 忽明忽暗。 */
    fun haloAlpha(h: Float, e: Float, b: Float = 1f): Float =
        (h.coerceIn(0f, 1f).pow(0.85f) * 0.97f * (0.82f + 0.18f * e.coerceIn(0f, 1f)) * breathGlow(b)).coerceIn(0f, 1f)

    /** 涌出时前沿那道亮带（叠在光晕上），也只在 HALO_TOP 以下。 */
    fun frontBand(yb: Float, front: Float, pulse: Float): Float {
        if (pulse <= 0f || yb >= HALO_TOP) return 0f
        val d = (yb - front) / 0.035f
        return pulse * exp(-d * d) * (1f - ss(0.30f, HALO_TOP, yb))
    }

    // ---------------- 星尘：光晕里大量极细的发光尘粒 ----------------
    // 着色器按「层 × 格子」查（每格至多一颗，哈希决定有无 / 位置 / 大小 / 颜色 / 闪烁相位），每层格子往上滚：
    // 慢速上浮（每层自己的速度）+ 涌出时整体跟着前沿一起冲上去（rise = 前沿走过的距离累计，每层乘自己的视差系数）。
    // 只在光晕（放宽一点的光晕）里看得见；降级 Canvas 用一池尘粒（dust()）。

    const val D_LAYERS = 4
    /** 每层格子边长（dp）：格子小 = 尘粒多。 */
    fun dCell(layer: Int): Float = 6f + 2.5f * layer
    /** 每层慢速上浮的速度（dp / 动画秒；空闲时间流速 0.7 → 约 10–20 dp/s）。 */
    fun dRise(layer: Int): Float = 14f + 5f * layer
    /** 每层跟着涌出走的视差系数。 */
    fun dPar(layer: Int): Float = 0.8f + 0.15f * layer
    /** 有尘粒的概率：能量越高越密。 */
    fun dDensity(e: Float): Float = 0.35f + 0.3f * e.coerceIn(0f, 1f)

    /** 二维哈希 0..1（和着色器同一个式子）。 */
    fun hash(x: Float, y: Float): Float = fract(sin(x * 127.1f + y * 311.7f) * 43758.547f)

    /** 星尘在哪里看得见 0..1：放宽 1.25 倍的光晕 + 波峰附近更多（星尘从波峰上浮起）+ 涌出前沿的亮带。 */
    fun dustMask(u: Float, yb: Float, t: Float, sr: Float, front: Float, pulse: Float): Float {
        if (yb >= HALO_TOP) return 0f
        val d = (yb - crestY(u, t, sr)) / 0.04f
        return (ss(0.03f, 0.35f, halo(u, yb, t, sr * 1.25f)) + 0.5f * exp(-d * d) * (1f - ss(0.30f, HALO_TOP, yb)) + frontBand(yb, front, pulse)).coerceIn(0f, 1f)
    }

    /** 闪烁 0.3..1（像星星，慢慢地）。 */
    fun twinkle(t: Float, ph: Float, f: Float): Float = 0.3f + 0.7f * (0.5f + 0.5f * sin(TAU * (f * t + ph))).pow(3)

    /** 尘粒半径（dp）：0.25–0.95，极细。 */
    fun dRadius(h: Float, e: Float): Float = 0.25f + 0.6f * h * h + 0.1f * e

    /** 尘粒颜色（返回色相、饱和度）：一半纯白高光；另一半取所在位置光晕的颜色（左淡粉紫、中淡天蓝、右淡青绿），饱和度浅，和光晕融在一起。 */
    fun dustColor(h: Float, u: Float, t: Float, dark: Boolean, out: FloatArray) {
        if (h < 0.5f) { out[0] = HUE_C; out[1] = 0f } else { out[0] = haloHue(u, t); out[1] = if (dark) 0.30f else 0.45f }
    }

    /**
     * 着色器的格子模型（单测用）：第 layer 层、格子 (i, j) 里那颗尘粒的位置 (x dp, y dp 离底)。
     * riseDp = 涌出累计走过的距离（dp）。没有尘粒返回 false。
     */
    fun cellDust(layer: Int, i: Int, j: Int, t: Float, riseDp: Float, e: Float, out: FloatArray): Boolean {
        val cs = dCell(layer); val lf = layer.toFloat(); val jw = ((j % 251) + 251) % 251f
        if (hash(i + 17f * lf, jw) > dDensity(e)) return false
        val h2 = hash(i + 3.1f, jw + 7.7f * lf + 1f); val h3 = hash(i + 9.4f * lf, jw - 4.2f)
        out[0] = (i + 0.3f + 0.4f * h2) * cs + 0.22f * cs * sin(TAU * (0.11f * t + h3))
        out[1] = (j + 0.3f + 0.4f * h3) * cs + dRise(layer) * t + dPar(layer) * riseDp
        return true
    }

    /** 降级用的尘粒池：第 k 颗的位置（x 横向 0..1，y 离底 dp，按 topDp 循环；画的时候再加 ride 随波起伏）、半径 dp、闪烁后的亮度、颜色哈希。 */
    fun dust(k: Int, t: Float, riseDp: Float, topDp: Float, out: FloatArray) {
        val a = hash(k * 1.37f, 5.1f); val b = hash(k * 2.11f, 9.3f); val c = hash(k * 0.73f, 2.7f)
        val y = (c * topDp + (12f + 12f * b) * t + (0.8f + 0.4f * b) * riseDp)
        out[0] = fract(a + 0.01f * sin(TAU * (0.11f * t + c)))
        out[1] = y - topDp * floor(y / topDp)
        out[2] = 0.3f + 0.7f * b * b
        out[3] = twinkle(t, a, 0.3f + 0.7f * c)
        out[4] = hash(k * 3.3f, 1.9f)
    }

    // ---------------- 在想：顶上的粉彩 ----------------

    /** 粉彩色相转一圈要多少动画时间（在想时时间流速 1.8 → 约 8 秒一圈）。 */
    const val WASH_PERIOD = 14.4f

    /** 顶上那层的色相：从蓝（0.595）往下走 蓝→青→绿→黄→粉→紫→蓝；横向只差一点。 */
    fun washHue(u: Float, t: Float): Float = 0.595f - t / WASH_PERIOD - 0.06f * (u - 0.5f)

    /** 顶上那层的不透明度（颜色饱和 0.85）：顶上 ≈0.48，往下指数淡，屏高 60% 处归零。yt = 离顶的高度 / 屏高，think 0..1 淡入淡出。 */
    fun washAlpha(yt: Float, u: Float, think: Float, dark: Boolean): Float =
        think.coerceIn(0f, 1f) * (if (dark) 0.22f else 0.48f) * exp(-max(yt - 0.1f, 0f) / 0.21f) * (1f - 0.15f * u) * (1f - ss(0.45f, 0.6f, yt))

    /** 进出「在想」的交接用多少秒（光晕 / 星尘往下沉着淡掉，同时顶上粉彩淡入；两者重叠，不是硬切）。 */
    const val THINK_S = 0.9f

    /** 线性进度往 on 的方向走（0..1，THINK_S 秒走完）；画的时候再过一次 eased（缓入缓出）。 */
    private fun ramp(cur: Float, on: Boolean, dt: Float): Float =
        (cur + (if (on) 1f else -1f) * dt.coerceIn(0f, 0.1f) / THINK_S).coerceIn(0f, 1f)

    /** 缓入缓出（smoothstep）。 */
    fun eased(x: Float): Float = ss(0f, 1f, x)

    /** 在想的粉彩进度 0..1（约 0.9 秒）。画的时候用 eased。 */
    fun washFade(cur: Float, on: Boolean, dt: Float): Float = ramp(cur, on, dt)

    /** 光晕 / 星尘 / 光边的可见进度 0..1：进在想约 0.9 秒沉下去淡掉（只留顶上粉彩），离开在想再升回来。画的时候用 eased。 */
    fun baseFade(cur: Float, thinking: Boolean, dt: Float): Float = ramp(cur, !thinking, dt)

    /** 交接时光晕「往下沉」：大小跟着可见度缩到 35%（vis 已经 eased）。 */
    fun sink(vis: Float): Float = 0.35f + 0.65f * vis.coerceIn(0f, 1f)

    /** 某状态静止时（去除动画）光边 / 粒子 / 底部光的可见度。 */
    fun baseVisible(mode: Mode): Float = if (mode == Mode.THINK) 0f else 1f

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

    /**
     * 沿边的平滑噪声 0..1（周期 n 格，绕一圈首尾相接）：二维 value noise（周长 × 时间），smoothstep 插值，
     * 时间方向也是噪声 —— 呼吸不规则、走得忽快忽慢，没有正弦那种机械感。和着色器里的 enoise 同一个式子。
     */
    fun edgeNoise(s: Float, t: Float, n: Float): Float {
        val x = fract(s) * n; val y = t
        val ix = floor(x); val iy = floor(y); val fx = x - ix; val fy = y - iy
        val ux = fx * fx * (3 - 2 * fx); val uy = fy * fy * (3 - 2 * fy)
        fun hh(i: Float, j: Float) = hash(i - n * floor(i / n), j - 251f * floor(j / 251f))
        val a = hh(ix, iy) + (hh(ix + 1f, iy) - hh(ix, iy)) * ux
        val b = hh(ix, iy + 1f) + (hh(ix + 1f, iy + 1f) - hh(ix, iy + 1f)) * ux
        return a + (b - a) * uy
    }

    /** 两层噪声合成的「呼吸」0..1。 */
    fun edgeBreath(s: Float, t: Float): Float = 0.65f * edgeNoise(s, 0.11f * t, 7f) + 0.35f * edgeNoise(s + 0.37f, 0.23f * t + 5f, 17f)

    /** 光边按高度的强弱：底下最亮最厚，往上淡（参考录屏：下半段明显亮，顶上只剩细线）。yb = 离底的高度 / 屏高。 */
    fun edgeLow(yb: Float): Float { val l = 1f - yb.coerceIn(0f, 1f); return 0.35f + 0.65f * l * l }

    /** 光边往里的光晕厚度（dp）：噪声呼吸（不是规则正弦），沿边绕一圈首尾相接；越往下越厚。s = 周长坐标。 */
    fun edgeThick(s: Float, t: Float, e: Float, yb: Float = 0.5f): Float =
        (4f + 10f * edgeBreath(s, t)) * (0.7f + 0.6f * e) * (0.55f + 0.75f * edgeLow(yb))

    // 光边的颜色 = 同一高度那里光晕的颜色（haloHue 按横向位置：左粉紫、右青绿），在左下 / 右下角接上光晕的两臂。

    /** 光边只留在下半段（左下 / 右下角往上，接着光晕的 U 形两臂）：离底 16% 以下满，HALO_TOP 处淡完。 */
    fun edgeVis(yb: Float): Float = 1f - ss(0.16f, HALO_TOP, yb)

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
