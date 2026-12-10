package com.zhishi.timetable

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** 外部要求打开某一页（小部件点进来、测试脚本）："table:1" = 课表页的第 1 个动作。 */
object Nav {
    val open = mutableStateOf<String?>(null)
    /** 已经处理过的跳转（不再触发任何动作）。 */
    const val NONE = -1
    val subState = mutableStateOf(0)
    var sub: Int get() = subState.value; set(v) { subState.value = v }
    /** 有整屏流程打开着（教务导入等）：底部导航条收起来，免得盖住页面底部的按钮。 */
    val fullScreen = mutableStateOf(0)
}

/** 整屏流程用：显示期间把底部导航条藏起来。 */
@Composable
fun HideBottomBar() {
    DisposableEffect(Unit) { Nav.fullScreen.value++; onDispose { Nav.fullScreen.value = (Nav.fullScreen.value - 1).coerceAtLeast(0) } }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        Look.init(this)
        super.onCreate(b)
        if (BuildConfig.HOOKS) TestHooks.run(this, intent)
        Tour.init(this)
        TodoAlarm.rescheduleAll(this)
        setContent {
            val dark = C.dark
            val bg = C.Cream.toArgb()
            LaunchedEffect(dark, bg) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.Transparent.toArgb()) else SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb()),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.Transparent.toArgb()) else SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
                )
            }
            ZhishiTheme { Box(Modifier.fillMaxSize().background(C.Cream)) { App(); TourHost() } }
        }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        if (BuildConfig.HOOKS) TestHooks.run(this, i)
        i.getStringExtra("open")?.let { Nav.open.value = it }
    }

    override fun onResume() {
        super.onResume()
        Look.sysDarkState.value = Look.sysDark(this)
        CourseWidgets.refresh(this)
        // 云同步（开着的话）：回到前台马上同步一次，之后前台每分钟一次
        CloudSync.foreground(this, true)
    }

    override fun onPause() {
        super.onPause()
        CloudSync.foreground(this, false)
    }
}

/** 底部四个标签页；widget / about 是从「我的」点进去的二级页。settings 是「我的」的旧名字（测试脚本、教程还在用）。 */
private val TABS = listOf("table", "todo", "calendar", "me")
private val SCREENS = TABS + listOf("widget", "about", "settings", "ai_settings", "ai_history", "ai_convo", "me_todo", "me_backup", "me_lang", "me_help", "me_mcp")
/** 二级页面返回到哪一页。 */
private fun parentOf(s: String) = when (s) { "ai_convo" -> "ai_history"; else -> "me" }
private fun norm(s: String?) = when (s) { "settings" -> "me"; in SCREENS -> s; else -> null }

@Composable
fun App() {
    val ctx = LocalContext.current
    val openExtra = remember { (ctx as? android.app.Activity)?.intent?.getStringExtra("open") }
    var screen by remember {
        mutableStateOf(openExtra?.let { Nav.sub = it.substringAfter(':', "0").toIntOrNull() ?: 0; norm(it.substringBefore(':')) } ?: "table")
    }
    val req = Nav.open.value
    LaunchedEffect(req) {
        if (req != null) {
            Nav.sub = req.substringAfter(':', "0").toIntOrNull() ?: 0
            screen = norm(req.substringBefore(':')) ?: "table"
            Nav.open.value = null
        }
    }
    val sub = screen !in TABS
    BackHandler(enabled = sub) { screen = parentOf(screen) }
    BackHandler(enabled = !sub && screen != "table") { screen = "table" }
    if (Updater.enabled()) UpdatePrompt()
    LaunchedEffect(Unit) { Tour.check(ctx) }
    val artSrc = rememberGlassSource()
    val pageSrc = rememberGlassSource()
    Box(Modifier.fillMaxSize()) {
      // 整页（插画 + 页面）录下来给底部导航条折射；插画单独再录一份给页面里的按钮折射
      Box(Modifier.fillMaxSize().glassSource(pageSrc)) {
       CompositionLocalProvider(LocalGlassArt provides artSrc) {
        Backdrop(Modifier.glassSource(artSrc))
        AnimatedContent(
            targetState = screen,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
            label = "screen"
        ) { s ->
            // AI 的两页（对话记录、整页对话）是整屏的象牙纸，自己让开状态栏
            Box(Modifier.fillMaxSize().then(if (s == "ai_history" || s == "ai_convo") Modifier.navigationBarsPadding() else Modifier.systemBarsPadding())) {
                when (s) {
                    "table" -> TimetableScreen()
                    "todo" -> TodoScreen()
                    "calendar" -> CalendarScreen()
                    "me" -> MeScreen(onOpen = { screen = it })
                    "widget" -> Paged({ screen = "me" }, tr("小部件")) { WidgetScreen() }
                    "about" -> Paged({ screen = "me" }, tr("关于")) { AboutScreen() }
                    "ai_settings" -> Paged({ if (AiProfilesUi.editing.value != null) AiProfilesUi.editing.value = null else screen = "me" }, tr("AI 设置")) { AiSettingsScreen() }
                    "ai_history" -> AiHistoryScreen(onBack = { screen = "me" }, onOpen = { Nav.sub = 0; screen = "ai_convo" })
                    "ai_convo" -> AiConvoScreen(onBack = { screen = "ai_history" })
                    "me_todo" -> Paged({ screen = "me" }, tr("提醒与通知")) { MeTodoScreen() }
                    "me_backup" -> Paged({ screen = "me" }, tr("备份与分享")) { MeBackupScreen() }
                    "me_lang" -> Paged({ screen = "me" }, tr("语言")) { MeLangScreen() }
                    "me_help" -> Paged({ screen = "me" }, tr("帮助与教程")) { MeHelpScreen() }
                    "me_mcp" -> Paged({ screen = "me" }, tr("连接 AI 智能体")) { McpScreen() }
                }
            }
        }
       }
      }
        AnimatedVisibility(!sub && Nav.fullScreen.value == 0 && !AiChat.open.value, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(180)) + slideInVertically { it / 2 }, exit = fadeOut(tween(120)) + slideOutVertically { it / 2 }) {
            CompositionLocalProvider(LocalGlassPage provides pageSrc) { BottomBar(screen, Modifier) { if (it == "ai") AiChat.show(screen) else screen = it } }
        }
        // 智能体（MCP）同步下来的改动：底部提示「智能体改了 N 处 · 撤销」
        if (!AiChat.open.value && Nav.fullScreen.value == 0)
            AgentBanner(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (sub) 16.dp else 92.dp))
        // 第一次进课表：一张可关掉的小提示（点空格子加课、点 / 长按课块、左右滑切换周）
        if (screen == "table" && !AiChat.open.value && Nav.fullScreen.value == 0)
            TableTip(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 92.dp))
        // AI 助手：从导航条的 ✦ 打开的半屏面板；整屏流程（教务导入等）打开时不显示
        if (Nav.fullScreen.value == 0) AiSheetHost()
        // 自定义撤回列表（AI 的一批 / 智能体的一批，哪里打开都在最上面）
        UndoSheetHost()
    }
}

/**
 * 底部导航（Native）：浮起来的液态玻璃胶囊：课表 / 待办 / ✦ / 日历 / 我的。
 * 选中的那项下面垫一颗灰色的胶囊（well），图标和字用琥珀色；胶囊切换时弹簧滑过去、按住时鼓起来。
 * 正中间的 ✦ 是唯一的主按钮：一颗暖光色（#F2C97A）的圆，墨色的星，点了打开 AI 助手（不是页面）。
 * API 33+：整条是一块透镜，把后面的页面原样（不模糊）透出来，边缘折射、跟光走的亮边；更低的版本是半透明白底 + 亮边。
 */
@Composable
private fun BottomBar(cur: String, m: Modifier, go: (String) -> Unit) {
    val items = listOf("table" to tr("课表"), "todo" to tr("待办"), "ai" to tr("AI 助手"), "calendar" to tr("日历"), "me" to tr("我的"))
    val page = LocalGlassPage.current
    val lensOn = GlassLens.supported && !GlassLens.broken && page?.layer != null
    val dark = C.dark
    val idx = items.indexOfFirst { it.first == cur }.let { if (it < 0) 0 else it }
    val pos = remember { androidx.compose.animation.core.Animatable(idx.toFloat()) }
    LaunchedEffect(idx) { pos.animateTo(idx.toFloat(), androidx.compose.animation.core.spring(dampingRatio = 0.62f, stiffness = 300f)) }
    val sources = remember { List(items.size) { androidx.compose.foundation.interaction.MutableInteractionSource() } }
    val pressedStates = sources.map { it.collectIsPressedAsState() }
    val anyPressed = pressedStates.any { it.value }
    val press by androidx.compose.animation.core.animateFloatAsState(if (anyPressed) 1f else 0f,
        androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 420f), label = "press")
    val shape = CircleShape
    val barMod = if (lensOn) Modifier.liquidGlass(shape, fill = if (dark) Color(0xFF1C1C20).copy(alpha = 0.62f) else Color.White.copy(alpha = 0.62f), shadow = 14.dp,
        lens = LensSpec(cover = true, band = 16.dp, strength = 0.36f, chroma = 0.06f, spec = 1.1f, glow = 0.08f), source = page)
        else Modifier.liquidGlass(shape, Glass.BAR, fill = Glass.bar(), shadow = 14.dp)
    BoxWithConstraints(m.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().then(barMod).padding(horizontal = 6.dp, vertical = 6.dp)) {
        val tabW = maxWidth / items.size
        // 选中项下面的灰色胶囊（✦ 那一格不垫）
        if (cur != "ai") Box(Modifier.matchParentSize().wrapContentWidth(Alignment.Start)) {
            Box(Modifier.width(tabW).fillMaxHeight()
                .offset { androidx.compose.ui.unit.IntOffset((pos.value * tabW.toPx()).toInt(), 0) }
                .graphicsLayer {
                    val st = (kotlin.math.abs(pos.velocity) * 0.08f).coerceAtMost(0.36f)
                    scaleX = (1f + st + 0.06f * press) * 0.94f; scaleY = (1f - st * 0.25f + 0.05f * press) * 0.96f
                }
                .clip(shape).background(C.Well.copy(alpha = if (dark) 0.95f else 0.92f)))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, (id, label) ->
                val on = id == cur
                val tint by animateColorAsState(if (on) C.Clay else C.Ink, label = "tab")
                if (id == "ai") {
                    Box(Modifier.weight(1f).clip(CircleShape).clickable(interactionSource = sources[i], indication = null) { go(id) }
                        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                        val k = if (pressedStates[i].value) 0.92f else 1f
                        Box(Modifier.size(50.dp).graphicsLayer { scaleX = k; scaleY = k }
                            .liquidGlass(CircleShape, fill = C.Glow, shadow = 8.dp), contentAlignment = Alignment.Center) {
                            SparkleIcon(Color(0xFF111113), true, Modifier.size(22.dp))
                        }
                    }
                } else Column(Modifier.weight(1f).clip(CircleShape).clickable(interactionSource = sources[i], indication = null) { go(id) }.padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    TabGlyph(id, tint)
                    Text(label, fontSize = 10.5.sp, color = tint, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1,
                        modifier = Modifier.padding(top = 3.dp))
                }
            }
        }
    }
}

/** 导航条的细线图标：课表（格子）、待办（圈里一个勾）、日历、我的（人）。 */
@Composable
fun TabGlyph(id: String, col: Color, size: androidx.compose.ui.unit.Dp = 22.dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width; val sw = w * 0.085f
        val st = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        fun o(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(w * x, w * y)
        when (id) {
            "table" -> {
                drawRoundRect(col, o(0.14f, 0.14f), androidx.compose.ui.geometry.Size(w * 0.72f, w * 0.72f), androidx.compose.ui.geometry.CornerRadius(w * 0.16f), style = st)
                drawLine(col, o(0.14f, 0.38f), o(0.86f, 0.38f), sw)
                drawLine(col, o(0.42f, 0.38f), o(0.42f, 0.86f), sw)
            }
            "todo" -> {
                drawCircle(col, w * 0.37f, o(0.5f, 0.5f), style = st)
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.34f, w * 0.51f); lineTo(w * 0.46f, w * 0.62f); lineTo(w * 0.67f, w * 0.39f) }
                drawPath(p, col, style = st)
            }
            "calendar" -> {
                drawRoundRect(col, o(0.14f, 0.2f), androidx.compose.ui.geometry.Size(w * 0.72f, w * 0.66f), androidx.compose.ui.geometry.CornerRadius(w * 0.14f), style = st)
                drawLine(col, o(0.14f, 0.42f), o(0.86f, 0.42f), sw)
                drawLine(col, o(0.34f, 0.1f), o(0.34f, 0.26f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(col, o(0.66f, 0.1f), o(0.66f, 0.26f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
            }
            else -> {
                drawCircle(col, w * 0.17f, o(0.5f, 0.34f), style = st)
                drawArc(col, 180f, 180f, false, o(0.2f, 0.6f), androidx.compose.ui.geometry.Size(w * 0.6f, w * 0.5f), style = st)
            }
        }
    }
}

/** 二级页面：左上返回 + 粗体大标题 + 内容。 */
@Composable
fun Paged(onBack: () -> Unit, title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 18.dp, top = 12.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            BackButton(onBack)
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = C.Ink, letterSpacing = (-0.3).sp, modifier = Modifier.padding(start = 14.dp))
        }
        content()
    }
}
