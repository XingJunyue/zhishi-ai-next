package com.zhishi.timetable

import android.Manifest
import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 对话里的一项。 */
sealed class ChatItem {
    val key = "k" + SEQ.incrementAndGet()
    /** quote = 这句话在回复哪一条。 */
    class User(val text: String, val images: Int = 0, val quote: AiQuote? = null) : ChatItem()
    class Bot(val text: String) : ChatItem()
    /**
     * 改好了的一批（AI 的改动马上生效）：每项改动的前后对比；batch = 这一批的撤销（进程内），
     * null = 从对话记录里读回来的，只显示最后的状态（已改好 / 部分撤销 / 已撤销；老对话里还有已取消），不能再撤销。
     */
    class Card(val batch: UndoBatch?, val changes: List<AiChange>, val failed: Int, initial: Int = APPLIED, private val undone0: Set<Int> = emptySet(),
               kinds0: List<String> = emptyList()) : ChatItem() {
        constructor(batch: UndoBatch, failed: Int) : this(batch, batch.entries.map { it.change }, failed)
        /** 每项改动动的是什么（课表 / 待办 / 其他）：回执左边色条的颜色。 */
        val kinds: List<String> = batch?.entries?.map { ChangeKind.ofKeys(it.keys) } ?: kinds0
        val st = mutableStateOf(initial)
        fun undone(): Set<Int> = batch?.undone?.value ?: undone0
        fun state(): Int = if (batch == null && st.value != APPLIED) st.value else undone().size.let { n -> when { n == 0 -> APPLIED; n >= changes.size -> UNDONE; else -> PARTIAL } }
    }
    class Error(val text: String, val retry: Boolean) : ChatItem()
    class Info(val text: String) : ChatItem()
    companion object {
        const val PENDING = AiConvos.PENDING; const val APPLIED = AiConvos.APPLIED; const val CANCELLED = AiConvos.CANCELLED; const val UNDONE = AiConvos.UNDONE; const val PARTIAL = AiConvos.PARTIAL
        private val SEQ = java.util.concurrent.atomic.AtomicLong()
        /** 存储用的样子。 */
        fun saved(i: ChatItem): SavedItem = when (i) {
            is User -> SavedItem(AiConvos.USER, i.text, i.quote, i.images)
            is Bot -> SavedItem(AiConvos.BOT, i.text)
            is Card -> SavedItem(AiConvos.CARD, card = SavedCard(i.changes, i.failed, i.state(), i.undone(), i.kinds))
            is Error -> SavedItem(AiConvos.ERROR, i.text, retry = i.retry)
            is Info -> SavedItem(AiConvos.INFO, i.text)
        }
        /** 读回来：卡片没有 plan（不能再应用），还没确认的算已取消；出错的不再给「重试」。 */
        fun restored(s: SavedItem): ChatItem = when (s.kind) {
            AiConvos.USER -> User(s.text, s.images, s.quote)
            AiConvos.BOT -> Bot(s.text)
            AiConvos.CARD -> Card(null, s.card?.changes ?: emptyList(), s.card?.failed ?: 0, AiConvos.restoredState(s.card?.state ?: CANCELLED), s.card?.undone ?: emptySet(),
                s.card?.let { c -> c.changes.indices.map { ChangeKind.of(c, it) } } ?: emptyList())
            AiConvos.ERROR -> Error(s.text, false)
            else -> Info(s.text)
        }
    }
}

/** AI 助手的状态（进程内，收起面板不丢）。 */
object AiChat {
    val open = mutableStateOf(false)
    /** 从哪个标签页打开的：决定空状态的建议。 */
    val from = mutableStateOf("table")
    val items = mutableStateListOf<ChatItem>()
    val busy = mutableStateOf<String?>(null)
    val toast = mutableStateOf<String?>(null)
    /** 提示条上带不带「撤销」（点了打开最后一批的撤销列表）。 */
    val toastUndo = mutableStateOf(false)
    /** 最后改好的一批（提示条上的「撤销」）。 */
    val lastBatch = mutableStateOf<UndoBatch?>(null)
    /** 刚加了带提醒的待办：界面去申请通知权限。 */
    val wantNotify = mutableStateOf(0)
    /** 测试钩子：打开后要展开到多高（"full" / "half"）。 */
    val wantFull = mutableStateOf(false)
    /** 等着导入预览的识别结果。 */
    val recognized = mutableStateOf<List<JwCourse>?>(null)
    /** 正在回复哪一条（输入框上面的引用条）。 */
    val replyTo = mutableStateOf<ChatItem?>(null)
    /** 现在这段对话在对话记录里的 id 和开始时间。 */
    var convoId = newId(); private set
    private var created = 0L
    private fun newId() = "c" + System.currentTimeMillis().toString(36) + (100..999).random()
    private var agent: AiAgent? = null
    fun agent(c: android.content.Context): AiAgent = (agent ?: AiAgent(Ai.client(c)).also { agent = it }).also { it.client = Ai.client(c) }
    fun reset() { items.clear(); agent?.reset(); toast.value = null; replyTo.value = null; lastBatch.value = null; convoId = newId(); created = 0L }
    fun show(tab: String) { from.value = tab; open.value = true }

    /** 引用某一条：用户 / AI 的话、确认卡片（改动标题）。出错和提示不能引用。 */
    fun quoteOf(i: ChatItem): AiQuote? = when (i) {
        is ChatItem.User -> AiQuote(true, i.text)
        is ChatItem.Bot -> AiQuote(false, i.text)
        is ChatItem.Card -> AiQuote(false, AiConvos.quoteText(ChatItem.saved(i)))
        else -> null
    }?.takeIf { it.text.isNotBlank() }

    /** 存进对话记录（有用户说过话才存）：每一步之后都调，杀掉进程也不丢。 */
    fun persist(c: android.content.Context) {
        if (items.none { it is ChatItem.User }) return
        val now = System.currentTimeMillis(); if (created == 0L) created = now
        val saved = items.map { ChatItem.saved(it) }
        try { AiChatStore.put(c, AiConvo(convoId, created, now, AiConvos.title(saved), saved, agent?.history?.toList() ?: emptyList())) }
        catch (e: Throwable) { android.util.Log.w("ZhishiAi", "save chat failed", e) }
    }

    /** 打开对话记录里的一段接着聊（正在想的时候不换）。 */
    fun load(c: android.content.Context, id: String): Boolean {
        if (id == convoId && items.isNotEmpty()) return true
        if (busy.value != null) return false
        val cv = AiChatStore.get(c, id) ?: return false
        persist(c)
        items.clear(); items.addAll(cv.items.map { ChatItem.restored(it) })
        agent(c).restore(cv.history)
        convoId = cv.id; created = cv.created
        toast.value = null; toastUndo.value = false; replyTo.value = null; lastBatch.value = null
        return true
    }
    /** 对话记录里删掉了正在进行的这段：界面上也清空。 */
    fun forget(id: String) { if (id == convoId) reset() }

    /** 发一句话（在协程里调）。带着引用时，发给模型的话前面加上引用的那条。 */
    suspend fun say(c: android.content.Context, text: String) {
        val t = text.trim(); if (t.isEmpty() || busy.value != null) return
        val q = replyTo.value?.let { quoteOf(it) }
        replyTo.value = null
        items += ChatItem.User(t, quote = q)
        val content = AiConvos.quoteContext(t, q, Tr.lang)
        run(c) { a, st, ap -> a.send(content, st, aiEnv(), Tr.lang, ap) }
    }
    suspend fun retry(c: android.content.Context) {
        if (busy.value != null) return
        items.removeAll { it is ChatItem.Error }
        run(c) { a, st, ap -> a.retry(st, aiEnv(), Tr.lang, ap) }
    }
    /**
     * 跑一轮：模型调的工具马上写进存储（主线程，从当前真实状态出发、只动这批改过的东西），
     * 一轮结束后所有改动合成一批：对话里一张「已改好 N 处」卡片 + 提示条「已改好 N 处 · 撤销」（点开是自定义撤回列表）。
     */
    private suspend fun run(c: android.content.Context, f: (AiAgent, AppState, (AiPlan) -> AppState?) -> List<AiAgent.Step>) {
        if (!Ai.ready(c)) { items += ChatItem.Error(aiErrorText(AiError.NotConfigured("all")), false); persist(c); return }
        busy.value = tr("正在想…")
        val a = agent(c)
        val apply: (AiPlan) -> AppState? = { plan -> try { CloudSync.onMain { AiUndo.applyNow(c, plan) } } catch (e: Throwable) { android.util.Log.w("ZhishiAi", "apply failed", e); null } }
        val (before, steps) = withContext(Dispatchers.IO) {
            val st = AiStateIO.read(c)
            st to (try { f(a, st, apply) } catch (e: Throwable) { listOf(AiAgent.Step.Failed(e)) })
        }
        busy.value = null
        for (s in steps) when (s) {
            is AiAgent.Step.Text -> items += ChatItem.Bot(plain(s.text))
            is AiAgent.Step.Applied -> {
                val b = AiUndo.batch(s.edits, before)
                items += ChatItem.Card(b, s.failed)
                lastBatch.value = b
                toast.value = b.title; toastUndo.value = true
                if (s.edits.any { e -> e.after.values.any { it is Todo && it.remind && !it.done } }) wantNotify.value++
            }
            is AiAgent.Step.Nav -> { Nav.open.value = s.dest; open.value = false }
            is AiAgent.Step.Failed -> items += ChatItem.Error(aiErrorText(s.error), true)
        }
        persist(c)
    }

    /** 打开撤销列表：card = 哪一批（默认最后一批）。 */
    fun undo(c: android.content.Context, b: UndoBatch? = lastBatch.value, pre: Set<Int>? = null) {
        b ?: return
        hookUndo(c)
        UndoCenter.open(b, pre)
    }

    /** 撤销完了：告诉模型撤销了哪几项、更新卡片和提示条、存对话。 */
    fun hookUndo(c: android.content.Context) {
        val ctx = c.applicationContext ?: c
        UndoCenter.after = { b, r ->
            if (b.kind == UndoBatch.AI && r.done.isNotEmpty() && items.any { it is ChatItem.Card && it.batch === b }) {
                agent?.noteUndo(r.done.sorted().map { b.entries[it].change.title })
                toastUndo.value = b.left > 0
                toast.value = UndoCenter.msg.value
                persist(ctx)
            }
        }
    }
    /** 回复里的 Markdown 粗体、标题符号去掉（界面是纯文字）。 */
    fun plain(t: String) = t.replace("**", "").replace(Regex("(?m)^#{1,6}\\s*"), "").trim()

    /** 截图识别（导入菜单和对话里附图共用）。 */
    suspend fun recognize(c: android.content.Context, uris: List<Uri>, inChat: Boolean): String? {
        if (!Ai.ready(c)) return aiErrorText(AiError.NotConfigured("all"))
        busy.value = tr("正在识别课表…")
        if (inChat) items += ChatItem.User(tr("[课表截图 ×{0}]", uris.size), uris.size)
        val r = withContext(Dispatchers.IO) {
            try {
                val imgs = uris.take(6).mapNotNull { AiImages.load(c, it) }
                if (imgs.isEmpty()) Result.failure(IllegalStateException(tr("图片打不开"))) else Result.success(AiVision.recognize(c, imgs))
            } catch (e: Throwable) { Result.failure(e) }
        }
        busy.value = null
        val err = r.exceptionOrNull()?.let { if (it is IllegalStateException) it.message else aiErrorText(it, !Ai.hasVisionModel(c)) }
        val out = r.getOrNull()
        if (out != null && out.courses.isEmpty()) return tr("没认出课程，换一张更清楚、带星期表头的截图试试").also { if (inChat) { items += ChatItem.Error(it, false); persist(c) } }
        if (err != null) { if (inChat) { items += ChatItem.Error(err, false); persist(c) }; return err }
        out!!
        if (inChat) {
            agent(c).noteRecognition(out.courses.size, out.courses.map { it.name })
            items += ChatItem.Info(tr("认出 {0} 节课，在导入预览里选「覆盖」或「追加」", out.courses.size) + if (out.dropped > 0) "；" + tr("{0} 条不完整的已跳过", out.dropped) else "")
            persist(c)
        }
        recognized.value = out.courses
        return null
    }
}

/** 底部导航条里 AI 入口的图标：两颗四角星（闪光）。 */
@Composable
fun SparkleIcon(tint: Color, filled: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        fun star(cx: Float, cy: Float, r: Float): Path = Path().apply {
            val k = r * 0.28f
            moveTo(cx, cy - r); quadraticBezierTo(cx + k * 0.4f, cy - k * 0.4f, cx + r, cy)
            quadraticBezierTo(cx + k * 0.4f, cy + k * 0.4f, cx, cy + r); quadraticBezierTo(cx - k * 0.4f, cy + k * 0.4f, cx - r, cy)
            quadraticBezierTo(cx - k * 0.4f, cy - k * 0.4f, cx, cy - r); close()
        }
        val big = star(w * 0.42f, w * 0.56f, w * 0.36f); val small = star(w * 0.80f, w * 0.22f, w * 0.17f)
        if (filled) { drawPath(big, tint); drawPath(small, tint) }
        else { val st = Stroke(w * 0.075f); drawPath(big, tint, style = st); drawPath(small, tint, style = st) }
    }
}

// ======================================================================
// AI 助手的界面：「Ivory Tide」——象牙纸底、衬线字、底部一层「潮水」渐变，颜色就是状态：
// 空闲 = 沙色、在听 = 蓝、在想 / 在回 = 珊瑚。正中间一枚半透明胶囊：＋（识别截图）、墨色主按钮（说话 / 发送 / 停）、✕。
// ======================================================================

/** Ivory Tide 的配色（浅 / 深）。 */
object Ivory {
    val paper get() = if (C.dark) Color(0xFF17161A) else Color(0xFFFAF8F3)
    /** 用户的话（半粗，墨色）。 */
    val ink get() = if (C.dark) Color(0xFFF2EFE8) else Color(0xFF1A1915)
    /** AI 的回复（常规，暖灰）。 */
    val reply get() = if (C.dark) Color(0xFFB3AEA4) else Color(0xFF6B675F)
    val faint get() = if (C.dark) Color(0xFF77736A) else Color(0xFFA8A397)
    val hair get() = if (C.dark) Color(0xFF2C2A30) else Color(0xFFE6E1D6)
    val SAND = Color(0xFFE6D7B8)
    val BLUE = Color(0xFFBFD3EA)
    val BLUSH = Color(0xFFE9A48E)
    /** 主按钮：墨色圆 + 纸色图标。 */
    val button get() = if (C.dark) Color(0xFFF2EFE8) else Color(0xFF1A1915)
    val onButton get() = if (C.dark) Color(0xFF17161A) else Color(0xFFFAF8F3)
    /** 一项改动的色条：课表 = 珊瑚、待办 = 沙色、其他（设置 / 问答）= 蓝。 */
    fun sliver(kind: String): Color = when (kind) { ChangeKind.COURSE -> BLUSH; ChangeKind.TODO -> Color(0xFFD9C08E); else -> BLUE }
    val serif = androidx.compose.ui.text.font.FontFamily.Serif
}

/** 现在的「潮水」：idle / listen / think。 */
private enum class Tide { IDLE, LISTEN, THINK }

/**
 * AI 助手：从底部导航条的 ✦ 打开，整屏的象牙纸（从下面升上来）。返回键 / ✕ / ⌄ 收起。
 * 改动马上生效（回执里每项都能撤销），收起后在课表、待办里就能看到。
 */
@Composable
fun AiSheetHost() {
    val c = LocalContext.current
    val open = AiChat.open.value
    BackHandler(enabled = open) { AiChat.open.value = false }
    // 导入预览（识别出的课）
    AiChat.recognized.value?.let { r ->
        ImportPreview(r, onSave = { replace -> applyImport(c, r, replace); AiData.ver.value++; AiChat.recognized.value = null
            AiChat.toastUndo.value = false; AiChat.toast.value = tr("已导入 {0} 节课", r.size) }, onClose = { AiChat.recognized.value = null })
    }
    androidx.compose.animation.AnimatedVisibility(open,
        enter = androidx.compose.animation.slideInVertically(spring(dampingRatio = 0.9f, stiffness = 420f)) { it / 3 } + androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.slideOutVertically { it / 3 } + androidx.compose.animation.fadeOut()) {
        AiScreen(edge = true, onBack = null) { AiChat.open.value = false; AiChat.wantFull.value = false }
    }
}

/**
 * 对话整屏（面板和「对话记录」里打开的同一个）。edge = 自己让开状态栏和导航栏（面板盖在整个窗口上）；
 * onBack = 左上角返回（对话记录里打开时），null = 左上角是 ⌄ / 历史。
 */
@Composable
fun AiScreen(edge: Boolean, onBack: (() -> Unit)?, onClose: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    val items = AiChat.items
    val list = rememberLazyListState()
    val ready = remember(Ai.ver.value) { Ai.ready(c) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        if (uris.isNotEmpty()) scope.launch { AiChat.recognize(c, uris, inChat = true) }
    }
    fun attach() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    fun send(t: String) { if (t.isNotBlank() && AiChat.busy.value == null) { input = ""; scope.launch { AiChat.say(c, t) } } }
    LaunchedEffect(items.size, AiChat.busy.value, Voice.active) { if (items.isNotEmpty()) { delay(50); list.animateScrollToItem(list.layoutInfo.totalItemsCount.coerceAtLeast(1) - 1) } }
    LaunchedEffect(AiChat.toast.value) { if (AiChat.toast.value != null) { delay(if (AiChat.toastUndo.value) 10000 else 6000); AiChat.toast.value = null } }
    LaunchedEffect(AiChat.wantNotify.value) { if (AiChat.wantNotify.value > 0 && Build.VERSION.SDK_INT >= 33 && !TodoAlarm.canNotify(c)) perm.launch(Manifest.permission.POST_NOTIFICATIONS) }
    // 语音输入：识别出来的字实时接在原来的字后面（不自动发送）；上滑取消就还原
    val vActive = Voice.active
    LaunchedEffect(Voice.live.value, vActive) { if (vActive) input = VoiceFlow.merge(Voice.prefix, Voice.live.value) }
    val cancel0 = remember { Voice.cancelled.value }
    LaunchedEffect(Voice.cancelled.value) { if (Voice.cancelled.value != cancel0) input = Voice.prefix }
    DisposableEffect(Unit) { onDispose { if (Voice.active) Voice.stop(commit = false) } }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val reply: (ChatItem) -> Unit = { AiChat.replyTo.value = it }
    val copy: (String) -> Unit = { t -> clipboard.setText(androidx.compose.ui.text.AnnotatedString(t)); AiChat.toastUndo.value = false; AiChat.toast.value = tr("已复制") }
    LaunchedEffect(AiChat.replyTo.value) { if (AiChat.replyTo.value != null && items.isNotEmpty()) { delay(50); list.animateScrollToItem(items.size) } }

    val tide = when { AiChat.busy.value != null -> Tide.THINK; Voice.active -> Tide.LISTEN; else -> Tide.IDLE }
    Box(Modifier.fillMaxSize().background(Ivory.paper).pointerInput(Unit) { detectTapGestures { } }) {
        TideGlow(tide, Modifier.align(Alignment.BottomCenter))
        Column(Modifier.fillMaxSize().then(if (edge) Modifier.statusBarsPadding() else Modifier).imePadding()) {
            AiHeader(items.isNotEmpty(), onBack, onClose)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(start = 26.dp, end = 26.dp, top = 6.dp, bottom = 12.dp)) {
                if (items.isEmpty() && !Voice.active) item { IdlePrompts(ready, onPick = { t, go -> if (go) send(t) else input = t }, onShot = { attach() }) }
                items(items, key = { it.key }) { it0 -> ChatRow(it0, onRetry = { scope.launch { AiChat.retry(c) } }, onReply = reply, onCopy = copy) }
                if (AiChat.busy.value != null) item { ThinkingLine(AiChat.busy.value ?: "") }
                if (Voice.active) item { LiveSpeech() }
            }
            AiTip()
            AiChat.toast.value?.let { t -> ToastLine(t) }
            AiChat.replyTo.value?.let { r -> AiChat.quoteOf(r)?.let { q -> ReplyBar(q) { AiChat.replyTo.value = null } } }
            TypeLine(input, ready) { input = it }
            Caption(input, ready)
            TideCapsule(input, edge, onAttach = { attach() }, onSend = { send(input) }, onClose = onClose)
        }
    }
}

/** 底部的潮水：从透明渐到状态色，颜色变化时慢慢过渡。 */
@Composable
private fun TideGlow(t: Tide, m: Modifier) {
    val target = when (t) { Tide.IDLE -> Ivory.SAND; Tide.LISTEN -> Ivory.BLUE; Tide.THINK -> Ivory.BLUSH }
    val col by androidx.compose.animation.animateColorAsState(target, androidx.compose.animation.core.tween(700), label = "tide")
    val k = if (C.dark) 0.38f else 1f
    val breathe = rememberInfiniteTransition(label = "tideB").animateFloat(0.92f, 1f, infiniteRepeatable(tween(2400), RepeatMode.Reverse), label = "b")
    Box(m.fillMaxWidth().fillMaxHeight(if (t == Tide.IDLE) 0.42f else 0.58f).graphicsLayer { alpha = if (t == Tide.IDLE) 1f else breathe.value }
        .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 0.55f to col.copy(alpha = 0.45f * k), 1f to col.copy(alpha = 0.95f * k))))
}

/** 顶栏：空闲时左边「对话记录」、右边「设置」；对话中左边 ⌄ / ‹，中间标题和一行小字，右边「新对话」。 */
@Composable
private fun AiHeader(talking: Boolean, onBack: (() -> Unit)?, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            onBack != null -> IvoryIcon(tr("返回"), { onBack() }) { ChevronGlyph(Ivory.ink, left = true) }
            talking -> IvoryIcon(tr("收起"), { onClose() }) { ChevronGlyph(Ivory.ink, left = false) }
            else -> IvoryIcon(tr("对话记录"), { AiChat.open.value = false; Nav.open.value = "ai_history" }) { HistoryGlyph(Ivory.ink) }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            if (talking) {
                val title = AiConvos.title(AiChat.items.map { ChatItem.saved(it) }).ifBlank { tr("新对话") }
                Text(title, fontFamily = Ivory.serif, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ivory.ink, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val n = AiChat.items.filterIsInstance<ChatItem.Card>().sumOf { it.changes.size - it.undone().size }
                Text(if (n > 0) tr("改了 {0} 处", n) else tr("{0} 条消息", AiChat.items.count { it is ChatItem.User || it is ChatItem.Bot }),
                    fontSize = 11.sp, color = Ivory.faint, maxLines = 1)
            }
        }
        if (talking) IvoryIcon(tr("新对话"), { AiChat.reset() }) { NewGlyph(Ivory.ink) }
        else IvoryIcon(tr("AI 设置"), { AiChat.open.value = false; Nav.open.value = "ai_settings" }) { SlidersGlyph(Ivory.ink) }
    }
}

@Composable
private fun IvoryIcon(desc: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).semantics { contentDescription = desc }.clickable { onClick() }, contentAlignment = Alignment.Center) { content() }
}

/** 空闲：三四句大号衬线的建议（点了直接发，带冒号的填进输入框），一行「改动马上生效，改完都能撤销。」 */
@Composable
private fun IdlePrompts(ready: Boolean, onPick: (String, Boolean) -> Unit, onShot: () -> Unit) {
    val todo = AiChat.from.value == "todo"
    val prompts = if (todo) listOf(tr("今天有哪些待办要做？") to true, tr("这周有哪些待办快到期了？") to true, tr("把最近要交的待办置顶") to true, tr("加个待办：") to false)
        else listOf(tr("明天有什么课？") to true, tr("这周有哪些待办快到期了？") to true, tr("加一节课：") to false)
    Column(Modifier.fillMaxWidth().padding(top = 36.dp)) {
        for ((t, go) in prompts) Text(t.trimEnd('：', ':') + if (go) "" else "…", fontFamily = Ivory.serif, fontSize = 24.sp, lineHeight = 32.sp, color = Ivory.ink,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(t, go) }.padding(vertical = 9.dp))
        if (!todo) Text(tr("识别一张课表截图"), fontFamily = Ivory.serif, fontSize = 24.sp, lineHeight = 32.sp, color = Ivory.ink,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onShot() }.padding(vertical = 9.dp))
        Text(tr("改动马上生效，改完都能撤销。"), fontFamily = Ivory.serif, fontSize = 15.sp, color = Ivory.faint, modifier = Modifier.padding(top = 14.dp))
        if (!ready) Text(tr("还没设置 AI 接口：点右上角的设置，填好接口地址、API Key 和模型。"), fontSize = 13.sp, color = Ivory.reply, lineHeight = 20.sp,
            modifier = Modifier.padding(top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ivory.hair.copy(alpha = 0.6f)).padding(horizontal = 14.dp, vertical = 11.dp))
    }
}

/** 正在想：一行淡淡的衬线字 + 三个慢慢闪的点。 */
@Composable
private fun ThinkingLine(t: String) {
    val a = rememberInfiniteTransition(label = "think").animateFloat(0.3f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    Text(t, fontFamily = Ivory.serif, fontSize = 18.sp, color = Ivory.faint, modifier = Modifier.padding(top = 14.dp).graphicsLayer { alpha = a.value })
}

/** 正在说的话：大号衬线，已经认出来的字是墨色，后面一个淡淡的「…」。 */
@Composable
private fun LiveSpeech() {
    val t = Voice.live.value
    val label = when { Voice.finishing.value -> tr("正在识别…"); else -> null }
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = Ivory.ink, fontWeight = FontWeight.SemiBold)) { append(t) }
            withStyle(SpanStyle(color = Ivory.faint)) { append(if (t.isEmpty()) "……" else "…") }
        }, fontFamily = Ivory.serif, fontSize = 23.sp, lineHeight = 33.sp)
        if (label != null) Text(label, fontSize = 12.sp, color = Ivory.faint, modifier = Modifier.padding(top = 6.dp))
    }
}

/** 提示条（已复制、已改好 N 处 · 撤销）：一行衬线小字。 */
@Composable
private fun ToastLine(t: String) {
    val c = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, fontFamily = Ivory.serif, fontSize = 14.sp, color = Ivory.reply, modifier = Modifier.weight(1f), maxLines = 1)
        if (AiChat.lastBatch.value != null && AiChat.toastUndo.value) Text(tr("撤销…"), fontSize = 13.sp, color = Ivory.ink,
            textDecoration = TextDecoration.Underline, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { AiChat.undo(c) }.padding(6.dp))
    }
}

/** 打字的一行：衬线输入框 + 一道细线（随时都能打字，和说话一样不自动发送；点主按钮发送）。 */
@Composable
private fun TypeLine(input: String, ready: Boolean, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 2.dp)) {
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            if (input.isEmpty()) Text(if (ready) tr("也可以在这里打字") else tr("先在「设置」里填好 AI 接口"), fontFamily = Ivory.serif, fontSize = 17.sp, color = Ivory.faint, maxLines = 1)
            BasicTextField(input, onChange, maxLines = 4, cursorBrush = SolidColor(Ivory.ink),
                textStyle = TextStyle(fontFamily = Ivory.serif, fontSize = 17.sp, lineHeight = 25.sp, color = Ivory.ink),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "ai-input" })
        }
        Box(Modifier.fillMaxWidth().height(0.8.dp).background(Ivory.hair))
    }
}

/** 胶囊上面的一行小字：现在能做什么。 */
@Composable
private fun Caption(input: String, ready: Boolean) {
    val t = when {
        AiChat.busy.value != null -> AiChat.busy.value ?: tr("正在想…")
        Voice.finishing.value -> tr("正在识别…")
        Voice.recording.value && Voice.armed.value -> tr("松开手指，取消这次输入")
        Voice.recording.value && Voice.latched.value -> tr("正在听 · 再点一下结束")
        Voice.recording.value -> tr("正在听 · 松开结束，上滑取消")
        input.isNotBlank() -> tr("点 ↑ 发送")
        !ready -> tr("先在右上角的设置里填好 AI 接口")
        else -> tr("轻点说话，按住也行")
    }
    Text(t, fontSize = 13.sp, color = Ivory.reply, textAlign = TextAlign.Center, maxLines = 1,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp))
}

/**
 * 半透明胶囊里的三个 66dp 圆：＋（识别截图）、墨色主按钮、✕（收起）。
 * 主按钮：有字 → ↑ 发送；在想 → 一个小方块（等它回完）；不然是麦克风：轻点开始说、再点结束；按住说、松开结束、上滑取消。
 */
@Composable
private fun TideCapsule(input: String, edge: Boolean, onAttach: () -> Unit, onSend: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxWidth().then(if (edge) Modifier.navigationBarsPadding() else Modifier).padding(bottom = 14.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.clip(CircleShape).background(Color.White.copy(alpha = if (C.dark) 0.10f else 0.55f))
            .border(1.dp, Color.White.copy(alpha = if (C.dark) 0.12f else 0.8f), CircleShape).padding(7.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(66.dp).clip(CircleShape).background(Ivory.paper.copy(alpha = 0.92f)).semantics { contentDescription = tr("识别截图") }.clickable { onAttach() },
                contentAlignment = Alignment.Center) { PlusGlyph(Ivory.ink, 20.dp) }
            CentreButton(input, onSend)
            Box(Modifier.size(66.dp).clip(CircleShape).background(Ivory.paper.copy(alpha = 0.92f)).semantics { contentDescription = tr("收起") }.clickable { onClose() },
                contentAlignment = Alignment.Center) { CrossGlyph(Ivory.ink) }
        }
    }
}

/** 主按钮（手势和原来的「按住说话」同一套流程：先要模型、再要麦克风权限；识别出的字进输入框，不自动发送）。 */
@Composable
private fun CentreButton(input: String, onSend: () -> Unit) {
    val c = LocalContext.current
    val cancelPx = with(LocalDensity.current) { 72.dp.toPx() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Voice.markAsked(c)
        if (ok) { AiChat.toastUndo.value = false; AiChat.toast.value = tr("可以了，轻点主按钮说话") }
        else if (Voice.perm(c) == MicPerm.BLOCKED) Voice.dialog.value = "blocked"
        else { AiChat.toastUndo.value = false; AiChat.toast.value = tr("没有麦克风权限，用不了语音输入") }
    }
    val toast: (String) -> Unit = { t -> AiChat.toastUndo.value = false; AiChat.toast.value = t }
    val inputNow by rememberUpdatedState(input)
    val sendNow by rememberUpdatedState(onSend)
    val busy = AiChat.busy.value != null
    val rec = Voice.recording.value
    val mode = when { busy -> 2; rec || Voice.finishing.value -> 1; input.isNotBlank() -> 3; else -> 0 }   // 0 麦克风 1 在听 2 在想 3 发送
    val pulse = rememberInfiniteTransition(label = "mic").animateFloat(1f, 1.07f, infiniteRepeatable(tween(560), RepeatMode.Reverse), label = "p")
    Box(Modifier.size(66.dp).semantics { contentDescription = if (mode == 3) tr("发送") else tr("按住说话") }
        .graphicsLayer { val k = if (rec) pulse.value else 1f; scaleX = k; scaleY = k }
        .clip(CircleShape).background(if (Voice.armed.value) Ivory.BLUSH else Ivory.button)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val t0 = SystemClock.elapsedRealtime()
                // 已经在听（轻点开始的）：这一下就是结束
                if (Voice.recording.value) {
                    while (true) { val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: break; if (!ch.pressed) break; ch.consume() }
                    Voice.stop(commit = true)
                    return@awaitEachGesture
                }
                if (AiChat.busy.value != null || Voice.finishing.value) {
                    while (true) { val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: break; if (!ch.pressed) break; ch.consume() }
                    return@awaitEachGesture
                }
                if (inputNow.isNotBlank()) {
                    var up = false
                    while (true) { val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: break; if (!ch.pressed) { up = true; break }; ch.consume() }
                    if (up) sendNow()
                    return@awaitEachGesture
                }
                val go = Voice.press(c)
                when (go) {
                    VoiceFlow.Press.START -> { Voice.prefix = inputNow; Voice.start(c) { toast(it) } }
                    VoiceFlow.Press.NEED_MODEL -> Voice.dialog.value = Voice.offerDialog(c) ?: "model"
                    VoiceFlow.Press.EXPLAIN_PERMISSION -> Voice.dialog.value = "perm"
                    VoiceFlow.Press.PERMISSION_BLOCKED -> Voice.dialog.value = "blocked"
                    VoiceFlow.Press.UNSUPPORTED -> toast(tr("这台手机用不了离线语音输入"))
                    VoiceFlow.Press.BUSY -> {}
                }
                var isArmed = false
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (go == VoiceFlow.Press.START) {
                        isArmed = VoiceFlow.cancelArmed(ch.position.y - down.position.y, cancelPx)
                        if (Voice.armed.value != isArmed) Voice.armed.value = isArmed
                    }
                    ch.consume()
                }
                if (go == VoiceFlow.Press.START) {
                    val held = SystemClock.elapsedRealtime() - t0
                    when {
                        isArmed -> Voice.stop(commit = false)
                        // 轻点：不松手也接着听，再点一下结束
                        held < VoiceFlow.SHORT_MS && Voice.live.value.isBlank() -> Voice.latched.value = true
                        else -> Voice.stop(commit = true)
                    }
                }
            }
        }, contentAlignment = Alignment.Center) {
        when (mode) {
            1 -> Box(Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(Ivory.onButton))
            2 -> CircularProgressIndicator(Modifier.size(22.dp), color = Ivory.onButton, strokeWidth = 2.dp)
            3 -> ArrowUpGlyph(Ivory.onButton)
            else -> WaveGlyph(Ivory.onButton)
        }
    }
    when (Voice.dialog.value) {
        "model" -> VoiceModelDialog(onClose = { Voice.dialog.value = null }, onReady = {
            Voice.dialog.value = null
            if (Voice.perm(c) == MicPerm.GRANTED) toast(tr("语音模型已就绪，轻点主按钮说话")) else Voice.dialog.value = "perm"
        })
        "models" -> VoiceModelsDialog(onClose = { Voice.dialog.value = null }, onReady = {
            Voice.dialog.value = null
            if (Voice.perm(c) == MicPerm.GRANTED) toast(tr("高精度识别模型已就绪，轻点主按钮说话")) else Voice.dialog.value = "perm"
        })
        "perm" -> VoiceAskDialog(tr("使用麦克风"), if (Voice.engine(c) == VoiceFlow.Engine.SYSTEM) tr("说话时，知时 AI 要用麦克风录音，由手机系统的语音识别转成文字（有的手机会联网识别）。知时 AI 不保存录音。")
            else tr("说话时，知时 AI 要用麦克风录音。声音只在这台手机上离线转成文字，不会上传，也不保存录音。"), tr("继续"),
            onYes = { Voice.dialog.value = null; ask.launch(Manifest.permission.RECORD_AUDIO) }, onNo = { Voice.dialog.value = null })
        "blocked" -> VoiceAskDialog(tr("麦克风权限被关掉了"), tr("要用语音输入，请在系统设置里给知时 AI 打开「麦克风」权限。"), tr("去设置"),
            onYes = { Voice.dialog.value = null; openAppSettings(c) }, onNo = { Voice.dialog.value = null })
    }
}

/** 输入框上面的引用条：一道竖线 + 「回复 AI / 回复我自己」+ 那条消息的第一行 + ✕。 */
@Composable
private fun ReplyBar(q: AiQuote, onClose: () -> Unit) {
    Row(Modifier.padding(start = 26.dp, end = 18.dp, top = 4.dp).fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Ivory.faint))
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 4.dp, bottom = 4.dp)) {
            Text(if (q.fromUser) tr("回复我自己") else tr("回复 AI"), fontSize = 11.sp, color = Ivory.faint, fontWeight = FontWeight.SemiBold)
            Text(q.text.replace('\n', ' '), fontFamily = Ivory.serif, fontSize = 14.sp, color = Ivory.reply, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Text("✕", fontSize = 14.sp, color = Ivory.faint, modifier = Modifier.clip(CircleShape).clickable { onClose() }.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

/** 消息里显示的引用：一道竖线 + 「我 / AI」+ 最多两行原文。 */
@Composable
private fun QuoteChip(q: AiQuote) {
    Row(Modifier.padding(bottom = 6.dp).height(IntrinsicSize.Min)) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(Ivory.hair))
        Column(Modifier.padding(start = 8.dp)) {
            Text(if (q.fromUser) tr("我") else tr("AI"), fontSize = 11.sp, color = Ivory.faint, fontWeight = FontWeight.SemiBold)
            Text(q.text, fontFamily = Ivory.serif, fontSize = 13.sp, color = Ivory.faint, lineHeight = 18.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/**
 * 能回复的一条消息：长按出「回复 / 复制」，往右滑过一段距离松手也是回复（滑的时候左边露出 ↩）。
 */
@Composable
private fun Replyable(onReply: () -> Unit, copyText: String?, onCopy: (String) -> Unit, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val trig = with(density) { 56.dp.toPx() }; val max = with(density) { 84.dp.toPx() }
    var dx by remember { mutableStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    val reply = rememberUpdatedState(onReply)
    val drag = rememberDraggableState { d ->
        val before = dx
        dx = (dx + d).coerceIn(0f, max)
        if (before < trig && dx >= trig) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
    }
    Box(Modifier.fillMaxWidth()) {
        if (dx > 2f) Text("↩", fontSize = 18.sp, color = Ivory.faint, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterStart).graphicsLayer { alpha = (dx / trig).coerceIn(0f, 1f); val k = 0.6f + 0.4f * (dx / trig).coerceIn(0f, 1f); scaleX = k; scaleY = k })
        Box(Modifier.fillMaxWidth().offset { androidx.compose.ui.unit.IntOffset(dx.toInt(), 0) }
            .draggable(drag, Orientation.Horizontal, onDragStopped = {
                if (dx >= trig) reply.value()
                scope.launch { androidx.compose.animation.core.animate(dx, 0f, animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f)) { v, _ -> dx = v } }
            })
            .pointerInput(Unit) { detectTapGestures(onLongPress = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); menu = true }) }) {
            content()
            Box(Modifier.align(Alignment.BottomStart)) {
                androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text(tr("回复"), fontSize = 14.sp, color = C.Ink) }, onClick = { menu = false; reply.value() })
                    if (copyText != null) androidx.compose.material3.DropdownMenuItem(text = { Text(tr("复制"), fontSize = 14.sp, color = C.Ink) }, onClick = { menu = false; onCopy(copyText) })
                }
            }
        }
    }
}

/** 对话里的一条：用户的话是半粗的墨色衬线，AI 的回复是常规的暖灰衬线；改好了的一批是一张回执。 */
@Composable
private fun ChatRow(it: ChatItem, onRetry: () -> Unit, onReply: (ChatItem) -> Unit, onCopy: (String) -> Unit) {
    when (it) {
        is ChatItem.User -> Replyable({ onReply(it) }, it.text, onCopy) {
            Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 4.dp)) {
                it.quote?.let { q -> QuoteChip(q) }
                Text(it.text, fontFamily = Ivory.serif, fontSize = 22.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, color = Ivory.ink)
            }
        }
        is ChatItem.Bot -> Replyable({ onReply(it) }, it.text, onCopy) {
            Text(it.text, fontFamily = Ivory.serif, fontSize = 19.sp, lineHeight = 29.sp, color = Ivory.reply, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
        is ChatItem.Info -> Text(it.text, fontFamily = Ivory.serif, fontSize = 15.sp, color = Ivory.faint, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 6.dp))
        is ChatItem.Error -> Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(it.text, fontFamily = Ivory.serif, fontSize = 17.sp, color = Ivory.reply, lineHeight = 25.sp)
            if (it.retry) Text(tr("重试"), fontSize = 14.sp, color = Ivory.ink, textDecoration = TextDecoration.Underline,
                modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(6.dp)).clickable { onRetry() }.padding(vertical = 4.dp))
        }
        is ChatItem.Card -> Replyable({ onReply(it) }, null, onCopy) { Receipt(it) }
    }
}

/**
 * 改动回执：每项改动一行（左边 3dp 的色条：课表 = 珊瑚、待办 = 沙色、其他 = 蓝；标题一行 + 前后对比一行），
 * 每行右边「撤销」，最下面「全部撤销」。撤销走原来的撤销逻辑（UndoCenter / UndoDeps）：只撤这一项会连带后面又改过同一样东西的，
 * 这种情况打开撤销列表让人看清楚再撤。从对话记录读回来的回执不能再撤销，只显示最后的状态。
 */
@Composable
private fun Receipt(card: ChatItem.Card) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = card.state()
    val undone = card.undone()
    val b = card.batch
    val running = UndoCenter.busy.value
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) {
        card.changes.forEachIndexed { i, ch ->
            val gone = i in undone || st == ChatItem.UNDONE || st == ChatItem.CANCELLED
            Box(Modifier.fillMaxWidth().height(0.8.dp).background(Ivory.hair))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 12.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Ivory.sliver(card.kinds.getOrElse(i) { ChangeKind.OTHER }).copy(alpha = if (gone) 0.35f else 1f)))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(ch.title, fontFamily = Ivory.serif, fontSize = 18.sp, lineHeight = 25.sp, color = if (gone) Ivory.faint else Ivory.ink,
                        textDecoration = if (gone) TextDecoration.LineThrough else null)
                    val meta = receiptMeta(ch)
                    if (meta.isNotEmpty()) Text(meta, fontSize = 12.sp, lineHeight = 17.sp, color = Ivory.faint, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                }
                if (gone) Text(tr("已撤销"), fontSize = 13.sp, color = Ivory.faint, modifier = Modifier.padding(start = 10.dp, top = 3.dp))
                else if (b != null) Text(tr("撤销"), fontSize = 13.sp, color = Ivory.reply, textDecoration = TextDecoration.Underline,
                    modifier = Modifier.padding(start = 10.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = !running) {
                        val v = b.view()
                        val need = UndoDeps.close(v, setOf(i))
                        if (need.size > 1) AiChat.undo(c, b, setOf(i))   // 还连着后面的改动：打开列表，看清楚一起撤销哪几项
                        else { AiChat.hookUndo(c); scope.launch { UndoCenter.run(c, b, need) } }
                    }.padding(horizontal = 2.dp, vertical = 3.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(0.8.dp).background(Ivory.hair))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (b != null && b.left > 0) Text(tr("全部撤销"), fontSize = 13.sp, color = Ivory.reply, textDecoration = TextDecoration.Underline,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = !running) { AiChat.hookUndo(c); scope.launch { UndoCenter.run(c, b, UndoDeps.all(b.view())) } }
                    .padding(vertical = 3.dp))
            else Text(when (st) {
                ChatItem.APPLIED -> tr("已改好 {0} 处", card.changes.size)
                ChatItem.PARTIAL -> tr("已撤销 {0} 处，留着 {1} 处", undone.size, card.changes.size - undone.size)
                ChatItem.CANCELLED, ChatItem.PENDING -> tr("已取消")
                else -> tr("已撤销")
            }, fontSize = 13.sp, color = Ivory.faint)
            Spacer(Modifier.weight(1f))
            if (card.failed > 0) Text(tr("{0} 项没法执行，已跳过", card.failed), fontSize = 12.sp, color = Ivory.faint)
        }
    }
}

/** 回执里一项的第二行：前后对比（「教室 三舍 C302 → 一舍 B201」，新加的只写新值）。 */
private fun receiptMeta(ch: AiChange): String = ch.lines.take(3).joinToString(" · ") { l ->
    when {
        l.before != null && l.after != null -> "${l.label} ${l.before} → ${l.after}"
        l.after != null -> "${l.label} ${l.after}"
        l.before != null -> "${l.label} ${l.before}"
        else -> l.label
    }
}

// ---- 小图标（细线，跟字一样的墨色） ----

@Composable
private fun ChevronGlyph(col: Color, left: Boolean) {
    Canvas(Modifier.size(18.dp)) {
        val w = size.width; val sw = w * 0.09f
        if (left) {
            drawLine(col, Offset(w * 0.62f, w * 0.2f), Offset(w * 0.32f, w * 0.5f), sw, StrokeCap.Round)
            drawLine(col, Offset(w * 0.32f, w * 0.5f), Offset(w * 0.62f, w * 0.8f), sw, StrokeCap.Round)
        } else {
            drawLine(col, Offset(w * 0.2f, w * 0.38f), Offset(w * 0.5f, w * 0.66f), sw, StrokeCap.Round)
            drawLine(col, Offset(w * 0.5f, w * 0.66f), Offset(w * 0.8f, w * 0.38f), sw, StrokeCap.Round)
        }
    }
}

@Composable
fun HistoryGlyph(col: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width; val sw = w * 0.08f
        drawArc(col, 200f, 290f, false, Offset(w * 0.14f, w * 0.14f), androidx.compose.ui.geometry.Size(w * 0.72f, w * 0.72f), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(col, Offset(w * 0.12f, w * 0.28f), Offset(w * 0.18f, w * 0.44f), sw, StrokeCap.Round)
        drawLine(col, Offset(w * 0.18f, w * 0.44f), Offset(w * 0.33f, w * 0.38f), sw, StrokeCap.Round)
        drawLine(col, Offset(w * 0.5f, w * 0.32f), Offset(w * 0.5f, w * 0.52f), sw, StrokeCap.Round)
        drawLine(col, Offset(w * 0.5f, w * 0.52f), Offset(w * 0.63f, w * 0.6f), sw, StrokeCap.Round)
    }
}

@Composable
private fun SlidersGlyph(col: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width; val sw = w * 0.08f
        drawLine(col, Offset(w * 0.12f, w * 0.34f), Offset(w * 0.88f, w * 0.34f), sw, StrokeCap.Round)
        drawLine(col, Offset(w * 0.12f, w * 0.68f), Offset(w * 0.88f, w * 0.68f), sw, StrokeCap.Round)
        drawCircle(Ivory.paper, w * 0.1f, Offset(w * 0.64f, w * 0.34f)); drawCircle(col, w * 0.1f, Offset(w * 0.64f, w * 0.34f), style = Stroke(sw))
        drawCircle(Ivory.paper, w * 0.1f, Offset(w * 0.36f, w * 0.68f)); drawCircle(col, w * 0.1f, Offset(w * 0.36f, w * 0.68f), style = Stroke(sw))
    }
}

@Composable
private fun NewGlyph(col: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width; val sw = w * 0.08f
        drawRoundRect(col, Offset(w * 0.14f, w * 0.18f), androidx.compose.ui.geometry.Size(w * 0.66f, w * 0.66f), androidx.compose.ui.geometry.CornerRadius(w * 0.14f), style = Stroke(sw))
        drawLine(Ivory.paper, Offset(w * 0.5f, w * 0.18f), Offset(w * 0.8f, w * 0.18f), sw * 2.2f)
        drawLine(Ivory.paper, Offset(w * 0.8f, w * 0.18f), Offset(w * 0.8f, w * 0.5f), sw * 2.2f)
        drawLine(col, Offset(w * 0.45f, w * 0.55f), Offset(w * 0.86f, w * 0.14f), sw, StrokeCap.Round)
    }
}

@Composable
private fun CrossGlyph(col: Color) {
    Canvas(Modifier.size(18.dp)) {
        val w = size.width; val sw = w * 0.1f
        drawLine(col, Offset(w * 0.18f, w * 0.18f), Offset(w * 0.82f, w * 0.82f), sw, StrokeCap.Round)
        drawLine(col, Offset(w * 0.82f, w * 0.18f), Offset(w * 0.18f, w * 0.82f), sw, StrokeCap.Round)
    }
}

@Composable
private fun ArrowUpGlyph(col: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width; val sw = w * 0.1f
        drawLine(col, Offset(w * 0.5f, w * 0.84f), Offset(w * 0.5f, w * 0.18f), sw, StrokeCap.Round)
        drawLine(col, Offset(w * 0.22f, w * 0.44f), Offset(w * 0.5f, w * 0.16f), sw, StrokeCap.Round)
        drawLine(col, Offset(w * 0.78f, w * 0.44f), Offset(w * 0.5f, w * 0.16f), sw, StrokeCap.Round)
    }
}

/** 声波：五道竖线（说话）。 */
@Composable
fun WaveGlyph(col: Color, size: Dp = 22.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val sw = w * 0.085f
        val hs = floatArrayOf(0.22f, 0.5f, 0.74f, 0.5f, 0.22f)
        for (k in 0..4) { val x = w * (0.18f + 0.16f * k); val h = w * hs[k] / 2; drawLine(col, Offset(x, w / 2 - h), Offset(x, w / 2 + h), sw, StrokeCap.Round) }
    }
}
