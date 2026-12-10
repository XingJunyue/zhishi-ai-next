package com.zhishi.timetable

import kotlin.math.log10
import kotlin.math.sqrt

// AI 助手渐变呼吸动效的纯数值部分（界面在 GemStyle.kt），单测 GemStyleTest。

/** 纯数值：颜色、周期、透明度、音量映射、光带位置。不依赖 Android / Compose，方便单测。 */
object GemSpec {
    const val BLUE = 0xFF4285F4L        // 主色
    const val BLUE_LIGHT = 0xFF6FB8FFL  // 浅一档：往青偏
    const val CYAN = 0xFF7FD8F7L        // 最浅：青
    const val BLUE_DARK_MODE = 0xFF8AB4F8L // 深色背景上的主色（问候语等）
    const val RED = 0xFFEA4335L
    const val RED_LIGHT = 0xFFF28B9AL   // 红的浅色调：暖粉（色相偏移）
    const val YELLOW = 0xFFFBBC04L
    const val YELLOW_LIGHT = 0xFFFFD970L
    const val GREEN = 0xFF34A853L
    const val GREEN_LIGHT = 0xFF6FD39AL

    const val BREATH_MS = 2500      // 呼吸一次（吸 + 呼）
    const val SETTLE_MS = 1400      // 开始听：四色收成蓝
    const val RIPPLE_MS = 1700      // 涟漪一圈
    const val DRIFT_MS = 9000       // 在想：颜色团游一圈
    const val SWEEP_MS = 1300       // 光带扫过一次
    const val PAUSE_MS = 700        // 扫完停一下
    const val TAIL = 0.55f          // 拖尾长度（占文字宽度）

    enum class Mode { IDLE, LISTEN, THINK }

    /** 光晕整体最高透明度。深色背景上同样的透明度显得更亮，所以压低。 */
    fun glowAlpha(dark: Boolean, mode: Mode): Float = when (mode) {
        Mode.IDLE -> if (dark) 0.16f else 0.24f
        Mode.LISTEN -> if (dark) 0.42f else 0.58f
        Mode.THINK -> if (dark) 0.36f else 0.50f
    }

    /** 红 / 黄 / 绿点缀的权重：开始听时（settle = 0）四色齐亮，收好后（settle = 1）只留一点；在想时一直是淡淡的点缀。 */
    fun hintWeight(mode: Mode, settle: Float): Float = when (mode) {
        Mode.IDLE -> 0.10f
        Mode.LISTEN -> 0.15f + 0.85f * (1f - settle.coerceIn(0f, 1f))
        Mode.THINK -> 0.28f
    }

    /** 呼吸：0..1 的相位 → 透明度倍数（低点不熄灭）。 */
    fun breath(phase: Float, mode: Mode): Float {
        val low = if (mode == Mode.IDLE) 0.7f else 0.8f
        return low + (1f - low) * phase.coerceIn(0f, 1f)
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

    /** 音量平滑：起得快、落得慢，光晕不抖。 */
    fun smooth(prev: Float, now: Float): Float = if (now > prev) prev + (now - prev) * 0.6f else prev + (now - prev) * 0.18f

    /** 光晕 / 涟漪随音量放大的倍数。 */
    fun scaleFor(level: Float): Float = 1f + 0.28f * level.coerceIn(0f, 1f)

    /**
     * 光带的前沿位置（以文字宽度为 1）：一轮 = 扫 SWEEP_MS + 停 PAUSE_MS。t = 这一轮里的时间（0..1）。
     * 前沿从 0 走到 1 + TAIL（拖尾也全部离开），停的时候返回 null（不画）。
     */
    fun sweepHead(t: Float): Float? {
        val total = (SWEEP_MS + PAUSE_MS).toFloat()
        val ms = t.coerceIn(0f, 1f) * total
        if (ms > SWEEP_MS) return null
        val p = ms / SWEEP_MS
        val e = p * p * (3f - 2f * p) // ease-in-out
        return e * (1f + TAIL)
    }

    fun animate(reduced: Boolean): Boolean = !reduced
    /** 系统「去除动画」：动画时长缩放为 0。 */
    fun reduced(animatorScale: Float): Boolean = animatorScale == 0f
    /** RenderEffect 模糊只在 API 31+。 */
    fun canBlur(sdk: Int): Boolean = sdk >= 31
}

