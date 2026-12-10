package com.zhishi.timetable

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/*
 * 离线语音输入（纯 Kotlin，不依赖 Android，单测 AsrTest / VoiceFlowTest）：
 *  - AsrSpec：用哪个模型、从哪下载、校验值
 *  - AsrInstaller：下载 → 校验 sha256 → 解包到 App 私有目录的状态机（主地址失败换镜像）
 *  - VoiceFlow：按住说话的流程（先要模型、再要麦克风权限）、上滑取消、识别文字拼进输入框
 * 录音和识别本身在 Voice.kt（sherpa-onnx，k2-fsa，Apache-2.0）。
 */

/** 模型：sherpa-onnx 的流式 Zipformer CTC 中文小模型（int8），k2-fsa 发布，Apache-2.0。不打进安装包，第一次用时下载。 */
object AsrSpec {
    const val NAME = "sherpa-onnx-streaming-zipformer-small-ctc-zh-int8-2025-04-01"
    const val FILE = "$NAME.tar.bz2"
    /** 压缩包大小（字节）和 sha256：k2-fsa 发布的原文件，镜像是同一个文件。 */
    const val SIZE = 21_264_113L
    const val SHA256 = "b3b309f7ce4a737195fcc6963ea19b0653a7d3401580af5ae0d3e284cbb71f0b"
    /** 解出来只留识别要用的两个文件（测试音频不要），合计字节数。 */
    const val UNPACKED = 26_355_706L
    const val MODEL = "model.int8.onnx"
    const val TOKENS = "tokens.txt"
    val FILES = listOf(MODEL, TOKENS)
    /** 主地址：k2-fsa/sherpa-onnx 的 GitHub release。 */
    const val PRIMARY = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$FILE"
    /** 镜像：知时 AI 仓库自己的 release「asr-model」里放了同一个文件。 */
    const val MIRROR = "https://github.com/XingJunyue/zhishi-ai/releases/download/asr-model/$FILE"
    /** 国内加速（和应用内更新一样，只代理 github.com 的下载链接）。 */
    val PROXIES = listOf("https://ghfast.top/", "https://gh-proxy.com/")
    /** 依次尝试：主地址 → 镜像 → 加速后的镜像。 */
    fun urls(): List<String> = listOf(PRIMARY, MIRROR) + PROXIES.map { it + MIRROR }
    /** 给人看的大小，比如「21 MB」。 */
    fun mb(bytes: Long): String = "${(bytes + 500_000) / 1_000_000} MB"
}

/**
 * 「高精度识别」的第二遍：SenseVoice（sherpa-onnx 的离线 OfflineRecognizer，int8，中 / 英 / 日 / 韩 / 粤自动识别，
 * use_itn = 加标点、数字写成阿拉伯数字），k2-fsa 转换发布，模型许可见 THIRD_PARTY_NOTICES。
 * 可选下载（约 166 MB，解出来约 237 MB），存在 filesDir/asr_sv/model；没下载就只用上面的流式小模型（原来的单遍识别）。
 */
object SenseVoiceSpec {
    const val NAME = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09"
    const val FILE = "$NAME.tar.bz2"
    /** 压缩包大小和 sha256：2026-12-09 从 k2-fsa 的 release 下载后自己算的。 */
    const val SIZE = 165_783_878L
    const val SHA256 = "7305f7905bfcf77fa0b39388a313f3da35c68d971661a65475b56fb2162c8e63"
    /** 只解出 model.int8.onnx（237 115 547）和 tokens.txt（315 894）。 */
    const val UNPACKED = 237_431_441L
    const val MODEL = "model.int8.onnx"
    const val TOKENS = "tokens.txt"
    val FILES = listOf(MODEL, TOKENS)
    /** 语言自动判断；use_itn 打开（标点、数字）。 */
    const val LANGUAGE = "auto"
    const val ITN = true
    const val PRIMARY = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$FILE"
    /** 依次尝试：主地址 → 国内加速代理的主地址（和语音小模型同一组代理）。 */
    fun urls(): List<String> = listOf(PRIMARY) + AsrSpec.PROXIES.map { it + PRIMARY }
    /** 存在 filesDir 下的哪个目录（和流式小模型分开）。 */
    const val DIR = "asr_sv"
}

/** 两遍识别的取舍（纯函数）：开了高精度、模型装好、录到的声音够长才跑第二遍；第二遍没认出字就保留第一遍的结果。 */
object TwoPass {
    /** 至少 0.3 秒的声音才值得重认。 */
    const val MIN_SAMPLES = 16000 * 3 / 10
    fun use(hqOn: Boolean, hqReady: Boolean, samples: Int): Boolean = hqOn && hqReady && samples >= MIN_SAMPLES
    /** SenseVoice 认出字就整段替换掉小模型的字（准确优先）；只有它出错（null）或认成空的才留小模型的。 */
    fun pick(streaming: String, refined: String?): String = refined?.trim()?.takeIf { it.isNotEmpty() } ?: streaming
    /** 「高精度识别」开关：没动过（prefs 里没有）= 开；用户自己关过就按用户的。 */
    fun hqOn(stored: Boolean?): Boolean = stored ?: true
}

/** 一次 HTTP 下载的响应：length < 0 = 服务器没给长度。 */
class AsrBody(val length: Long, val stream: InputStream)

/** 打开一个地址（连不上 / 非 200 抛 IOException）。Android 上是 HttpURLConnection，单测里换成假的。 */
fun interface AsrFetch { @Throws(IOException::class) fun open(url: String): AsrBody }

/** 下载状态。 */
data class AsrDl(
    val phase: Phase,
    val done: Long = 0,
    val total: Long = 0,
    /** 当前在用第几个地址（0 = 主地址）。 */
    val source: Int = 0,
    val error: Err? = null,
) {
    enum class Phase { IDLE, DOWNLOADING, VERIFYING, UNPACKING, READY, FAILED }
    enum class Err { NETWORK, CHECKSUM, UNPACK, SPACE, CANCELLED }
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val busy: Boolean get() = phase == Phase.DOWNLOADING || phase == Phase.VERIFYING || phase == Phase.UNPACKING
}

/**
 * 下载 → 校验 → 解包。root = App 私有目录下的 asr/；模型最后在 root/model/，里面有 ok 标记（写着 sha256）。
 * 中途失败、校验不对都会删掉半截文件；解包先解到 model.tmp 再改名，不会留下半套模型。
 */
class AsrInstaller(
    val root: File,
    private val fetch: AsrFetch,
    private val sha256: String = AsrSpec.SHA256,
    private val size: Long = AsrSpec.SIZE,
    private val unpacked: Long = AsrSpec.UNPACKED,
    private val files: List<String> = AsrSpec.FILES,
    private val unpack: (File, File) -> Unit = { src, dst -> AsrUnpack.tarBz2(src, dst, files) },
    private val freeSpace: () -> Long = { root.apply { mkdirs() }.usableSpace },
) {
    val modelDir: File get() = File(root, "model")
    private val part: File get() = File(root, "download.part")
    private val stage: File get() = File(root, "model.tmp")
    private val marker: File get() = File(modelDir, "ok")

    fun installed(): Boolean = try {
        marker.isFile && marker.readText().trim() == sha256 && files.all { File(modelDir, it).let { f -> f.isFile && f.length() > 0 } }
    } catch (e: IOException) { false }

    /** 删掉模型和所有半截文件。 */
    fun delete() { modelDir.deleteRecursively(); stage.deleteRecursively(); part.delete() }

    /** 占了多少空间（字节）。 */
    fun bytes(): Long = if (modelDir.isDirectory) modelDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L

    /**
     * 跑一遍（阻塞，放后台线程）。每个阶段、每 1% 进度回调一次 onState；cancelled() 返回 true 就尽快停下。
     * 返回最后的状态（READY 或 FAILED）。
     */
    fun run(urls: List<String>, onState: (AsrDl) -> Unit = {}, cancelled: () -> Boolean = { false }): AsrDl {
        fun emit(s: AsrDl): AsrDl { onState(s); return s }
        if (installed()) return emit(AsrDl(AsrDl.Phase.READY, size, size))
        root.mkdirs()
        // 压缩包 + 解出来的文件同时在盘上，再留 16MB 余量
        if (freeSpace() < size + unpacked + 16L * 1024 * 1024) return emit(AsrDl(AsrDl.Phase.FAILED, error = AsrDl.Err.SPACE))
        var badSum = false
        for ((i, url) in urls.withIndex()) {
            if (cancelled()) return cancel()
            emit(AsrDl(AsrDl.Phase.DOWNLOADING, 0, size, i))
            part.delete()
            val got: String? = try { download(url, i, ::emit, cancelled) } catch (e: IOException) { null }
            if (got == CANCELLED) return cancel()
            if (got == null) { part.delete(); continue }
            emit(AsrDl(AsrDl.Phase.VERIFYING, size, size, i))
            if (!got.equals(sha256, ignoreCase = true)) { badSum = true; part.delete(); continue }
            emit(AsrDl(AsrDl.Phase.UNPACKING, size, size, i))
            return try {
                stage.deleteRecursively(); stage.mkdirs()
                unpack(part, stage)
                if (!files.all { File(stage, it).let { f -> f.isFile && f.length() > 0 } }) throw IOException("missing files")
                File(stage, "ok").writeText(sha256)
                modelDir.deleteRecursively()
                if (!stage.renameTo(modelDir)) throw IOException("rename")
                part.delete()
                emit(AsrDl(AsrDl.Phase.READY, size, size, i))
            } catch (e: Throwable) {
                stage.deleteRecursively(); part.delete()
                emit(AsrDl(AsrDl.Phase.FAILED, source = i, error = AsrDl.Err.UNPACK))
            }
        }
        return emit(AsrDl(AsrDl.Phase.FAILED, error = if (badSum) AsrDl.Err.CHECKSUM else AsrDl.Err.NETWORK))
    }

    private fun cancel(): AsrDl { part.delete(); stage.deleteRecursively(); return AsrDl(AsrDl.Phase.FAILED, error = AsrDl.Err.CANCELLED) }

    /** 下到 part，边下边算 sha256。返回十六进制摘要；取消返回 CANCELLED；长度不对 / 太长返回 null（当这个地址坏了）。 */
    private fun download(url: String, i: Int, emit: (AsrDl) -> AsrDl, cancelled: () -> Boolean): String? {
        val body = fetch.open(url)
        // 镜像可能给了网页或别的文件：长度对不上直接换下一个
        if (body.length >= 0 && body.length != size) { body.stream.close(); return null }
        val md = MessageDigest.getInstance("SHA-256")
        var done = 0L
        var lastPct = -1
        body.stream.use { inp ->
            FileOutputStream(part).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (cancelled()) return CANCELLED
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n); md.update(buf, 0, n); done += n
                    if (done > size) return null
                    val pct = (done * 100 / size).toInt()
                    if (pct != lastPct) { lastPct = pct; emit(AsrDl(AsrDl.Phase.DOWNLOADING, done, size, i)) }
                }
            }
        }
        if (done != size) return null
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object { const val CANCELLED = "cancelled" }
}

/** 解 .tar.bz2（Apache Commons Compress）：只取需要的文件、去掉目录层级（也就不会写到目录外面）。 */
object AsrUnpack {
    fun tarBz2(src: File, dst: File, want: List<String>) {
        dst.mkdirs()
        org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
            org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream(BufferedInputStream(FileInputStream(src), 64 * 1024))
        ).use { tar ->
            while (true) {
                val e = tar.nextTarEntry ?: break
                if (!e.isFile) continue
                val base = e.name.substringAfterLast('/')
                if (base !in want) continue
                FileOutputStream(File(dst, base)).use { tar.copyTo(it, 64 * 1024) }
            }
        }
    }
}

/** 麦克风权限的几种情况。 */
enum class MicPerm { GRANTED, ASK, BLOCKED }

/**
 * 按住说话的流程（纯逻辑）：
 * 按下 → 引擎不可用：提示；没模型：先弹下载框；没权限：先说明再申请（被永久拒绝就引导去设置）；都有了才开始录。
 * 移动 → 往上滑超过 cancelPx 进入「松开取消」，滑回来恢复。
 * 松开 → 太短（没说话）提示「按住说话」；上滑过了取消；否则把识别出来的字留在输入框（不自动发送）。
 */
object VoiceFlow {
    enum class Press { START, NEED_MODEL, EXPLAIN_PERMISSION, PERMISSION_BLOCKED, UNSUPPORTED, BUSY }
    enum class Release { COMMIT, CANCEL, TOO_SHORT }

    /** 按住多久以内松开算「点了一下」（毫秒）。 */
    const val SHORT_MS = 350L

    /**
     * 用哪个识别：手机有系统语音识别（任何厂商的默认识别服务，不认具体是谁家的）就优先用它；
     * 没有、用户在设置里关掉了「优先用系统识别」、或者这次运行里系统识别已经报过「用不了」，才用离线模型。
     */
    enum class Engine { SYSTEM, OFFLINE, NONE }
    fun engine(preferSystem: Boolean, systemAvailable: Boolean, systemBroken: Boolean, offlineOk: Boolean): Engine = when {
        preferSystem && systemAvailable && !systemBroken -> Engine.SYSTEM
        offlineOk -> Engine.OFFLINE
        systemAvailable && !systemBroken -> Engine.SYSTEM   // 关了「优先」但离线也用不了：还是用系统的
        else -> Engine.NONE
    }

    /** 按下主按钮：system = 这次用系统识别（不需要下载模型，只要麦克风权限）。 */
    fun press(engineOk: Boolean, modelReady: Boolean, downloading: Boolean, perm: MicPerm, busy: Boolean, system: Boolean = false): Press = when {
        busy -> Press.BUSY
        system -> when (perm) { MicPerm.GRANTED -> Press.START; MicPerm.BLOCKED -> Press.PERMISSION_BLOCKED; else -> Press.EXPLAIN_PERMISSION }
        !engineOk -> Press.UNSUPPORTED
        !modelReady || downloading -> Press.NEED_MODEL
        perm == MicPerm.GRANTED -> Press.START
        perm == MicPerm.BLOCKED -> Press.PERMISSION_BLOCKED
        else -> Press.EXPLAIN_PERMISSION
    }

    /** 系统识别报错（SpeechRecognizer.ERROR_* 的数值）怎么处理。 */
    enum class SysErr { QUIET, PERMISSION, NETWORK, RETRY, BROKEN }
    fun sysErr(code: Int): SysErr = when (code) {
        6, 7 -> SysErr.QUIET                 // SPEECH_TIMEOUT / NO_MATCH：没听到话，安静结束
        9 -> SysErr.PERMISSION               // INSUFFICIENT_PERMISSIONS
        1, 2, 4, 10, 11 -> SysErr.NETWORK    // 网络超时 / 网络 / 服务器 / 请求太多 / 服务断开
        5, 8 -> SysErr.RETRY                 // CLIENT / RECOGNIZER_BUSY：一般是上一次还没结束
        else -> SysErr.BROKEN                // AUDIO、不支持这种语言、语言包不可用……：这次运行里改用离线模型
    }
    /** 识别服务在 5 秒内连 onReadyForSpeech 都没回：当成坏了，换下一个（显示的错误码用这个）。 */
    const val NO_RESPONSE = -1
    const val READY_TIMEOUT_MS = 5000L
    /** 「没听到」（6 / 7）离开始听不到这么久就报：多半是服务没真正在听（比如连不上服务器），换下一个。 */
    const val QUIET_GRACE_MS = 3000L

    /** 谷歌的识别服务（谷歌 App / Speech Services）：国内连不上它的服务器，排在厂商的后面。 */
    fun isGoogleAsr(pkg: String): Boolean = pkg.startsWith("com.google.") || pkg == "com.android.googlequicksearchbox"

    /**
     * 系统识别服务的尝试顺序（参数都是 ComponentName.flattenToString()，「包名/类名」）：
     * 这次运行里用成功过的排第一；然后是系统默认的那个——除非它是谷歌的、而手机上还有别家（小米、华为、OPPO、vivo、讯飞……任何非谷歌）的服务；
     * 其余的：非谷歌在前，谷歌的在后（谷歌里系统默认的在前），同类保持原顺序。
     */
    fun sysOrder(services: List<String>, systemDefault: String?, working: String?): List<String> {
        val all = services.map { it.trim() }.filter { it.contains('/') }.distinct()
        fun google(s: String) = isGoogleAsr(s.substringBefore('/'))
        val def = systemDefault?.trim()?.takeIf { it in all }
        val head = ArrayList<String>()
        working?.trim()?.takeIf { it in all }?.let { head += it }
        if (def != null && def !in head && !(google(def) && all.any { !google(it) })) head += def
        val rest = all.filter { it !in head }.sortedBy { if (!google(it)) 0 else if (it == def) 1 else 2 }
        return head + rest
    }

    /**
     * 系统识别服务报错后要不要（悄悄地）换下一个服务：这个服务还没出过一个字就出错了才换。
     * 不换：已经出过字（按原来的办法收尾）、没有麦克风权限（换了也一样）、用户已经点了结束、
     * 「没听到」但其实开始听了一阵（用户真没说话，或者说了话服务没认出来）。
     * readyMs = 从 onReadyForSpeech 到报错过了多久（null = 一直没 ready）。
     */
    fun sysFailover(code: Int, gotText: Boolean, speechBegan: Boolean, readyMs: Long?, stopRequested: Boolean, appHasMic: Boolean = false): Boolean = when {
        gotText || stopRequested -> false
        code == NO_RESPONSE -> true
        // 9：我们自己有麦克风权限时，是识别服务那边没权限 / 不让第三方用（小米等常见），换下一个
        sysErr(code) == SysErr.PERMISSION -> appHasMic
        sysErr(code) == SysErr.QUIET -> !speechBegan && (readyMs == null || readyMs < QUIET_GRACE_MS)
        else -> true
    }

    /** 系统识别服务全都用不了：改用离线识别（模型已装好）/ 先下载离线模型 / 都没有。 */
    enum class Exhausted { OFFLINE, NEED_MODEL, NONE }
    fun sysExhausted(offlineOk: Boolean, modelReady: Boolean): Exhausted = when {
        !offlineOk -> Exhausted.NONE
        modelReady -> Exhausted.OFFLINE
        else -> Exhausted.NEED_MODEL
    }

    /**
     * 要用离线识别时，提示下载哪些模型：BASE = 只缺小模型（原来的框），HQ = 小模型有了、缺高精度模型，
     * BOTH = 都缺（开着高精度识别），NONE = 不用提示（都有了，或者手机用不了离线识别）。
     * 用户自己关了高精度识别就不提它。
     */
    enum class Offer { NONE, BASE, HQ, BOTH }
    fun offlineOffer(offlineOk: Boolean, baseReady: Boolean, hqOn: Boolean, hqReady: Boolean): Offer {
        val needHq = hqOn && !hqReady
        return when {
            !offlineOk -> Offer.NONE
            !baseReady -> if (needHq) Offer.BOTH else Offer.BASE
            needHq -> Offer.HQ
            else -> Offer.NONE
        }
    }
    /** 对应 Voice.dialog 的值：BASE 用原来的「model」框，HQ / BOTH 用「models」框。 */
    fun offerDialog(o: Offer): String? = when (o) { Offer.NONE -> null; Offer.BASE -> "model"; else -> "models" }

    /** 系统识别的错误码（排查用）："（错误码 5）"。 */
    fun codeTag(code: Int): String = tr("（错误码 {0}）", code)

    /** 系统识别用的语言：跟 App 的界面语言（中文 = 普通话）。 */
    fun sysLang(appLang: String): String = when (appLang) {
        "zh" -> "zh-CN"; "en" -> "en-US"; "ja" -> "ja-JP"; "ko" -> "ko-KR"; "de" -> "de-DE"; "fr" -> "fr-FR"; "es" -> "es-ES"; else -> "zh-CN"
    }
    /** 系统识别一句说完后，用户还没点结束（还在听、没到 60 秒）：接着听下一句。 */
    fun sysContinue(stopRequested: Boolean, cancelled: Boolean, recording: Boolean, elapsedMs: Long, maxMs: Long): Boolean =
        !stopRequested && !cancelled && recording && elapsedMs < maxMs

    /** 没有权限时：申请过、系统又不再给说明（「拒绝且不再询问」）= 只能去设置里开。 */
    fun perm(granted: Boolean, askedBefore: Boolean, rationale: Boolean): MicPerm = when {
        granted -> MicPerm.GRANTED
        askedBefore && !rationale -> MicPerm.BLOCKED
        else -> MicPerm.ASK
    }

    /** dy = 手指相对按下点的竖直位移（向上为负）。 */
    fun cancelArmed(dy: Float, cancelPx: Float): Boolean = dy < -cancelPx

    fun release(heldMs: Long, cancelArmed: Boolean, spoken: String): Release = when {
        cancelArmed -> Release.CANCEL
        heldMs < SHORT_MS && spoken.isBlank() -> Release.TOO_SHORT
        else -> Release.COMMIT
    }

    /** 已经识别完的几段 + 正在说的这段（中文不加空格；英文单词之间补一个空格）。 */
    fun spoken(segments: List<String>, current: String): String =
        (segments + current).map { it.trim() }.filter { it.isNotEmpty() }.fold("") { acc, s -> glue(acc, s) }

    /** 识别出来的字接在输入框原有文字后面。 */
    fun merge(prefix: String, spoken: String): String = if (spoken.isBlank()) prefix else glue(prefix, spoken.trim())

    private fun glue(a: String, b: String): String {
        if (a.isEmpty()) return b
        if (b.isEmpty()) return a
        val l = a.last(); val f = b.first()
        val space = !l.isWhitespace() && l.code < 128 && l.isLetterOrDigit() && f.code < 128 && f.isLetterOrDigit()
        return if (space) "$a $b" else a + b
    }
}
