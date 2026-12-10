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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

// ======================================================================
// AI 助手的全屏动效（gem-v3；用户给的 Gemini 全屏光效录屏只当动效参考，不用 Google 的标志、图标或任何素材，
// 界面布局和按钮还是 next-17 的「Ivory Tide」）：
// 1. 底部的发光波浪：从屏幕底升起的一道柔和亮光（薰衣草 / 长春花紫，往上淡成奶白，只在最底下才到中等饱和），波峰左右起伏、慢慢走；
//    最底下贴边一条很薄的彩色（青→绿→黄，约屏高 2%）沿底边漂。颜色按参考录屏逐像素实测取值。
// 2. 往上飘的光点（gem-v3.1，用户说「粒子不动」「粒子本身也是波浪运动」）：大小不一的闪烁光点从光峰喷出，一边往上飘（空闲约 35–70 dp/s）
//    一边左右晃、闪烁、淡出（光峰以上 ~150dp 淡完，越往上越稀）；整片光点和光峰跟着一道横向走的波上下起伏（GemSpec.pWave）。
//    着色器：4 层格子，每格至多一颗（哈希决定有无 / 位置 / 大小 / 闪烁相位），每层按自己的速度往上滚；降级 Canvas 用一池粒子。
// 3. 四周光边：贴着屏幕圆角的柔光 + 细亮线；厚度 / 亮度按沿边的平滑噪声慢慢「呼吸」（不是规则正弦），越往下越亮越厚、往上淡；
//    几乎全是蓝紫，一团宽的暖色和一团青沿边忽快忽慢地走，过渡柔和没有分段。
// 在想时光边、光点、底部光整体约 0.5 秒淡出，只留顶上粉彩；离开在想淡回来（GemSpec.baseFade）。
// 颜色全部由「色相 + 饱和度、明度满」算（GemSpec.hsv，偏粉彩 = 往白走，不往灰走），不做蓝和黄 / 绿的低透明度混合（会在象牙底上发灰发霉）。
// 4. 在想：从顶上垂下一层很淡的粉彩（白底上明度高、不发灰），整层一个色相慢慢循环 蓝→青→绿→黄→粉→紫→蓝（约 8 秒一圈），
//    到屏高约 45% 淡成底色；进出「在想」时淡入淡出。深色底上更淡。
// 浅色模式整体偏粉彩、通透（参考 Gemini 白底录屏实测：饱和度约 0.35-0.5、明度满）。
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
uniform float think;
uniform float vis;
const float TAU = 6.2831853;

float hash(float2 c) { return fract(sin(c.x * 127.1 + c.y * 311.7) * 43758.547); }
float enoise(float s, float y, float n) {
  float x = fract(s) * n;
  float ix = floor(x); float iy = floor(y); float fx = x - ix; float fy = y - iy;
  float ux = fx * fx * (3.0 - 2.0 * fx); float uy = fy * fy * (3.0 - 2.0 * fy);
  float i0 = mod(ix, n); float i1 = mod(ix + 1.0, n); float j0 = mod(iy, 251.0); float j1 = mod(iy + 1.0, 251.0);
  float a = mix(hash(float2(i0, j0)), hash(float2(i1, j0)), ux);
  float b = mix(hash(float2(i0, j1)), hash(float2(i1, j1)), ux);
  return mix(a, b, uy);
}
float breath(float s) { return 0.65 * enoise(s, 0.11 * t, 7.0) + 0.35 * enoise(s + 0.37, 0.23 * t + 5.0, 17.0); }
float accent(float base, float v) { return base + v * t + 0.05 * enoise(base, 0.07 * t, 5.0); }
float pwave(float u) { return (7.0 + 9.0 * e) * (0.65 * sin(TAU * (1.4 * u - 0.45 * t)) + 0.35 * sin(TAU * (2.6 * u + 0.3 * t) + 2.1)); }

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
  float u = p.x / size.x;
  float yb = (size.y - p.y) / size.y;
  // ---- 在想：从顶上垂下的一层粉彩，整层一个色相慢慢转（蓝→青→绿→黄→粉→紫→蓝），到屏高约 45% 淡没 ----
  float yt = 1.0 - yb;
  if (think > 0.001 && yt < 0.6) {
    float wa = think * (dark > 0.5 ? 0.22 : 0.48) * exp(-max(yt - 0.1, 0.0) / 0.21) * (1.0 - 0.15 * u) * (1.0 - smoothstep(0.45, 0.6, yt));
    col = half4(hsv(0.595 - t / 14.4 - 0.06 * (u - 0.5), dark > 0.5 ? 0.6 : 0.85, 1.0) * wa, wa);
  }
  // ---- 底部发光波浪 + 往上飘的光点（在想时整体淡出：vis）----
  if (yb < 0.42 && vis > 0.001) {
    float pw = pwave(u);
    float cr = max(crest(u) + 0.5 * pw * dp / size.y, 0.02);
    float h = yb / cr;
    float fill = exp(-h * h * 1.5);
    float dd = fract(u - (0.55 + 0.25 * sin(0.05 * TAU * t)) + 0.5) - 0.5;
    float strip = exp(-(dd / 0.24) * (dd / 0.24)) * exp(-yb / 0.018);
    float hue = 0.695 + 0.03 * sin(TAU * (1.3 * u + 0.05 * t)) - 0.50 * strip;
    float fa = fill * (dark > 0.5 ? 0.9 : 0.92) * gain * vis;
    float bs = dark > 0.5 ? 0.10 + 0.50 * fill * fill : 0.08 + 0.38 * fill * fill;
    col = over(half4(hsv(hue, clamp(bs + 0.25 * strip, 0.0, 0.85), 1.0) * fa, fa), col);
    // 光点：随波的局部坐标（x dp，q = 光峰 + 粒子波以上多少 dp），4 层格子各自往上滚
    float x = p.x / dp;
    float q = (yb * size.y - crest(u) * size.y) / dp - pw;
    if (q > -14.0 && q < 150.0) {
      float w = dark > 0.5 ? 0.2 + 0.8 * smoothstep(0.0, 0.4, fill) : smoothstep(0.15, 0.55, fill);
      float3 dc = mix(hsv(hue, dark > 0.5 ? 0.30 : 0.50, 1.0), float3(1.0), w);
      float pa = 0.0;
      for (int L = 0; L < 4; L++) {
        float lf = float(L);
        float cs = 9.0 + 3.5 * lf;
        float qq = q + 12.0 - (50.0 + 18.0 * lf) * t;
        float i = floor(x / cs); float j = floor(qq / cs);
        float jw = mod(j, 251.0);
        if (hash(float2(i + 17.0 * lf, jw)) <= 0.30 + 0.45 * e) {
          float h2 = hash(float2(i + 3.1, jw + 7.7 * lf + 1.0)); float h3 = hash(float2(i + 9.4 * lf, jw - 4.2));
          float h4 = hash(float2(i + 5.3, jw + 2.9 * lf));
          float px = (i + 0.3 + 0.4 * h2) * cs + 0.12 * cs * sin(TAU * (0.35 * t + h3));
          float py = (j + 0.3 + 0.4 * h3) * cs;
          float d = length(float2(x - px, qq - py));
          float r = 0.35 + 0.6 * h4 + 0.2 * e;
          float m = clamp((r - d) * dp + 0.5, 0.0, 1.0) + 0.3 * exp(-d * d / (r * r * 5.0));
          float qp = py - 12.0 + (50.0 + 18.0 * lf) * t;
          float fd = smoothstep(-12.0, 4.0, qp) * exp(-max(qp, 0.0) / 55.0) * (1.0 - smoothstep(105.0, 150.0, qp));
          float tw = 0.35 + 0.65 * pow(0.5 + 0.5 * sin(TAU * ((0.6 + 1.2 * h2) * t + h4)), 2.0);
          pa = max(pa, min(m, 1.0) * fd * tw);
        }
      }
      float da = pa * (dark > 0.5 ? 0.8 : 0.85) * gain * vis;
      col = over(half4(dc * da, da), col);
    }
  }
  // ---- 四周光边：贴屏幕圆角的柔光 + 细亮线；噪声呼吸，越往下越亮越厚，往上淡（在想时淡出）----
  float depth = max(-sd, 0.0);
  if (depth < maxD && vis > 0.001) {
    float s = perim(p);
    float br = breath(s);
    float lo = 1.0 - clamp(yb, 0.0, 1.0); lo = 0.35 + 0.65 * lo * lo;
    float th = dp * (4.0 + 10.0 * br) * (0.7 + 0.6 * e) * (0.55 + 0.75 * lo);
    float eh = 0.69 + 0.02 * (br - 0.5) + 0.36 * bump(s, accent(0.30, 0.012), 0.045) - 0.17 * bump(s, accent(0.80, 0.009), 0.035);
    float fade = 1.0 - smoothstep(maxD * 0.6, maxD, depth);
    float ba = exp(-depth / max(th, 1.0)) * 0.55 * gain * fade * lo * (0.75 + 0.5 * br) * vis;
    col = over(half4(hsv(eh, dark > 0.5 ? 0.50 : 0.45, 1.0) * ba, ba), col);
    float ra = exp(-depth / (1.1 * dp)) * (0.5 + 0.45 * lo) * vis;
    col = over(half4(hsv(eh, dark > 0.5 ? 0.25 : 0.35, 1.0) * ra, ra), col);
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
    val think = remember { mutableFloatStateOf(if (tide == Tide.THINK) 1f else 0f) }
    val vis = remember { mutableFloatStateOf(GemSpec.baseVisible(tide.mode())) }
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
                think.floatValue = GemSpec.washFade(think.floatValue, m == GemSpec.Mode.THINK, dt)
                vis.floatValue = GemSpec.baseFade(vis.floatValue, m == GemSpec.Mode.THINK, dt)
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
        val th = if (moving) think.floatValue else if (tide == Tide.THINK) 1f else 0f
        val vs = if (moving) vis.floatValue else GemSpec.baseVisible(tide.mode())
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
                shader.setFloatUniform("think", th)
                shader.setFloatUniform("vis", vs)
                val b = ShaderBrush(shader)
                // 只在底部 40% 和上 / 左 / 右三条边带里跑（互不重叠）
                val y0 = size.height * (1f - GemSpec.BOTTOM_AREA)
                if (vs > 0.001f) {
                    drawRect(b, Offset(0f, y0), Size(size.width, size.height - y0))
                    drawRect(b, Offset.Zero, Size(size.width, maxD))
                    drawRect(b, Offset(0f, maxD), Size(maxD, y0 - maxD))
                    drawRect(b, Offset(size.width - maxD, maxD), Size(maxD, y0 - maxD))
                    // 在想时中间那块也跑（顶上那层粉彩）
                    if (th > 0.001f) drawRect(b, Offset(maxD, maxD), Size(size.width - 2 * maxD, y0 - maxD))
                } else if (th > 0.001f) drawRect(b, Offset.Zero, Size(size.width, size.height * 0.62f)) // 在想：只有顶上粉彩
            }.onFailure { Gem.shaderBroken = true; Log.w("ZhishiGem", "shader draw", it) }.isSuccess
            if (ok) return@Canvas
        }
        gemFallback(t, e, corner, gain, dark, th, vs)
    }
}

/** 没有着色器时：顶上粉彩 + 渐变光带 + 底边一团纯色 + 一池往上飘、随波起伏的光点 + 按噪声呼吸的渐变描边（vis：在想时淡出）。 */
private fun DrawScope.gemFallback(t: Float, e: Float, corner: Float, gain: Float, dark: Boolean, think: Float, vis: Float) {
    val w = size.width; val h = size.height
    fun hc(hue: Float, s: Float, a: Float) = Color(GemSpec.argb(hue, s, 1f, a.coerceIn(0f, 1f)))
    // 在想：顶上一层粉彩，整层一个色相慢慢转
    if (think > 0.001f) {
        val wh = GemSpec.washHue(0.5f, t); val ws = if (dark) 0.6f else 0.85f
        drawRect(Brush.verticalGradient(*listOf(0f, 0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f).map { y -> y to hc(wh, ws, GemSpec.washAlpha(y, 0.4f, think, dark)) }.toTypedArray(),
            startY = 0f, endY = h * 0.6f), Offset.Zero, Size(w, h * 0.6f))
    }
    if (vis <= 0.001f) return
    val g = gain * vis
    // 光带：整条宽的竖向渐变（顶上完全透明，没有硬边），高度跟最高的波峰走
    var crestMax = 0f
    for (j in 0..24) crestMax = maxOf(crestMax, GemSpec.crest(j / 24f, t, e))
    val hiTop = h - crestMax * 1.6f * h
    drawRect(Brush.verticalGradient(
        0f to hc(0.695f, 0.1f, 0f), 0.5f to hc(0.695f, if (dark) 0.22f else 0.17f, 0.35f * g), 1f to hc(0.695f, if (dark) 0.6f else 0.46f, 0.9f * g), startY = hiTop, endY = h),
        Offset(0f, hiTop), Size(w, h - hiTop))
    // 底边漂着的一团：黄 → 绿 → 青 → 透明
    val bc = Offset(GemSpec.blobCenter(t) * w, h); val br = w * 0.12f
    drawCircle(Brush.radialGradient(0f to hc(0.18f, 0.7f, 0.7f * g), 0.4f to hc(0.33f, 0.65f, 0.45f * g), 1f to hc(0.5f, 0.6f, 0f), center = bc, radius = br), br, bc)
    // 光点池：每颗按自己的速度从光峰往上飘、左右晃、闪烁、淡出；整片跟着粒子波上下起伏
    val dp1 = 1.dp.toPx(); val o = FloatArray(4)
    val n = (70 + 60 * e).toInt()
    val base = if (dark) hc(0.695f, 0.3f, 1f) else hc(0.695f, 0.5f, 1f)
    for (k in 0 until n) {
        GemSpec.particle(k, t, o)
        if (o[3] < 0.02f) continue
        val u = o[0]
        val y = h - GemSpec.crest(u, t, e) * h - (GemSpec.pWave(u, t, e) + o[1]) * dp1
        val c = if (o[1] < 10f && !dark) Color.White else base
        drawCircle(c.copy(alpha = (o[3] * 0.85f * g).coerceIn(0f, 1f)), o[2] * dp1, Offset(u * w, y))
    }
    // 光边：扫描渐变（颜色按 GemSpec.edgeHue 沿边走，噪声呼吸），粗淡 → 细亮三层；底下再加一层竖向渐变让下半段更亮
    val stops = (0..48).map { k -> val s = k / 48f; s to hc(GemSpec.edgeHue(s, t), if (dark) 0.4f else 0.45f, 0.75f + 0.25f * GemSpec.edgeBreath(s, t)) }
    val sweep = Brush.sweepGradient(*stops.toTypedArray(), center = Offset(w / 2f, h / 2f))
    for ((sw, a) in listOf(18.dp.toPx() * (0.7f + 0.6f * e) to 0.14f * g, 7.dp.toPx() to 0.26f * g, 2.dp.toPx() to 0.75f * vis)) {
        val i = sw / 2f
        drawRoundRect(sweep, Offset(i, i), Size(w - sw, h - sw), CornerRadius((corner - i).coerceAtLeast(0f)), alpha = a, style = Stroke(sw))
    }
    val lowW = 14.dp.toPx() * (0.7f + 0.6f * e)
    drawRoundRect(Brush.verticalGradient(0f to Color.Transparent, 0.5f to hc(0.69f, 0.45f, 0.08f * g), 1f to hc(0.69f, 0.45f, 0.28f * g)),
        Offset(lowW / 2, lowW / 2), Size(w - lowW, h - lowW), CornerRadius((corner - lowW / 2).coerceAtLeast(0f)), style = Stroke(lowW))
}
