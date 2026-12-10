package com.zhishi.timetable

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

// ======================================================================
// AI 助手的全屏动效（next-19，用户给的 Gemini 全屏光效录屏只当动效参考；不用 Google 的标志、图标或任何素材，
// 界面布局和按钮还是我们自己的「Ivory Tide」）：
// 1. 四周的「波浪走马灯」光边 GemEdge：沿屏幕四边（圆角跟屏幕一样）的一圈光，往里的厚度被几层不同颜色、
//    不同速度的正弦波调制，偶尔有鼓包伸得更深，颜色一直绕着边走；蓝为主，红黄绿明显可见。API 33+ 用 AGSL
//    着色器（到圆角矩形的距离 + 周长坐标上的波），更老的 / 着色器失败时用 Canvas 画波浪内边的路径 + 扫描渐变。
// 2. 底部的粒子波浪 GemParticles：288 个发光小点排成 6 道流动的波（屏幕下 46%，往上渐隐），
//    振幅 / 亮度跟能量走：空闲平静，在听跟麦克风音量（Voice.level），在想更活跃。
// 两者都画在内容后面、不接触摸；只在 AI 面板打开且 App 在前台时逐帧动（withFrameNanos），关了就停。
// 系统「去除动画」时只画一圈静止的渐变边、不画粒子。纯数值在 GemSpec（单测 GemStyleTest）。
// ======================================================================

object Gem {
    fun c(v: Long) = Color(v.toInt())
    val blue get() = c(GemSpec.BLUE)
    val vivid get() = c(GemSpec.BLUE_VIVID)
    val cyan get() = c(GemSpec.CYAN)
    val red get() = c(GemSpec.RED)
    val yellow get() = c(GemSpec.YELLOW)
    val green get() = c(GemSpec.GREEN)
    /** 粒子颜色序号（GemSpec.particle 的 out[4]）。 */
    val dots get() = arrayOf(blue, cyan, vivid, red, yellow, green)

    fun reducedMotion(c: Context): Boolean = GemSpec.reduced(
        runCatching { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f))

    /** 着色器出过一次错就本进程不再用（退回 Canvas）。 */
    @Volatile var shaderBroken = false

    const val EDGE_SRC = """
uniform float2 size;
uniform float t;
uniform float radius;
uniform float band;
uniform float energy;
uniform float maxD;
uniform float gain;
uniform half4 cBlue;
uniform half4 cVivid;
uniform half4 cCyan;
uniform half4 cRed;
uniform half4 cYellow;
uniform half4 cGreen;
const float TAU = 6.2831853;

float perim(float2 p) {
  // 周长坐标：投到一个圆角半径 R0（> 光带最深处）的圆角矩形上，按弧长算 —— 光带里处处连续，没有对角线接缝
  float R0 = min(maxD + 1.0, min(size.x, size.y) * 0.5 - 1.0);
  float2 q = clamp(p, float2(R0), size - float2(R0));
  float2 d = p - q;
  float Lw = size.x - 2.0 * R0; float Lh = size.y - 2.0 * R0; float qa = 1.5707963 * R0;
  float s;
  if (d.x == 0.0 && d.y <= 0.0) { s = p.x - R0; }
  else if (d.x > 0.0 && d.y == 0.0) { s = Lw + qa + (p.y - R0); }
  else if (d.x == 0.0 && d.y > 0.0) { s = 2.0 * qa + Lw + Lh + (size.x - R0 - p.x); }
  else if (d.x < 0.0 && d.y == 0.0) { s = 3.0 * qa + 2.0 * Lw + Lh + (size.y - R0 - p.y); }
  else {
    float a = atan(d.x, -d.y);            // 从「上」顺时针的角
    if (a < 0.0) a += 6.2831853;
    if (a <= 1.5707963) s = Lw + a * R0;
    else if (a <= 3.1415927) s = Lw + Lh + qa + (a - 1.5707963) * R0;
    else if (a <= 4.712389) s = 2.0 * Lw + Lh + 2.0 * qa + (a - 3.1415927) * R0;
    else s = 2.0 * Lw + 2.0 * Lh + 3.0 * qa + (a - 4.712389) * R0;
  }
  return fract(s / (2.0 * (Lw + Lh) + 4.0 * qa));
}
float sdRR(float2 p) {
  float2 h = size * 0.5;
  float2 q = abs(p - h) - (h - radius);
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}
float wv(float x, float k1, float s1, float k2, float s2, float ph) {
  return 0.5 + 0.3 * sin(TAU * (k1 * x + s1 * t) + ph) + 0.2 * sin(TAU * (k2 * x - s2 * t) + ph * 1.7);
}
half4 pal(float q) {
  float f = fract(q) * 4.0;
  if (f < 1.0) return mix(cBlue, cRed, smoothstep(0.0, 1.0, f));
  if (f < 2.0) return mix(cRed, cYellow, smoothstep(1.0, 2.0, f));
  if (f < 3.0) return mix(cYellow, cGreen, smoothstep(2.0, 3.0, f));
  return mix(cGreen, cBlue, smoothstep(3.0, 4.0, f));
}
half4 main(float2 p) {
  float sd = sdRR(p);
  if (sd > 0.5) return half4(0.0);
  float depth = max(-sd, 0.0);
  if (depth > maxD) return half4(0.0);
  float x = perim(p);
  float e = energy;
  float bul1 = pow(max(0.0, sin(TAU * (2.0 * x - 0.05 * t))), 8.0) * (0.6 + 1.6 * e);
  float bul2 = pow(max(0.0, sin(TAU * (3.0 * x + 0.037 * t) + 1.3)), 10.0) * (0.4 + 1.2 * e);
  float th1 = band * (0.55 + 0.45 * e) * (wv(x, 5.0, 0.11, 9.0, 0.07, 0.0) + bul1);
  float th2 = band * (0.50 + 0.45 * e) * (wv(x, 7.0, -0.09, 4.0, 0.13, 2.1) + bul2);
  float th3 = band * (0.40 + 0.40 * e) * wv(x, 11.0, 0.15, 6.0, -0.10, 4.2);
  float a1 = exp(-depth / max(th1, 1.0) * 2.0);
  float a2 = exp(-depth / max(th2, 1.0) * 2.0) * 0.75;
  float a3 = exp(-depth / max(th3, 1.0) * 2.0) * 0.7;
  float rim = exp(-depth / max(band * 0.09, 1.0)) * 0.7;
  half4 c1 = mix(cVivid, cCyan, 0.5 + 0.5 * sin(TAU * (2.0 * x + 0.06 * t)));
  half4 c2 = pal(x + 0.07 * t);
  half4 c3 = pal(0.5 - x + 0.09 * t);
  half4 c4 = pal(x * 2.0 + 0.05 * t);
  // 由里往外一层层「盖上去」（预乘 alpha 的 over）：底下是蓝青主层，上面红黄绿两层，最外是细亮边；不做平均，颜色不发灰
  half3 col = c1.rgb * a1; float A = a1;
  col = c2.rgb * a2 + col * (1.0 - a2); A = a2 + A * (1.0 - a2);
  col = c3.rgb * a3 + col * (1.0 - a3); A = a3 + A * (1.0 - a3);
  col = c4.rgb * rim + col * (1.0 - rim); A = rim + A * (1.0 - rim);
  float k = gain * (1.0 - smoothstep(maxD * 0.4, maxD, depth));
  col *= k; A *= k;
  return half4(col, A);
}
"""
}

internal fun Tide.mode() = when (this) { Tide.IDLE -> GemSpec.Mode.IDLE; Tide.LISTEN -> GemSpec.Mode.LISTEN; Tide.THINK -> GemSpec.Mode.THINK }

/**
 * AI 面板的全屏动效层：放在内容后面、铺满。edge = 面板盖住整个窗口（用屏幕圆角）。
 * 自己逐帧动：只在组合里（面板打开）且 App 在前台时；去除动画时静止。
 */
@Composable
internal fun GemAura(tide: Tide, edge: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val moving = remember { GemSpec.animate(Gem.reducedMotion(ctx)) }
    val time = remember { mutableFloatStateOf(0f) }
    val energy = remember { mutableFloatStateOf(GemSpec.energyTarget(tide.mode(), 0f)) }
    val tideNow by rememberUpdatedState(tide)
    // 前台才动
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) }
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, _ -> resumed = owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    if (moving) LaunchedEffect(resumed) {
        if (!resumed) return@LaunchedEffect
        var last = withFrameNanos { it }
        val start = last - (time.floatValue * 1e9f).toLong()
        while (true) {
            withFrameNanos { now ->
                val dt = (now - last) / 1e9f; last = now
                time.floatValue = (now - start) / 1e9f
                energy.floatValue = GemSpec.approach(energy.floatValue, GemSpec.energyTarget(tideNow.mode(), Voice.level.floatValue), dt)
            }
        }
    }
    val view = LocalView.current
    val cornerPx = remember(view, edge) {
        if (!edge) null
        else if (Build.VERSION.SDK_INT >= 31) runCatching {
            view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat()?.takeIf { it > 0f }
        }.getOrNull() else null
    }
    val shader = remember {
        if (Build.VERSION.SDK_INT >= 33 && !Gem.shaderBroken) runCatching { android.graphics.RuntimeShader(Gem.EDGE_SRC) }
            .onFailure { Gem.shaderBroken = true; Log.w("ZhishiGem", "edge shader", it) }.getOrNull() else null
    }
    val pt = remember { FloatArray(5) }
    val dark = C.dark
    Box(modifier) {
        // 粒子波浪（去除动画时不画）
        if (moving) Canvas(Modifier.fillMaxSize()) {
            val t = time.floatValue; val e = energy.floatValue
            val top = size.height * (1f - GemSpec.PARTICLE_AREA); val ah = size.height * GemSpec.PARTICLE_AREA
            val ga = GemSpec.particleAlpha(dark, e); val r0 = 1.6.dp.toPx()
            val cols = Gem.dots
            for (i in 0 until GemSpec.PARTICLES) {
                GemSpec.particle(i, t, e, pt)
                val a = ga * pt[2]; if (a < 0.01f) continue
                val c = cols[pt[4].toInt().coerceIn(0, cols.size - 1)]
                val o = Offset(pt[0] * size.width, top + pt[1] * ah); val r = r0 * pt[3]
                drawCircle(c.copy(alpha = a * 0.22f), r * 3.2f, o)
                drawCircle(c.copy(alpha = a), r, o)
            }
        }
        // 四周波浪光边
        Canvas(Modifier.fillMaxSize()) {
            val t = if (moving) time.floatValue else 0f
            val e = if (moving) energy.floatValue else 0.3f
            val corner = cornerPx ?: (if (edge) 36.dp else 20.dp).toPx()
            val band = 30.dp.toPx()
            val gain = GemSpec.edgeAlpha(dark, e)
            if (Build.VERSION.SDK_INT >= 33 && shader != null && !Gem.shaderBroken) {
                val ok = runCatching {
                    shader.setFloatUniform("size", size.width, size.height)
                    shader.setFloatUniform("t", t)
                    shader.setFloatUniform("radius", corner.coerceAtMost(minOf(size.width, size.height) / 2f))
                    shader.setFloatUniform("band", band)
                    shader.setFloatUniform("energy", e)
                    val maxD = band * 5f
                    shader.setFloatUniform("maxD", maxD)
                    shader.setFloatUniform("gain", gain)
                    fun col(n: String, c: Color) = shader.setFloatUniform(n, c.red, c.green, c.blue, 1f)
                    col("cBlue", Gem.blue); col("cVivid", Gem.vivid); col("cCyan", Gem.cyan)
                    col("cRed", Gem.red); col("cYellow", Gem.yellow); col("cGreen", Gem.green)
                    val b = ShaderBrush(shader)
                    // 只画四条边带（中间不跑着色器）
                    val d = minOf(maxD, size.height / 2f, size.width / 2f)
                    drawRect(b, Offset.Zero, Size(size.width, d))
                    drawRect(b, Offset(0f, size.height - d), Size(size.width, d))
                    drawRect(b, Offset(0f, d), Size(d, size.height - 2 * d))
                    drawRect(b, Offset(size.width - d, d), Size(d, size.height - 2 * d))
                }.onFailure { Gem.shaderBroken = true; Log.w("ZhishiGem", "edge draw", it) }.isSuccess
                if (ok) return@Canvas
            }
            edgeFallback(t, e, corner, band, gain)
        }
    }
}

/** 没有着色器时：三层「外边 = 圆角矩形、内边 = 正弦起伏」的环形路径，扫描渐变上色（颜色随时间绕圈走）。 */
private fun DrawScope.edgeFallback(t: Float, e: Float, corner: Float, band: Float, gain: Float) {
    val w = size.width; val h = size.height; val per = 2f * (w + h); val n = 160
    val outer = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(corner))) }
    val rot = (t * 0.07f) % 1f
    val pal = listOf(Gem.vivid, Gem.cyan, Gem.blue, Gem.red, Gem.yellow, Gem.green, Gem.blue, Gem.vivid)
    val stops = pal.indices.map { i -> (((i.toFloat() / (pal.size - 1)) + rot) % 1f) to pal[i] }.sortedBy { it.first }
    val brush = Brush.sweepGradient(*(listOf(0f to stops.last().second) + stops + listOf(1f to stops.first().second)).toTypedArray(), center = Offset(w / 2f, h / 2f))
    for ((layer, k) in listOf(1f, 0.6f, 0.3f).withIndex()) {
        val inner = Path()
        for (j in 0..n) {
            val x = j.toFloat() / n
            val d = (band * GemSpec.edgeDepth(x, t + layer * 3.1f, e) * k).coerceAtLeast(2f) + corner * 0.15f
            var s = x * per
            val p: Offset = when {
                s < w -> Offset(s, d)
                s < w + h -> { s -= w; Offset(w - d, s) }
                s < 2 * w + h -> { s -= w + h; Offset(w - s, h - d) }
                else -> { s -= 2 * w + h; Offset(d, h - s) }
            }
            val q = Offset(p.x.coerceIn(d, w - d), p.y.coerceIn(d, h - d))
            if (j == 0) inner.moveTo(q.x, q.y) else inner.lineTo(q.x, q.y)
        }
        inner.close()
        val ring = Path().apply { fillType = PathFillType.EvenOdd; addPath(outer); addPath(inner) }
        drawPath(ring, brush, alpha = gain * 0.33f)
    }
}
