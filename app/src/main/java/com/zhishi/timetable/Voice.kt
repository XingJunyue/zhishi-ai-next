package com.zhishi.timetable

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 语音输入（只有离线识别，不用手机系统的语音识别）：sherpa-onnx（k2-fsa，Apache-2.0）流式中文小模型边说边出字，
 * 说完再用 Fun-ASR-Nano（高精度识别，默认开）把整段重认一遍。声音只在手机上转成文字，不上传、不存录音。
 * 模型不打进安装包，第一次用时下载（AsrSpec / AsrInstaller，Asr.kt）到 filesDir/asr/model。
 * 只带 arm64-v8a / armeabi-v7a 的 so；别的架构（或 so 加载失败）engineOk = false，界面上说明用不了。
 */
object Voice {
    private const val TAG = "ZhishiVoice"
    private const val RATE = 16000
    /** 一次最多录 60 秒，到了自动停（字留在输入框）。 */
    private const val MAX_MS = 60_000L

    private val main = Handler(Looper.getMainLooper())

    // ---- 界面状态（Compose） ----
    /** 正在录（手指按着）。 */
    val recording = mutableStateOf(false)
    /** 松手后还在把最后一点声音识别完。 */
    val finishing = mutableStateOf(false)
    /** 上滑过了：松开就取消。 */
    val armed = mutableStateOf(false)
    /** 轻点开始的（手指已经松开，还在听）：再点一下结束。 */
    val latched = mutableStateOf(false)
    /** 这次说的话（已识别的几段 + 正在说的）。 */
    val live = mutableStateOf("")
    /** 麦克风音量 0..1（RMS 映射 + 平滑，GemSpec.levelOf / smooth），AI 助手的光晕跟着它放大；不在录时为 0。 */
    val level = androidx.compose.runtime.mutableFloatStateOf(0f)
    /** 开始录时输入框里原来的字：识别出来的接在它后面，取消就还原成它。 */
    var prefix = ""
    /** 要弹的框：model（下载模型）/ perm（说明后申请麦克风）/ blocked（权限被永久拒绝，去设置）。 */
    val dialog = mutableStateOf<String?>(null)
    /** 模型下载状态。 */
    val dl = mutableStateOf(AsrDl(AsrDl.Phase.IDLE))
    /** 每取消一次加 1：输入框还原成 prefix。 */
    val cancelled = mutableStateOf(0)
    /** 模型装好 / 删掉了：界面重读。 */
    val ver = mutableStateOf(0)

    val active: Boolean get() = recording.value || finishing.value

    /** sherpa-onnx 的 so 能不能加载（x86 等没带 so 的机器上是 false）。 */
    val engineOk: Boolean by lazy {
        try { System.loadLibrary("sherpa-onnx-jni"); true } catch (t: Throwable) { Log.w(TAG, "no native asr: $t"); false }
    }

    fun installer(c: Context) = AsrInstaller(File(c.filesDir, "asr"), HttpFetch)
    fun installed(c: Context): Boolean = installer(c).installed()

    // ---- 高精度识别（第二遍 Fun-ASR-Nano，默认开，要另外下载） ----
    /** 高精度模型的下载状态 / 装好删掉了（界面重读）。 */
    val hqDl = mutableStateOf(AsrDl(AsrDl.Phase.IDLE))
    val hqVer = mutableStateOf(0)
    /** 说完了、正在用 Fun-ASR-Nano 精修。 */
    val refining = mutableStateOf(false)
    /** 这次运行里按主按钮时提示过下载高精度模型（关掉框后再点就先用普通识别）。 */
    @Volatile var hqOffered = false
    fun hqInstaller(c: Context, fetch: RangeFetch = HttpFetch) = FileSetInstaller(File(c.filesDir, NanoSpec.DIR), fetch)
    fun hqInstalled(c: Context): Boolean = hqInstaller(c).installed()
    /** 「高精度识别」开关（prefs voice 的 hq）：用户没动过就是开；自己关过就按用户的。 */
    fun hqOn(c: Context): Boolean = try {
        val p = prefs(c)
        TwoPass.hqOn(if (p.contains("hq")) p.getBoolean("hq", true) else null)
    } catch (x: ClassCastException) { TwoPass.hqOn(null) }
    /** 按主按钮时该弹哪个下载框（null = 不用弹）。 */
    fun offerDialog(c: Context): String? = VoiceFlow.offerDialog(VoiceFlow.offlineOffer(engineOk, installed(c), hqOn(c), hqInstalled(c)))
    fun setHq(c: Context, on: Boolean) { prefs(c).edit().putBoolean("hq", on).apply(); hqVer.value++; if (on && !hqInstalled(c)) downloadHq(c) }
    @Volatile private var cancelHq = false
    fun downloadHq(c: Context, fetch: RangeFetch = HttpFetch) {
        if (hqDl.value.busy) return
        cancelHq = false
        val app = c.applicationContext
        hqDl.value = AsrDl(AsrDl.Phase.DOWNLOADING, 0, NanoSpec.SIZE)
        Thread {
            val r = try { hqInstaller(app, fetch).run({ s -> main.post { hqDl.value = s } }, { cancelHq }) }
            catch (t: Throwable) { Log.w(TAG, "hq download: $t"); AsrDl(AsrDl.Phase.FAILED, error = AsrDl.Err.NETWORK) }
            main.post { hqDl.value = r; hqVer.value++ }
        }.apply { isDaemon = true; name = "asr-hq-download" }.start()
    }
    fun cancelHqDownload() { cancelHq = true }
    fun deleteHq(c: Context) {
        synchronized(this) { off?.release(); off = null }
        hqInstaller(c).delete()
        hqDl.value = AsrDl(AsrDl.Phase.IDLE)
        hqVer.value++
    }
    /** 升级后删掉以前的高精度模型（SenseVoice，filesDir/asr_sv），腾出空间。后台线程里调。 */
    fun dropOldModels(c: Context) {
        val d = File(c.filesDir, NanoSpec.OLD_DIR)
        if (d.exists()) { d.deleteRecursively(); Log.i(TAG, "removed old SenseVoice model") }
    }
    private var off: OfflineRecognizer? = null
    /** 第二遍用的离线识别器（第一次用时加载，之后留在内存里）。 */
    @Synchronized
    fun offline(c: Context): OfflineRecognizer {
        off?.let { return it }
        val d = hqInstaller(c).modelDir
        val cfg = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                funasrNano = OfflineFunAsrNanoModelConfig(
                    encoderAdaptor = File(d, NanoSpec.ENCODER).absolutePath,
                    llm = File(d, NanoSpec.LLM).absolutePath,
                    embedding = File(d, NanoSpec.EMBEDDING).absolutePath,
                    tokenizer = File(d, NanoSpec.TOKENIZER).absolutePath,
                    itn = true),
                numThreads = 4),
        )
        return OfflineRecognizer(null, cfg).also { off = it }
    }
    /** 精修在这条线程上跑：超时了也不打断它（native 里停不下来），只是不等它；它还在跑时下一句就不精修。 */
    private val refiner = Executors.newSingleThreadExecutor { r -> Thread(r, "asr-hq").apply { isDaemon = true } }
    @Volatile private var refineBusy = false
    /** 用户课表里的课名，当热词（逗号分隔）。 */
    fun hotwords(c: Context): String = try { NanoSpec.hotwords(Term.desired(c).map { it.name }) } catch (t: Throwable) { "" }
    /**
     * 第二遍：把整段录音（只在内存里）交给 Fun-ASR-Nano 重新认一遍，最多等 NanoSpec.TIMEOUT_MS。
     * 出错、超时、上一次还没跑完都返回 null（保留第一遍的字）。
     */
    fun refine(c: Context, pcm: FloatArray, n: Int): String? {
        if (refineBusy) { Log.w(TAG, "refine: previous still running"); return null }
        val samples = if (n == pcm.size) pcm else pcm.copyOf(n)
        val hw = hotwords(c)
        refineBusy = true
        val f = try {
            refiner.submit<String> {
                try {
                    val t0 = SystemClock.elapsedRealtime()
                    val r = offline(c)
                    val st = r.createStream()
                    if (hw.isNotEmpty()) st.setOption("hotwords", hw)
                    st.acceptWaveform(samples, RATE)
                    r.decode(st)
                    val t = r.getResult(st).text
                    st.release()
                    Log.i(TAG, "refine ${samples.size / RATE}s audio in ${SystemClock.elapsedRealtime() - t0}ms")
                    t
                } finally { refineBusy = false }
            }
        } catch (t: Throwable) { refineBusy = false; Log.w(TAG, "refine submit: $t"); return null }
        return try { f.get(NanoSpec.TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        catch (t: java.util.concurrent.TimeoutException) { Log.w(TAG, "refine: timeout"); null }
        catch (t: Throwable) { Log.w(TAG, "refine: $t"); null }
    }

    // ---- 下载 ----
    @Volatile private var cancelDl = false

    /** 在后台下载（已经在下就什么也不做）。主地址失败依次换镜像，校验 sha256 后解包。 */
    fun download(c: Context, fetch: AsrFetch = HttpFetch, urls: List<String> = AsrSpec.urls(), done: (AsrDl) -> Unit = {}) {
        if (dl.value.busy) return
        cancelDl = false
        val app = c.applicationContext
        dl.value = AsrDl(AsrDl.Phase.DOWNLOADING, 0, AsrSpec.SIZE)
        Thread {
            val r = try {
                AsrInstaller(File(app.filesDir, "asr"), fetch).run(urls, { s -> main.post { dl.value = s } }, { cancelDl })
            } catch (t: Throwable) { Log.w(TAG, "download: $t"); AsrDl(AsrDl.Phase.FAILED, error = AsrDl.Err.UNPACK) }
            main.post { dl.value = r; if (r.phase == AsrDl.Phase.READY) ver.value++; done(r) }
        }.apply { isDaemon = true; name = "asr-download" }.start()
    }

    fun cancelDownload() { cancelDl = true }

    /** 删掉模型（「AI 设置」里）。 */
    fun delete(c: Context) {
        stop(commit = false)
        synchronized(this) { rec?.release(); rec = null }
        installer(c).delete()
        dl.value = AsrDl(AsrDl.Phase.IDLE)
        ver.value++
    }

    /** 用 HttpURLConnection 下载（跟随跳转：GitHub release 会跳到对象存储）；from > 0 时带 Range 断点续传。 */
    object HttpFetch : AsrFetch, RangeFetch {
        override fun open(url: String): AsrBody = open(url, 0L)
        override fun open(url: String, from: Long): AsrBody {
            var u = url
            repeat(6) {
                val con = URL(u).openConnection() as HttpURLConnection
                con.connectTimeout = 10_000; con.readTimeout = 20_000
                con.instanceFollowRedirects = false
                con.setRequestProperty("User-Agent", "ZhishiAI")
                if (from > 0) con.setRequestProperty("Range", "bytes=$from-")
                val rc = con.responseCode
                if (rc in 300..399) {
                    val loc = con.getHeaderField("Location") ?: throw IOException("redirect without location")
                    con.disconnect(); u = URL(URL(u), loc).toString(); return@repeat
                }
                if (rc == 206 && from > 0) return AsrBody(con.contentLengthLong, con.inputStream, from)
                if (rc != 200) { con.disconnect(); throw IOException("HTTP $rc") }
                return AsrBody(con.contentLengthLong, con.inputStream)
            }
            throw IOException("too many redirects")
        }
    }

    // ---- 权限 ----
    fun granted(c: Context) = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun prefs(c: Context) = c.getSharedPreferences("voice", Context.MODE_PRIVATE)
    fun markAsked(c: Context) = prefs(c).edit().putBoolean("asked", true).apply()
    fun perm(c: Context): MicPerm = VoiceFlow.perm(granted(c), prefs(c).getBoolean("asked", false),
        (c as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ?: false)

    // ---- 识别 ----
    private var rec: OnlineRecognizer? = null

    @Synchronized
    fun recognizer(c: Context): OnlineRecognizer {
        rec?.let { return it }
        val d = installer(c).modelDir
        val cfg = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                zipformer2Ctc = OnlineZipformer2CtcModelConfig(model = File(d, AsrSpec.MODEL).absolutePath),
                tokens = File(d, AsrSpec.TOKENS).absolutePath, numThreads = 2),
            // 停顿后切一段（长句子不会越拖越慢），段与段拼起来
            endpointConfig = EndpointConfig(rule1 = EndpointRule(false, 2.4f, 0f), rule2 = EndpointRule(true, 1.2f, 0f), rule3 = EndpointRule(false, 0f, 20f)),
            enableEndpoint = true,
        )
        return OnlineRecognizer(null, cfg).also { rec = it }
    }

    private class Session(val c: Context, val onError: (String) -> Unit) {
        @Volatile var stop = false
        @Volatile var cancel = false
        /** 这次录音的声音（16kHz 单声道，只在内存里，识别完就丢，不写文件）：开了高精度识别时第二遍用。 */
        private var pcm = FloatArray(0)
        private var n = 0
        private fun keep(f: FloatArray) {
            if (n + f.size > pcm.size) pcm = pcm.copyOf(maxOf(pcm.size * 2, n + f.size, RATE * 8))
            System.arraycopy(f, 0, pcm, n, f.size); n += f.size
        }

        @SuppressLint("MissingPermission")
        fun run() {
            var ar: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                // 4 秒的缓冲：第一次加载模型（不到 1 秒）时说的话也不会丢
                val size = maxOf(min, RATE * 2 * 4)
                for (src in listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
                    val a = try { AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) } catch (e: Exception) { null }
                    if (a != null && a.state == AudioRecord.STATE_INITIALIZED) { ar = a; break }
                    a?.release()
                }
                val r0 = ar ?: return fail(tr("麦克风打不开，可能正被别的应用占用"))
                r0.startRecording()
                if (r0.recordingState != AudioRecord.RECORDSTATE_RECORDING) return fail(tr("麦克风打不开，可能正被别的应用占用"))
                val r = try { recognizer(c) } catch (t: Throwable) { Log.w(TAG, "load: $t"); return fail(tr("语音模型加载失败，可以在「AI 设置」里删掉后重新下载")) }
                // 高精度识别：一边录一边在后台把大模型先加载好，说完就能马上第二遍
                val hq = hqOn(c) && hqInstalled(c)
                if (hq) Thread { try { offline(c) } catch (t: Throwable) { Log.w(TAG, "preload: $t") } }.apply { isDaemon = true; name = "asr-hq-load" }.start()
                val st = r.createStream()
                val buf = ShortArray(RATE / 10)
                val segs = ArrayList<String>()
                var last = ""
                var lvl = 0f
                val t0 = SystemClock.elapsedRealtime()
                fun push(cur: String) {
                    val t = VoiceFlow.spoken(segs, cur)
                    if (t != last) { last = t; main.post { if (!cancel) live.value = t } }
                }
                while (!stop && !cancel) {
                    if (SystemClock.elapsedRealtime() - t0 > MAX_MS) break
                    val got = r0.read(buf, 0, buf.size)
                    if (got < 0) break
                    if (got == 0) continue
                    val f = FloatArray(got) { buf[it] / 32768f }
                    lvl = GemSpec.smooth(lvl, GemSpec.levelOf(GemSpec.rms(f)))
                    val lv = lvl; main.post { if (!cancel && !stop) level.floatValue = lv }
                    st.acceptWaveform(f, RATE)
                    if (hq) keep(f)
                    while (r.isReady(st)) r.decode(st)
                    val cur = r.getResult(st).text
                    if (r.isEndpoint(st)) { if (cur.isNotBlank()) segs += cur.trim(); r.reset(st); push("") } else push(cur)
                }
                r0.stop()
                main.post { level.floatValue = 0f }
                if (!cancel) {
                    // 尾巴补 0.3 秒静音，把最后几个字也吐出来
                    st.acceptWaveform(FloatArray(RATE * 3 / 10), RATE)
                    st.inputFinished()
                    while (r.isReady(st)) r.decode(st)
                    push(r.getResult(st).text)
                    // 第二遍：Fun-ASR-Nano 认整段（带标点）；出错、认成空的、超时就留着第一遍的
                    if (!cancel && TwoPass.use(hq, true, this.n)) {
                        main.post { if (!cancel) refining.value = true }
                        val better = refine(c, pcm, this.n)
                        val out = TwoPass.pick(last, better)
                        main.post { refining.value = false; if (!cancel) live.value = out }
                    }
                }
                pcm = FloatArray(0); this.n = 0
                st.release()
            } catch (t: Throwable) {
                Log.w(TAG, "session: $t")
                fail(tr("语音识别出错了，再试一次"))
            } finally {
                try { ar?.release() } catch (e: Exception) {}
                pcm = FloatArray(0); n = 0
                main.post { if (session === this) { session = null; recording.value = false; finishing.value = false; refining.value = false; armed.value = false; latched.value = false } }
            }
        }

        private fun fail(msg: String) { main.post { if (!cancel) onError(msg) } }
    }

    private var session: Session? = null

    /** 主按钮按下去该干什么。 */
    fun press(c: Context): VoiceFlow.Press =
        VoiceFlow.press(engineOk, installed(c), dl.value.busy, perm(c), active, offerHq = !hqOffered && engineOk && hqOn(c) && !hqInstalled(c))

    /** 开始录（调用前已确认有模型、有权限）。 */
    fun start(c: Context, onError: (String) -> Unit) {
        if (session != null) return
        live.value = ""; armed.value = false; latched.value = false
        recording.value = true; finishing.value = false
        val s = Session(c.applicationContext, onError)
        session = s
        Thread { s.run() }.apply { isDaemon = true; name = "asr-record" }.start()
    }

    /** 松手：commit = 留下识别的字（再等最后一点识别完），否则取消。 */
    fun stop(commit: Boolean) {
        latched.value = false
        val s = session
        if (s == null) { recording.value = false; finishing.value = false; armed.value = false; return }
        recording.value = false
        level.floatValue = 0f
        if (commit) { finishing.value = true; s.stop = true }
        else { s.cancel = true; finishing.value = false; refining.value = false; armed.value = false; live.value = ""; cancelled.value++ }
    }

    /** 调试钩子用：把一个 16kHz 单声道 16 位 wav 喂给识别器，返回文字。 */
    fun decodeWav(c: Context, f: File): String {
        val b = f.readBytes()
        // 找 data 块（跳过 RIFF 头里的其他块）
        var p = 12; var start = 44; var len = b.size - 44
        while (p + 8 <= b.size) {
            val id = String(b, p, 4, Charsets.US_ASCII)
            val sz = (b[p + 4].toInt() and 255) or ((b[p + 5].toInt() and 255) shl 8) or ((b[p + 6].toInt() and 255) shl 16) or ((b[p + 7].toInt() and 255) shl 24)
            if (id == "data") { start = p + 8; len = minOf(sz, b.size - start); break }
            p += 8 + sz
        }
        val n = len / 2
        val samples = FloatArray(n) { val lo = b[start + 2 * it].toInt() and 255; val hi = b[start + 2 * it + 1].toInt(); ((hi shl 8) or lo) / 32768f }
        val r = recognizer(c)
        val st = r.createStream()
        val segs = ArrayList<String>()
        var i = 0
        while (i < n) {
            val e = minOf(n, i + RATE / 10)
            st.acceptWaveform(samples.copyOfRange(i, e), RATE); i = e
            while (r.isReady(st)) r.decode(st)
            if (r.isEndpoint(st)) { r.getResult(st).text.takeIf { it.isNotBlank() }?.let { segs += it.trim() }; r.reset(st) }
        }
        st.acceptWaveform(FloatArray(RATE * 3 / 10), RATE); st.inputFinished()
        while (r.isReady(st)) r.decode(st)
        val out = VoiceFlow.spoken(segs, r.getResult(st).text)
        st.release()
        return out
    }
}

/** 下载失败给人话。 */
fun asrErrorText(e: AsrDl.Err?): String = when (e) {
    AsrDl.Err.CHECKSUM -> tr("下载的文件校验不通过（可能不完整），已删除，请重试")
    AsrDl.Err.UNPACK -> tr("解压失败，请重试；手机存储快满时也会这样")
    AsrDl.Err.SPACE -> tr("手机存储空间不够，至少要留出 {0}", AsrSpec.mb(AsrSpec.SIZE + AsrSpec.UNPACKED + 16_000_000))
    AsrDl.Err.CANCELLED -> tr("已取消下载")
    else -> tr("下载失败：主地址和镜像都没连上，换个网络再试")
}

/** 下载进度的一行字。 */
fun asrProgressText(s: AsrDl): String = when (s.phase) {
    AsrDl.Phase.DOWNLOADING -> tr("已下载 {0} / {1}", AsrSpec.mb(s.done), AsrSpec.mb(s.total)) + if (s.source > 0) tr("（镜像）") else ""
    AsrDl.Phase.VERIFYING -> tr("正在校验…")
    AsrDl.Phase.UNPACKING -> tr("正在解压…")
    AsrDl.Phase.READY -> tr("语音模型已就绪")
    AsrDl.Phase.FAILED -> asrErrorText(s.error)
    AsrDl.Phase.IDLE -> ""
}

/** 下载模型的小框：大小、「下载」、进度；失败可重试；下载时可以收起（后台继续）或取消。 */
@Composable
fun VoiceModelDialog(onClose: () -> Unit, onReady: () -> Unit) {
    val c = LocalContext.current
    val s = Voice.dl.value
    LaunchedEffect(s.phase) { if (s.phase == AsrDl.Phase.READY && Voice.installed(c)) onReady() }
    AlertDialog(onDismissRequest = onClose, containerColor = Color.Transparent, tonalElevation = 0.dp, shape = DialogShape, modifier = dialogGlass(),
        title = { Text(tr("下载语音模型"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink) },
        text = {
            Column {
                Text(tr("语音输入在手机上离线识别，声音不会上传。第一次用要下载中文语音模型（{0}，解压后约 {1}），之后不用联网。建议连上 Wi-Fi 再下载。",
                    AsrSpec.mb(AsrSpec.SIZE), AsrSpec.mb(AsrSpec.UNPACKED)), fontSize = 14.sp, color = C.Soft, lineHeight = 20.sp)
                if (s.busy) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(progress = { if (s.phase == AsrDl.Phase.DOWNLOADING) s.fraction else 1f }, color = C.Ink, trackColor = C.Track,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                }
                if (s.phase != AsrDl.Phase.IDLE && s.phase != AsrDl.Phase.READY)
                    Text(asrProgressText(s), fontSize = 13.sp, color = if (s.phase == AsrDl.Phase.FAILED) C.ClayDeep else C.Soft, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            if (s.busy) DialogText(tr("收起"), strong = true, onClose)
            else DialogText(if (s.phase == AsrDl.Phase.FAILED) tr("重试") else tr("下载"), strong = true) { Voice.download(c) }
        },
        dismissButton = { if (s.busy) DialogText(tr("取消下载"), strong = false) { Voice.cancelDownload() } else DialogText(tr("取消"), strong = false, onClose) })
}

/**
 * 按主按钮时的下载框：缺高精度模型（Fun-ASR-Nano，准得多、带标点）就提示下载，小模型也没有就一起下。
 * 下好之前小模型照样能用；下载在后台进行，可以收起。
 */
@Composable
fun VoiceModelsDialog(onClose: () -> Unit, onReady: () -> Unit) {
    val c = LocalContext.current
    val b = Voice.dl.value
    val h = Voice.hqDl.value
    val baseHas = remember(Voice.ver.value, b.phase) { Voice.installed(c) }
    val hqHas = remember(Voice.hqVer.value, h.phase) { Voice.hqInstalled(c) }
    // 打开时缺哪些：决定标题和说明（下着下着装好了也不变）
    val needBase = remember { !Voice.installed(c) }
    val needHq = remember { !Voice.hqInstalled(c) }
    LaunchedEffect(baseHas, hqHas) { if (baseHas && hqHas) onReady() }
    val busy = b.busy || h.busy
    val failed = (needBase && !baseHas && b.phase == AsrDl.Phase.FAILED) || (needHq && !hqHas && h.phase == AsrDl.Phase.FAILED)
    AlertDialog(onDismissRequest = onClose, containerColor = Color.Transparent, tonalElevation = 0.dp, shape = DialogShape, modifier = dialogGlass(),
        title = { Text(if (needBase) tr("下载语音模型") else tr("下载高精度识别模型"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink) },
        text = {
            Column {
                Text(if (needBase) tr("语音输入在手机上离线识别，声音不会上传。要先下载中文语音模型（{0}）；同时下载高精度识别模型 Fun-ASR-Nano（{1}）后，说完会把整段重认一遍，准得多，还带标点。高精度模型下好之前先用普通识别。模型很大，请连上 Wi-Fi 再下载。",
                        AsrSpec.mb(AsrSpec.SIZE), AsrSpec.mb(NanoSpec.SIZE))
                    else tr("下载高精度识别模型 Fun-ASR-Nano（{0}）后，说完会把整段重认一遍，准得多，还带标点。下好之前先用普通识别；中途断了下次会接着下。模型很大，请连上 Wi-Fi 再下载。", AsrSpec.mb(NanoSpec.SIZE)),
                    fontSize = 14.sp, color = C.Soft, lineHeight = 20.sp)
                if (needBase && !baseHas && b.phase != AsrDl.Phase.IDLE) DlLine(tr("语音模型："), b, asrProgressText(b))
                if (needHq && !hqHas && h.phase != AsrDl.Phase.IDLE) DlLine(tr("高精度模型："), h, if (h.phase == AsrDl.Phase.FAILED) asrErrorText(h.error) else hqProgressText(h))
                if (needBase && baseHas && !hqHas && h.busy)
                    Text(tr("普通识别已经能用了，高精度模型还在后台下载，可以先收起"), fontSize = 13.sp, color = C.Soft, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            if (busy) DialogText(tr("收起"), strong = true, onClose)
            else DialogText(if (failed) tr("重试") else tr("下载"), strong = true) {
                if (!Voice.installed(c)) Voice.download(c)
                if (!Voice.hqInstalled(c)) Voice.downloadHq(c)
            }
        },
        dismissButton = {
            if (busy) DialogText(tr("取消下载"), strong = false) { Voice.cancelDownload(); Voice.cancelHqDownload() }
            else DialogText(tr("取消"), strong = false, onClose)
        })
}

/** 下载框里一个模型的进度：进度条 + 一行字。 */
@Composable
private fun DlLine(label: String, s: AsrDl, text: String) {
    Spacer(Modifier.height(12.dp))
    if (s.busy) LinearProgressIndicator(progress = { if (s.phase == AsrDl.Phase.DOWNLOADING) s.fraction else 1f }, color = C.Ink, trackColor = C.Track,
        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
    Text(label + text, fontSize = 13.sp, color = if (s.phase == AsrDl.Phase.FAILED) C.ClayDeep else C.Soft, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp))
}

@Composable
fun VoiceAskDialog(title: String, body: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(onDismissRequest = onNo, containerColor = Color.Transparent, tonalElevation = 0.dp, shape = DialogShape, modifier = dialogGlass(),
        title = { Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink) },
        text = { Text(body, fontSize = 14.sp, color = C.Soft, lineHeight = 20.sp) },
        confirmButton = { DialogText(yes, strong = true, onYes) },
        dismissButton = { DialogText(tr("取消"), strong = false, onNo) })
}

@Composable
private fun DialogText(t: String, strong: Boolean, onClick: () -> Unit) {
    Text(t, fontSize = 15.sp, color = if (strong) C.ClayDeep else C.Soft, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onClick() }.padding(horizontal = 12.dp, vertical = 8.dp))
}

/** 「AI 设置」里的一块：语音模型的状态、下载、删除。 */
@Composable
fun VoiceSettings() {
    val c = LocalContext.current
    val s = Voice.dl.value
    val has = remember(Voice.ver.value, s.phase) { Voice.installed(c) }
    val bytes = remember(Voice.ver.value, has) { if (has) Voice.installer(c).bytes() else 0L }
    var confirm by remember { mutableStateOf(false) }
    SectionTitle(tr("语音输入"), tr("AI 助手正中间的主按钮：轻点说话、再点结束；也可以按住说、松开结束、上滑取消。"))
    Text(tr("离线识别（在手机上识别，不联网、不上传）"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = C.Ink, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
    val status = when {
        !Voice.engineOk -> tr("这台手机用不了离线语音输入")
        has -> tr("语音模型已下载（{0}）", AsrSpec.mb(bytes))
        s.busy || s.phase == AsrDl.Phase.FAILED -> asrProgressText(s)
        else -> tr("语音模型还没下载（{0}）", AsrSpec.mb(AsrSpec.SIZE))
    }
    Text(status, fontSize = 13.sp, color = if (s.phase == AsrDl.Phase.FAILED && !has) C.ClayDeep else C.Soft, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
    if (s.busy) LinearProgressIndicator(progress = { if (s.phase == AsrDl.Phase.DOWNLOADING) s.fraction else 1f }, color = C.Ink, trackColor = C.Track,
        modifier = Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
    Spacer(Modifier.height(10.dp))
    if (Voice.engineOk) when {
        has -> GhostButton(tr("删除语音模型"), Modifier.fillMaxWidth()) { confirm = true }
        s.busy -> GhostButton(tr("取消下载"), Modifier.fillMaxWidth()) { Voice.cancelDownload() }
        else -> GhostButton(tr("下载语音模型（{0}）", AsrSpec.mb(AsrSpec.SIZE)), Modifier.fillMaxWidth()) { Voice.download(c) }
    }
    if (confirm) ConfirmDialog(tr("删除语音模型？"), tr("删掉后语音输入要重新下载模型（{0}）才能用。", AsrSpec.mb(AsrSpec.SIZE)), tr("删除"),
        onYes = { confirm = false; Voice.delete(c) }, onNo = { confirm = false })
    if (Voice.engineOk) HqVoiceSettings()
}

/**
 * 「高精度识别」：边说边用小模型出字，说完再用 Fun-ASR-Nano 把整段重新认一遍（更准、带标点）。
 * 打开时没有模型就下载（约 1 GB，逐个文件校验 sha256、断点续传）；关掉就回到原来的单遍识别（模型留着，可以删）。
 */
@Composable
private fun HqVoiceSettings() {
    val c = LocalContext.current
    val s = Voice.hqDl.value
    val v = Voice.hqVer.value
    val on = remember(v) { Voice.hqOn(c) }
    val has = remember(v, s.phase) { Voice.hqInstalled(c) }
    val bytes = remember(v, has) { if (has) Voice.hqInstaller(c).bytes() else 0L }
    var confirm by remember { mutableStateOf(false) }
    Spacer(Modifier.height(14.dp))
    Toggle(tr("高精度识别"), tr("说完再用 Fun-ASR-Nano 大模型把整段重认一遍，中文准得多，还带标点；你课表里的课名会优先认出来。要另外下载约 {0} 的模型，只在手机上运行；精修超过 20 秒就先用普通识别的结果。默认打开。", AsrSpec.mb(NanoSpec.SIZE)), on) { Voice.setHq(c, it) }
    val status = when {
        has -> tr("高精度模型已下载（{0}）", AsrSpec.mb(bytes))
        s.busy -> hqProgressText(s)
        s.phase == AsrDl.Phase.FAILED -> if (s.error == AsrDl.Err.SPACE) tr("手机存储空间不够，至少要留出 {0}", AsrSpec.mb(NanoSpec.SIZE + 16_000_000)) else asrErrorText(s.error)
        on -> tr("高精度模型还没下载（{0}），下载好之前先用普通识别", AsrSpec.mb(NanoSpec.SIZE))
        else -> null
    }
    if (status != null) Text(status, fontSize = 13.sp, color = if (s.phase == AsrDl.Phase.FAILED && !has) C.ClayDeep else C.Soft, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
    if (s.busy) LinearProgressIndicator(progress = { if (s.phase == AsrDl.Phase.DOWNLOADING) s.fraction else 1f }, color = C.Ink, trackColor = C.Track,
        modifier = Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
    Spacer(Modifier.height(10.dp))
    when {
        s.busy -> GhostButton(tr("取消下载"), Modifier.fillMaxWidth()) { Voice.cancelHqDownload() }
        has -> GhostButton(tr("删除高精度模型"), Modifier.fillMaxWidth()) { confirm = true }
        on -> GhostButton(tr("下载高精度模型（{0}）", AsrSpec.mb(NanoSpec.SIZE)), Modifier.fillMaxWidth()) { Voice.downloadHq(c) }
    }
    if (confirm) ConfirmDialog(tr("删除高精度模型？"), tr("删掉后语音输入只用普通识别；要用高精度识别得重新下载（{0}）。", AsrSpec.mb(NanoSpec.SIZE)), tr("删除"),
        onYes = { confirm = false; Voice.deleteHq(c) }, onNo = { confirm = false })
}

/** 高精度模型下载进度的一行字。 */
fun hqProgressText(s: AsrDl): String = when (s.phase) {
    AsrDl.Phase.DOWNLOADING -> tr("已下载 {0} / {1}", AsrSpec.mb(s.done), AsrSpec.mb(s.total)) + if (s.source > 0) tr("（镜像）") else ""
    AsrDl.Phase.VERIFYING -> tr("正在校验…")
    AsrDl.Phase.UNPACKING -> tr("正在解压…")
    else -> ""
}

/** 麦克风小图标：话筒 + 托架 + 底座。 */
@Composable
fun MicGlyph(col: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width; val sw = w * 0.09f
        drawRoundRect(col, Offset(w * 0.36f, w * 0.1f), Size(w * 0.28f, w * 0.48f), CornerRadius(w * 0.14f), style = Stroke(sw))
        drawArc(col, 0f, 180f, false, Offset(w * 0.22f, w * 0.26f), Size(w * 0.56f, w * 0.5f), style = Stroke(sw))
        drawLine(col, Offset(w * 0.5f, w * 0.76f), Offset(w * 0.5f, w * 0.9f), sw)
        drawLine(col, Offset(w * 0.34f, w * 0.9f), Offset(w * 0.66f, w * 0.9f), sw)
    }
}
