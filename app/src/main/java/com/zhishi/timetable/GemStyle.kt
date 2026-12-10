package com.zhishi.timetable

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

// ======================================================================
// AI 助手的「渐变呼吸」样式（next-18，参考 Gemini 的视觉设计：只借配色思路和动效节奏，
// 不用 Google 的标志、星形图标或任何素材；头像是自己画的「新月圆」）。
// - 蓝是主色（亮蓝，变浅时偏青）；红 / 黄 / 绿只是点缀。浅色调按色相偏移（红 → 暖粉、蓝 → 青），不是直接掺白。
// - 光晕柔和、半透明、多层圆形渐变：空闲时很淡、2.5 秒慢呼吸；开始听时先出现四色，1.4 秒内收成以蓝为主；
//   在听时一圈圈径向涟漪向外扩散，大小跟着麦克风音量（RMS）；在想时光晕里有几团颜色慢慢游动（内部活动）。
// - 「正在想」的字上有一道有方向的光带：前沿锐利、接近不透明，往后拖尾渐散，从左扫到右，停一下再来。
// - 系统「去除动画」时全部静止；深色模式压低光晕透明度。API 31+ 加 RenderEffect 模糊，更老的只画径向渐变。
// 纯数值部分（GemSpec）有单测 GemStyleTest。
// ======================================================================

object Gem {
    fun c(v: Long) = Color(v.toInt())
    val blue = c(GemSpec.BLUE)
    val blueLight = c(GemSpec.BLUE_LIGHT)
    val cyan = c(GemSpec.CYAN)
    /** 问候语等文字的实心蓝（深色模式用浅一点的蓝）。 */
    val text get() = if (C.dark) c(GemSpec.BLUE_DARK_MODE) else blue
    /** 主按钮：实心蓝，左上一点青的亮（不是彩虹）。 */
    fun button(): Brush = Brush.linearGradient(listOf(blueLight, blue), start = Offset.Zero, end = Offset(180f, 180f))

    fun reducedMotion(c: Context): Boolean = GemSpec.reduced(
        runCatching { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f))
}

private fun Tide.mode() = when (this) { Tide.IDLE -> GemSpec.Mode.IDLE; Tide.LISTEN -> GemSpec.Mode.LISTEN; Tide.THINK -> GemSpec.Mode.THINK }

/** 一团柔和的圆形渐变（中心 col，边缘透明）。 */
private fun DrawScope.blob(col: Color, center: Offset, radius: Float, a: Float) {
    if (a <= 0.003f || radius <= 0f) return
    drawCircle(Brush.radialGradient(0f to col.copy(alpha = a), 0.45f to col.copy(alpha = a * 0.55f), 1f to col.copy(alpha = 0f),
        center = center, radius = radius), radius, center)
}

/**
 * 底部光晕（盖在输入栏 / 主按钮后面）。多层圆形渐变：蓝为主、青为亮部，红黄绿点缀；
 * 空闲慢呼吸，在听收成蓝 + 跟音量的径向涟漪，在想内部颜色团游动。动画值都在绘制阶段读，不触发重组。
 */
@Composable
internal fun GemGlow(tide: Tide, modifier: Modifier) {
    val mode = tide.mode()
    val ctx = LocalContext.current
    val moving = GemSpec.animate(Gem.reducedMotion(ctx))
    val settle = remember { Animatable(1f) }
    LaunchedEffect(mode, moving) {
        if (mode == GemSpec.Mode.LISTEN && moving) { settle.snapTo(0f); settle.animateTo(1f, tween(GemSpec.SETTLE_MS, easing = EaseInOut)) }
        else settle.snapTo(1f)
    }
    val still = remember { mutableFloatStateOf(0.5f) }
    val zero = remember { mutableFloatStateOf(0f) }
    val breath: State<Float>; val ripple: State<Float>; val drift: State<Float>
    if (moving) {
        val t = rememberInfiniteTransition(label = "gem")
        breath = t.animateFloat(0f, 1f, infiniteRepeatable(tween(GemSpec.BREATH_MS / 2, easing = EaseInOut), RepeatMode.Reverse), label = "b")
        ripple = t.animateFloat(0f, 1f, infiniteRepeatable(tween(GemSpec.RIPPLE_MS, easing = LinearEasing)), label = "r")
        drift = t.animateFloat(0f, 1f, infiniteRepeatable(tween(GemSpec.DRIFT_MS, easing = LinearEasing)), label = "d")
    } else { breath = still; ripple = zero; drift = zero }
    val level = Voice.level
    val dark = C.dark
    val blurPx = with(LocalDensity.current) { 22.dp.toPx() }
    val blur = GemSpec.canBlur(Build.VERSION.SDK_INT)
    Box(modifier.graphicsLayer {
        alpha = GemSpec.glowAlpha(dark, mode) * GemSpec.breath(breath.value, mode)
        if (blur) renderEffect = BlurEffect(blurPx, blurPx, TileMode.Decal)
    }) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width; val h = size.height
            val base = Offset(w / 2f, h * 0.86f)          // 主按钮附近
            val lv = if (mode == GemSpec.Mode.LISTEN) level.floatValue else 0f
            val s = GemSpec.scaleFor(lv)
            val r = minOf(w * 0.62f, h * 0.95f) * s
            val hint = GemSpec.hintWeight(mode, settle.value)
            // 1) 底层：蓝的大光（青色亮心）
            blob(Gem.blue, base, r, 0.85f)
            blob(Gem.cyan, base + Offset(0f, h * 0.04f), r * 0.55f, 0.55f)
            // 2) 点缀：红（暖粉）/ 黄 / 绿，左中右三团；在想时在里面慢慢游
            val d = drift.value * 2f * Math.PI.toFloat()
            val wob = if (mode == GemSpec.Mode.THINK) 1f else 0.25f
            fun at(k: Float, phase: Float) = base + Offset(w * k + cos(d + phase) * w * 0.10f * wob, -h * 0.18f + sin(d * 1.3f + phase) * h * 0.10f * wob)
            blob(Gem.c(GemSpec.RED_LIGHT), at(-0.24f, 0f), r * 0.42f, hint * 0.9f)
            blob(Gem.c(GemSpec.YELLOW_LIGHT), at(0f, 2.1f), r * 0.34f, hint * 0.7f)
            blob(Gem.c(GemSpec.GREEN_LIGHT), at(0.24f, 4.2f), r * 0.40f, hint * 0.85f)
            if (mode == GemSpec.Mode.THINK) blob(Gem.blueLight, at(0f, 1.0f) + Offset(0f, -h * 0.08f), r * 0.5f, 0.45f)
            // 3) 在听：两圈错开的径向涟漪向外扩散，半径和亮度跟音量
            if (mode == GemSpec.Mode.LISTEN) for (k in 0..1) {
                val p = (ripple.value + k * 0.5f) % 1f
                val rr = r * (0.35f + 0.75f * p)
                val a = (1f - p) * (0.35f + 0.65f * lv)
                drawCircle(Brush.radialGradient(0f to Color.Transparent, 0.72f to Gem.blueLight.copy(alpha = 0f),
                    0.88f to Gem.blueLight.copy(alpha = a * 0.6f), 1f to Gem.cyan.copy(alpha = 0f), center = base, radius = rr), rr, base)
            }
        }
    }
}

/**
 * 「正在想」的光带：文字本身是淡色，上面一道蓝色光带从左到右扫过——前沿锐利、接近不透明，往后渐散，
 * 扫完停一下再来。去除动画时不扫，整行是实心蓝。
 */
@Composable
fun Modifier.gemShimmer(base: Color): Modifier {
    val moving = GemSpec.animate(Gem.reducedMotion(LocalContext.current))
    val t: State<Float> = if (moving) rememberInfiniteTransition(label = "sweep").animateFloat(0f, 1f,
        infiniteRepeatable(tween(GemSpec.SWEEP_MS + GemSpec.PAUSE_MS, easing = LinearEasing)), label = "t")
    else remember { mutableFloatStateOf(-1f) }
    return this.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (t.value < 0f) { drawRect(Gem.text, blendMode = BlendMode.SrcIn); return@drawWithContent }
        drawRect(base, blendMode = BlendMode.SrcIn)
        val head = GemSpec.sweepHead(t.value) ?: return@drawWithContent
        val w = size.width.coerceAtLeast(1f)
        val x1 = head * w; val x0 = x1 - GemSpec.TAIL * w
        drawRect(Brush.linearGradient(0f to Gem.cyan.copy(alpha = 0f), 0.55f to Gem.blueLight.copy(alpha = 0.45f), 0.97f to Gem.blue.copy(alpha = 0.95f),
            0.999f to Gem.blue.copy(alpha = 0.95f), 1f to Color.Transparent, start = Offset(x0, 0f), end = Offset(x1, 0f)), blendMode = BlendMode.SrcAtop)
    }
}

/** 输入栏下面的线：空闲是淡蓝细线，在听 / 在想时变成中间亮、两头淡的蓝光。 */
fun Modifier.gemUnderline(active: Boolean, dark: Boolean): Modifier = this.drawWithContent {
    val a = if (active) (if (dark) 0.75f else 0.9f) else (if (dark) 0.35f else 0.45f)
    drawRect(Brush.horizontalGradient(0f to Gem.cyan.copy(alpha = a * 0.3f), 0.5f to Gem.blue.copy(alpha = a), 1f to Gem.cyan.copy(alpha = a * 0.3f)))
}

/**
 * AI 头像（自己画的，不是星形）：「新月圆」——一颗蓝色的圆（左上偏青的亮部），右上叠一个纸色小圆咬出一弯，
 * 边上一点极淡的暖色。
 */
@Composable
fun GemAvatar(modifier: Modifier) {
    val paper = Ivory.paper
    Canvas(modifier) {
        val r = size.minDimension / 2f
        val ctr = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Brush.radialGradient(listOf(Gem.cyan, Gem.blueLight, Gem.blue), center = ctr + Offset(-r * 0.4f, -r * 0.4f), radius = r * 1.7f), r, ctr)
        drawCircle(Brush.radialGradient(listOf(Gem.c(GemSpec.RED_LIGHT).copy(alpha = 0.45f), Color.Transparent),
            center = ctr + Offset(r * 0.1f, r * 0.45f), radius = r * 0.5f), r * 0.5f, ctr + Offset(r * 0.1f, r * 0.45f))
        drawCircle(paper, r * 0.5f, Offset(ctr.x + r * 0.46f, ctr.y - r * 0.46f))
    }
}
