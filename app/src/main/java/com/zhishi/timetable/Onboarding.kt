package com.zhishi.timetable

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs

/*
 * 新手引导（知时 AI Next，2026-12 重做）：整屏的 Native（暖白画布、液态玻璃面板、墨色胶囊主按钮、34sp 大标题、每页一个「主角」图），
 * AI 那一页渐变成 Ivory Tide（象牙纸、衬线字、底部潮水）。7 页，左右滑或点「下一步」，顶上进度点，随时「跳过」。
 * 每一页都能直接动手：导入（打开导入菜单 / 教务导入 / 加课）、调「现在是第几周」和总周数（直接写进去）、看节次时间（跳过去改）、
 * 设 AI 接口、加待办、把小部件放到桌面。跳去做事时引导收起，底部留「继续新手引导」胶囊（Tour.leaveFor / Tour.resume）。
 * 权限不在引导里要：通知等第一次给待办开提醒时、麦克风等第一次说话时才问，这里只说一句。
 * 小提示 Tips：第一次进课表、第一次打开 AI 助手各一条，可关掉，关了不再出现。
 */

/** 盖在主界面上的引导：新手引导（整屏）/ 新功能（整屏，简单的几页）；引导收起着时底部的「继续新手引导」。 */
@Composable
fun TourHost() {
    val which = Tour.show.value
    val c = LocalContext.current
    var lastWhich by remember { mutableStateOf("first") }
    if (which != null) lastWhich = which
    AnimatedVisibility(which != null, enter = fadeIn(tween(260)), exit = fadeOut(tween(200))) {
        val w = lastWhich
        if (w == "first") OnboardingFlow() else WhatsNewFlow(Tour.pages(c, w)) { Tour.done(c, w) }
    }
    val r = Tour.resume.value
    if (which == null && r != null && Nav.fullScreen.value == 0 && !AiChat.open.value) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        ResumePill(r, onGo = { Tour.open(c, r) }, onClose = { Tour.done(c, "first") })
    }
}

/** 「继续新手引导 · 3 / 7」：浮在导航条上面的一颗玻璃胶囊。 */
@Composable
private fun ResumePill(at: Int, onGo: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.navigationBarsPadding().padding(bottom = 96.dp).liquidGlass(CircleShape, Glass.THICK, shadow = 10.dp)
        .padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(CircleShape).clickable { onGo() }.padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("继续新手引导"), fontSize = 14.sp, color = C.Ink, fontWeight = FontWeight.SemiBold)
            Text("  ${at + 1} / ${Tour.FIRST.size}", fontSize = 13.sp, color = C.Faint)
        }
        Box(Modifier.size(34.dp).clip(CircleShape).semantics { contentDescription = tr("结束新手引导") }.clickable { onClose() }, contentAlignment = Alignment.Center) {
            Text("✕", fontSize = 12.sp, color = C.Faint)
        }
    }
}

// =====================================================================================================
// 新手引导
// =====================================================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OnboardingFlow() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val pages = Tour.FIRST
    val pager = rememberPagerState(initialPage = Tour.page.value.coerceIn(0, pages.size - 1), pageCount = { pages.size })
    LaunchedEffect(pager.currentPage) { Tour.page.value = pager.currentPage; Hooks.log("TOUR page ${pager.currentPage + 1} ${pages[pager.currentPage].mark}") }
    // 测试钩子 / 「继续」：外面改了 Tour.page 就翻过去
    LaunchedEffect(Tour.page.value) { if (Tour.page.value != pager.currentPage) pager.scrollToPage(Tour.page.value.coerceIn(0, pages.size - 1)) }
    BackHandler { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } else Tour.done(c, "first") }
    // 象牙纸的程度：越靠近 AI 那一页越像 Ivory Tide
    val aiAt = Tour.indexOf("ai")
    val ivory by remember { derivedStateOf { (1f - abs(pager.currentPage + pager.currentPageOffsetFraction - aiAt)).coerceIn(0f, 1f) } }
    val bg = lerp(C.Cream, Ivory.paper, ivory)
    val leave: (String?) -> Unit = { open -> Tour.leaveFor(c, pager.currentPage, open) }
    // 记数据版本：从别处改完回来时页面重读（课程数、第几周、AI 是否设置好）
    var ver by remember { mutableStateOf(0) }

    Box(Modifier.fillMaxSize().background(bg).clickable(enabled = true, indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {}) {
        // Native 的雾和暖光；AI 页淡出，换成底部的潮水
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - ivory }) { Backdrop() }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.45f).graphicsLayer { alpha = ivory }
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.55f to Ivory.SAND.copy(alpha = 0.4f * if (C.dark) 0.4f else 1f), 1f to Ivory.SAND.copy(alpha = 0.9f * if (C.dark) 0.4f else 1f))))
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // 顶上：进度点 + 跳过
            Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 24.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                ProgressDots(pages.size, pager, Modifier.weight(1f), ink = lerp(C.Ink, Ivory.ink, ivory), track = lerp(C.Hair, Ivory.hair, ivory))
                Text(tr("跳过"), fontSize = 15.sp, color = lerp(C.Soft, Ivory.reply, ivory), modifier = Modifier.clip(RoundedCornerShape(12.dp))
                    .semantics { contentDescription = tr("跳过") }.clickable { Hooks.log("TOUR skip"); Tour.done(c, "first") }.padding(horizontal = 14.dp, vertical = 10.dp))
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1, key = { pages[it].mark }) { k ->
                val pg = pages[k]
                val shown = pager.currentPage == k
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                    Spacer(Modifier.height(8.dp))
                    Stagger(shown, 0) { Hero(pg.mark, ver) { ver++ } }
                    Spacer(Modifier.height(26.dp))
                    Stagger(shown, 1) {
                        if (pg.mark == "ai") Text(tr(pg.title), fontFamily = Ivory.serif, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold, color = Ivory.ink)
                        else Text(tr(pg.title), fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, color = C.Ink)
                    }
                    Stagger(shown, 2) {
                        Text(tr(pg.body), fontSize = 15.sp, lineHeight = 23.sp, color = if (pg.mark == "ai") Ivory.reply else C.Soft,
                            fontFamily = if (pg.mark == "ai") Ivory.serif else FontFamily.Default, modifier = Modifier.padding(top = 10.dp))
                    }
                    Stagger(shown, 3) { Column(Modifier.padding(top = 18.dp)) { PageBody(pg.mark, ver, leave) { ver++ } } }
                    Spacer(Modifier.height(24.dp))
                }
            }
            // 底部：上一步 + 主按钮（导入页没课时主按钮就是「现在导入」）
            val cur = pages[pager.currentPage].mark
            val last = pager.currentPage == pages.size - 1
            val noCourses = remember(ver, cur) { Onb.courseCount(c) == 0 }
            val primary = when {
                last -> tr("开始使用")
                cur == "import" && noCourses -> tr("现在导入")
                else -> tr("下一步")
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val secondary = when {
                    cur == "import" && noCourses -> tr("稍后再说")
                    pager.currentPage > 0 -> tr("上一步")
                    else -> null
                }
                if (secondary != null) Text(secondary, fontSize = 15.sp, color = lerp(C.Soft, Ivory.reply, ivory), modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                    scope.launch { if (cur == "import" && noCourses) pager.animateScrollToPage(pager.currentPage + 1) else pager.animateScrollToPage(pager.currentPage - 1) }
                }.padding(horizontal = 14.dp, vertical = 14.dp))
                Spacer(Modifier.width(8.dp))
                OnbPrimary(primary, ink = lerp(C.Ink, Ivory.button, ivory), on = lerp(C.Cream, Ivory.onButton, ivory), modifier = Modifier.weight(1f)) {
                    when {
                        last -> { Hooks.log("TOUR done"); Tour.done(c, "first") }
                        cur == "import" && noCourses -> leave("table:8")
                        else -> scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    }
                }
            }
        }
    }
}

/** 主按钮：墨色实心胶囊（AI 页跟着变成 Ivory 的墨色）。 */
@Composable
private fun OnbPrimary(text: String, ink: Color, on: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(54.dp).semantics { contentDescription = text }
        .glassButton(CircleShape, fill = ink, shadow = 6.dp, lens = LensSpec(band = 16.dp, strength = 0.5f)) { onClick() },
        contentAlignment = Alignment.Center) {
        AnimatedContent(text, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "cta") { t ->
            Text(t, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp, color = on, style = LocalTextStyle.current.copy(shadow = null))
        }
    }
}

/** 进度点：当前页是一段拉长的墨色胶囊，跟着手指滑动伸缩。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProgressDots(n: Int, pager: PagerState, modifier: Modifier, ink: Color, track: Color) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (k in 0 until n) {
            val d = abs(pager.currentPage + pager.currentPageOffsetFraction - k).coerceIn(0f, 1f)
            val w = 7.dp + 15.dp * (1f - d)
            Box(Modifier.size(w, 7.dp).clip(CircleShape).background(lerp(ink, track, d)))
        }
    }
}

/** 进场：第 i 块晚一点浮上来（翻到这一页时）。 */
@Composable
private fun Stagger(shown: Boolean, i: Int, content: @Composable () -> Unit) {
    val a = remember { Animatable(if (shown) 0f else 1f) }
    LaunchedEffect(shown) {
        if (shown) { a.snapTo(0f); kotlinx.coroutines.delay(60L * i); a.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 260f)) }
    }
    Box(Modifier.graphicsLayer { alpha = a.value.coerceIn(0f, 1f); translationY = (1f - a.value) * 36f }) { content() }
}

/** 引导里用到的读数（都从真实存储读，不编）。 */
object Onb {
    fun courseCount(c: Context) = try { Term.desired(c).filter { it.kind == "course" }.map { it.name }.toSet().size } catch (x: Exception) { 0 }
    fun aiHost(c: Context): String = try { android.net.Uri.parse(Ai.settings(c).base).host ?: "" } catch (x: Exception) { "" }
    /** 第 1 周周一的日期「9月1日」这样的写法（月 / 日）。 */
    fun dateOf(epochDay: Long): Pair<Int, Int> {
        val k = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")); k.timeInMillis = epochDay * 86_400_000L
        return (k.get(Calendar.MONTH) + 1) to k.get(Calendar.DAY_OF_MONTH)
    }
}

// ---------------- 每一页的主角图 ----------------

@Composable
private fun Hero(id: String, ver: Int, changed: () -> Unit) {
    when (id) {
        "hello" -> HelloHero()
        "import" -> ImportHero(ver)
        "term" -> WeekHero(ver, changed)
        "ai" -> AiHero()
        "todo" -> TodoHero()
        "widget" -> WidgetHero()
        else -> ReadyHero()
    }
}

/** 第一页：应用图标 + 一块「正在上」的样子（示例，不是你的课）。 */
@Composable
private fun HelloHero() {
    Column(Modifier.fillMaxWidth()) {
        AppIcon(84.dp)
        Column(Modifier.padding(top = 22.dp).fillMaxWidth().liquidGlass(RoundedCornerShape(26.dp), shadow = 8.dp).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(C.Clay, 7.dp); Spacer(Modifier.width(8.dp))
                Text(tr("正在上"), fontSize = 13.sp, color = C.Clay, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(tr("示例"), fontSize = 11.sp, color = C.Faint)
            }
            Text(tr("高等数学"), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
                HeroNumber("32", tr("分钟"), size = 44.sp)
                Text("  " + tr("还剩"), fontSize = 13.sp, color = C.Soft, modifier = Modifier.padding(bottom = 8.dp))
            }
            Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
            Text(tr("B201 · 9:50 下课 · 下一节 大学英语"), fontSize = 13.sp, color = C.Soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 导入：四种来源排成一个小的「从哪来」图。 */
@Composable
private fun ImportHero(ver: Int) {
    val c = LocalContext.current
    val n = remember(ver) { Onb.courseCount(c) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // 四种来源错落排开，汇到右边的课表
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(tr("教务系统"), tr("截图"), "ICS", tr("手动")).forEachIndexed { i, t ->
                Text(t, fontSize = 13.sp, color = C.Ink, fontWeight = FontWeight.Medium, maxLines = 1,
                    modifier = Modifier.padding(start = if (i % 2 == 1) 22.dp else 0.dp).liquidGlass(CircleShape, shadow = 4.dp).padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
        Text("→", fontSize = 22.sp, color = C.Faint, modifier = Modifier.padding(horizontal = 10.dp))
        Box(Modifier.size(96.dp).liquidGlass(RoundedCornerShape(26.dp), shadow = 8.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TabGlyph("table", C.Ink, 30.dp)
                Text(if (n > 0) tr("{0} 门课", n) else tr("课表"), fontSize = 11.sp, color = if (n > 0) C.Ink else C.Faint, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** 第几周：大号数字（琥珀色 = 「现在」）+ − / ＋，改了马上写进去。 */
@Composable
private fun WeekHero(ver: Int, changed: () -> Unit) {
    val c = LocalContext.current
    var set by remember(ver) { mutableStateOf(Term.termStart(c) >= 0) }
    var wk by remember(ver) { mutableStateOf((Term.weekNow(c) ?: 1).coerceIn(1, 30)) }
    fun apply(n: Int) { wk = n.coerceIn(1, 30); Term.setWeekNow(c, wk); set = true; changed() }
    Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(28.dp), shadow = 8.dp).padding(horizontal = 20.dp, vertical = 18.dp)) {
        Text(tr("现在是第几周"), fontSize = 13.sp, color = C.Soft)
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(wk, transitionSpec = {
                val up = targetState > initialState
                (slideInVertically { if (up) it / 2 else -it / 2 } + fadeIn()) togetherWith (slideOutVertically { if (up) -it / 2 else it / 2 } + fadeOut())
            }, label = "wk") { n -> HeroNumber("$n", null, size = 72.sp, color = if (set) C.Clay else C.Faint) }
            Spacer(Modifier.weight(1f))
            CircleBtn(tr("少一周"), size = 48.dp, onClick = { apply(wk - 1) }) { Text("−", fontSize = 22.sp, color = C.Ink) }
            Spacer(Modifier.width(10.dp))
            CircleBtn(tr("多一周"), size = 48.dp, onClick = { apply(wk + 1) }) { PlusGlyph(C.Ink, 18.dp) }
        }
        if (set) {
            val (m, d) = Onb.dateOf(Term.termStart(c))
            Text(tr("第 1 周从 {0} 月 {1} 日（周一）开始", m, d), fontSize = 13.sp, color = C.Soft, modifier = Modifier.padding(top = 4.dp))
        } else Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("还没设开学日期"), fontSize = 13.sp, color = C.Soft, modifier = Modifier.weight(1f))
            Text(tr("就是第 1 周"), fontSize = 13.sp, color = C.Ink, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).background(C.Well).clickable { apply(1) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

/** AI：象牙纸上三句大号衬线的例子 + 胶囊里的三颗圆（＋ / 墨色主按钮 / ✕），主按钮轻轻呼吸。 */
@Composable
private fun AiHero() {
    val breathe = rememberInfiniteTransition(label = "onbAi").animateFloat(1f, 1.06f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "b")
    Column(Modifier.fillMaxWidth()) {
        for (t in listOf(tr("周三第 5–6 节加一节机器学习"), tr("明天交实验报告，提前一小时提醒我"), tr("这周有哪些待办快到期了？")))
            Text("“$t”", fontFamily = Ivory.serif, fontSize = 20.sp, lineHeight = 28.sp, color = Ivory.ink, modifier = Modifier.padding(vertical = 5.dp))
        Row(Modifier.padding(top = 16.dp).align(Alignment.CenterHorizontally).clip(CircleShape).background(Ivory.paper.copy(alpha = 0.7f)).border(1.dp, Ivory.hair, CircleShape)
            .padding(8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape).border(1.dp, Ivory.hair, CircleShape), contentAlignment = Alignment.Center) { Text("＋", fontSize = 20.sp, color = Ivory.ink) }
            Box(Modifier.size(64.dp).graphicsLayer { scaleX = breathe.value; scaleY = breathe.value }.clip(CircleShape).background(Ivory.button), contentAlignment = Alignment.Center) {
                MicGlyph(Ivory.onButton)
            }
            Box(Modifier.size(52.dp).clip(CircleShape).border(1.dp, Ivory.hair, CircleShape), contentAlignment = Alignment.Center) { Text("✕", fontSize = 16.sp, color = Ivory.ink) }
        }
    }
}

/** 一个麦克风（细线）。 */
@Composable
private fun MicGlyph(col: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
        val w = size.width; val sw = w * 0.09f
        val st = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawRoundRect(col, Offset(w * 0.35f, w * 0.08f), androidx.compose.ui.geometry.Size(w * 0.3f, w * 0.52f), androidx.compose.ui.geometry.CornerRadius(w * 0.15f), style = st)
        drawArc(col, 0f, 180f, false, Offset(w * 0.22f, w * 0.3f), androidx.compose.ui.geometry.Size(w * 0.56f, w * 0.5f), style = st)
        drawLine(col, Offset(w * 0.5f, w * 0.8f), Offset(w * 0.5f, w * 0.93f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** 待办和日历：两个小数 + 两行待办（示例）+ 一周的小日历（今天是暖光圆）。 */
@Composable
private fun TodoHero() {
    Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(26.dp), shadow = 8.dp).padding(18.dp)) {
        Row {
            Column(Modifier.weight(1f)) { Text(tr("今天到期"), fontSize = 12.sp, color = C.Soft); HeroNumber("2", tr("项"), size = 36.sp) }
            Column(Modifier.weight(1f)) { Text(tr("本周"), fontSize = 12.sp, color = C.Soft); HeroNumber("5", tr("项"), size = 36.sp) }
        }
        for ((t, s) in listOf(tr("实验报告") to tr("今天 23:59 · 大学物理"), tr("背单词") to tr("明天 · 每天"))) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).clip(CircleShape).border(1.5.dp, C.Faint, CircleShape))
            Spacer(Modifier.width(12.dp))
            Column { Text(t, fontSize = 15.sp, color = C.Ink, fontWeight = FontWeight.Medium); Text(s, fontSize = 12.sp, color = C.Faint) }
        }
        Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (d in 1..7) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val today = d == 3
                Box(Modifier.size(30.dp).clip(CircleShape).background(if (today) C.Glow else Color.Transparent), contentAlignment = Alignment.Center) {
                    Text("${d + 7}", fontSize = 13.sp, color = C.Ink, fontWeight = if (today) FontWeight.Bold else FontWeight.Normal)
                }
                Box(Modifier.padding(top = 3.dp).size(4.dp).clip(CircleShape).background(if (d in setOf(1, 3, 4)) C.Soft else Color.Transparent))
            }
        }
    }
}

/** 小部件：一块桌面（淡淡的渐变）上放着 4×2 的玻璃小部件（示例）。 */
@Composable
private fun WidgetHero() {
    Box(Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(28.dp))
        .background(Brush.linearGradient(listOf(Color(0xFFD9C3A0), Color(0xFF9FB3C2), Color(0xFF5E6E7E)))), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(horizontal = 22.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color.White.copy(alpha = 0.32f))
            .border(1.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(24.dp)).padding(16.dp)) {
            Text(tr("正在上 · 还剩 32 分钟"), fontSize = 12.sp, color = Color(0xFF111113).copy(alpha = 0.7f))
            Text(tr("高等数学"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111113))
            Text(tr("B201 · 9:50 下课"), fontSize = 12.sp, color = Color(0xFF111113).copy(alpha = 0.7f))
            Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.35f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(tr("下一节"), fontSize = 12.sp, color = Color(0xFF111113).copy(alpha = 0.6f))
                Spacer(Modifier.width(8.dp))
                Text(tr("10:10 大学英语 · A305"), fontSize = 12.sp, color = Color(0xFF111113), fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ReadyHero() {
    Box(Modifier.size(84.dp).liquidGlass(CircleShape, fill = C.Glow, shadow = 10.dp), contentAlignment = Alignment.Center) {
        SparkleIcon(Color(0xFF111113), true, Modifier.size(34.dp))
    }
}

// ---------------- 每一页能直接做的事 ----------------

@Composable
private fun PageBody(id: String, ver: Int, leave: (String?) -> Unit, changed: () -> Unit) {
    val c = LocalContext.current
    when (id) {
        "hello" -> Text(tr("之后随时可以在「我的 → 帮助与教程」重新查看新手引导。"), fontSize = 13.sp, color = C.Faint, lineHeight = 19.sp)
        "import" -> GlassList {
            val n = remember(ver) { Onb.courseCount(c) }
            if (n > 0) StatusLine(true, tr("已经有 {0} 门课", n))
            ActionRow(tr("从教务系统导入"), tr("搜你的学校，自己登录后一键导入。读不到时，点「AI 帮我找课表」让 AI 帮你点到课表页面。"), n > 0) { leave("table:1") }
            ActionRow(tr("AI 识别截图"), tr("教务 App、网页、纸质课表的截图都行（要先设好 AI 接口）。"), true) { leave("table:8") }
            ActionRow(tr("日历文件 / 订阅（ICS）"), tr("学校给了 .ics 文件或订阅链接时用。"), true) { leave("table:8") }
            ActionRow(tr("手动加课"), tr("以后在课表里点空格子也能加。"), true, last = true) { leave("table:3") }
        }
        "term" -> {
            val c2 = LocalContext.current
            val starts = remember(ver) { Term.secStarts(c2) }
            val ends = remember(ver) { Term.secEnds(c2) }
            var total by remember(ver) { mutableStateOf(Term.totalWeeks(c2)) }
            GlassList {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("这学期一共"), fontSize = 15.sp, color = C.Ink, fontWeight = FontWeight.Medium)
                        Text(tr("{0} 周", total), fontSize = 13.sp, color = C.Soft)
                    }
                    SmallStep("−", tr("少一周")) { total = (total - 1).coerceIn(1, 30); Term.setTotalWeeks(c2, total) }
                    Spacer(Modifier.width(8.dp))
                    SmallStep("+", tr("多一周")) { total = (total + 1).coerceIn(1, 30); Term.setTotalWeeks(c2, total) }
                }
                Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
                val nS = starts.size
                val sub = if (nS > 0) tr("每天 {0} 节 · 第 1 节 {1}–{2} · 最后一节 {3} 下课", nS, Term.clock(starts[0]), Term.clock(ends.getOrElse(0) { starts[0] + 45 }), Term.clock(ends.getOrElse(nS - 1) { starts[nS - 1] + 45 })) else ""
                ActionRow(tr("每节课的时间"), sub, true, last = true) { leave("table:7") }
            }
            Text(tr("开学日期以后在课表顶上的「第 N 周」里也能改。"), fontSize = 12.sp, color = C.Faint, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
        }
        "ai" -> {
            val ready = remember(ver, Ai.ver.value) { Ai.ready(c) }
            Column {
                for (t in listOf(
                    tr("轻点中间的按钮开始说，再点一下结束；也可以按住说、松开结束、上滑取消。说出来的字先放进输入框，看过再发。"),
                    tr("改动马上生效，回执里每一项都能单独撤销，也能全部撤销。"),
                    tr("用的是你自己的 AI 接口（任何 OpenAI 兼容服务）：在「AI 设置」里填地址、API Key 和模型。"),
                    tr("语音在手机上离线识别。想更准，可以在「AI 设置」里另外下载「高精度识别」模型（约 166 MB，可选）。"),
                )) Row(Modifier.padding(vertical = 5.dp)) {
                    Box(Modifier.padding(top = 9.dp).size(4.dp).clip(CircleShape).background(Ivory.faint))
                    Spacer(Modifier.width(12.dp))
                    Text(t, fontSize = 14.sp, lineHeight = 21.sp, color = Ivory.ink)
                }
                if (ready) Text(tr("AI 接口已设置：{0}", Onb.aiHost(c).ifEmpty { tr("你自己的服务商") }), fontFamily = Ivory.serif, fontSize = 15.sp, color = Ivory.reply,
                    modifier = Modifier.padding(top = 14.dp))
                else Box(Modifier.padding(top = 16.dp).height(48.dp).clip(CircleShape).border(1.dp, Ivory.ink.copy(alpha = 0.5f), CircleShape)
                    .semantics { contentDescription = tr("设置 AI 接口") }.clickable { leave("ai_settings") }.padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
                    Text(tr("设置 AI 接口"), fontSize = 15.sp, color = Ivory.ink, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        "todo" -> {
            GlassList { ActionRow(tr("加一条待办"), tr("比如「周五前交实验报告」"), true, last = true) { leave("todo:1") } }
            Text(tr("第一次给待办打开提醒时，才会请你允许通知。"), fontSize = 12.sp, color = C.Faint, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
        }
        "widget" -> {
            var tip by remember { mutableStateOf<String?>(null) }
            GlassList {
                ActionRow(tr("添加到桌面"), tr("一键放一个 4×2 的课表小部件"), true) {
                    val am = AppWidgetManager.getInstance(c)
                    val ok = try { am?.isRequestPinAppWidgetSupported == true && am.requestPinAppWidget(ComponentName(c, CourseWidget4::class.java), null, null) } catch (x: Exception) { false }
                    if (!ok) tip = tr("这个桌面不支持一键添加：长按桌面空白处 → 小部件 → 找到「知时 AI」")
                }
                ActionRow(tr("小部件的样子"), tr("透明度、深浅、待办小部件：在「我的 → 桌面小部件」里调"), true, last = true) { leave("widget") }
            }
            Text(tip ?: tr("也可以自己加：长按桌面空白处 → 小部件 → 找到「知时 AI」，拖到桌面上。"), fontSize = 12.sp, color = C.Faint, lineHeight = 18.sp, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
        }
        else -> ReadyChecklist(ver, leave)
    }
}

/** 最后一页：现在的样子（课表 / 周次 / AI 接口），没弄好的有按钮；权限只说一句，不在这里要。 */
@Composable
private fun ReadyChecklist(ver: Int, leave: (String?) -> Unit) {
    val c = LocalContext.current
    val n = remember(ver) { Onb.courseCount(c) }
    val wk = remember(ver) { Term.weekNow(c) }
    val ai = remember(ver, Ai.ver.value) { Ai.ready(c) }
    GlassList {
        CheckRow(tr("课表"), if (n > 0) tr("{0} 门课", n) else tr("还没导入"), n > 0, tr("导入")) { leave("table:8") }
        CheckRow(tr("周次"), if (wk != null) tr("第{0}周", wk) else tr("还没设开学日期"), wk != null, tr("去设置")) { Tour.page.value = Tour.indexOf("term") }
        CheckRow(tr("AI 接口"), if (ai) tr("已设置") else tr("还没设置"), ai, tr("去设置"), last = true) { leave("ai_settings") }
    }
    Text(tr("通知和麦克风现在都不用给：第一次给待办开提醒、第一次说话时才会问你。"), fontSize = 12.sp, color = C.Faint, lineHeight = 18.sp, modifier = Modifier.padding(top = 12.dp, start = 4.dp))
    Text(tr("之后随时可以在「我的 → 帮助与教程」重新查看新手引导。"), fontSize = 12.sp, color = C.Faint, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp, start = 4.dp))
}

/** 一块玻璃面板，里面是一行行（行之间 hairline），不套卡片。 */
@Composable
private fun GlassList(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(24.dp), shadow = 6.dp).padding(vertical = 4.dp), content = content)
}

@Composable
private fun ActionRow(title: String, sub: String, quiet: Boolean, last: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().semantics { contentDescription = title }.clickable { onClick() }.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = C.Ink, fontWeight = if (quiet) FontWeight.Medium else FontWeight.SemiBold)
            if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = C.Soft, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Text("›", fontSize = 20.sp, color = C.Faint, modifier = Modifier.padding(start = 10.dp))
    }
    if (!last) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
}

@Composable
private fun StatusLine(ok: Boolean, t: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CheckMark(ok); Spacer(Modifier.width(10.dp)); Text(t, fontSize = 14.sp, color = C.Ink, fontWeight = FontWeight.Medium)
    }
    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
}

@Composable
private fun CheckRow(title: String, value: String, ok: Boolean, action: String, last: Boolean = false, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        CheckMark(ok)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = C.Ink, fontWeight = FontWeight.Medium)
            Text(value, fontSize = 12.sp, color = C.Soft)
        }
        if (!ok) Text(action, fontSize = 13.sp, color = C.Ink, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(CircleShape).background(C.Well).clickable { onFix() }.padding(horizontal = 14.dp, vertical = 8.dp))
    }
    if (!last) Box(Modifier.padding(start = 46.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
}

/** 完成：墨色实心圆里一个勾；没完成：一圈细线。 */
@Composable
private fun CheckMark(ok: Boolean) {
    Box(Modifier.size(20.dp).clip(CircleShape).background(if (ok) C.Ink else Color.Transparent).border(1.5.dp, if (ok) C.Ink else C.Faint, CircleShape), contentAlignment = Alignment.Center) {
        if (ok) androidx.compose.foundation.Canvas(Modifier.size(11.dp)) {
            val w = size.width
            val p = androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.1f, w * 0.52f); lineTo(w * 0.4f, w * 0.8f); lineTo(w * 0.92f, w * 0.18f) }
            drawPath(p, C.Cream, style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.16f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

@Composable
private fun SmallStep(t: String, desc: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).semantics { contentDescription = desc }.glassButton(CircleShape, fill = C.Well, shadow = 0.dp) { onClick() }, contentAlignment = Alignment.Center) {
        Text(t, fontSize = 18.sp, color = C.Ink)
    }
}

// =====================================================================================================
// 新功能（老用户升级后看这个）：同一套 Native 整屏，每页一个大字 + 标题 + 说明 +「去看看」
// =====================================================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WhatsNewFlow(pages: List<TourPage>, onDone: () -> Unit) {
    if (pages.isEmpty()) { LaunchedEffect(Unit) { onDone() } } else {
        val scope = rememberCoroutineScope()
        val pager = rememberPagerState(pageCount = { pages.size })
        BackHandler { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } else onDone() }
        Box(Modifier.fillMaxSize().background(C.Cream).clickable(enabled = true, indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {}) {
            Backdrop()
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 24.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (pages.size > 1) ProgressDots(pages.size, pager, Modifier.weight(1f), C.Ink, C.Hair) else Spacer(Modifier.weight(1f))
                    Text(tr("跳过"), fontSize = 15.sp, color = C.Soft, modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onDone() }.padding(horizontal = 14.dp, vertical = 10.dp))
                }
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { k ->
                    val pg = pages[k]
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                        Text(tr("这个版本的新功能"), fontSize = 13.sp, color = C.Soft, modifier = Modifier.padding(top = 12.dp))
                        Box(Modifier.padding(top = 22.dp).size(84.dp).liquidGlass(RoundedCornerShape(26.dp), shadow = 8.dp), contentAlignment = Alignment.Center) {
                            if (Tr.cjk) Text(pg.mark, fontSize = 38.sp, fontWeight = FontWeight.Bold, color = C.Ink) else SparkleIcon(C.Ink, true, Modifier.size(30.dp))
                        }
                        Text(tr(pg.title), fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, color = C.Ink, modifier = Modifier.padding(top = 26.dp))
                        Text(tr(pg.body), fontSize = 15.sp, lineHeight = 23.sp, color = C.Soft, modifier = Modifier.padding(top = 10.dp))
                        pg.open?.let { o ->
                            Box(Modifier.padding(top = 18.dp).height(44.dp).glassButton(CircleShape, fill = C.Well, shadow = 0.dp) { onDone(); Nav.open.value = o }.padding(horizontal = 18.dp),
                                contentAlignment = Alignment.Center) { Text(tr("去看看"), fontSize = 14.sp, color = C.Ink, fontWeight = FontWeight.SemiBold) }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
                val last = pager.currentPage == pages.size - 1
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (pager.currentPage > 0) Text(tr("上一步"), fontSize = 15.sp, color = C.Soft, modifier = Modifier.clip(RoundedCornerShape(14.dp))
                        .clickable { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }.padding(horizontal = 14.dp, vertical = 14.dp))
                    Spacer(Modifier.width(8.dp))
                    OnbPrimary(if (last) tr("知道了") else tr("下一步"), C.Ink, C.Cream, Modifier.weight(1f)) {
                        if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    }
                }
            }
        }
    }
}

// =====================================================================================================
// 小提示（coach marks）：第一次进课表、第一次打开 AI 助手；关了就不再出现
// =====================================================================================================

object Tips {
    const val TABLE = "table"
    const val AI = "ai"
    /** 版本号：变了就重读（关掉 / 重置之后界面跟着变）。 */
    val ver = mutableStateOf(0)
    private fun p(c: Context) = c.getSharedPreferences("tour", Context.MODE_PRIVATE)
    fun want(c: Context, id: String): Boolean { ver.value; return !(p(c).getStringSet("tips", emptySet()) ?: emptySet()).contains(id) }
    fun dismiss(c: Context, id: String) {
        val s = (p(c).getStringSet("tips", emptySet()) ?: emptySet()) + id
        p(c).edit().putStringSet("tips", s).apply(); ver.value++
        Hooks.log("TIP dismiss $id")
    }
    fun markAll(c: Context) { p(c).edit().putStringSet("tips", setOf(TABLE, AI)).apply(); ver.value++ }
    fun reset(c: Context, id: String?) {
        val s = (p(c).getStringSet("tips", emptySet()) ?: emptySet()).filter { id != null && it != id }.toSet()
        p(c).edit().putStringSet("tips", s).apply(); ver.value++
    }
}

/** 课表页第一次：三条小提示（Native 玻璃卡片，浮在导航条上面），「知道了」关掉。 */
@Composable
fun TableTip(modifier: Modifier = Modifier) {
    val c = LocalContext.current
    val want = Tips.want(c, Tips.TABLE) && Tour.show.value == null && Tour.resume.value == null
    AnimatedVisibility(want, modifier, enter = fadeIn(tween(300)) + slideInVertically { it / 3 }, exit = fadeOut(tween(160)) + slideOutVertically { it / 3 }) {
        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().liquidGlass(RoundedCornerShape(24.dp), Glass.THICK, shadow = 10.dp).padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 10.dp)) {
            Text(tr("课表小提示"), fontSize = 13.sp, color = C.Soft, fontWeight = FontWeight.SemiBold)
            for (t in listOf(tr("点空格子，加一节课"), tr("点或长按课块，修改、删除"), tr("左右滑切换周；点顶上的「第 N 周」改开学日期"))) Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(C.Ink, 4.dp); Spacer(Modifier.width(10.dp)); Text(t, fontSize = 14.sp, color = C.Ink, lineHeight = 19.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                Text(tr("知道了"), fontSize = 14.sp, color = C.Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape)
                    .semantics { contentDescription = tr("知道了") }.clickable { Tips.dismiss(c, Tips.TABLE) }.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
    }
}

/** 第一次打开 AI 助手：一行象牙纸上的衬线小提示（输入框上面），「知道了」关掉。 */
@Composable
fun AiTip() {
    val c = LocalContext.current
    if (Tips.want(c, Tips.AI)) Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp))
        .background(Ivory.hair.copy(alpha = 0.55f)).padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("轻点中间的按钮说话，再点一下结束（按住说也行）。改动马上生效，回执里能撤销。"), fontFamily = Ivory.serif, fontSize = 14.sp, lineHeight = 20.sp,
            color = Ivory.reply, modifier = Modifier.weight(1f))
        Text(tr("知道了"), fontSize = 13.sp, color = Ivory.ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape)
            .clickable { Tips.dismiss(c, Tips.AI) }.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

/** 测试钩子的日志（只有带钩子的构建打）。 */
internal object Hooks { fun log(s: String) { if (BuildConfig.HOOKS) android.util.Log.i("ZhishiTest", s) } }
