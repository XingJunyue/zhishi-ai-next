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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

// ======================================================================
// AI 助手的全屏动效「星尘微光」（2026-12-11 用户写的规格；只参考动效，不用任何外部产品的标志或素材，
// 界面布局和按钮还是 next-17 的「Ivory Tide」）：
// 1. 布局：光只在底部和左下 / 右下角——一道 U 形光晕托住底部输入区（正中贴底一团最亮 + 整条底边一层薄光 + 两个下角沿边往上的两臂，
//    约到 1/3 屏高）；屏高 40% 以上（屏幕中间）一点光都没有。四周光边只留下半段，就是 U 的两臂。
// 2. 颜色：低饱和的霓虹「网格渐变」，从左到右按色相走：左下粉紫 / 薰衣草品红 → 正中冰白（最亮）渐到天蓝 / 亮蓝 → 右下青绿 / 薄荷；
//    彩色团慢慢左右漂（GemSpec.haloHue / hueU）。颜色一律「色相 + 饱和度、明度满」（往白走不往灰走，交界处经过纯色，不发灰）。
// 3. 星尘：光晕里大量极细（0.25–0.95 dp）的发光尘粒：一半纯白高光，一半取所在位置的光晕颜色（淡粉紫 / 淡天蓝 / 淡青绿）。
//    着色器 4 层格子（每格至多一颗），降级 Canvas 用一池尘粒（GemSpec.dust）。
// 4. 动：打开面板 / 开始听时，光晕和星尘从最底边快速往上涌（前沿 0.7 秒内按四次方减速，到约 1/3 屏高时明显慢下来，
//    前沿有一道亮带），之后一直保持完整：慢慢上浮 + 星星一样轻轻闪 + 彩色团漂，直到面板收起。在听时音量让光晕轻轻鼓起、尘粒更亮。
//    next-38（用户：星尘的样子不变，但以前的呼吸和波浪被吞掉了）：光晕有机呼吸（GemSpec.glowBreath，value noise，忽深忽浅、
//    左右不同步：底边光 / 两臂变厚变薄、整体忽明忽暗）；底部多一片「波峰以下的光体」，上沿是两道横向传播的波（GemSpec.wave），
//    沿上沿有一道带色的亮线（浅色底加重，明度满不发灰）；星尘整列跟着波峰上下起伏（GemSpec.ride），在波峰附近更多。
// 5. 在想：光晕 / 星尘 / 光边约 0.9 秒缓入缓出地往下沉着淡掉，同时顶上垂下一层色相慢转的粉彩（两者重叠交接）；离开在想反过来，
//    光晕从 35% 大小轻轻再涌一次。
// API 33+ 用 AGSL 着色器（只在底部 42% 跑，在想时加顶上那块）；更老的 / 着色器出错时用 Canvas 降级。
// 都画在内容后面、不接触摸；只在 AI 面板打开且 App 在前台时逐帧动；系统「去除动画」时画一帧静止的（不涌、不交接）。
// 纯数值在 GemSpec（单测 GemStyleTest）。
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
uniform float sr;
uniform float front;
uniform float pulse;
uniform float streak;
uniform float riseDp;
uniform float boost;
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
// 光晕的有机呼吸（横向 × 时间的 value noise）和流动的波（两道横向传播的正弦）
float gbreath(float u) { return 0.6 * enoise(u, 0.35 * t, 3.0) + 0.4 * enoise(u + 0.37, 0.8 * t + 5.0, 5.0); }
float wave(float u) { return 0.6 * sin(TAU * (1.4 * u - 0.45 * t)) + 0.4 * sin(TAU * (2.6 * u + 0.3 * t) + 2.1); }
float crestY(float s0, float b, float wv) { return 0.135 * sqrt(max(s0, 0.03)) * (0.85 + 0.3 * b) * (1.0 + 0.28 * wv); }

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
half4 over(half4 top, half4 under) { return top + under * (1.0 - top.a); }
// U 形光晕：正中一团 + 底边薄光（随呼吸变厚变薄）+ 两个下角往上的两臂 + 波峰以下的光体（上沿随波起伏）；HALO_TOP（0.40）以上为 0
float halo(float u, float yb, float s0, float b, float wv) {
  if (yb >= 0.40) return 0.0;
  float s = max(s0, 0.03); float x = u - 0.5;
  float und = 1.0 + 0.04 * wv;
  float cy = yb / (0.10 * s * und); float core = exp(-((x / 0.40) * (x / 0.40) + cy * cy));
  float band = exp(-yb / (0.045 * s * (0.8 + 0.4 * b) * (1.0 + 0.15 * wv)));
  float ay = yb / (0.27 * s * (0.9 + 0.2 * b)); float arm = exp(-(0.5 - abs(x)) / 0.085) * exp(-ay * ay);
  float c = crestY(s0, b, wv);
  float body = 1.0 - smoothstep(c - 0.05, c + 0.008, yb);
  float h = 1.0 - (1.0 - core) * (1.0 - 0.75 * band) * (1.0 - 0.8 * arm) * (1.0 - 0.45 * body);
  return h * (1.0 - smoothstep(0.30, 0.40, yb));
}
// 左粉紫 → 中蓝 → 右青绿，彩色团慢慢漂
float hueU(float u) { return u + 0.06 * sin(TAU * 0.05 * t) + 0.04 * sin(TAU * (1.7 * u - 0.07 * t)); }
float haloHue(float u) {
  float h = hueU(u);
  return h < 0.5 ? 0.79 + (0.595 - 0.79) * smoothstep(0.06, 0.5, h) : 0.595 + (0.47 - 0.595) * smoothstep(0.5, 0.94, h);
}
float frontBand(float yb) {
  if (pulse <= 0.0 || yb >= 0.40) return 0.0;
  float d = (yb - front) / 0.035;
  return pulse * exp(-d * d) * (1.0 - smoothstep(0.30, 0.40, yb));
}

half4 main(float2 p) {
  float sd = sdRR(p);
  float inside = clamp(0.5 - sd, 0.0, 1.0);
  if (inside <= 0.0) return half4(0.0);
  half4 col = half4(0.0);
  float u = p.x / size.x;
  float yb = (size.y - p.y) / size.y;
  // ---- 在想：从顶上垂下的一层粉彩，整层一个色相慢慢转，到屏高约 45% 淡没 ----
  float yt = 1.0 - yb;
  if (think > 0.001 && yt < 0.6) {
    float wa = think * (dark > 0.5 ? 0.22 : 0.48) * exp(-max(yt - 0.1, 0.0) / 0.21) * (1.0 - 0.15 * u) * (1.0 - smoothstep(0.45, 0.6, yt));
    col = half4(hsv(0.595 - t / 14.4 - 0.06 * (u - 0.5), dark > 0.5 ? 0.6 : 0.85, 1.0) * wa, wa);
  }
  if (yb < 0.42 && vis > 0.001) {
    float hue = haloHue(u);
    float gb = gbreath(u); float wv = wave(u);
    float cr = crestY(sr, gb, wv);
    float tfade = 1.0 - smoothstep(0.30, 0.40, yb);
    // ---- U 形光晕（正中冰白，往外到低饱和的霓虹色；有机呼吸、上沿随波起伏）+ 涌出时前沿的亮带 ----
    float hh = halo(u, yb, sr, gb, wv);
    float fb = frontBand(yb);
    float ax = (u - 0.5) / 0.5; float by = yb / (0.30 * max(sr, 0.03)); float dd0 = sqrt(ax * ax + by * by);
    float sat = (dark > 0.5 ? 0.04 + 0.46 * smoothstep(0.12, 0.8, dd0) : 0.12 + 0.48 * smoothstep(0.10, 0.75, dd0)) * (1.0 - 0.6 * fb);
    float ha = clamp(pow(clamp(hh + 0.5 * fb, 0.0, 1.0), 0.85) * 0.97 * (0.82 + 0.18 * e) * (0.8 + 0.28 * gb), 0.0, 1.0) * vis;
    col = over(half4(hsv(hue, sat, 1.0) * ha, ha), col);
    // ---- 波峰亮线：沿着起伏的上沿，浅色底上带色（明度满，不发灰）----
    float dcr = yb - cr;
    float rim = 0.7 * exp(-(dcr / 0.010) * (dcr / 0.010)) + 0.3 * exp(-(dcr / 0.03) * (dcr / 0.03));
    float rma = rim * (dark > 0.5 ? 0.30 : 0.42) * (0.8 + 0.28 * gb) * tfade * vis * clamp(2.0 * sr, 0.0, 1.0);
    col = over(half4(hsv(hue, dark > 0.5 ? 0.30 : 0.50, 1.0) * rma, rma), col);
    // ---- 光边：只留下半段（U 的两臂），颜色跟着同一位置的光晕 ----
    float depth = max(-sd, 0.0);
    if (depth < maxD) {
      float s = perim(p);
      float br = breath(s);
      float lo = 1.0 - clamp(yb, 0.0, 1.0); lo = 0.35 + 0.65 * lo * lo;
      float ev = (1.0 - smoothstep(0.16, 0.40, yb)) * clamp(sr, 0.0, 1.0);
      float th = dp * (4.0 + 10.0 * br) * (0.7 + 0.6 * e) * (0.55 + 0.75 * lo);
      float fade = 1.0 - smoothstep(maxD * 0.6, maxD, depth);
      float ba = exp(-depth / max(th, 1.0)) * 0.55 * gain * fade * lo * (0.75 + 0.5 * br) * vis * ev;
      col = over(half4(hsv(hue, dark > 0.5 ? 0.50 : 0.45, 1.0) * ba, ba), col);
      float ra = exp(-depth / (1.1 * dp)) * (0.5 + 0.45 * lo) * vis * ev;
      col = over(half4(hsv(hue, dark > 0.5 ? 0.25 : 0.35, 1.0) * ra, ra), col);
    }
    // ---- 星尘：4 层格子，慢慢上浮 + 涌出时跟着前沿冲上去（riseDp），只在放宽的光晕里看得见 ----
    float dcm = (yb - crestY(sr * 1.25, gb, wv)) / 0.04;
    float dm = clamp(smoothstep(0.03, 0.35, halo(u, yb, sr * 1.25, gb, wv)) + 0.5 * exp(-dcm * dcm) * tfade + fb, 0.0, 1.0);
    if (dm > 0.002) {
      // 星尘随波起伏：整列跟着波峰上下（ride，dp），同时慢慢上浮
      float x = p.x / dp; float y = yb * size.y / dp - 0.135 * sqrt(max(sr, 0.03)) * 0.28 * wv * size.y / dp;
      float pa = 0.0; float3 pc = float3(1.0);
      for (int L = 0; L < 4; L++) {
        float lf = float(L);
        float cs = 6.0 + 2.5 * lf;
        float yy = y - (14.0 + 5.0 * lf) * t - (0.8 + 0.15 * lf) * riseDp;
        float i = floor(x / cs); float j = floor(yy / cs);
        float jw = mod(j, 251.0);
        if (hash(float2(i + 17.0 * lf, jw)) <= 0.35 + 0.3 * e) {
          float h2 = hash(float2(i + 3.1, jw + 7.7 * lf + 1.0)); float h3 = hash(float2(i + 9.4 * lf, jw - 4.2));
          float h4 = hash(float2(i + 5.3, jw + 2.9 * lf)); float h5 = hash(float2(i + 1.7 * lf, jw + 3.3));
          float px = (i + 0.3 + 0.4 * h2) * cs + 0.22 * cs * sin(TAU * (0.11 * t + h3));
          float py = (j + 0.3 + 0.4 * h3) * cs;
          float2 dv = float2(x - px, (yy - py) / (1.0 + 3.0 * streak));
          float d = length(dv);
          float r = 0.25 + 0.6 * h4 * h4 + 0.1 * e;
          float m = clamp((r - d) * dp + 0.5, 0.0, 1.0) + 0.35 * exp(-d * d / (r * r * 6.0));
          float tw = 0.3 + 0.7 * pow(0.5 + 0.5 * sin(TAU * ((0.3 + 0.7 * h2) * t + h4)), 3.0);
          float v = min(m, 1.0) * tw;
          if (v > pa) { pa = v; pc = h5 < 0.5 ? float3(1.0) : hsv(haloHue(px * dp / size.x), dark > 0.5 ? 0.30 : 0.45, 1.0); }
        }
      }
      float da = clamp(pa * dm * boost * (dark > 0.5 ? 0.9 : 0.95), 0.0, 1.0) * vis;
      col = over(half4(pc * da, da), col);
    }
  }
  return col * inside;
}
"""
}

internal fun Tide.mode() = when (this) { Tide.IDLE -> GemSpec.Mode.IDLE; Tide.LISTEN -> GemSpec.Mode.LISTEN; Tide.THINK -> GemSpec.Mode.THINK }

/**
 * AI 面板的全屏动效层：放在内容后面、铺满。edge = 面板盖住整个窗口（用屏幕圆角）。
 * 自己逐帧动：只在组合里（面板打开）且 App 在前台时；去除动画时静止（不涌、不交接）。
 * 涌出：进组合（打开面板）时从 0 长出来；进「在听」时光晕保持、亮带和星尘再往上涌一次；离开「在想」时从 35% 轻轻再涌一次。
 */
@Composable
internal fun GemAura(tide: Tide, edge: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val moving = remember { GemSpec.animate(Gem.reducedMotion(ctx)) }
    val time = remember { mutableFloatStateOf(3f) }
    val energy = remember { mutableFloatStateOf(GemSpec.energyTarget(tide.mode(), 0f)) }
    val think = remember { mutableFloatStateOf(if (tide == Tide.THINK) 1f else 0f) }
    val vis = remember { mutableFloatStateOf(GemSpec.baseVisible(tide.mode())) }
    // 涌出：触发后多少秒（真实时间）、从多大开始、这次涌出的亮带强度、累计走过的距离（屏高比例，星尘跟着冲）
    val surgeT = remember { mutableFloatStateOf(if (moving) 0f else 10f) }
    val reach0 = remember { mutableFloatStateOf(if (moving) 0f else 1f) }
    val pulseK = remember { mutableFloatStateOf(1f) }
    val riseF = remember { mutableFloatStateOf(0f) }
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
        var lastMode = tideNow.mode()
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1e9f).coerceIn(0f, 0.1f); last = now
                val m = tideNow.mode()
                if (m != lastMode) {
                    val cur = GemSpec.reach(surgeT.floatValue, reach0.floatValue)
                    if (m == GemSpec.Mode.LISTEN && lastMode != GemSpec.Mode.THINK) { surgeT.floatValue = 0f; reach0.floatValue = cur; pulseK.floatValue = 1f }
                    else if (lastMode == GemSpec.Mode.THINK && m != GemSpec.Mode.THINK) { surgeT.floatValue = 0f; reach0.floatValue = 0.35f; pulseK.floatValue = 0.6f }
                    lastMode = m
                }
                sp += (GemSpec.speed(m) - sp) * (1f - kotlin.math.exp(-3f * dt))
                time.floatValue += dt * sp
                val f0 = GemSpec.front(surgeT.floatValue)
                surgeT.floatValue += dt
                riseF.floatValue += GemSpec.front(surgeT.floatValue) - f0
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
        val th = if (moving) GemSpec.eased(think.floatValue) else if (tide == Tide.THINK) 1f else 0f
        val vs = if (moving) GemSpec.eased(vis.floatValue) else GemSpec.baseVisible(tide.mode())
        val tau = surgeT.floatValue
        val sr = GemSpec.reach(tau, reach0.floatValue) * GemSpec.swell(e) * GemSpec.sink(vs)
        val front = GemSpec.front(tau)
        val pulse = GemSpec.pulse(tau) * pulseK.floatValue
        val streak = if (tau < GemSpec.SURGE_S) GemSpec.streak(tau) * pulseK.floatValue else 0f
        val dp1 = 1.dp.toPx()
        val riseDp = riseF.floatValue * size.height / dp1
        val boost = GemSpec.dustBoost(e)
        val corner = (cornerPx ?: (if (edge) 36.dp else 20.dp).toPx()).coerceAtMost(minOf(size.width, size.height) / 2f)
        val gain = GemSpec.gain(dark, e)
        val maxD = minOf(GemSpec.EDGE_DP.dp.toPx(), size.width / 2f, size.height / 2f)
        if (Build.VERSION.SDK_INT >= 33 && shader != null && !Gem.shaderBroken) {
            val ok = runCatching {
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("t", t)
                shader.setFloatUniform("e", e)
                shader.setFloatUniform("dp", dp1)
                shader.setFloatUniform("radius", corner)
                shader.setFloatUniform("dark", if (dark) 1f else 0f)
                shader.setFloatUniform("maxD", maxD)
                shader.setFloatUniform("gain", gain)
                shader.setFloatUniform("think", th)
                shader.setFloatUniform("vis", vs)
                shader.setFloatUniform("sr", sr)
                shader.setFloatUniform("front", front)
                shader.setFloatUniform("pulse", pulse)
                shader.setFloatUniform("streak", streak)
                shader.setFloatUniform("riseDp", riseDp)
                shader.setFloatUniform("boost", boost)
                val b = ShaderBrush(shader)
                // 只在底部 42% 跑；在想时再加顶上那块（粉彩），两块不重叠
                val y0 = size.height * (1f - GemSpec.BOTTOM_AREA)
                if (vs > 0.001f) drawRect(b, Offset(0f, y0), Size(size.width, size.height - y0))
                if (th > 0.001f) drawRect(b, Offset.Zero, Size(size.width, y0))
            }.onFailure { Gem.shaderBroken = true; Log.w("ZhishiGem", "shader draw", it) }.isSuccess
            if (ok) return@Canvas
        }
        gemFallback(t, e, corner, gain, dark, th, vs, sr, front, pulse, riseDp, boost)
    }
}

/** 在一个图层里画 body，再用竖向渐变当遮罩（离底 fullYb 以下不透明，到 topYb 淡完）。 */
private fun DrawScope.lowMasked(fullYb: Float, topYb: Float, body: DrawScope.() -> Unit) {
    val h = size.height
    drawIntoCanvas { c ->
        c.saveLayer(Rect(0f, h * (1f - topYb), size.width, h), Paint())
        body()
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = h * (1f - topYb), endY = h * (1f - fullYb)),
            Offset(0f, h * (1f - topYb)), Size(size.width, h * topYb), blendMode = BlendMode.DstIn)
        c.restore()
    }
}

/** 没有着色器时：顶上粉彩 + 横向色相渐变的 U 形光晕（底边光、正中冰白一团、两个下角往上的两臂）+ 一池星尘 + 下半段光边。 */
private fun DrawScope.gemFallback(t: Float, e: Float, corner: Float, gain: Float, dark: Boolean, think: Float, vis: Float,
                                  sr: Float, front: Float, pulse: Float, riseDp: Float, boost: Float) {
    val w = size.width; val h = size.height
    fun hc(hue: Float, s: Float, a: Float) = Color(GemSpec.argb(hue, s, 1f, a.coerceIn(0f, 1f)))
    if (think > 0.001f) {
        val wh = GemSpec.washHue(0.5f, t); val ws = if (dark) 0.6f else 0.85f
        drawRect(Brush.verticalGradient(*listOf(0f, 0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f).map { y -> y to hc(wh, ws, GemSpec.washAlpha(y, 0.4f, think, dark)) }.toTypedArray(),
            startY = 0f, endY = h * 0.6f), Offset.Zero, Size(w, h * 0.6f))
    }
    if (vis <= 0.001f) return
    val b0 = GemSpec.glowBreath(0.5f, t)
    val g = GemSpec.haloAlpha(1f, e, b0) * vis
    val s = sr.coerceAtLeast(0.03f)
    val sat = if (dark) 0.46f else 0.55f
    fun hueBrush(sat0: Float, a: Float) = Brush.horizontalGradient(*(0..12).map { k -> val u = k / 12f; u to hc(GemSpec.haloHue(u, t), sat0, a) }.toTypedArray())
    // 波峰：起伏的上沿（随呼吸变厚变薄、随波往前流）——下面一片光体，上沿一道带色的亮线
    val crest = androidx.compose.ui.graphics.Path(); val body = androidx.compose.ui.graphics.Path()
    body.moveTo(0f, h)
    for (k in 0..48) {
        val u = k / 48f; val y = h * (1f - GemSpec.crestY(u, t, sr).coerceAtMost(GemSpec.HALO_TOP))
        if (k == 0) crest.moveTo(0f, y) else crest.lineTo(u * w, y)
        body.lineTo(u * w, y)
    }
    body.lineTo(w, h); body.close()
    drawPath(body, hueBrush(sat, 0.40f * g))
    val rimA = GemSpec.rimAlpha(dark) * GemSpec.breathGlow(b0) * vis * (2f * sr).coerceIn(0f, 1f)
    drawPath(crest, hueBrush(GemSpec.rimSat(dark), 1f), alpha = 0.3f * rimA, style = Stroke(10.dp.toPx()))
    drawPath(crest, hueBrush(GemSpec.rimSat(dark), 1f), alpha = 0.8f * rimA, style = Stroke(2.dp.toPx()))
    // 底边光（横向色相，随呼吸变厚变薄）
    val bandTop = (0.16f * s * GemSpec.breathSize(b0)).coerceAtMost(GemSpec.HALO_TOP)
    lowMasked(0f, bandTop) { drawRect(hueBrush(sat, g), Offset(0f, h * (1f - bandTop)), Size(w, h * bandTop)) }
    // 两臂：左下粉紫、右下青绿，沿边往上
    val armTop = (0.30f * s).coerceAtMost(GemSpec.HALO_TOP)
    lowMasked(0.04f * s, armTop) {
        val aw = w * 0.2f
        drawRect(Brush.horizontalGradient(0f to hc(GemSpec.haloHue(0f, t), sat, 0.85f * g), 1f to hc(GemSpec.haloHue(0.2f, t), sat, 0f), startX = 0f, endX = aw),
            Offset(0f, h * (1f - armTop)), Size(aw, h * armTop))
        drawRect(Brush.horizontalGradient(0f to hc(GemSpec.haloHue(0.8f, t), sat, 0f), 1f to hc(GemSpec.haloHue(1f, t), sat, 0.85f * g), startX = w - aw, endX = w),
            Offset(w - aw, h * (1f - armTop)), Size(aw, h * armTop))
        // 光边（下半段）
        for ((sw, a) in listOf(14.dp.toPx() * (0.7f + 0.6f * e) to 0.3f * g, 2.dp.toPx() to 0.8f * vis)) {
            val i = sw / 2f
            drawRoundRect(hueBrush(if (dark) 0.4f else 0.42f, 1f), Offset(i, i), Size(w - sw, h - sw), CornerRadius((corner - i).coerceAtLeast(0f)), alpha = a, style = Stroke(sw))
        }
    }
    // 正中冰白一团（扁椭圆）
    val coreH = 0.13f * s * h
    scale(1f, coreH / (0.42f * w), Offset(w / 2f, h)) {
        drawCircle(Brush.radialGradient(0f to hc(GemSpec.HUE_C, if (dark) 0.03f else 0.10f, 0.95f * g), 0.5f to hc(GemSpec.HUE_C, 0.35f, 0.45f * g),
            1f to hc(GemSpec.HUE_C, 0.5f, 0f), center = Offset(w / 2f, h), radius = 0.42f * w), 0.42f * w, Offset(w / 2f, h))
    }
    // 涌出前沿的亮带
    if (pulse > 0.01f) {
        val fy = h * (1f - front); val bw = 0.035f * h
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.5f to hc(GemSpec.HUE_C, 0.1f, 0.5f * pulse * g), 1f to Color.Transparent, startY = fy - bw, endY = fy + bw),
            Offset(0f, fy - bw), Size(w, 2 * bw))
    }
    // 星尘
    val dp1 = 1.dp.toPx(); val o = FloatArray(5); val col = FloatArray(2)
    val topDp = GemSpec.HALO_TOP * h / dp1
    val n = (160 + 60 * e).toInt()
    for (k in 0 until n) {
        GemSpec.dust(k, t, riseDp, topDp, o)
        val u = o[0]
        o[1] += GemSpec.ride(u, t, sr, h / dp1)       // 随波起伏
        val yb = o[1] * dp1 / h
        val a = o[3] * GemSpec.dustMask(u, yb, t, sr, front, pulse) * boost * vis * (if (dark) 0.9f else 0.95f)
        if (a < 0.02f) continue
        GemSpec.dustColor(o[4], u, t, dark, col)
        drawCircle(hc(col[0], col[1], a), o[2] * dp1, Offset(u * w, h - o[1] * dp1))
    }
}
