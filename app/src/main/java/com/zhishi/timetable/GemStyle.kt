package com.zhishi.timetable

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

// ======================================================================
// AI 助手的全屏动效（gem-v3；用户给的 Gemini 全屏光效录屏只当动效参考，不用 Google 的标志、图标或任何素材，
// 界面布局和按钮还是 next-17 的「Ivory Tide」）：
// 1. 底部的发光波浪：从屏幕底升起的一道柔和亮光（蓝紫，越往下越饱和），波峰左右起伏、慢慢走；最底下一团纯色（青→绿→黄）沿底边漂。
// 2. 波浪里的半调点阵：细密的六角错位小点（间距 4.4dp），只在光里出现，点的大小 / 亮度跟光强走，往上渐隐。
//    浅色底上点是紫色、到了亮光里变白；深色底上是亮白。
// 3. 四周的细亮光边：贴着屏幕边（圆角跟屏幕一样）一条清晰的亮线 + 往里的柔光，柔光厚度按正弦起伏；
//    蓝为主，红 / 绿 / 黄是几小段纯色沿边走。
// 颜色全部「色相 → 满饱和」算（GemSpec.hsv），不做蓝和黄 / 绿的低透明度混合（会在象牙底上发灰发霉）。
// 空闲平静（能量 0.2、走得慢），在听更强、跟麦克风音量（Voice.level），在想走得更快。
// API 33+ 用 AGSL 着色器（只在底部 40% 和四条边带里跑）；更老的 / 着色器出错时用 Canvas：渐变光带 + drawPoints 点阵 + 渐变描边。
// 都画在内容后面、不接触摸；只在 AI 面板打开且 App 在前台时逐帧动；系统「去除动画」时画一帧静止的。纯数值在 GemSpec（单测 GemStyleTest）。
// ======================================================================

object Gem {
    fun reducedMotion(c: Context): Boolean = GemSpec.reduced(
        runCatching { Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f))

    /** 着色器出过一次错就本进程不再用（退回 Canvas）。 */
    @Volatile var shaderBroken = false

    const val SRC = """
uniform float2 size;
uniform float t;
uniform float e;
uniform float dp;
uniform float radius;
uniform float dark;
uniform float maxD;
uniform float gain;
const float TAU = 6.2831853;

float3 hsv(float h, float s, float v) {
  float3 p = abs(fract(fract(h) + float3(1.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0);
  return v * mix(float3(1.0), clamp(p - 1.0, 0.0, 1.0), s);
}
float perim(float2 p) {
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
    float a = atan(d.x, -d.y);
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
float bump(float s, float c, float w) { float d = fract(s - c + 0.5) - 0.5; return exp(-(d / w) * (d / w)); }
float crest(float u) {
  return (0.10 + 0.06 * e) + (0.02 + 0.035 * e) * (0.6 * sin(TAU * (0.8 * u + 0.07 * t)) + 0.4 * sin(TAU * (1.25 * u - 0.11 * t) + 1.3))
    + 0.012 * sin(TAU * (3.1 * u + 0.17 * t) + 0.5);
}
half4 over(half4 top, half4 under) { return top + under * (1.0 - top.a); }

half4 main(float2 p) {
  float sd = sdRR(p);
  float inside = clamp(0.5 - sd, 0.0, 1.0);
  if (inside <= 0.0) return half4(0.0);
  half4 col = half4(0.0);
  // ---- 底部发光波浪 + 半调点阵 ----
  float u = p.x / size.x;
  float yb = (size.y - p.y) / size.y;
  if (yb < 0.42) {
    float h = yb / max(crest(u), 0.02);
    float g = exp(-h * h * 1.1) * (0.88 + 0.12 * sin(TAU * (2.3 * u - 0.6 * yb + 0.13 * t)));
    float fill = exp(-h * h * 1.5);
    float dd = fract(u - (0.55 + 0.25 * sin(0.05 * TAU * t)) + 0.5) - 0.5;
    float hue = 0.70 + 0.035 * sin(TAU * (1.3 * u + 0.05 * t)) - 0.50 * exp(-(dd / 0.24) * (dd / 0.24)) * exp(-yb / 0.06);
    float fa = fill * (dark > 0.5 ? 0.9 : 0.92) * gain;
    col = half4(hsv(hue, clamp(0.30 + 0.55 * fill, 0.0, 1.0), 1.0) * fa, fa);
    // 六角错位点阵：离最近的点心多远
    float pitch = 4.4 * dp; float ph = pitch * 0.866;
    float row = floor(p.y / ph); float xo = mod(row, 2.0) * 0.5 * pitch;
    float2 c = float2((floor((p.x - xo) / pitch) + 0.5) * pitch + xo, (row + 0.5) * ph);
    float r = pitch * (0.07 + 0.17 * smoothstep(0.04, 0.85, g));
    float m = clamp(r + 0.6 - length(p - c), 0.0, 1.0) * smoothstep(0.03, 0.22, g);
    float w = dark > 0.5 ? 0.2 + 0.8 * smoothstep(0.0, 0.4, fill) : smoothstep(0.15, 0.55, fill);
    float3 dc = mix(hsv(hue, dark > 0.5 ? 0.45 : 0.75, 1.0), float3(1.0), w);
    float da = m * (dark > 0.5 ? 0.65 : 0.6) * gain;
    col = over(half4(dc * da, da), col);
  }
  // ---- 四周细亮光边 ----
  float depth = max(-sd, 0.0);
  if (depth < maxD) {
    float s = perim(p);
    float wv = 0.5 + 0.3 * sin(TAU * (5.0 * s + 0.11 * t)) + 0.2 * sin(TAU * (9.0 * s - 0.07 * t) + 1.7);
    float bul = pow(max(0.0, sin(TAU * (2.0 * s - 0.05 * t))), 8.0) * (0.5 + 1.2 * e);
    float th = dp * (4.0 + 7.0 * (wv + bul)) * (0.7 + 0.6 * e);
    float eh = 0.645 + 0.05 * sin(TAU * (2.0 * s + 0.06 * t)) + 0.33 * bump(s, 0.30 + 0.03 * t, 0.022)
      - 0.30 * bump(s, 0.62 - 0.02 * t, 0.025) + 0.50 * bump(s, 0.88 + 0.025 * t, 0.02);
    float fade = 1.0 - smoothstep(maxD * 0.6, maxD, depth);
    float ba = exp(-depth / max(th, 1.0)) * 0.55 * gain * fade;
    col = over(half4(hsv(eh, 0.8, 1.0) * ba, ba), col);
    float ra = exp(-depth / (1.1 * dp)) * 0.95;
    col = over(half4(hsv(eh, dark > 0.5 ? 0.55 : 0.85, 1.0) * ra, ra), col);
  }
  return col * inside;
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
    val time = remember { mutableFloatStateOf(3f) }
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
        var sp = GemSpec.speed(tideNow.mode())
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
                val m = tideNow.mode()
                sp += (GemSpec.speed(m) - sp) * (1f - kotlin.math.exp(-3f * dt))
                time.floatValue += dt * sp
                energy.floatValue = GemSpec.approach(energy.floatValue, GemSpec.energyTarget(m, Voice.level.floatValue), dt)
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
        if (GemSpec.canShade(Build.VERSION.SDK_INT) && !Gem.shaderBroken) runCatching { android.graphics.RuntimeShader(Gem.SRC) }
            .onFailure { Gem.shaderBroken = true; Log.w("ZhishiGem", "shader", it) }.getOrNull() else null
    }
    val dark = C.dark
    Canvas(modifier) {
        val t = time.floatValue
        val e = energy.floatValue
        val corner = (cornerPx ?: (if (edge) 36.dp else 20.dp).toPx()).coerceAtMost(minOf(size.width, size.height) / 2f)
        val gain = GemSpec.gain(dark, e)
        val maxD = minOf(GemSpec.EDGE_DP.dp.toPx(), size.width / 2f, size.height / 2f)
        if (Build.VERSION.SDK_INT >= 33 && shader != null && !Gem.shaderBroken) {
            val ok = runCatching {
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("t", t)
                shader.setFloatUniform("e", e)
                shader.setFloatUniform("dp", 1.dp.toPx())
                shader.setFloatUniform("radius", corner)
                shader.setFloatUniform("dark", if (dark) 1f else 0f)
                shader.setFloatUniform("maxD", maxD)
                shader.setFloatUniform("gain", gain)
                val b = ShaderBrush(shader)
                // 只在底部 40% 和上 / 左 / 右三条边带里跑（互不重叠）
                val y0 = size.height * (1f - GemSpec.BOTTOM_AREA)
                drawRect(b, Offset(0f, y0), Size(size.width, size.height - y0))
                drawRect(b, Offset.Zero, Size(size.width, maxD))
                drawRect(b, Offset(0f, maxD), Size(maxD, y0 - maxD))
                drawRect(b, Offset(size.width - maxD, maxD), Size(maxD, y0 - maxD))
            }.onFailure { Gem.shaderBroken = true; Log.w("ZhishiGem", "shader draw", it) }.isSuccess
            if (ok) return@Canvas
        }
        gemFallback(t, e, corner, gain, dark)
    }
}

/** 没有着色器时：渐变光带（上沿是波峰）+ 底边一团纯色 + drawPoints 点阵 + 三层渐变描边。 */
private fun DrawScope.gemFallback(t: Float, e: Float, corner: Float, gain: Float, dark: Boolean) {
    val w = size.width; val h = size.height
    fun hc(hue: Float, s: Float, a: Float) = Color(GemSpec.argb(hue, s, 1f, a.coerceIn(0f, 1f)))
    // 光带：上沿 = 光强 0.1 的等高线
    val n = 48
    val top = Path()
    var hiTop = h
    top.moveTo(0f, h)
    for (j in 0..n) {
        val u = j.toFloat() / n
        val y = h - GemSpec.crest(u, t, e) * 1.25f * h
        hiTop = minOf(hiTop, y); top.lineTo(u * w, y)
    }
    top.lineTo(w, h); top.close()
    drawPath(top, Brush.verticalGradient(
        0f to hc(0.70f, 0.3f, 0f), 0.45f to hc(0.70f, 0.45f, 0.45f * gain), 1f to hc(0.70f, 0.85f, 0.9f * gain), startY = hiTop, endY = h))
    // 底边漂着的一团：黄 → 绿 → 青 → 透明（相邻两色都是纯色，不发灰）
    val bc = Offset(GemSpec.blobCenter(t) * w, h); val br = w * 0.24f
    drawCircle(Brush.radialGradient(0f to hc(0.18f, 0.9f, 0.85f * gain), 0.4f to hc(0.33f, 0.85f, 0.6f * gain), 1f to hc(0.5f, 0.8f, 0f), center = bc, radius = br), br, bc)
    // 点阵（比着色器稀一点）
    val pitch = (GemSpec.PITCH_DP * 1.4f).dp.toPx(); val ph = pitch * 0.866f
    val buckets = Array(4) { ArrayList<Offset>() }
    var row = 0
    var y = h - ph * 0.5f
    while (y > h * (1f - GemSpec.BOTTOM_AREA)) {
        var x = if (row % 2 == 1) pitch else pitch * 0.5f
        val yb = (h - y) / h
        while (x < w) {
            val g = GemSpec.field(x / w, yb, t, e)
            if (GemSpec.dotAlpha(g) > 0.15f) buckets[(g * 4f).toInt().coerceIn(0, 3)].add(Offset(x, y))
            x += pitch
        }
        y -= ph; row++
    }
    for ((i, pts) in buckets.withIndex()) if (pts.isNotEmpty()) {
        val g = (i + 0.5f) / 4f
        val c = if (dark) hc(0.70f, 0.35f - 0.25f * g, 0.65f * gain) else if (g > 0.5f) Color.White.copy(alpha = 0.6f * gain) else hc(0.70f, 0.75f, 0.6f * gain)
        drawPoints(pts, PointMode.Points, c, strokeWidth = 2f * GemSpec.dotRadius(g, pitch / 1.4f), cap = StrokeCap.Round)
    }
    // 光边：扫描渐变（颜色按 GemSpec.edgeHue 沿边走），粗淡 → 细亮三层，往里收
    val stops = (0..36).map { k -> val s = k / 36f; s to hc(GemSpec.edgeHue(s, t), if (dark) 0.6f else 0.85f, 1f) }
    val sweep = Brush.sweepGradient(*stops.toTypedArray(), center = Offset(w / 2f, h / 2f))
    for ((sw, a) in listOf(18.dp.toPx() * (0.7f + 0.6f * e) to 0.16f * gain, 7.dp.toPx() to 0.3f * gain, 2.dp.toPx() to 0.9f)) {
        val i = sw / 2f
        drawRoundRect(sweep, Offset(i, i), Size(w - sw, h - sw), CornerRadius((corner - i).coerceAtLeast(0f)), alpha = a, style = Stroke(sw))
    }
}
