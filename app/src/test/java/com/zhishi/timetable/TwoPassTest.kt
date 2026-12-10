package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import com.zhishi.timetable.VoiceFlow.Offer as O

/** 高精度识别（第二遍 SenseVoice）的下载规格和取舍。 */
class TwoPassTest {
    @Test fun spec() {
        assertEquals(64, SenseVoiceSpec.SHA256.length)
        assertTrue(SenseVoiceSpec.SIZE in 150_000_000L..180_000_000L)
        assertEquals(listOf("model.int8.onnx", "tokens.txt"), SenseVoiceSpec.FILES)
        val u = SenseVoiceSpec.urls()
        assertEquals(SenseVoiceSpec.PRIMARY, u.first())
        assertTrue(u.all { it.endsWith(SenseVoiceSpec.FILE) })
        assertTrue(u.drop(1).all { it.contains("://") && it.endsWith(SenseVoiceSpec.PRIMARY) })
        assertNotEquals(AsrSpec.SHA256, SenseVoiceSpec.SHA256)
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

    /** 准确优先：SenseVoice 认出字就整段替换小模型的字（哪怕小模型更长）；只有出错 / 空才留小模型的。 */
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

    /** 改用离线识别时提示下哪些模型。 */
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

    /** 同一套下载器：长度不对的地址直接跳过，全都不对就失败（不会下半截就当装好）。 */
    @Test fun installerRejectsWrongSize() {
        val root = File(System.getProperty("java.io.tmpdir"), "sv-test-" + System.nanoTime())
        val inst = AsrInstaller(root, { throw IOException("offline") }, SenseVoiceSpec.SHA256, SenseVoiceSpec.SIZE, SenseVoiceSpec.UNPACKED, SenseVoiceSpec.FILES,
            freeSpace = { Long.MAX_VALUE })
        assertFalse(inst.installed())
        val r = inst.run(SenseVoiceSpec.urls())
        assertEquals(AsrDl.Phase.FAILED, r.phase)
        assertEquals(AsrDl.Err.NETWORK, r.error)
        root.deleteRecursively()
    }
}
