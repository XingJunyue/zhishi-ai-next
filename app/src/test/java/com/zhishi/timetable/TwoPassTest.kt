package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.ByteArrayInputStream
import com.zhishi.timetable.VoiceFlow.Offer as O

/** 高精度识别（第二遍 Fun-ASR-Nano）的下载规格、取舍和多文件下载器。 */
class TwoPassTest {
    @Test fun spec() {
        assertEquals(6, NanoSpec.FILES.size)
        assertTrue(NanoSpec.FILES.all { it.sha256.length == 64 && it.size > 0 })
        assertEquals(1_010_070_962L, NanoSpec.SIZE)
        val paths = NanoSpec.FILES.map { it.path }
        for (p in listOf(NanoSpec.ENCODER, NanoSpec.LLM, NanoSpec.EMBEDDING, "${NanoSpec.TOKENIZER}/vocab.json", "${NanoSpec.TOKENIZER}/merges.txt")) assertTrue(p, p in paths)
        assertFalse(paths.any { it.contains("test_wavs") })
        assertEquals("Qwen3-0.6B.vocab.json", NanoSpec.FILES.first { it.path == "Qwen3-0.6B/vocab.json" }.asset)
        val f = NanoSpec.FILES.first()
        val u = NanoSpec.urls(f)
        assertEquals(NanoSpec.BASE + f.asset, u.first())
        assertTrue(u.first().startsWith("https://github.com/XingJunyue/zhishi-ai-next/releases/download/asr-funasr-nano/"))
        assertTrue(u.drop(1).isNotEmpty() && u.drop(1).all { it.endsWith(u.first()) && it != u.first() })
        assertEquals(20_000L, NanoSpec.TIMEOUT_MS)
    }

    @Test fun hotwordsFromCourseNames() {
        assertEquals("高等数学,线性代数,Machine Learning", NanoSpec.hotwords(listOf("高等数学", " 线性代数 ", "高等数学", "Machine\tLearning", "", "这是一门名字特别特别特别特别长的课程")))
        assertEquals("大学物理 A", NanoSpec.hotwords(listOf("大学物理,A")))
        assertEquals(NanoSpec.MAX_HOTWORDS, NanoSpec.hotwords((1..100).map { "课$it" }).split(",").size)
        assertEquals("", NanoSpec.hotwords(emptyList()))
    }

    @Test fun whenToRunTheSecondPass() {
        assertTrue(TwoPass.use(true, true, 16000))
        assertFalse(TwoPass.use(false, true, 16000))
        assertFalse(TwoPass.use(true, false, 16000))
        assertFalse(TwoPass.use(true, true, 100))
        assertEquals("今天下午三点开会。", TwoPass.pick("今天下午三点开会", " 今天下午三点开会。 "))
        assertEquals("流式", TwoPass.pick("流式", ""))
        assertEquals("流式", TwoPass.pick("流式", null))
    }

    /** 准确优先：Fun-ASR-Nano 认出字就整段替换小模型的字（哪怕小模型更长）；只有出错 / 空才留小模型的。 */
    @Test fun senseVoiceReplacesStreamingText() {
        assertEquals("明天交线代作业。", TwoPass.pick("明天交线代作业还有那个", "明天交线代作业。"))
        assertEquals("流式", TwoPass.pick("流式", "   "))
    }

    /** 高精度识别默认开：没动过开关 = 开；用户自己关了 / 开了都按用户的。 */
    @Test fun hqDefaultsOn() {
        assertTrue(TwoPass.hqOn(null))
        assertFalse(TwoPass.hqOn(false))
        assertTrue(TwoPass.hqOn(true))
    }

    /** 按主按钮时提示下哪些模型。 */
    @Test fun offlineOffer() {
        assertEquals(O.BOTH, VoiceFlow.offlineOffer(offlineOk = true, baseReady = false, hqOn = true, hqReady = false))
        assertEquals(O.BASE, VoiceFlow.offlineOffer(offlineOk = true, baseReady = false, hqOn = false, hqReady = false))
        assertEquals(O.BASE, VoiceFlow.offlineOffer(offlineOk = true, baseReady = false, hqOn = true, hqReady = true))
        assertEquals(O.HQ, VoiceFlow.offlineOffer(offlineOk = true, baseReady = true, hqOn = true, hqReady = false))
        assertEquals(O.NONE, VoiceFlow.offlineOffer(offlineOk = true, baseReady = true, hqOn = false, hqReady = false))
        assertEquals(O.NONE, VoiceFlow.offlineOffer(offlineOk = true, baseReady = true, hqOn = true, hqReady = true))
        assertEquals(O.NONE, VoiceFlow.offlineOffer(offlineOk = false, baseReady = false, hqOn = true, hqReady = false))
        assertEquals("models", VoiceFlow.offerDialog(O.BOTH))
        assertEquals("models", VoiceFlow.offerDialog(O.HQ))
        assertEquals("model", VoiceFlow.offerDialog(O.BASE))
        assertNull(VoiceFlow.offerDialog(O.NONE))
    }

    // ---- 多文件下载器（假的两文件模型） ----
    private val a = ByteArray(300_000) { (it * 7).toByte() }
    private val b = "hello tokenizer".toByteArray()
    private fun sha(x: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(x).joinToString("") { "%02x".format(it) }
    private val files = listOf(NanoSpec.F("m.onnx", a.size.toLong(), sha(a)), NanoSpec.F("tok/vocab.json", b.size.toLong(), sha(b)))
    private fun tmp() = File(System.getProperty("java.io.tmpdir"), "nano-test-" + System.nanoTime())
    private fun urls(f: NanoSpec.F) = listOf("https://main/${f.asset}", "https://mirror/${f.asset}")
    /** 按 url 取内容；from > 0 时给 206（start = from）。cut = 第一次只给前 cut 个字节就断开。 */
    private class Srv(val data: Map<String, ByteArray>, var cut: Int = -1, val range: Boolean = true) : RangeFetch {
        val asked = ArrayList<String>()
        override fun open(url: String, from: Long): AsrBody {
            asked += "$url@$from"
            val d = data[url] ?: throw IOException("down $url")
            val start = if (range) from.toInt() else 0
            val rest = d.copyOfRange(start, d.size)
            val stream = if (cut > 0) { val c = cut; cut = -1; object : java.io.InputStream() {
                var i = 0
                override fun read(): Int = if (i >= c) throw IOException("reset") else rest[i++].toInt() and 255
            } } else ByteArrayInputStream(rest)
            return AsrBody(rest.size.toLong(), stream, start.toLong())
        }
    }

    @Test fun downloadsAllFilesAndMarksInstalled() {
        val root = tmp()
        val srv = Srv(mapOf("https://mirror/m.onnx" to a, "https://main/tok.vocab.json" to b))
        val inst = FileSetInstaller(root, srv, files, "v1", ::urls, freeSpace = { Long.MAX_VALUE })
        val r = inst.run()
        assertEquals(AsrDl.Phase.READY, r.phase)
        assertTrue(inst.installed())
        assertArrayEquals(b, File(inst.modelDir, "tok/vocab.json").readBytes())
        assertEquals(listOf("https://main/m.onnx@0", "https://mirror/m.onnx@0", "https://main/tok.vocab.json@0"), srv.asked)
        // 换了模型版本：标记不认
        assertFalse(FileSetInstaller(root, srv, files, "v2", ::urls, freeSpace = { Long.MAX_VALUE }).installed())
        root.deleteRecursively()
    }

    @Test fun resumesAfterDisconnect() {
        val root = tmp()
        val srv = Srv(mapOf("https://main/m.onnx" to a, "https://main/tok.vocab.json" to b), cut = 100_000)
        val inst = FileSetInstaller(root, srv, files, "v1", { f -> listOf("https://main/${f.asset}") }, freeSpace = { Long.MAX_VALUE })
        val r1 = inst.run()
        assertEquals(AsrDl.Phase.FAILED, r1.phase)
        assertEquals(AsrDl.Err.NETWORK, r1.error)
        assertFalse(inst.installed())
        val r2 = inst.run()
        assertEquals(AsrDl.Phase.READY, r2.phase)
        assertTrue(srv.asked.contains("https://main/m.onnx@100000"))
        assertArrayEquals(a, File(inst.modelDir, "m.onnx").readBytes())
        root.deleteRecursively()
    }

    @Test fun serverWithoutRangeRestartsFromZero() {
        val root = tmp()
        val srv = Srv(mapOf("https://main/m.onnx" to a, "https://main/tok.vocab.json" to b), cut = 50_000, range = false)
        val inst = FileSetInstaller(root, srv, files, "v1", { f -> listOf("https://main/${f.asset}") }, freeSpace = { Long.MAX_VALUE })
        inst.run()
        assertEquals(AsrDl.Phase.READY, inst.run().phase)
        assertArrayEquals(a, File(inst.modelDir, "m.onnx").readBytes())
        root.deleteRecursively()
    }

    @Test fun badChecksumTriesNextAndFails() {
        val root = tmp()
        val bad = a.copyOf().also { it[5] = 99 }
        val srv = Srv(mapOf("https://main/m.onnx" to bad, "https://mirror/m.onnx" to bad))
        val inst = FileSetInstaller(root, srv, files, "v1", ::urls, freeSpace = { Long.MAX_VALUE })
        val r = inst.run()
        assertEquals(AsrDl.Err.CHECKSUM, r.error)
        assertFalse(File(inst.modelDir, "m.onnx").exists())
        assertFalse(File(inst.modelDir, "m.onnx.part").exists())
        root.deleteRecursively()
    }

    @Test fun notEnoughSpaceAndCancel() {
        val root = tmp()
        val srv = Srv(mapOf("https://main/m.onnx" to a, "https://main/tok.vocab.json" to b))
        assertEquals(AsrDl.Err.SPACE, FileSetInstaller(root, srv, files, "v1", ::urls, freeSpace = { 1000L }).run().error)
        assertEquals(AsrDl.Err.CANCELLED, FileSetInstaller(root, srv, files, "v1", ::urls, freeSpace = { Long.MAX_VALUE }).run(cancelled = { true }).error)
        root.deleteRecursively()
    }

    /** 真规格：地址全连不上就失败（不会当成装好）。 */
    @Test fun realSpecOfflineFails() {
        val root = tmp()
        val inst = FileSetInstaller(root, { _, _ -> throw IOException("offline") }, freeSpace = { Long.MAX_VALUE })
        assertFalse(inst.installed())
        val r = inst.run()
        assertEquals(AsrDl.Phase.FAILED, r.phase)
        assertEquals(AsrDl.Err.NETWORK, r.error)
        root.deleteRecursively()
    }
}
