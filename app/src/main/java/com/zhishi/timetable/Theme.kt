package com.zhishi.timetable

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * 一份配色（ARGB）。知时 AI Next 没有皮肤了：只有「Native」一套（暖白底 + 墨色字 + 一点琥珀色），浅色 / 深色两份。
 * App 界面和桌面小部件共用。字段名沿用原来的（acc = 琥珀强调色；deep = 原来的「深主色」，现在是墨色（链接、强调字都用墨色，
 * 琥珀色只给选中项和「现在」）；pale = 原来的「浅主色底」，现在是 well；sand = well；track = hairline）。
 */
class Pal(
    val bg: Long, val card: Long, val ink: Long, val soft: Long, val faint: Long,
    val acc: Long, val deep: Long, val pale: Long, val track: Long, val sand: Long,
    val onAcc: Long, val sage: Long, val sagePale: Long, val sageInk: Long, val dark: Boolean,
) {
    fun i(v: Long) = v.toInt()
}

/**
 * 外观：只剩深浅（跟随系统 / 浅色 / 深色），存在 SharedPreferences `look` 的 `mode`。
 * 老版本存的 `skin`、`fav`、`rot*` 都不再读（留在原处不动，也不报错）；云同步 / AI 状态里的 skin 字段原样透传。
 */
object Look {
    /** Native：暖白画布、墨色字、一个琥珀强调色。 */
    val LIGHT = Pal(
        bg = 0xFFF6F6F4, card = 0xFFFFFFFF, ink = 0xFF111113, soft = 0xFF6E6E73, faint = 0xFFB4B4B9,
        acc = 0xFFB4791F, deep = 0xFF111113, pale = 0xFFECECE9, track = 0xFFDCDCD8, sand = 0xFFECECE9,
        onAcc = 0xFFFFFFFF, sage = 0xFF6E6E73, sagePale = 0xFFECECE9, sageInk = 0xFF4A4A4F, dark = false,
    )
    val DARK = Pal(
        bg = 0xFF0B0B0D, card = 0xFF1A1A1D, ink = 0xFFF4F4F2, soft = 0xFFA1A1A6, faint = 0xFF5E5E64,
        acc = 0xFFE9B45C, deep = 0xFFF4F4F2, pale = 0xFF1F1F23, track = 0xFF2A2A2E, sand = 0xFF1F1F23,
        onAcc = 0xFF1A1206, sage = 0xFFA1A1A6, sagePale = 0xFF1F1F23, sageInk = 0xFFC8C8CC, dark = true,
    )
    /** ✦ AI 按钮的光（唯一的主按钮）。 */
    const val GLOW = 0xFFF2C97A
    /** 背景顶部的雾色。 */
    const val MIST = 0xFFDCE5EB

    val MODES = listOf("跟随系统", "浅色", "深色")

    private fun p(c: Context) = c.getSharedPreferences("look", Context.MODE_PRIVATE)

    /** Compose 界面读这两个状态，改了马上重组。 */
    val modeState = mutableStateOf(0)
    val sysDarkState = mutableStateOf(false)

    fun init(c: Context) {
        modeState.value = mode(c)
        sysDarkState.value = sysDark(c)
    }
    /** 容错读法：类型不对 / 越界都退回默认（升级来的老数据不能让启动崩）。 */
    private fun mode(c: Context): Int = (try { p(c).getInt("mode", 0) } catch (x: ClassCastException) { 0 }).let { if (it in 0..2) it else 0 }
    fun sysDark(c: Context) = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun setMode(c: Context, m: Int) { p(c).edit().putInt("mode", m.coerceIn(0, 2)).apply(); modeState.value = m.coerceIn(0, 2); CourseWidgets.safeUpdate(c); CloudSync.localChanged(c) }
    /** 存着的深浅（云同步、AI 状态读这个：后台进程里 modeState 可能还没 init）。 */
    fun storedMode(c: Context): Int = mode(c)
    /** 老版本存的皮肤 id：不再使用，只为云同步 / AI 状态原样透传（没有就是 "chunyu"，和老版本默认一样）。 */
    fun storedSkin(c: Context): String = (try { p(c).getString("skin", null) } catch (x: ClassCastException) { null })?.trim()?.ifEmpty { null } ?: "chunyu"

    /** 当前是不是深色（mode：0 跟随系统、1 浅色、2 深色）。 */
    fun darkFor(mode: Int, sys: Boolean) = when (mode) { 1 -> false; 2 -> true; else -> sys }

    fun pal(dark: Boolean) = if (dark) DARK else LIGHT

    /** 小部件用：不依赖 Compose，直接读存储和系统深色设置。 */
    fun palFor(c: Context): Pal = pal(darkFor(mode(c), sysDark(c)))
}

/** 界面配色：随深浅色变。名字沿用原来的写法（Clay = 琥珀强调色；Sand = well；Track = hairline）。 */
object C {
    private val pal: Pal get() = Look.pal(dark)
    val dark: Boolean get() = Look.darkFor(Look.modeState.value, Look.sysDarkState.value)
    val Cream get() = Color(pal.bg)
    val Card get() = Color(pal.card)
    val Ink get() = Color(pal.ink)
    val Soft get() = Color(pal.soft)
    val Faint get() = Color(pal.faint)
    val Clay get() = Color(pal.acc)
    val ClayDeep get() = Color(pal.deep)
    val ClayPale get() = Color(pal.pale)
    val Track get() = Color(pal.track)
    val Sand get() = Color(pal.sand)
    val OnClay get() = Color(pal.onAcc)
    val Sage get() = Color(pal.sage)
    val SagePale get() = Color(pal.sagePale)
    val SageInk get() = Color(pal.sageInk)
    /** Native 的命名：well（浅灰填充）、hairline（细线）、tertiary（第三级字）。 */
    val Well get() = Sand
    val Hair get() = Track
    val Tert get() = Faint
    /** ✦ 按钮的光。 */
    val Glow get() = Color(Look.GLOW)
    /** 液态玻璃面板的底；要亮边和水光用 Modifier.liquidGlass（Glass.kt）。 */
    val Glass get() = com.zhishi.timetable.Glass.fill(com.zhishi.timetable.Glass.CLEAR)
    /** 稍实一点的玻璃（导航条一档）。 */
    val GlassStrong get() = com.zhishi.timetable.Glass.fill(com.zhishi.timetable.Glass.BAR)
    /** 玻璃的细亮边。 */
    val GlassEdge get() = Color.White.copy(alpha = if (dark) 0.16f else 0.6f)
}

/** 课块配色（底, 字）：Native 不给每门课上彩色，统一 well 底 + 墨色字。 */
fun courseTone(dark: Boolean): Pair<Color, Color> = Look.pal(dark).let { Color(it.sand) to Color(it.ink) }
fun courseToneArgb(pal: Pal): Pair<Int, Int> = pal.i(pal.sand) to pal.i(pal.ink)

/**
 * 老版本的皮肤 / 皮肤轮换设置（prefs `look` 的 skin、rot、rotEvery、fav）：界面已经没有皮肤了，这些值只为
 * 云同步和 AI 状态原样读写（别的设备或 MCP 智能体改了也不报错、不影响显示），容错读法，读不到就是默认值。
 */
object LegacyLook {
    private fun p(c: Context) = c.getSharedPreferences("look", Context.MODE_PRIVATE)
    private fun int(c: Context, k: String, d: Int) = try { p(c).getInt(k, d) } catch (x: ClassCastException) { d }
    fun rotMode(c: Context) = int(c, "rot", 0).coerceIn(0, 2)
    fun rotEvery(c: Context) = int(c, "rotEvery", 1).coerceIn(0, 2)
    fun favs(c: Context): List<String> = ((try { p(c).getString("fav", null) } catch (x: ClassCastException) { null }) ?: "")
        .split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    fun setSkin(c: Context, id: String) { p(c).edit().putString("skin", id).apply(); CloudSync.localChanged(c) }
    fun setRotation(c: Context, mode: Int, every: Int, favs: List<String>) {
        p(c).edit().putInt("rot", mode.coerceIn(0, 2)).putInt("rotEvery", every.coerceIn(0, 2)).putString("fav", favs.joinToString(",")).apply()
        CloudSync.localChanged(c)
    }
}
