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
}
