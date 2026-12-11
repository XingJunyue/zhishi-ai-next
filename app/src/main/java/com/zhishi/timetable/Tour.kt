package com.zhishi.timetable

import android.content.Context
import androidx.compose.runtime.*

/** 引导的一页：mark = 这一页的 id（新手引导）或者一个字（新功能），标题、说明，open = 「去看看」打开哪一页（同 Nav.open 的写法，比如 "table:1"）。 */
data class TourPage(val mark: String, val title: String, val body: String, val open: String? = null)

/**
 * 应用内引导：
 *  - 首次安装：新手引导（FIRST，7 页，整屏 Native，AI 那页是 Ivory Tide；界面在 Onboarding.kt），可跳过，每页都能直接动手
 *    （导入、对周次、设 AI 接口、加待办、放小部件）。从引导里跳去做事时引导先收起，页面底部留一颗「继续新手引导」胶囊，
 *    做完点它回到原来那一页；杀掉进程下次启动也接着那一页（prefs `tour` 的 `page`）。
 *  - 每次更新：这个版本的新功能（WHATS_NEW），老用户只看这个，不会被拉去走完整引导。
 *  - 「我的 → 帮助与教程 → 重新查看新手引导」随时重看。
 *  - 第一次进课表、第一次打开 AI 助手各有一条可关掉的小提示（Tips，Onboarding.kt）。
 *
 * 以后每个版本：在 WHATS_NEW 最前面加一条 Release（id 起一个新的、以后不要改），文案六种语言都补上。
 */
object Tour {
    class Release(val id: String, val pages: List<TourPage>)

    /** 新手引导：顺序就是页面顺序；mark 是页面 id（Onboarding.kt 按它画每页的图和按钮）。 */
    val FIRST = listOf(
        TourPage("hello", "知时 AI", "一张安静的课表：打开就知道现在、下一节上什么；再加一个能帮你动手的 AI 助手。接下来一分钟，把它设成你的样子。"),
        TourPage("import", "先把课表放进来", "选一种方式导入，导完会先给你看预览，再选「覆盖」或「追加」。"),
        TourPage("term", "对好第几周", "第几周、这周有没有这门课，都按开学日期算。调到「现在是第几周」就行，节次时间也顺手看一眼。"),
        TourPage("ai", "说一句，它帮你改", "点底部正中间的 ✦ 打开 AI 助手。加课、改教室、记待办、问「明天有什么课」都行。"),
        TourPage("todo", "待办和日历", "「待办」记作业、考试和要交的东西：可以关联某门课、设截止时间和提醒，也能置顶、拖动排序。「日历」按月看哪天有课、哪天有待办。"),
        TourPage("widget", "放到桌面上", "不用打开 App：正在上什么课、还剩几分钟、下一节在哪，桌面上一眼就看到。待办也有自己的小部件。"),
        TourPage("ready", "准备好了", "下面是现在的样子，没弄完的随时可以回来补。"),
    )

    /** 新版本在最前面加。id 一旦发出去就不要改（用来记「看过没有」）。 */
    val WHATS_NEW = listOf(
        Release("stardust", listOf(
            TourPage("光", "AI 助手底部星尘微光", "AI 助手的背景动效换成了「星尘微光」：底部一道 U 形的柔光托住输入区，左边粉紫、中间冰白到天蓝、右边青绿；打开面板或开始说话时，光晕和细碎的星尘从底边快速涌上来，到大约三分之一屏高慢下来。之后光晕像呼吸一样忽明忽暗，上沿的波浪缓缓流动，星尘随着波浪起伏、一直缓缓上浮、轻轻闪烁，说话时随音量微微变亮。它在想的时候，底部的光慢慢沉下去，换成顶上一层慢慢变色的粉彩。", "table:0"),
        )),
        Release("aimodels", listOf(
            TourPage("换", "AI 设置重新设计，新增模型管理", "「我的 → AI 设置」重新排了版：最上面是正在使用的供应商，下面是全部供应商和模型。可以保存多个供应商（各自的接口地址、API Key 和模型），点一下就切换，下一次提问就用新的；每个都能编辑、删除。以前填好的设置已经自动变成第一个供应商，不用重填。", "ai_settings"),
        )),
        Release("aistop", listOf(
            TourPage("停", "随时打断 AI 助手", "AI 助手在想或在回复时，点一下中间的主按钮就马上停下，可以接着打字或说话；直接发一句新的也会先停掉再发。想到一半也能开新对话：旧对话会在后台继续想完、把改动做完，在「对话记录」里打开就能看到结果，改动照样能撤销。", "table:0"),
        )),
        Release("gem3", listOf(
            TourPage("光", "AI 助手动效重做", "AI 助手的背景动效重新做了：底部一道柔和的发光波浪，光点从波峰上随波起伏、一边闪烁一边往上飘；四周一圈柔和的蓝紫色光边，越往下越亮；它在想的时候，光边和光点淡去，只从顶上垂下一层慢慢变色的粉彩渐变。", "table:0"),
        )),
        Release("nano", listOf(
            TourPage("准", "高精度识别换成 Fun-ASR-Nano", "语音输入现在只用手机上的离线识别（不再用手机系统的语音识别）：边说边出字，说完再用 Fun-ASR-Nano 把整段重认一遍，中文更准、带标点，课表里的课名也更容易认对。第一次要下载约 1010 MB 的模型（建议连 Wi-Fi，断了能接着下）；以前下载的 SenseVoice 模型已自动删除。", "ai_settings"),
        )),
        Release("jwai", listOf(
            TourPage("找", "AI 帮我找课表", "从教务导入没成功、或者没找到课表时，点「AI 帮我找课表」：你自己在网页里登录，AI 帮你点到课表页面、读出课表（需要时截图给看图模型看），再进导入预览选「覆盖」或「追加」。网页内容只发给你在「AI 设置」里填的服务商；AI 不能输入任何东西，也不会碰密码框，最多 10 步，随时可以停止。", "table:1"),
            TourPage("引", "新手引导重新做了", "七页，每页都能直接动手：导入课表、对好第几周、设 AI 接口、加待办、放小部件。想再看一遍：「我的 → 帮助与教程 → 重新查看新手引导」。", "me_help"),
        )),
        Release("next1", listOf(
            TourPage("新", "知时 AI Next：全新的样子", "里子没变，样子全换了：没有皮肤了，暖白的底、墨色的字、液态玻璃的面板和浮起来的导航条；课表顶上直接写着正在上什么、还剩几分钟。深色模式在「我的 → 外观」里。", "table:0"),
            TourPage("潮", "新的 AI 助手", "AI 助手换成了象牙纸和衬线字，底部的颜色就是它的状态：沙色在等你、蓝色在听、珊瑚色在想。改完会列出一张回执，每一项都能单独撤销，也能全部撤销。", "table:0"),
            TourPage("准", "语音更准：高精度识别", "在「我的 → AI 设置」里打开「高精度识别」：说话时照样实时出字，说完再用 SenseVoice 大模型把整段重认一遍，更准、带标点。要另外下载约 166 MB 的模型，只在手机上运行。", "ai_settings"),
        )),
    )

    /** 正在显示哪一套："first" / "new" / null。 */
    val show = mutableStateOf<String?>(null)
    /** 新手引导当前在第几页（从 0 开始）。 */
    val page = mutableStateOf(0)
    /** 从引导里跳去做事了：引导收起，底部留「继续新手引导」（值 = 回来时停在哪一页）。 */
    val resume = mutableStateOf<Int?>(null)

    private fun p(c: Context) = c.getSharedPreferences("tour", Context.MODE_PRIVATE)

    // ---------------- 纯逻辑（单测） ----------------

    /** 第一次跑到有教程的版本：没走过引导的是新装（要看完整引导），走过的是老用户升级（只看新功能）。 */
    fun isFreshInstall(hasTourState: Boolean, guided: Boolean) = !hasTourState && !guided

    /** 升级后要看的新功能：versionCode 比上次看过的大，且还有没看过的条目。 */
    fun pending(lastCode: Int, cur: Int, seen: Set<String>, all: List<Release> = WHATS_NEW): List<Release> =
        if (cur > lastCode) all.filter { it.id !in seen } else emptyList()

    /** 页面 id → 第几页（找不到 = 0）。 */
    fun indexOf(id: String) = FIRST.indexOfFirst { it.mark == id }.coerceAtLeast(0)

    // ---------------- 存储 ----------------

    /** 在 MainActivity.onCreate 里调用一次：第一次装好时记下「新装」，并把已有的新功能都当看过。 */
    fun init(c: Context) {
        val pr = p(c)
        if (pr.contains("code")) return
        val fresh = isFreshInstall(false, false)
        pr.edit().putInt("code", if (fresh) BuildConfig.VERSION_CODE else 0)
            .putBoolean("firstPending", fresh)
            .putStringSet("seen", if (fresh) WHATS_NEW.map { it.id }.toSet() else emptySet()).apply()
    }

    /** 新手引导还没走完（课表页据此不自动弹导入菜单：引导里就有导入）。 */
    fun firstPending(c: Context) = p(c).getBoolean("firstPending", false)

    /** 冒烟测试 / 示例数据：全部当看过，不弹；小提示也当看过。 */
    fun skipAll(c: Context) {
        p(c).edit().putInt("code", BuildConfig.VERSION_CODE).putBoolean("firstPending", false).remove("page")
            .putStringSet("seen", WHATS_NEW.map { it.id }.toSet()).apply()
        resume.value = null
        Tips.markAll(c)
    }

    /** 该弹什么就弹什么（在主界面出现时调用）。 */
    fun check(c: Context) {
        if (show.value != null) return
        val pr = p(c)
        if (!pr.contains("code")) init(c)
        if (pr.getBoolean("firstPending", false)) { open(c, pr.getInt("page", 0)); return }
        val seen = pr.getStringSet("seen", emptySet()) ?: emptySet()
        if (pending(pr.getInt("code", 0), BuildConfig.VERSION_CODE, seen).isNotEmpty()) show.value = "new"
        else if (pr.getInt("code", 0) < BuildConfig.VERSION_CODE) pr.edit().putInt("code", BuildConfig.VERSION_CODE).apply()
    }

    /** 打开新手引导（从第 at 页开始）。 */
    fun open(c: Context, at: Int = 0) {
        page.value = at.coerceIn(0, FIRST.size - 1); resume.value = null; show.value = "first"
    }

    /** 从引导里跳去做事：引导收起，记下回来时停在哪一页，再打开那个页面。 */
    fun leaveFor(c: Context, at: Int, open: String?) {
        val k = at.coerceIn(0, FIRST.size - 1)
        p(c).edit().putBoolean("firstPending", true).putInt("page", k).apply()
        resume.value = k; show.value = null
        if (open != null) Nav.open.value = open
    }

    fun pages(c: Context, which: String): List<TourPage> = when (which) {
        "first" -> FIRST
        "new" -> {
            val seen = p(c).getStringSet("seen", emptySet()) ?: emptySet()
            WHATS_NEW.filter { it.id !in seen }.flatMap { it.pages }.ifEmpty { WHATS_NEW.firstOrNull()?.pages ?: emptyList() }
        }
        else -> emptyList()
    }

    /** 看完或跳过：都算看过。 */
    fun done(c: Context, which: String) {
        val e = p(c).edit().putInt("code", BuildConfig.VERSION_CODE)
        if (which == "first") { e.putBoolean("firstPending", false).remove("page"); resume.value = null; page.value = 0 }
        e.putStringSet("seen", WHATS_NEW.map { it.id }.toSet()).apply()
        show.value = null
    }
}
