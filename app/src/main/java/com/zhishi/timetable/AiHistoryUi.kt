package com.zhishi.timetable

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** AI 对话记录的读写：App 私有目录的 ai_chats.json（格式和整理规则在 AiConvos，AiHistory.kt）。 */
object AiChatStore {
    val ver = mutableStateOf(0)
    private var cache: List<AiConvo>? = null
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun file(c: Context) = File(c.applicationContext.filesDir, "ai_chats.json")

    @Synchronized fun all(c: Context): List<AiConvo> = cache ?: AiConvos.parseList(
        try { file(c).takeIf { it.exists() }?.readText() } catch (e: Exception) { null }).also { cache = it }
    fun get(c: Context, id: String) = all(c).firstOrNull { it.id == id }
    fun put(c: Context, cv: AiConvo) = set(c, AiConvos.upsert(all(c), cv))
    fun delete(c: Context, id: String) = set(c, AiConvos.delete(all(c), id))
    fun clear(c: Context) = set(c, emptyList())

    @Synchronized private fun set(c: Context, l: List<AiConvo>) {
        cache = l; ver.value++
        val s = AiConvos.listJson(l); val f = file(c)
        // 先写临时文件再改名：写到一半被杀掉也不会把原来的记录写坏
        io.execute { try { val tmp = File(f.parentFile, f.name + ".tmp"); tmp.writeText(s); if (!tmp.renameTo(f)) { f.writeText(s); tmp.delete() } }
            catch (e: Exception) { android.util.Log.w("ZhishiAi", "write chats failed", e) } }
    }
}

/** 对话的时间：今天 7:54 / 昨天 22:10 / 11月20日 9:00（和待办同一套说法）。 */
fun convoTime(ms: Long): String = dueText(ms)

/**
 * 对话记录（Ivory Tide）：衬线大标题「对话」、一行小字（本月几段、改了几处、都存在这台手机上）、
 * 筛选 全部 / 改课表 / 待办 / 问答（按每段对话里改了什么算）、每段一行（左边色条 + 衬线标题 + 时间和改动），
 * 底部一颗「新对话」胶囊。点一行接着聊；长按删除；右上角「清空」。
 */
@Composable
fun AiHistoryScreen(onBack: () -> Unit, onOpen: () -> Unit) {
    val c = LocalContext.current
    val v = AiChatStore.ver.value
    val list = remember(v) { AiChatStore.all(c) }
    var askClear by remember { mutableStateOf(false) }
    var askDel by remember { mutableStateOf<AiConvo?>(null) }
    var filter by remember { mutableStateOf(0) }
    val kinds = remember(list) { list.associate { it.id to ChangeKind.ofConvo(it.items) } }
    val shown = remember(list, filter) {
        when (filter) { 1 -> list.filter { ChangeKind.COURSE in kinds[it.id].orEmpty() }; 2 -> list.filter { ChangeKind.TODO in kinds[it.id].orEmpty() }
            3 -> list.filter { ChangeKind.QA in kinds[it.id].orEmpty() }; else -> list }
    }
    val meta = remember(list) {
        val ym = java.time.YearMonth.now()
        val month = list.filter { java.time.Instant.ofEpochMilli(it.updated).atZone(java.time.ZoneId.systemDefault()).let { z -> java.time.YearMonth.from(z) } == ym }
        val changed = month.sumOf { cv -> cv.items.mapNotNull { it.card }.sumOf { (it.changes.size - it.undone.size).coerceAtLeast(0) } }
        tr("本月 {0} 段 · 改了 {1} 处 · 都存在这台手机上", month.size, changed)
    }
    Box(Modifier.fillMaxSize().background(Ivory.paper)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable { onBack() }, contentAlignment = Alignment.Center) { Text("‹", fontSize = 26.sp, color = Ivory.ink) }
                Spacer(Modifier.weight(1f))
                if (list.isNotEmpty()) Text(tr("清空"), fontSize = 14.sp, color = Ivory.reply,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { askClear = true }.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            Text(tr("对话"), fontFamily = Ivory.serif, fontSize = 36.sp, fontWeight = FontWeight.SemiBold, color = Ivory.ink, modifier = Modifier.padding(start = 26.dp, top = 4.dp))
            Text(if (list.isEmpty()) tr("对话会自动保存在这台手机上") else meta, fontSize = 13.sp, color = Ivory.faint, modifier = Modifier.padding(start = 26.dp, top = 6.dp))
            if (list.isNotEmpty()) Row(Modifier.padding(start = 26.dp, top = 18.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                listOf(tr("全部"), tr("改课表"), tr("待办"), tr("问答")).forEachIndexed { i, t ->
                    val on = i == filter
                    Column(Modifier.clip(RoundedCornerShape(6.dp)).clickable { filter = i }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(t, fontSize = 15.sp, color = if (on) Ivory.ink else Ivory.faint, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                        Box(Modifier.padding(top = 4.dp).width(if (on) 22.dp else 0.dp).height(2.dp).background(Ivory.ink))
                    }
                }
            }
            if (list.isEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 40.dp)) {
                Text(tr("还没有和 AI 的对话"), fontFamily = Ivory.serif, fontSize = 20.sp, color = Ivory.ink)
                Text(tr("点底部导航条中间的 ✦ 开始聊"), fontSize = 13.sp, color = Ivory.faint, modifier = Modifier.padding(top = 6.dp))
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 26.dp, end = 26.dp, top = 6.dp, bottom = 120.dp)) {
                if (shown.isEmpty()) item { Text(tr("这一类还没有对话"), fontSize = 14.sp, color = Ivory.faint, modifier = Modifier.padding(top = 18.dp)) }
                items(shown, key = { it.id }) { cv -> ConvoRow(cv, kinds[cv.id].orEmpty(), onOpen = { if (AiChat.load(c, cv.id)) onOpen() }, onDelete = { askDel = cv }) }
            }
        }
        // 新对话：底部一颗胶囊（墨色小圆 + 字）
        Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 22.dp).clip(CircleShape)
            .background(if (C.dark) Color(0xFF242228) else Color.White).border(1.dp, Ivory.hair, CircleShape)
            .clickable { AiChat.reset(); onOpen() }.padding(start = 6.dp, end = 20.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(Ivory.button), contentAlignment = Alignment.Center) { WaveGlyph(Ivory.onButton, 18.dp) }
            Text(tr("新对话"), fontSize = 15.sp, color = Ivory.ink, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 12.dp))
        }
    }
    askDel?.let { cv ->
        ConfirmDialog(tr("删除这段对话？"), cv.title, tr("删除"), onYes = { AiChatStore.delete(c, cv.id); AiChat.forget(cv.id); askDel = null }, onNo = { askDel = null })
    }
    if (askClear) ConfirmDialog(tr("清空全部对话记录？"), tr("删掉后没法恢复；课表和待办不受影响。"), tr("清空"),
        onYes = { AiChatStore.clear(c); AiChat.forgetAll(); askClear = false }, onNo = { askClear = false })
}

/** 对话记录里的一行：左边色条（改了课表 = 珊瑚、改了待办 = 沙色、只问答 = 蓝）、衬线标题、时间和改动数。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ConvoRow(cv: AiConvo, kinds: Set<String>, onOpen: () -> Unit, onDelete: () -> Unit) {
    val cur = cv.id == AiChat.convoId && AiChat.items.isNotEmpty()
    val kind = when { ChangeKind.COURSE in kinds -> ChangeKind.COURSE; ChangeKind.TODO in kinds -> ChangeKind.TODO; else -> ChangeKind.OTHER }
    val changed = cv.items.mapNotNull { it.card }.sumOf { (it.changes.size - it.undone.size).coerceAtLeast(0) }
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onDelete)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 14.dp)) {
            Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Ivory.sliver(kind)))
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(cv.title.ifBlank { tr("新对话") }, fontFamily = Ivory.serif, fontSize = 19.sp, lineHeight = 26.sp, color = Ivory.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val m = listOfNotNull(convoTime(cv.updated), if (changed > 0) tr("{0} 处改动", changed) else if (ChangeKind.QA in kinds) tr("问答") else null,
                    if (cur) tr("当前") else null).joinToString(" · ")
                Text(m, fontSize = 12.sp, color = Ivory.faint, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(0.8.dp).background(Ivory.hair))
    }
}

/** 一段对话整页打开：和面板里一样的对话，可以接着聊、回复任意一条。 */
@Composable
fun AiConvoScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    // 测试脚本：ai_convo:N 打开对话记录里第 N 段（1 = 最新）
    LaunchedEffect(Nav.subState.value) { val n = Nav.sub; if (n >= 1) { AiChatStore.all(c).getOrNull(n - 1)?.let { AiChat.load(c, it.id) }; Nav.sub = 0 } }
    Box(Modifier.fillMaxSize().background(Ivory.paper).statusBarsPadding()) { AiScreen(edge = false, onBack = onBack, onClose = onBack) }
}

/** 确认对话框（删除 / 清空这类没法撤回的操作）。 */
@Composable
fun ConfirmDialog(title: String, body: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(onDismissRequest = onNo, containerColor = Color.Transparent, tonalElevation = 0.dp, shape = DialogShape, modifier = dialogGlass(),
        title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink) },
        text = { if (body.isNotBlank()) Text(body, fontSize = 14.sp, color = C.Soft, lineHeight = 20.sp, maxLines = 4, overflow = TextOverflow.Ellipsis) },
        confirmButton = { Text(yes, fontSize = 15.sp, color = C.ClayDeep, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onYes() }.padding(horizontal = 12.dp, vertical = 8.dp)) },
        dismissButton = { Text(tr("取消"), fontSize = 15.sp, color = C.Soft,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onNo() }.padding(horizontal = 12.dp, vertical = 8.dp)) })
}
