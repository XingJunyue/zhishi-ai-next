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
 * 「高精度识别」的第二遍：Fun-ASR-Nano（阿里 FunAudioLLM 的 Fun-ASR-Nano-2512，k2-fsa 转成 sherpa-onnx int8；
 * 编码器 + 适配器 + Qwen3-0.6B 解码，中文最准，带标点），模型许可见 THIRD_PARTY_NOTICES。
 * 原包是 800 MB 的 tar.bz2，手机上不解压：解好的文件（不含 test_wavs）逐个放在本仓库的 release「asr-funasr-nano」（预发布）里，
 * 每个文件单独下载、可断点续传、核对大小和 sha256，存在 filesDir/asr_nano/model。
 */
object NanoSpec {
    const val NAME = "sherpa-onnx-funasr-nano-int8-2025-12-30"
    const val TAG = "asr-funasr-nano"
    const val BASE = "https://github.com/XingJunyue/zhishi-ai-next/releases/download/$TAG/"
    /** path = 模型目录里的相对路径；asset = release 里的文件名（不能带「/」）。 */
    data class F(val path: String, val size: Long, val sha256: String) { val asset: String get() = path.replace('/', '.') }
    /** 2026-12-10 从 k2-fsa 的 tar.bz2（sha256 eb43d7cc…c9476b）解出来后自己算的；合计 1 010 070 962 字节。 */
    val FILES = listOf(
        F("encoder_adaptor.int8.onnx", 238_277_200L, "d0246c823f2c34133ae0efee395d8a189c8f92643e3432f866939ee34d34492c"),
        F("embedding.int8.onnx", 155_583_106L, "a05d2816e284fcca29a5dccb2c14b9edeb638fd983a84cd4a447248889b6a408"),
        F("llm.int8.onnx", 600_339_316L, "7f0c5a508b41474b1b1ec1cdbdefafd2cf8b3642c6915a0a425265b7b7d2c960"),
        F("Qwen3-0.6B/vocab.json", 2_776_833L, "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"),
        F("Qwen3-0.6B/merges.txt", 1_671_853L, "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"),
        F("Qwen3-0.6B/tokenizer.json", 11_422_654L, "aeb13307a71acd8fe81861d94ad54ab689df773318809eed3cbe794b4492dae4"),
    )
    const val ENCODER = "encoder_adaptor.int8.onnx"
    const val LLM = "llm.int8.onnx"
    const val EMBEDDING = "embedding.int8.onnx"
    const val TOKENIZER = "Qwen3-0.6B"
    val SIZE: Long get() = FILES.sumOf { it.size }
    /** 装好的标记里写这个（换模型版本时自然失效）。 */
    const val VERSION = NAME
    /** 依次尝试：本仓库 release → 国内加速代理（和语音小模型同一组代理）。 */
    fun urls(f: F): List<String> = (BASE + f.asset).let { u -> listOf(u) + AsrSpec.PROXIES.map { it + u } }
    /** 存在 filesDir 下的哪个目录（和流式小模型分开）。 */
    const val DIR = "asr_nano"
    /** 以前的高精度模型（SenseVoice）的目录：升级后删掉，腾出约 240 MB。 */
    const val OLD_DIR = "asr_sv"
    /** 精修最多等这么久，超时就用小模型的字。 */
    const val TIMEOUT_MS = 20_000L
    /** 课名当热词：最多这么多个、每个最长这么多字（热词越多，解码越慢）。 */
    const val MAX_HOTWORDS = 40
    const val MAX_HOTWORD_LEN = 16
    /** 课名 → 热词（逗号分隔；去重、去掉逗号和空白、太长的不要）。 */
    fun hotwords(names: List<String>): String = names.asSequence()
        .map { it.replace(Regex("[,，\\s]+"), " ").trim() }
        .filter { it.isNotEmpty() && it.length <= MAX_HOTWORD_LEN }
        .distinct().take(MAX_HOTWORDS).joinToString(",")
}

/** 两遍识别的取舍（纯函数）：开了高精度、模型装好、录到的声音够长才跑第二遍；第二遍出错、认成空的、超时就保留第一遍的结果。 */
object TwoPass {
    /** 至少 0.3 秒的声音才值得重认。 */
    const val MIN_SAMPLES = 16000 * 3 / 10
    fun use(hqOn: Boolean, hqReady: Boolean, samples: Int): Boolean = hqOn && hqReady && samples >= MIN_SAMPLES
    /** Fun-ASR-Nano 认出字就整段替换掉小模型的字（准确优先）；只有它出错 / 超时（null）或认成空的才留小模型的。 */
    fun pick(streaming: String, refined: String?): String = refined?.trim()?.takeIf { it.isNotEmpty() } ?: streaming
    /** 「高精度识别」开关：没动过（prefs 里没有）= 开；用户自己关过就按用户的。 */
    fun hqOn(stored: Boolean?): Boolean = stored ?: true
}

/** 一次 HTTP 下载的响应：length < 0 = 服务器没给长度（length 是这次响应体的长度）；start = 响应体从文件的第几个字节开始（断点续传时 > 0）。 */
class AsrBody(val length: Long, val stream: InputStream, val start: Long = 0)

/** 打开一个地址（连不上 / 非 200 抛 IOException）。Android 上是 HttpURLConnection，单测里换成假的。 */
fun interface AsrFetch { @Throws(IOException::class) fun open(url: String): AsrBody }

/** 从第 from 个字节开始下载（Range）；服务器不支持就从头给（AsrBody.start = 0）。 */
fun interface RangeFetch { @Throws(IOException::class) fun open(url: String, from: Long): AsrBody }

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

/**
 * 多个文件的模型（Fun-ASR-Nano）：每个文件单独下载到 root/model/<path>.part（断点续传：已有多少就从多少接着下），
 * 下完核对大小和 sha256 再改名；全部齐了写 ok 标记（写着 version）。中途取消 / 断网，已经下好的文件和半截都留着，下次接着下。
 * 某个地址给的长度不对、校验不对就删掉这个文件的半截，换下一个地址。
 */
class FileSetInstaller(
    val root: File,
    private val fetch: RangeFetch,
    private val files: List<NanoSpec.F> = NanoSpec.FILES,
    private val version: String = NanoSpec.VERSION,
    private val urls: (NanoSpec.F) -> List<String> = NanoSpec::urls,
    private val freeSpace: () -> Long = { root.apply { mkdirs() }.usableSpace },
) {
    val modelDir: File get() = File(root, "model")
    private val marker: File get() = File(modelDir, "ok")
    val size: Long get() = files.sumOf { it.size }
    private fun target(f: NanoSpec.F) = File(modelDir, f.path)
    private fun part(f: NanoSpec.F) = File(modelDir, f.path + ".part")

    fun installed(): Boolean = try {
        marker.isFile && marker.readText().trim() == version && files.all { target(it).let { t -> t.isFile && t.length() == it.size } }
    } catch (e: IOException) { false }

    fun delete() { root.deleteRecursively() }
    fun bytes(): Long = if (modelDir.isDirectory) modelDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L

    /** 已经在盘上的字节（下好的文件 + 半截），用来算进度。 */
    private fun have(f: NanoSpec.F): Long = when {
        target(f).isFile && target(f).length() == f.size -> f.size
        part(f).isFile -> minOf(part(f).length(), f.size)
        else -> 0L
    }

    fun run(onState: (AsrDl) -> Unit = {}, cancelled: () -> Boolean = { false }): AsrDl {
        fun emit(s: AsrDl): AsrDl { onState(s); return s }
        val total = size
        if (installed()) return emit(AsrDl(AsrDl.Phase.READY, total, total))
        modelDir.mkdirs()
        val need = files.sumOf { it.size - have(it) }
        if (freeSpace() < need + 16L * 1024 * 1024) return emit(AsrDl(AsrDl.Phase.FAILED, error = AsrDl.Err.SPACE))
        var lastPct = -1
        for (f in files) {
            val t = target(f)
            if (t.isFile && t.length() == f.size && !part(f).exists()) continue
            t.parentFile?.mkdirs()
            var ok = false
            var badSum = false
            for ((i, url) in urls(f).withIndex()) {
                if (cancelled()) return emit(AsrDl(AsrDl.Phase.FAILED, error = AsrDl.Err.CANCELLED))
                val base = files.filter { it !== f }.sumOf { have(it) }
                val r = try { download(f, url) { got -> val d = base + got; val pct = (d * 1000 / total).toInt(); if (pct != lastPct) { lastPct = pct; emit(AsrDl(AsrDl.Phase.DOWNLOADING, d, total, i)) }; cancelled() } }
                    catch (e: IOException) { null }
                if (r == AsrInstaller.CANCELLED) return emit(AsrDl(AsrDl.Phase.FAILED, error = AsrDl.Err.CANCELLED))
                if (r == null) continue   // 连不上 / 断了：半截留着，下一个地址接着下
                emit(AsrDl(AsrDl.Phase.VERIFYING, base + f.size, total, i))
                if (!sha(part(f)).equals(f.sha256, ignoreCase = true)) { badSum = true; part(f).delete(); continue }
                t.delete()
                if (!part(f).renameTo(t)) { part(f).delete(); return emit(AsrDl(AsrDl.Phase.FAILED, source = i, error = AsrDl.Err.UNPACK)) }
                ok = true; break
            }
            if (!ok) return emit(AsrDl(AsrDl.Phase.FAILED, error = if (badSum) AsrDl.Err.CHECKSUM else AsrDl.Err.NETWORK))
        }
        marker.writeText(version)
        return emit(AsrDl(AsrDl.Phase.READY, total, total))
    }

    /** 接着 part 往下载；返回 "ok"、CANCELLED，长度不对返回 null（半截删掉）。progress(已下字节) 返回 true = 取消。 */
    private fun download(f: NanoSpec.F, url: String, progress: (Long) -> Boolean): String? {
        val p = part(f)
        var from = if (p.isFile) p.length() else 0L
        if (from > f.size) { p.delete(); from = 0 }
        if (from == f.size) return "ok"
        val body = fetch.open(url, from)
        val start = body.start
        if (start != 0L && start != from) { body.stream.close(); return null }
        if (body.length >= 0 && start + body.length != f.size) { body.stream.close(); if (start == 0L) p.delete(); return null }
        var done = start
        body.stream.use { inp ->
            FileOutputStream(p, start > 0).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (progress(done)) return AsrInstaller.CANCELLED
                    val n = inp.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (done > f.size) { p.delete(); return null }
                }
            }
        }
        progress(done)
        return if (done == f.size) "ok" else null
    }

    private fun sha(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { inp -> val buf = ByteArray(256 * 1024); while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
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
 * 按下 → 引擎不可用：提示；没模型：先弹下载框（高精度模型没下也提示一次）；没权限：先说明再申请（被永久拒绝就引导去设置）；都有了才开始录。
 * 移动 → 往上滑超过 cancelPx 进入「松开取消」，滑回来恢复。
 * 松开 → 太短（没说话）提示「按住说话」；上滑过了取消；否则把识别出来的字留在输入框（不自动发送）。
 */
object VoiceFlow {
    enum class Press { START, NEED_MODEL, EXPLAIN_PERMISSION, PERMISSION_BLOCKED, UNSUPPORTED, BUSY }
    enum class Release { COMMIT, CANCEL, TOO_SHORT }

    /** 按住多久以内松开算「点了一下」（毫秒）。 */
    const val SHORT_MS = 350L

    /**
     * 按下主按钮（只有离线识别）：这台手机用不了 → 说明；小模型没装好 → 下载框；
     * offerHq = 开着高精度识别、Fun-ASR-Nano 还没下载、这次运行里还没提示过 → 也先弹下载框（关掉后再点就先用普通识别）。
     */
    fun press(engineOk: Boolean, modelReady: Boolean, downloading: Boolean, perm: MicPerm, busy: Boolean, offerHq: Boolean = false): Press = when {
        busy -> Press.BUSY
        !engineOk -> Press.UNSUPPORTED
        !modelReady || downloading || offerHq -> Press.NEED_MODEL
        perm == MicPerm.GRANTED -> Press.START
        perm == MicPerm.BLOCKED -> Press.PERMISSION_BLOCKED
        else -> Press.EXPLAIN_PERMISSION
    }

    /**
     * 提示下载哪些模型：BASE = 只缺小模型（原来的框），HQ = 小模型有了、缺高精度模型，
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
