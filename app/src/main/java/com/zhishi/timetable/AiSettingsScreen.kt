package com.zhishi.timetable

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 「AI 设置」：用户自带接口（BYO）专用的一页，和 AI 的其他部分分开放。
 * 以后换成托管后端时，删掉这一页、「我的」里的入口和 AiSettingsStore 即可（见 AGENTS.md 的「AI 接缝」）。
 *
 * next-33 起（用户要的「模型管理」）：可以存多个供应商配置（AiProfile：名字、接口地址、API Key、对话模型、看图模型、预设），
 * 列表里点一下就切换「当前」，下一次请求就用它；每份可以编辑、删除。页面分两层：
 *  - 列表：顶上一张「正在使用」卡片 → 「供应商与模型」分组（单选圆点 = 当前，右边「编辑」）+「添加供应商」→ 隐私说明 → 语音输入 → 清除全部。
 *  - 编辑（AiProfilesUi.editing = 配置 id 或 NEW）：「名称与接口」「API Key」「模型」三张卡片，保存 / 测试连接 / 删除。
 */
object AiProfilesUi {
    const val NEW = "+new"
    /** 正在编辑哪一份（null = 列表）。测试钩子 `--es aiedit` 也写这里。 */
    val editing = mutableStateOf<String?>(null)
}

@Composable
fun AiSettingsScreen() {
    val editing = AiProfilesUi.editing.value
    DisposableEffect(Unit) { onDispose { AiProfilesUi.editing.value = null } }
    if (editing == null) AiProfileList() else {
        BackHandler { AiProfilesUi.editing.value = null }
        key(editing) { AiProfileEditor(editing) }
    }
}

/** 列表层：当前用的、全部配置（点一下切换）、添加、隐私、语音、清除。 */
@Composable
private fun AiProfileList() {
    val c = LocalContext.current
    val ver = Ai.ver.value
    val list = remember(ver) { Ai.profiles(c) }
    val activeId = remember(ver) { Ai.activeId(c) }
    val active = list.firstOrNull { it.id == activeId }
    var toast by remember { mutableStateOf<String?>(null) }
    var askClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        // 正在使用
        Spacer(Modifier.height(16.dp))
        SoftCard(Modifier.fillMaxWidth(), pad = 18.dp) {
            Text(tr("正在使用"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = C.Soft, letterSpacing = 0.5.sp)
            if (active != null) {
                Text(active.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink, letterSpacing = (-0.3).sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                Text(profileLine(active.s), fontSize = 13.sp, color = C.Soft, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(active.s.ready)
                    Spacer(Modifier.weight(1f))
                    Text(tr("编辑"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Ink,
                        modifier = Modifier.clip(CircleShape).background(C.Well).clickable { AiProfilesUi.editing.value = active.id }.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            } else {
                Text(tr("还没有供应商"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 4.dp))
                Text(tr("添加一个 OpenAI 兼容的接口：填接口地址、API Key 和模型名就能用。"), fontSize = 13.sp, color = C.Soft, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                PrimaryButton(tr("添加供应商")) { AiProfilesUi.editing.value = AiProfilesUi.NEW }
            }
        }

        // 全部配置
        if (list.isNotEmpty()) {
            GroupLabel(tr("供应商与模型"), tr("点一下切换，下一次提问就用它"))
            SoftCard(Modifier.fillMaxWidth(), pad = 4.dp) {
                for (p in list) {
                    ProfileRow(p, on = p.id == activeId,
                        onPick = { if (p.id != activeId) { Ai.activate(c, p.id); toast = tr("已切换到「{0}」", p.name) } },
                        onEdit = { AiProfilesUi.editing.value = p.id })
                    Box(Modifier.padding(start = 52.dp, end = 14.dp).fillMaxWidth().height(0.6.dp).background(C.Hair))
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { AiProfilesUi.editing.value = AiProfilesUi.NEW }
                    .semantics { contentDescription = tr("添加供应商") }.padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(C.Well), contentAlignment = Alignment.Center) { PlusGlyph(C.Ink, 12.dp) }
                    Text(tr("添加供应商"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = C.Ink, modifier = Modifier.padding(start = 14.dp))
                }
            }
            toast?.let { Text(it, fontSize = 12.sp, color = C.Soft, modifier = Modifier.padding(start = 6.dp, top = 8.dp)) }
        }

        // 隐私
        GroupLabel(tr("数据去哪儿"), null)
        Text(tr("用你自己的 AI 接口（OpenAI 兼容：官方、各家云服务或中转站都行）。截图、你发的消息，以及回答需要的课表、待办和设置，会发给你在这里填的服务商；知时 AI 没有自己的服务器，不经手这些数据。"),
            fontSize = 13.sp, color = C.Soft, lineHeight = 20.sp, modifier = Modifier.padding(horizontal = 6.dp))

        // 离线语音输入的模型（和接口无关；以后去掉 BYO 这一页时把它挪到别处）
        VoiceSettings()

        if (list.isNotEmpty()) {
            Spacer(Modifier.height(22.dp))
            Text(tr("清除全部 AI 设置"), fontSize = 13.sp, color = C.Faint, modifier = Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(10.dp))
                .clickable { askClear = true }.padding(10.dp))
        }
        Spacer(Modifier.height(60.dp))
    }
    if (askClear) ConfirmDialog(tr("清除全部 AI 设置？"), tr("会删掉这台手机上存的全部 {0} 个供应商和它们的 API Key。", list.size), tr("清除"),
        onYes = { askClear = false; Ai.clear(c); toast = null }, onNo = { askClear = false })
}

/** 一行配置：左边单选圆点（当前 = 墨色实心），名字 + 模型 · 域名，右边「编辑」。点整行 = 切换。 */
@Composable
private fun ProfileRow(p: AiProfile, on: Boolean, onPick: () -> Unit, onEdit: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { onPick() }
        .semantics { contentDescription = (if (on) tr("当前") + " · " else "") + p.name }
        .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Radio(on)
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = C.Ink, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (!p.s.ready) Text(tr("未完成"), fontSize = 11.sp, color = C.ClayDeep, modifier = Modifier.padding(start = 8.dp))
            }
            Text(profileLine(p.s), fontSize = 12.sp, color = C.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        Text(tr("编辑"), fontSize = 13.sp, color = C.Soft, fontWeight = FontWeight.Medium,
            modifier = Modifier.clip(CircleShape).clickable { onEdit() }.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

@Composable
private fun Radio(on: Boolean) {
    Box(Modifier.size(24.dp).clip(CircleShape).then(if (on) Modifier.background(C.Ink) else Modifier.border(1.5.dp, C.Faint, CircleShape)),
        contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(9.dp).clip(CircleShape).background(C.Cream))
    }
}

@Composable
private fun StatusPill(ready: Boolean) {
    Row(Modifier.clip(CircleShape).background(C.Well).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(if (ready) C.SageInk else C.ClayDeep, 7.dp)
        Text(if (ready) tr("可以用了") else tr("还差接口地址、API Key 或模型"), fontSize = 12.sp, color = C.Ink, modifier = Modifier.padding(start = 6.dp))
    }
}

/** 模型 · 域名（看图模型单独设了就再加一段）。 */
private fun profileLine(s: AiSettings): String {
    val host = try { android.net.Uri.parse(s.base.trim()).host } catch (x: Exception) { null }
    val parts = listOfNotNull(s.model.trim().ifBlank { null }, host?.ifBlank { null } ?: s.base.trim().ifBlank { null },
        s.visionModel.trim().ifBlank { null }?.let { tr("看图 {0}", it) })
    return parts.joinToString(" · ").ifBlank { tr("还没填") }
}

/** 分组小标题（和「我的」一样）+ 可选的一行说明。 */
@Composable
private fun GroupLabel(t: String, sub: String?) {
    Text(t, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Soft, letterSpacing = 0.5.sp, modifier = Modifier.padding(top = 24.dp, start = 6.dp))
    if (sub != null) Text(sub, fontSize = 12.sp, color = C.Faint, modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 8.dp))
    else Spacer(Modifier.height(8.dp))
}

/** 卡片里的小字段名。 */
@Composable
private fun FieldLabel(t: String, sub: String? = null) {
    Text(t, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = C.Ink, modifier = Modifier.padding(start = 4.dp, top = 14.dp))
    if (sub != null) Text(sub, fontSize = 12.sp, color = C.Faint, lineHeight = 17.sp, modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 8.dp))
    else Spacer(Modifier.height(8.dp))
}

/** 编辑层：一份配置的全部字段。id = 配置 id 或 AiProfilesUi.NEW。 */
@Composable
private fun AiProfileEditor(id: String) {
    val c = LocalContext.current
    val saved = remember { if (id == AiProfilesUi.NEW) null else Ai.profiles(c).firstOrNull { it.id == id } }
    // 要编辑的那份已经没了（比如刚被删）：回到列表
    if (id != AiProfilesUi.NEW && saved == null) LaunchedEffect(Unit) { AiProfilesUi.editing.value = null }
    else EditorBody(saved)
}

@Composable
private fun EditorBody(saved: AiProfile?) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var pid by remember { mutableStateOf(saved?.id) }
    val s0 = saved?.s ?: AiSettings()
    var name by remember { mutableStateOf(saved?.name.orEmpty()) }
    var preset by remember { mutableStateOf(s0.preset) }
    var base by remember { mutableStateOf(s0.base) }
    var key by remember { mutableStateOf(s0.key) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(s0.model) }
    var vision by remember { mutableStateOf(s0.visionModel) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var warn by remember { mutableStateOf(false) }
    var encOk by remember { mutableStateOf(pid?.let { Ai.store(c).encrypted(it) } ?: true) }
    var askDelete by remember { mutableStateOf(false) }
    val activeNow = remember(Ai.ver.value) { Ai.activeId(c) }
    val isActive = pid != null && activeNow == pid
    fun cur() = AiSettings(base.trim(), key.trim(), model.trim(), vision.trim(), preset)
    fun save(): AiProfile {
        val id0 = pid
        val (p, enc) = if (id0 == null) Ai.add(c, name, cur()) else Ai.upsert(c, AiProfile(id0, name, cur()))
        pid = p.id; name = p.name; encOk = enc; return p
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).imePadding()) {
        Row(Modifier.padding(top = 14.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (saved == null && pid == null) tr("添加供应商") else tr("编辑供应商"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.weight(1f))
            if (isActive) Text(tr("正在使用"), fontSize = 12.sp, color = C.Ink, modifier = Modifier.clip(CircleShape).background(C.Well).padding(horizontal = 10.dp, vertical = 5.dp))
        }

        GroupLabel(tr("名称与接口"), null)
        SoftCard(Modifier.fillMaxWidth(), pad = 14.dp) {
            FieldLabel(tr("名称"), tr("自己认得出就行，比如「DeepSeek 便宜」「学校中转」"))
            AiField(name, tr("留空 = 用接口的域名"), { name = it })
            FieldLabel(tr("服务商"), tr("预设只帮你填接口地址，模型名自己填或从列表里选"))
            FlowRowLite {
                for (p in AiPresets.ALL) {
                    val on = p.id == preset
                    Text(tr(p.name), fontSize = 13.sp, color = if (on) C.Cream else C.Ink, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        style = androidx.compose.material3.LocalTextStyle.current.copy(shadow = null),
                        modifier = Modifier.padding(end = 6.dp, bottom = 6.dp).clip(CircleShape).background(if (on) C.Ink else C.Well).clickable {
                            preset = p.id; base = p.base; models = null
                            if (name.isBlank() && p.id != AiPresets.CUSTOM) name = tr(p.name)
                        }.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
            FieldLabel(tr("接口地址"), tr("填到 /v1 为止，或者只填域名；末尾的 / 和 /chat/completions 会自动去掉"))
            AiField(base, "https://…/v1", { base = it; models = null }, keyboard = KeyboardType.Uri)
            if (base.isNotBlank()) Text(tr("实际请求：{0}", AiUrl.candidates(base).joinToString(tr(" 或 ")) { "$it/chat/completions" }), fontSize = 11.sp, color = C.Faint, lineHeight = 16.sp,
                modifier = Modifier.padding(start = 6.dp, top = 6.dp, bottom = 4.dp))
        }

        GroupLabel(tr("API Key"), if (encOk) tr("只存在这台手机上，用 Android Keystore 加密") else tr("这台手机的密钥库不可用，密钥没有加密保存"))
        SoftCard(Modifier.fillMaxWidth(), pad = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AiField(key, "sk-…", { key = it }, Modifier.weight(1f), secret = !showKey, keyboard = KeyboardType.Password)
                Text(if (showKey) tr("隐藏") else tr("显示"), fontSize = 13.sp, color = C.Ink, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp).clip(CircleShape).background(C.Well).clickable { showKey = !showKey }.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }

        GroupLabel(tr("模型"), null)
        SoftCard(Modifier.fillMaxWidth(), pad = 14.dp) {
            FieldLabel(tr("对话模型"), tr("AI 助手用它聊天、调用工具，需要支持 tools / function calling"))
            AiField(model, tr("模型名，比如 qwen-plus、deepseek-chat"), { model = it })
            FieldLabel(tr("看图模型（选填）"), tr("截图识别用；留空就用对话模型。不少文本模型看不了图片，这时要单独填一个能看图的模型"))
            AiField(vision, tr("留空 = 用对话模型"), { vision = it })
            Spacer(Modifier.height(12.dp))
            GhostButton(tr("从接口获取模型列表"), Modifier.fillMaxWidth()) {
                busy = tr("正在获取模型列表…"); result = null
                scope.launch {
                    val r = withContext(Dispatchers.IO) { try { Result.success((Ai.override ?: OpenAiCompatClient(cur())).models()) } catch (e: Throwable) { Result.failure(e) } }
                    busy = null
                    r.onSuccess { models = it; if (it.isEmpty()) result = tr("这个接口没有提供模型列表，直接手动填模型名") }.onFailure { result = aiErrorText(it) }
                }
            }
            models?.takeIf { it.isNotEmpty() }?.let { list ->
                Text(tr("点「对话」或「看图」填进上面"), fontSize = 12.sp, color = C.Faint, modifier = Modifier.padding(start = 6.dp, top = 10.dp))
                Column(Modifier.padding(top = 4.dp).heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    for (m in list) Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(m, fontSize = 13.sp, color = if (m == model || m == vision) C.Ink else C.Soft, fontWeight = if (m == model || m == vision) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        for ((label, isVision) in listOf(tr("对话") to false, tr("看图") to true))
                            Text(label, fontSize = 12.sp, color = C.Ink, modifier = Modifier.padding(start = 6.dp).clip(CircleShape).background(C.Well)
                                .clickable { if (isVision) vision = m else model = m }.padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        PrimaryButton(tr("保存")) { save(); result = tr("已保存"); warn = false; AiProfilesUi.editing.value = null }
        if (!isActive) {
            Spacer(Modifier.height(10.dp))
            GhostButton(tr("保存并设为当前"), Modifier.fillMaxWidth()) { val p = save(); Ai.activate(c, p.id); AiProfilesUi.editing.value = null }
        }
        Spacer(Modifier.height(10.dp))
        GhostButton(tr("测试连接"), Modifier.fillMaxWidth()) {
            busy = tr("正在测试…"); result = null; warn = false
            scope.launch {
                val s = cur()
                val lines = withContext(Dispatchers.IO) {
                    val out = ArrayList<String>()
                    val cl = Ai.override ?: OpenAiCompatClient(s)
                    try { cl.test(); out += tr("对话模型：连接成功") } catch (e: Throwable) { out += tr("对话模型：") + aiErrorText(e); warn = true }
                    if (!warn) {
                        val vOk = try { (cl as? OpenAiCompatClient)?.testVision() ?: true } catch (e: Throwable) { out += tr("看图：") + aiErrorText(e, s.visionModel.isBlank()); warn = true; null }
                        when (vOk) {
                            true -> out += tr("看图（{0}）：能读出测试图里的字", s.visionModelOrChat)
                            false -> { out += tr("看图（{0}）：没读对测试图，可能看不了图片，截图识别建议单独填一个看图模型", s.visionModelOrChat); warn = true }
                            null -> {}
                        }
                    }
                    out
                }
                busy = null; result = lines.joinToString("\n")
                if (!warn) save()
            }
        }
        busy?.let { Text(it, fontSize = 13.sp, color = C.Soft, modifier = Modifier.padding(top = 12.dp, start = 6.dp)) }
        result?.let { Note(it, warm = warn) }
        if (pid != null) {
            Spacer(Modifier.height(18.dp))
            Text(tr("删除这个供应商"), fontSize = 14.sp, color = C.ClayDeep, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(10.dp)).clickable { askDelete = true }.padding(10.dp))
        }
        Spacer(Modifier.height(60.dp))
    }
    if (askDelete) {
        val others = remember { Ai.profiles(c).filter { it.id != pid } }
        val body = when {
            !isActive -> tr("它的 API Key 也会从这台手机上删掉。")
            others.isEmpty() -> tr("这是最后一个供应商，删掉后 AI 功能要重新设置才能用。")
            else -> tr("它正在使用，删掉后会自动换成另一个供应商。")
        }
        ConfirmDialog(tr("删除「{0}」？", name.ifBlank { saved?.name.orEmpty() }), body, tr("删除"),
            onYes = { askDelete = false; pid?.let { Ai.delete(c, it) }; AiProfilesUi.editing.value = null }, onNo = { askDelete = false })
    }
}

/** 输入框：和 FieldBox 一样的玻璃底；secret = 密码样式（圆点）。 */
@Composable
private fun AiField(value: String, hint: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, secret: Boolean = false, keyboard: KeyboardType = KeyboardType.Text) {
    Box(modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(16.dp), fill = Glass.field(), shadow = 0.dp).padding(horizontal = 16.dp, vertical = 13.dp)) {
        if (value.isEmpty()) Text(hint, fontSize = 14.sp, color = C.Faint, maxLines = 1)
        BasicTextField(value, onChange, singleLine = true, cursorBrush = SolidColor(C.Clay),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            textStyle = TextStyle(fontSize = 14.sp, color = C.Ink), modifier = Modifier.fillMaxWidth())
    }
}
