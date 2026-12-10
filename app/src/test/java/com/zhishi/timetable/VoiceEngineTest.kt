package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test
import com.zhishi.timetable.VoiceFlow.Engine as E
import com.zhishi.timetable.VoiceFlow.Press as P
import com.zhishi.timetable.VoiceFlow.SysErr as S

/** 语音输入选哪个识别：有系统识别就用系统的（不认厂商），没有才用离线模型；系统识别的报错处理。 */
class VoiceEngineTest {
    @Test fun prefersSystemRecognizer() {
        assertEquals(E.SYSTEM, VoiceFlow.engine(preferSystem = true, systemAvailable = true, systemBroken = false, offlineOk = true))
        assertEquals(E.SYSTEM, VoiceFlow.engine(true, true, false, offlineOk = false))
        // 没有系统识别服务（比如没装任何识别服务的手机）→ 离线
        assertEquals(E.OFFLINE, VoiceFlow.engine(true, systemAvailable = false, systemBroken = false, offlineOk = true))
        // 这次运行里系统识别报过用不了 → 离线
        assertEquals(E.OFFLINE, VoiceFlow.engine(true, true, systemBroken = true, offlineOk = true))
        // 用户关掉了「优先用系统识别」→ 离线；离线也用不了时还是用系统的
        assertEquals(E.OFFLINE, VoiceFlow.engine(preferSystem = false, systemAvailable = true, systemBroken = false, offlineOk = true))
        assertEquals(E.SYSTEM, VoiceFlow.engine(false, true, false, offlineOk = false))
        assertEquals(E.NONE, VoiceFlow.engine(true, false, false, false))
        assertEquals(E.NONE, VoiceFlow.engine(true, true, true, false))
    }

    @Test fun systemPressNeedsNoModel() {
        // 系统识别：不用下载模型、离线引擎不可用也没关系，只看麦克风权限
        assertEquals(P.START, VoiceFlow.press(false, false, false, MicPerm.GRANTED, false, system = true))
        assertEquals(P.EXPLAIN_PERMISSION, VoiceFlow.press(true, false, false, MicPerm.ASK, false, system = true))
        assertEquals(P.PERMISSION_BLOCKED, VoiceFlow.press(true, false, false, MicPerm.BLOCKED, false, system = true))
        assertEquals(P.BUSY, VoiceFlow.press(true, true, false, MicPerm.GRANTED, true, system = true))
        // 离线（原来的行为不变）
        assertEquals(P.NEED_MODEL, VoiceFlow.press(true, false, false, MicPerm.GRANTED, false))
        assertEquals(P.UNSUPPORTED, VoiceFlow.press(false, true, false, MicPerm.GRANTED, false))
    }

    @Test fun systemErrors() {
        assertEquals(S.QUIET, VoiceFlow.sysErr(6)); assertEquals(S.QUIET, VoiceFlow.sysErr(7))
        assertEquals(S.PERMISSION, VoiceFlow.sysErr(9))
        for (e in listOf(1, 2, 4, 10, 11)) assertEquals(S.NETWORK, VoiceFlow.sysErr(e))
        assertEquals(S.RETRY, VoiceFlow.sysErr(5)); assertEquals(S.RETRY, VoiceFlow.sysErr(8))
        for (e in listOf(3, 12, 13, 14, 15, 99)) assertEquals(S.BROKEN, VoiceFlow.sysErr(e))
    }

    @Test fun keepsListeningUntilUserStops() {
        assertTrue(VoiceFlow.sysContinue(stopRequested = false, cancelled = false, recording = true, elapsedMs = 5_000, maxMs = 60_000))
        assertFalse(VoiceFlow.sysContinue(true, false, true, 5_000, 60_000))
        assertFalse(VoiceFlow.sysContinue(false, true, true, 5_000, 60_000))
        assertFalse(VoiceFlow.sysContinue(false, false, false, 5_000, 60_000))
        assertFalse(VoiceFlow.sysContinue(false, false, true, 60_000, 60_000))
        // 几句拼起来：中文不加空格
        assertEquals("周四的物理挪到周五顺便提醒我", VoiceFlow.spoken(listOf("周四的物理挪到周五"), "顺便提醒我"))
    }

    @Test fun languageFollowsApp() {
        assertEquals("zh-CN", VoiceFlow.sysLang("zh"))
        assertEquals("en-US", VoiceFlow.sysLang("en"))
        assertEquals("zh-CN", VoiceFlow.sysLang("xx"))
    }

    private val google = "com.google.android.googlequicksearchbox/com.google.android.voicesearch.serviceapi.GoogleRecognitionService"
    private val gtts = "com.google.android.tts/com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService"
    private val mi = "com.xiaomi.mibrain.speech/com.xiaomi.mibrain.speech.asr.AsrService"
    private val miui = "com.miui.voiceassist/com.xiaomi.voiceassistant.VoiceService"
    private val hw = "com.huawei.hiai/com.huawei.hiai.asr.AsrService"

    @Test fun serviceOrderPutsVendorBeforeGoogle() {
        // 小米 15 国内：默认是谷歌的（连不上服务器）→ 厂商的排前面，谷歌的最后
        assertEquals(listOf(mi, miui, google), VoiceFlow.sysOrder(listOf(google, mi, miui), google, null))
        // 默认是厂商的：它第一，然后别的非谷歌，再谷歌
        assertEquals(listOf(miui, mi, google), VoiceFlow.sysOrder(listOf(google, mi, miui), miui, null))
        // 只有谷歌的：默认的谷歌服务在前
        assertEquals(listOf(gtts, google), VoiceFlow.sysOrder(listOf(google, gtts), gtts, null))
        // 读不到默认（null / 不在列表里）：非谷歌在前，同类保持原顺序
        assertEquals(listOf(hw, mi, google, gtts), VoiceFlow.sysOrder(listOf(google, hw, gtts, mi), null, null))
        assertEquals(listOf(mi, google), VoiceFlow.sysOrder(listOf(google, mi), "com.gone/.Svc", null))
        // 这次运行里用成功过的排第一（哪怕是谷歌的，比如开了代理）
        assertEquals(listOf(google, mi, miui), VoiceFlow.sysOrder(listOf(google, mi, miui), google, google))
        assertEquals(listOf(miui, mi, google), VoiceFlow.sysOrder(listOf(google, mi, miui), google, miui))
        // 去重、丢掉不像「包名/类名」的
        assertEquals(listOf(mi, google), VoiceFlow.sysOrder(listOf(google, mi, mi, "garbage", " "), null, null))
        assertEquals(emptyList<String>(), VoiceFlow.sysOrder(emptyList(), google, google))
        assertTrue(VoiceFlow.isGoogleAsr("com.google.android.tts"))
        assertTrue(VoiceFlow.isGoogleAsr("com.android.googlequicksearchbox"))
        assertFalse(VoiceFlow.isGoogleAsr("com.xiaomi.mibrain.speech"))
        assertFalse(VoiceFlow.isGoogleAsr("com.iflytek.speechcloud"))
    }

    @Test fun failoverOnlyBeforeAnyText() {
        // 真机 bug：谷歌服务一上来就报 CLIENT(5) / SERVER(4) / NETWORK(2) / BUSY(8)、一个字没出 → 换下一个服务
        for (e in listOf(1, 2, 3, 4, 5, 8, 10, 11, 12, 13, VoiceFlow.NO_RESPONSE))
            assertTrue("$e", VoiceFlow.sysFailover(e, gotText = false, speechBegan = false, readyMs = null, stopRequested = false))
        // 已经出过字：不换，按原来的办法收尾
        for (e in listOf(2, 5, 6, 7, 13)) assertFalse("$e", VoiceFlow.sysFailover(e, gotText = true, speechBegan = true, readyMs = 4000, stopRequested = false))
        // 没有麦克风权限：换了也一样
        assertFalse(VoiceFlow.sysFailover(9, false, false, null, false))
        // 应用自己有麦克风权限：是识别服务没权限，换下一个
        assertTrue(VoiceFlow.sysFailover(9, false, false, null, false, appHasMic = true))
        // 用户已经点了结束：不再换
        assertFalse(VoiceFlow.sysFailover(5, false, false, null, stopRequested = true))
        // 「没听到」：一直没 ready / 刚 ready 就报 → 服务没在听，换；听了一阵、或者已经听到说话声 → 用户真没说 / 没认出，不换
        assertTrue(VoiceFlow.sysFailover(7, false, speechBegan = false, readyMs = null, stopRequested = false))
        assertTrue(VoiceFlow.sysFailover(6, false, speechBegan = false, readyMs = 500, stopRequested = false))
        assertFalse(VoiceFlow.sysFailover(6, false, speechBegan = false, readyMs = 5000, stopRequested = false))
        assertFalse(VoiceFlow.sysFailover(7, false, speechBegan = true, readyMs = 800, stopRequested = false))
    }

    @Test fun allServicesFailFallsBackOffline() {
        assertEquals(VoiceFlow.Exhausted.OFFLINE, VoiceFlow.sysExhausted(offlineOk = true, modelReady = true))
        assertEquals(VoiceFlow.Exhausted.NEED_MODEL, VoiceFlow.sysExhausted(offlineOk = true, modelReady = false))
        assertEquals(VoiceFlow.Exhausted.NONE, VoiceFlow.sysExhausted(offlineOk = false, modelReady = true))
        // 标成 broken 以后，这次运行里就用离线的
        assertEquals(E.OFFLINE, VoiceFlow.engine(preferSystem = true, systemAvailable = true, systemBroken = true, offlineOk = true))
    }
}
