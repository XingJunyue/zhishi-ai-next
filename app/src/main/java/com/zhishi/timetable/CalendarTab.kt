package com.zhishi.timetable

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth

/**
 * 日历：一个月的格子，有课的日子下面一个主色小点，有待办的一个暖色小点；
 * 点某一天，下面列出那天的课和待办。左右箭头切换月份。
 */
@Composable
fun CalendarScreen(onOpenTodo: (Todo) -> Unit = {}) {
    val c = LocalContext.current
    val courses = remember(AiData.ver.value) { Term.desired(c).filter { it.kind == "course" } }
    val term = remember(AiData.ver.value) { Term.termStart(c) }
    val total = remember(AiData.ver.value) { Term.totalWeeks(c) }
    val tv = TodoStore.ver.value
    val todos = remember(tv) { TodoStore.all(c) }
    val today = Term.todayEpoch()
    var month by remember { mutableStateOf(YearMonth.from(LocalDate.ofEpochDay(today))) }
    var sel by remember { mutableStateOf(today) }
    val todoDays = remember(todos) { todos.mapNotNull { Todos.dayOf(it) }.toSet() }
    var edit by remember { mutableStateOf<Todo?>(null) }
    var tick by remember { mutableStateOf(0) }
    Every(30_000) { tick++ }
    val nowMin = remember(tick) { Term.nowMin() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 110.dp)) {
        // 顶栏（Native）：左边「今天」胶囊，右边 ‹ › 圆按钮；下面 34sp 的月份大标题
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("今天"), fontSize = 14.sp, color = C.Ink, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.glassButton(CircleShape, shadow = 5.dp) { month = YearMonth.from(LocalDate.ofEpochDay(today)); sel = today }
                    .padding(horizontal = 16.dp, vertical = 10.dp))
            Spacer(Modifier.weight(1f))
            CircleBtn(tr("上个月"), onClick = { month = month.minusMonths(1) }) { Text("‹", fontSize = 22.sp, color = C.Ink, lineHeight = 22.sp) }
            Spacer(Modifier.width(10.dp))
            CircleBtn(tr("下个月"), onClick = { month = month.plusMonths(1) }) { Text("›", fontSize = 22.sp, color = C.Ink, lineHeight = 22.sp) }
        }
        Text(monthTitle(month), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = C.Ink, letterSpacing = (-0.5).sp,
            modifier = Modifier.padding(start = 22.dp, top = 6.dp))
        // 月历面板
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp).fillMaxWidth().liquidGlass(RoundedCornerShape(26.dp), shadow = 8.dp).padding(horizontal = 8.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth()) {
                for (d in 1..7) Text(dayShort(d), fontSize = 12.sp, color = C.Soft, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
            AnimatedContent(month, transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally { it / 4 * dir } + fadeIn()) togetherWith (slideOutHorizontally { -it / 4 * dir } + fadeOut())
            }, label = "month") { m ->
                val first = m.atDay(1).toEpochDay()
                val start = Term.mondayOf(first)
                val rows = ((first - start) + m.lengthOfMonth() + 6) / 7
                Column(Modifier.padding(top = 6.dp)) {
                    for (r in 0 until rows) Row(Modifier.fillMaxWidth()) {
                        for (k in 0 until 7) {
                            val day = start + r * 7 + k
                            val inMonth = LocalDate.ofEpochDay(day).monthValue == m.monthValue
                            val hasClass = remember(day, courses) { Term.classesOn(courses, term, total, day).isNotEmpty() }
                            DayCell(LocalDate.ofEpochDay(day).dayOfMonth, inMonth, day == today, day == sel, hasClass || day in todoDays,
                                Modifier.weight(1f)) { sel = day; if (!inMonth) month = YearMonth.from(LocalDate.ofEpochDay(day)) }
                        }
                    }
                }
            }
        }
        // 选中那天：「12月8日 周二 · 4 节课」
        val wk = if (term >= 0) Term.weekOf(term, sel) else null
        val cls = remember(sel, courses) { Term.classesOn(courses, term, total, sel) }
        val tds = remember(sel, todos) { Todos.on(todos, sel) }
        Text(dayTitle(sel) + (if (cls.isNotEmpty()) " · " + tr("{0} 节课", cls.size) else "") + (if (wk != null && wk in 1..total) " · " + tr("第 {0} 周", wk) else ""),
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Soft, modifier = Modifier.padding(start = 24.dp, top = 6.dp, bottom = 8.dp))
        if (cls.isEmpty() && tds.isEmpty()) Text(tr("这天没有课，也没有待办"), fontSize = 14.sp, color = C.Soft,
            modifier = Modifier.padding(horizontal = 14.dp).fillMaxWidth().liquidGlass(RoundedCornerShape(24.dp), shadow = 6.dp).padding(18.dp))
        if (cls.isNotEmpty()) Column(Modifier.padding(horizontal = 14.dp).fillMaxWidth().liquidGlass(RoundedCornerShape(24.dp), shadow = 6.dp)) {
            cls.forEachIndexed { i, s ->
                val live = sel == today && nowMin in s.from until s.to
                if (i > 0) Box(Modifier.padding(start = 76.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Term.clock(s.from), fontSize = 13.sp, color = if (live) C.Clay else C.Tert, fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.width(60.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, fontSize = 16.sp, color = C.Ink, fontWeight = if (live) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = if (live) tr("正在上 · 还剩 {0} 分钟", s.to - nowMin) else listOf(s.room, s.teacher).filter { it.isNotBlank() }.joinToString(" · ")
                        if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = if (live) C.Clay else C.Soft, fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (tds.isNotEmpty()) {
            Text(tr("待办"), fontSize = 13.sp, color = C.Soft, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 8.dp))
            val now = System.currentTimeMillis()
            Column(Modifier.padding(horizontal = 14.dp)) {
                tds.forEachIndexed { i, t -> TodoRow(t, now, onToggle = { TodoStore.toggle(c, t) }, onOpen = { edit = t }, onDelete = null, first = i == 0, last = i == tds.lastIndex) }
            }
        }
    }
    edit?.let { t -> key(t.id) { TodoSheet(t, false, onSave = { TodoStore.put(c, it); edit = null }, onDelete = { TodoStore.remove(c, t.id); edit = null }, onClose = { edit = null }) } }
}

/** 一天：今天是一颗暖光色的圆，选中的（不是今天）垫一颗 well 色的圆；有课或待办的日子下面一个小点。 */
@Composable
private fun DayCell(n: Int, inMonth: Boolean, today: Boolean, sel: Boolean, mark: Boolean, m: Modifier, onClick: () -> Unit) {
    Column(m.padding(vertical = 2.dp).clip(RoundedCornerShape(14.dp)).clickable { onClick() }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(when { today -> C.Glow; sel -> C.Well; else -> Color.Transparent }), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 15.sp, fontWeight = if (today || sel) FontWeight.SemiBold else FontWeight.Normal,
                color = when { today -> Color(0xFF111113); !inMonth -> C.Tert; else -> C.Ink })
        }
        Box(Modifier.padding(top = 3.dp).size(4.dp).clip(CircleShape).background(if (mark) (if (inMonth) C.Soft else C.Tert) else Color.Transparent))
    }
}

fun monthTitle(m: YearMonth): String = if (Tr.cjk) tr("{0}年{1}月", m.year, m.monthValue)
    else m.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Tr.locale()).replaceFirstChar { it.uppercase() } + " " + m.year

fun dayTitle(day: Long): String {
    val d = LocalDate.ofEpochDay(day)
    return if (Tr.cjk) tr("{0}月{1}日", d.monthValue, d.dayOfMonth) + " " + dayLabel(d.dayOfWeek.value)
    else "${dayLabel(d.dayOfWeek.value)}, ${d.month.getDisplayName(java.time.format.TextStyle.SHORT, Tr.locale())} ${d.dayOfMonth}"
}
