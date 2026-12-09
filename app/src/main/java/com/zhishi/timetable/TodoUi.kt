package com.zhishi.timetable

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

/** 待办的暖色点（日历上和课的点区分开）。 */
val TodoDot = Color(0xFF8E8E93)

/** 截止时间的说法：昨天 8:00 / 今天 22:00 / 明天 全天 / 周三 8:00 / 11月30日 8:00（不是今年就带年份）。 */
fun dueText(due: Long, allDay: Boolean = false): String {
    if (due < 0) return ""
    val day = Todos.dayOfMs(due)
    val today = Term.todayEpoch()
    val d = LocalDate.ofEpochDay(day)
    val diff = day - today
    val date = when {
        diff == -1L -> tr("昨天")
        diff == 0L -> tr("今天")
        diff == 1L -> tr("明天")
        diff in 2L..6L -> dayLabel(Math.floorMod(day + 3, 7L).toInt() + 1)
        else -> {
            val sameYear = d.year == LocalDate.ofEpochDay(today).year
            if (Tr.cjk) (if (sameYear) "" else "${d.year}/") + tr("{0}月{1}日", d.monthValue, d.dayOfMonth)
            else "${d.month.getDisplayName(java.time.format.TextStyle.SHORT, Tr.locale())} ${d.dayOfMonth}" + (if (sameYear) "" else ", ${d.year}")
        }
    }
    return if (allDay) "$date ${tr("全天")}" else "$date ${Term.clock(Todos.minuteOf(due))}"
}

@Composable
fun TodoScreen() {
    val c = LocalContext.current
    val ver = TodoStore.ver.value
    val all = remember(ver) { TodoStore.all(c) }
    var tick by remember { mutableStateOf(0) }
    Every(60_000) { tick++ }
    val now = remember(tick) { System.currentTimeMillis() }
    val g = remember(all, now) { Todos.group(all, now) }
    var edit by remember { mutableStateOf<Pair<Todo, Boolean>?>(null) }
    // 排序模式：拖右边的把手调整顺序、点图钉置顶 / 取消置顶
    var sorting by remember { mutableStateOf(false) }
    fun newTodo() = Todo("t" + System.currentTimeMillis(), "", created = System.currentTimeMillis())
    // 冒烟测试：todo:1 打开新建，todo:2 打开第一条
    LaunchedEffect(Nav.subState.value) {
        when (Nav.sub) {
            1 -> { edit = newTodo() to true; Nav.sub = 0 }
            2 -> { (g.open + g.done).firstOrNull()?.let { edit = it to false }; Nav.sub = 0 }
        }
    }
    Column(Modifier.fillMaxSize()) {
        // 顶栏（Native）：右上角圆按钮（排序和置顶、添加），下面是 34sp 的大标题
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            if (g.open.size > 1 || sorting) {
                Box(Modifier.padding(end = 10.dp).size(42.dp).glassButton(CircleShape, fill = if (sorting) C.Ink else null, shadow = 5.dp) { sorting = !sorting },
                    contentAlignment = Alignment.Center) {
                    Icon(if (sorting) Icons.Filled.Check else Icons.Filled.Menu, if (sorting) tr("完成排序") else tr("排序和置顶"),
                        tint = if (sorting) C.Cream else C.Ink, modifier = Modifier.size(20.dp))
                }
            }
            if (!sorting) CircleBtn(tr("添加待办"), onClick = { edit = newTodo() to true }) { PlusGlyph() }
        }
        Text(tr("待办"), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = C.Ink, letterSpacing = (-0.5).sp,
            modifier = Modifier.padding(start = 22.dp, top = 6.dp, bottom = 4.dp))
        if (all.isEmpty()) {
            Column(Modifier.padding(16.dp).fillMaxWidth().liquidGlass(RoundedCornerShape(26.dp), shadow = 8.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(60.dp).clip(RoundedCornerShape(18.dp)).background(C.Well), contentAlignment = Alignment.Center) { TabGlyph("todo", C.Soft, 28.dp) }
                Text(tr("还没有待办"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 12.dp))
                Text(tr("记下作业、实验报告、考试，可以关联到某门课，到点提醒你。"), fontSize = 13.sp, color = C.Soft, lineHeight = 20.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
                PrimaryButton(tr("添加待办")) { edit = newTodo() to true }
            }
        } else if (sorting) TodoSortList(g, now)
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 110.dp)) {
            item(key = "summary") { TodoSummary(all, g, now) }
            fun section(title: String, l: List<Todo>) {
                if (l.isEmpty()) return
                item(key = "h$title") {
                    Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Soft, modifier = Modifier.padding(start = 10.dp, top = 18.dp, bottom = 8.dp))
                }
                itemsIndexed(l, key = { _, t -> t.id }) { i, t ->
                    TodoRow(t, now, onToggle = { TodoStore.toggle(c, t) }, onOpen = { edit = t to false }, onDelete = { TodoStore.remove(c, t.id) },
                        first = i == 0, last = i == l.lastIndex)
                }
            }
            section(tr("置顶"), g.pinned)
            section(tr("已过期"), g.overdue)
            section(tr("今天"), g.today)
            section(tr("即将"), g.upcoming)
            section(tr("已完成"), g.done)
        }
    }
    edit?.let { (t, isNew) ->
        key(t.id) { TodoSheet(t, isNew, onSave = { TodoStore.put(c, it); edit = null }, onDelete = { TodoStore.remove(c, t.id); edit = null }, onClose = { edit = null }) }
    }
}

/**
 * 待办页顶上的两张小卡（Native 的 hero）：「今天到期 N 项 · 最早 HH:mm」和「本周 N 项 · 已完成 M」。
 * 都从待办本身算，不另存。
 */
@Composable
private fun TodoSummary(all: List<Todo>, g: Todos.Groups, now: Long) {
    val today = Todos.dayOfMs(now)
    val todayOpen = all.filter { !it.done && it.due >= 0 && Todos.dayOf(it) == today }
    val earliest = todayOpen.filter { !it.allDay && it.due >= now }.minOfOrNull { it.due }
    val mon = Term.mondayOf(today)
    val week = all.filter { !it.done && it.due >= 0 && Todos.dayOf(it).let { d -> d != null && d in mon..mon + 6 } }.size
    val done = all.count { it.done }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SummaryCard(tr("今天到期"), todayOpen.size, when {
            earliest != null -> tr("最早 {0}", Term.clock(Todos.minuteOf(earliest)))
            g.lateN > 0 -> tr("已过期 {0} 项", g.lateN)
            else -> tr("没有要赶的")
        }, Modifier.weight(1f))
        SummaryCard(tr("本周"), week, tr("已完成 {0}", done), Modifier.weight(1f))
    }
}

@Composable
private fun SummaryCard(label: String, n: Int, sub: String, m: Modifier) {
    Column(m.liquidGlass(RoundedCornerShape(24.dp), shadow = 8.dp).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(label, fontSize = 13.sp, color = C.Soft, fontWeight = FontWeight.SemiBold)
        HeroNumber("$n", tr("项"), 36.sp)
        Text(sub, fontSize = 12.sp, color = C.Soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 一条待办：左边圆形勾选框，右滑 / 左滑删除。同一组的几条连成一块白色面板（first / last 决定圆角，中间一道 hairline）。
 * 已过期、今天要交的时间用琥珀色；完成的划掉、变淡。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoRow(t: Todo, now: Long, onToggle: () -> Unit, onOpen: () -> Unit, onDelete: (() -> Unit)?, first: Boolean = true, last: Boolean = true) {
    val r = 24.dp
    val shape = RoundedCornerShape(if (first) r else 0.dp, if (first) r else 0.dp, if (last) r else 0.dp, if (last) r else 0.dp)
    val body = @Composable {
        val late = Todos.overdue(t, now)
        val todayDue = !t.done && t.due >= 0 && Todos.dayOf(t) == Todos.dayOfMs(now)
        Column(Modifier.fillMaxWidth().clip(shape).background(Glass.fill(Glass.CLEAR)).clickable { onOpen() }) {
            if (!first) Box(Modifier.padding(start = 52.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                val ring by animateColorAsState(if (t.done) C.Soft else if (late || todayDue) C.Clay else C.Faint, label = "ring")
                Box(Modifier.size(22.dp).clip(CircleShape).background(if (t.done) C.Well else Color.Transparent).border(1.6.dp, ring, CircleShape).clickable { onToggle() },
                    contentAlignment = Alignment.Center) { if (t.done) Text("✓", fontSize = 12.sp, color = C.Soft, fontWeight = FontWeight.Bold) }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (t.pin && !t.done) PinMark(C.Ink, Modifier.padding(end = 5.dp))
                        Text(t.title, fontSize = 16.sp, color = if (t.done) C.Soft else C.Ink, fontWeight = if (todayDue || late) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textDecoration = if (t.done) TextDecoration.LineThrough else null)
                    }
                    val sub = listOfNotNull(t.course.ifBlank { null }, if (t.remind && t.due >= 0 && !t.done && t.before > 0) beforeText(t.before, t.allDay) else null, t.note.ifBlank { null }).joinToString(" · ")
                    if (sub.isNotEmpty() || late) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                        if (late) Text(tr("已过期"), fontSize = 12.sp, color = C.Clay, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 6.dp))
                        if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = C.Soft, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (t.remind && t.due >= 0 && !t.done) Icon(Icons.Outlined.Notifications, null, tint = C.Tert, modifier = Modifier.padding(start = 4.dp).size(13.dp))
                    }
                }
                val due = if (t.done) tr("已完成") else if (t.due < 0) "" else if (todayDue && !t.allDay) Term.clock(Todos.minuteOf(t.due)) else dueText(t.due, t.allDay)
                if (due.isNotEmpty()) Text(due, fontSize = 15.sp, color = if (late || todayDue) C.Ink else C.Soft, fontWeight = if (late || todayDue) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, modifier = Modifier.padding(start = 10.dp).widthIn(max = 120.dp))
            }
        }
    }
    if (onDelete == null) { Box(Modifier.padding(vertical = 3.dp)) { body() }; return }
    val st = rememberSwipeToDismissBoxState(confirmValueChange = { v -> if (v != SwipeToDismissBoxValue.Settled) { onDelete(); true } else false })
    SwipeToDismissBox(st, backgroundContent = {
        // 只在真的滑动时才画底：卡片是半透明的，不然底色会透出来
        if (st.dismissDirection != SwipeToDismissBoxValue.Settled) Box(Modifier.fillMaxSize().clip(shape).background(C.Ink).padding(horizontal = 20.dp),
            contentAlignment = if (st.dismissDirection == SwipeToDismissBoxValue.StartToEnd) Alignment.CenterStart else Alignment.CenterEnd) {
            Text(tr("删除"), color = C.Cream, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }) { body() }
}

/** 保存前整理：去掉首尾空白，没设时间就关掉提醒和提前量。 */
private fun tidy(t: Todo) = t.copy(title = t.title.trim(), note = t.note.trim(),
    remind = t.remind && t.due >= 0, before = if (t.remind && t.due >= 0) t.before else 0, allDay = t.allDay && t.due >= 0)

/** 新建 / 编辑待办。截止时间：快捷时间 + 日期 + 时 / 分滚轮（精确到分钟）或全天；提醒可提前；可以设成关联课程的下一次上课。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodoSheet(start: Todo, isNew: Boolean, onSave: (Todo) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val c = LocalContext.current
    var t by remember { mutableStateOf(start) }
    var pickDate by remember { mutableStateOf(false) }
    var askDel by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    Every(30_000) { tick++ }
    val now = remember(tick, t) { System.currentTimeMillis() }
    val all = remember { Term.desired(c) }
    val courses = remember { all.filter { it.kind == "course" }.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct() }
    val nextClass = remember(t.course, tick) { Todos.nextClass(all, Term.termStart(c), Term.totalWeeks(c), t.course, System.currentTimeMillis()) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) { t = t.copy(remind = false); hint = tr("没有通知权限，提醒发不出来。可以在系统设置里打开。") }
    }
    GlassSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 22.dp).padding(bottom = 20.dp).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (isNew) tr("添加待办") else tr("编辑待办"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.weight(1f))
                val ok = t.title.isNotBlank()
                Text(tr("保存"), fontSize = 15.sp, color = if (ok) C.Cream else C.Faint, fontWeight = FontWeight.SemiBold,
                    style = LocalTextStyle.current.copy(shadow = null),
                    modifier = Modifier.glassButton(CircleShape, fill = if (ok) C.Ink else C.Sand, shadow = 0.dp, enabled = ok) {
                        onSave(tidy(t))
                    }.padding(horizontal = 18.dp, vertical = 8.dp))
            }
            Spacer(Modifier.height(12.dp))
            FieldBox(t.title, tr("要做什么"), { t = t.copy(title = it.take(60)) }, big = true)
            Spacer(Modifier.height(8.dp))
            FieldBox(t.note, tr("备注（选填）"), { t = t.copy(note = it.take(120)) })

            Text(tr("关联课程"), fontSize = 13.sp, color = C.Soft, modifier = Modifier.padding(top = 16.dp))
            FlowRowLite {
                CourseChip(tr("不关联"), t.course.isBlank()) { t = t.copy(course = "") }
                for (n in courses) CourseChip(n, t.course == n) { t = t.copy(course = n) }
                if (t.course.isNotBlank() && t.course !in courses) CourseChip(t.course, true) {}
            }
            if (courses.isEmpty()) Text(tr("课表里还没有课"), fontSize = 12.sp, color = C.Faint, modifier = Modifier.padding(top = 4.dp))

            // ----- 截止时间 -----
            Text(tr("截止时间"), fontSize = 13.sp, color = C.Soft, modifier = Modifier.padding(top = 18.dp))
            FlowRowLite {
                CourseChip(tr("不设"), t.due < 0) { t = Todos.cleared(t); hint = null }
                CourseChip(tr("1 小时后"), false) { t = Todos.preset(t, Todos.Preset.IN_1H, System.currentTimeMillis()) }
                CourseChip(tr("今晚"), false) { t = Todos.preset(t, Todos.Preset.TONIGHT, System.currentTimeMillis()) }
                CourseChip(tr("今天"), false) { t = Todos.preset(t, Todos.Preset.TODAY, System.currentTimeMillis()) }
                CourseChip(tr("明天"), false) { t = Todos.preset(t, Todos.Preset.TOMORROW, System.currentTimeMillis()) }
                CourseChip(tr("下周一"), false) { t = Todos.preset(t, Todos.Preset.NEXT_WEEK, System.currentTimeMillis()) }
                if (nextClass != null) CourseChip(tr("下次上课前"), t.due == nextClass && !t.allDay) { t = t.copy(due = nextClass, allDay = false) }
            }
            if (t.due >= 0) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(dueText(t.due, t.allDay), fontSize = 15.sp, color = C.ClayDeep, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.glassButton(RoundedCornerShape(12.dp), tint = C.Clay, fill = C.ClayPale.copy(alpha = 0.9f), shadow = 0.dp) { pickDate = true }
                            .padding(horizontal = 14.dp, vertical = 9.dp))
                    Spacer(Modifier.weight(1f))
                    Text(tr("全天"), fontSize = 13.sp, color = C.Soft, modifier = Modifier.padding(end = 6.dp))
                    Switch(t.allDay, { on -> t = Todos.withAllDay(t, on, System.currentTimeMillis()) },
                        colors = SwitchDefaults.colors(checkedTrackColor = C.Clay, checkedThumbColor = C.OnClay, uncheckedTrackColor = C.Track, uncheckedBorderColor = C.Track, uncheckedThumbColor = C.Faint))
                }
                if (!t.allDay) {
                    val m = Todos.minuteOf(t.due)
                    TimeWheels(m, Modifier.padding(top = 8.dp)) { nm -> if (nm != Todos.minuteOf(t.due)) t = Todos.withMinute(t, nm, System.currentTimeMillis()) }
                }
                if (!t.done && Todos.endOf(t) <= now) Note(tr("这个时间已经过去了：保存后会显示为已过期，也不会再提醒。"), warm = true)
                Toggle(tr("提醒"), if (t.allDay) tr("全天的待办从当天 8:00 算起") else tr("到点或提前发一条通知"), t.remind) { on ->
                    t = t.copy(remind = on); hint = null
                    if (on && Build.VERSION.SDK_INT >= 33 && !TodoAlarm.canNotify(c)) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (t.remind) FlowRowLite {
                    for (b in Todos.BEFORE) CourseChip(beforeText(b, t.allDay), t.before == b) { t = t.copy(before = b) }
                }
                if (t.remind && !t.done) {
                    val at = Todos.alarmAt(t, now)
                    val r = Todos.remindAt(t)
                    if (at != null && r != null && r <= now) Text(tr("提醒时间已经过了，保存后马上提醒一次"), fontSize = 12.sp, color = C.Faint, modifier = Modifier.padding(top = 6.dp))
                    else if (at != null) Text(tr("将在 {0} 提醒", dueText(at)), fontSize = 12.sp, color = C.Faint, modifier = Modifier.padding(top = 6.dp))
                }
            }
            hint?.let { Note(it, warm = true) }
            if (!t.done) Toggle(tr("置顶"), tr("排在所有待办最上面，桌面小部件里也一样"), t.pin) { on -> t = t.copy(pin = on, order = 0) }

            if (!isNew) {
                Spacer(Modifier.height(14.dp))
                val ok = t.title.isNotBlank()
                Text(if (t.done) tr("标为未完成") else tr("标为已完成"), fontSize = 14.sp, color = if (ok) C.ClayDeep else C.Faint, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.ClayPale.copy(alpha = 0.7f))
                        .clickable(enabled = ok) { onSave(tidy(t).copy(done = !t.done, doneAt = if (!t.done) System.currentTimeMillis() else 0L)) }.padding(vertical = 12.dp))
                Text(if (askDel) tr("再点一次确认删除") else tr("删除这条待办"), fontSize = 14.sp, color = if (askDel) C.ClayDeep else C.Soft,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Sand.copy(alpha = 0.6f))
                        .clickable { if (askDel) onDelete() else askDel = true }.padding(vertical = 12.dp))
            }
        }
    }
    if (pickDate) TermDateDialog(tr("截止日期"), tr("时间不变，只换日期"),
        initial = Todos.dayOf(t) ?: Term.todayEpoch(), onPick = { d -> pickDate = false; t = Todos.withDay(t, d, System.currentTimeMillis()) }, onClose = { pickDate = false })
}

/** 提醒提前量的说法。 */
fun beforeText(min: Int, allDay: Boolean): String = when {
    min == 0 -> if (allDay) tr("当天 8:00") else tr("准时")
    min == 1440 -> tr("提前 1 天")
    min == 60 -> tr("提前 1 小时")
    else -> tr("提前 {0} 分钟", min)
}

/** 时 : 分 两个滚轮，精确到分钟；停下来才回调。 */
@Composable
fun TimeWheels(minute: Int, modifier: Modifier = Modifier, onChange: (Int) -> Unit) {
    val cb = rememberUpdatedState(onChange)
    val h = minute / 60; val m = minute % 60
    Box(modifier.fillMaxWidth().height(WHEEL_H * 3), contentAlignment = Alignment.Center) {
        // 中间选中的那一行：一条玻璃
        Box(Modifier.fillMaxWidth().height(WHEEL_H).liquidGlass(RoundedCornerShape(14.dp), fill = C.ClayPale.copy(alpha = 0.55f), shadow = 0.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Wheel(24, h, { "%02d".format(it) }, Modifier.weight(1f)) { cb.value(it * 60 + (minute % 60)) }
            Text(":", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.ClayDeep)
            Wheel(60, m, { "%02d".format(it) }, Modifier.weight(1f)) { cb.value((minute / 60) * 60 + it) }
        }
    }
}

private val WHEEL_H = 40.dp

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Wheel(count: Int, value: Int, label: (Int) -> String, modifier: Modifier, onChange: (Int) -> Unit) {
    val state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = value)
    val fling = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(lazyListState = state)
    val itemPx = with(androidx.compose.ui.platform.LocalDensity.current) { WHEEL_H.toPx() }
    val centered by remember { derivedStateOf { (state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > itemPx / 2) 1 else 0).coerceIn(0, count - 1) } }
    val cb = rememberUpdatedState(onChange)
    // 停下来时回调
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { moving -> if (!moving) cb.value(centered) }
    }
    // 外面改了（快捷时间）：滚过去
    LaunchedEffect(value) { if (!state.isScrollInProgress && centered != value) state.scrollToItem(value.coerceIn(0, count - 1)) }
    LazyColumn(modifier.height(WHEEL_H * 3), state = state, flingBehavior = fling, horizontalAlignment = Alignment.CenterHorizontally) {
        item { Spacer(Modifier.height(WHEEL_H)) }
        items(count) { i ->
            val on = i == centered
            Box(Modifier.height(WHEEL_H).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(label(i), fontSize = if (on) 22.sp else 17.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    color = if (on) C.Ink else C.Faint.copy(alpha = 0.7f))
            }
        }
        item { Spacer(Modifier.height(WHEEL_H)) }
    }
}

@Composable
private fun CourseChip(t: String, on: Boolean, onClick: () -> Unit) {
    Text(t, fontSize = 13.sp, color = if (on) C.OnClay else C.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = if (on) LocalTextStyle.current.copy(shadow = null) else LocalTextStyle.current,
        modifier = Modifier.padding(top = 8.dp, end = 8.dp).widthIn(max = 200.dp)
            .glassButton(RoundedCornerShape(12.dp), tint = C.Clay, fill = if (on) C.Clay.copy(alpha = 0.92f) else C.Sand.copy(alpha = 0.9f), shadow = 0.dp) { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp))
}

/** 置顶的小图钉（待办页的行、排序模式的按钮）。 */
@Composable
fun PinMark(col: Color, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 13.dp) {
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        rotate(35f) {
            // 圆头 + 针身 + 针尖
            drawRoundRect(col, topLeft = androidx.compose.ui.geometry.Offset(w * 0.30f, h * 0.06f), size = androidx.compose.ui.geometry.Size(w * 0.40f, h * 0.40f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.12f))
            drawRect(col, topLeft = androidx.compose.ui.geometry.Offset(w * 0.18f, h * 0.44f), size = androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.10f))
            drawLine(col, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.52f), androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.96f), strokeWidth = w * 0.10f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

/**
 * 排序模式：没完成的待办按组列出（置顶 / 已过期 / 今天 / 即将），按住右边的把手上下拖动调整同一组里的顺序，
 * 点左边的图钉置顶 / 取消置顶。顺序存在待办里，桌面小部件一样。
 */
@Composable
private fun TodoSortList(g: Todos.Groups, now: Long) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 110.dp)) {
        Text(tr("按住右边的把手上下拖动调整顺序，点图钉置顶"), fontSize = 12.sp, color = C.Faint, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
        SortSection(tr("置顶"), g.pinned, now)
        SortSection(tr("已过期"), g.overdue, now)
        SortSection(tr("今天"), g.today, now)
        SortSection(tr("即将"), g.upcoming, now)
    }
}

private val SORT_ROW = 60.dp
private val SORT_GAP = 8.dp

@Composable
private fun SortSection(title: String, list: List<Todo>, now: Long) {
    if (list.isEmpty()) return
    val c = LocalContext.current
    var ids by remember(list) { mutableStateOf(list.map { it.id }) }
    val byId = remember(list) { list.associateBy { it.id } }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dy by remember { mutableStateOf(0f) }
    val step = with(androidx.compose.ui.platform.LocalDensity.current) { (SORT_ROW + SORT_GAP).toPx() }
    Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Soft, modifier = Modifier.padding(start = 10.dp, top = 16.dp, bottom = 6.dp))
    for (id in ids) {
        val t = byId[id] ?: continue
        key(id) {
            val dragging = dragId == id
            Row(Modifier.padding(vertical = SORT_GAP / 2).fillMaxWidth().height(SORT_ROW)
                .zIndex(if (dragging) 1f else 0f)
                .graphicsLayer { translationY = if (dragging) dy else 0f; val k = if (dragging) 1.02f else 1f; scaleX = k; scaleY = k }
                .liquidGlass(RoundedCornerShape(20.dp), shadow = 4.dp).padding(start = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).clickable { TodoStore.togglePin(c, t) }, contentAlignment = Alignment.Center) {
                    PinMark(if (t.pin) C.Clay else C.Faint.copy(alpha = 0.6f), size = 18.dp)
                }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(t.title, fontSize = 15.sp, color = C.Ink, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = if (t.due < 0) tr("没有截止时间") else dueText(t.due, t.allDay)
                    Text(sub, fontSize = 12.sp, color = if (Todos.overdue(t, now)) C.Clay else C.Soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // 拖动把手
                Box(Modifier.size(44.dp).pointerInput(id) {
                    detectDragGestures(
                        onDragStart = { dragId = id; dy = 0f },
                        onDragEnd = { dragId = null; dy = 0f; TodoStore.reorder(c, ids) },
                        onDragCancel = { dragId = null; dy = 0f },
                    ) { ch, d ->
                        ch.consume()
                        dy += d.y
                        val i = ids.indexOf(id)
                        if (dy > step / 2 && i < ids.size - 1) { ids = ids.toMutableList().apply { add(i + 1, removeAt(i)) }; dy -= step }
                        else if (dy < -step / 2 && i > 0) { ids = ids.toMutableList().apply { add(i - 1, removeAt(i)) }; dy += step }
                    }
                }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Menu, tr("拖动排序"), tint = C.Soft, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}
