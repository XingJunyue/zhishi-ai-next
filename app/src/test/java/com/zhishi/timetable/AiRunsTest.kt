package com.zhishi.timetable

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 每段对话的请求（AiRuns + AiAgent 的 alive）：停止马上回到空闲、还没开始的改动不执行；开新对话时旧对话在后台跑完并存进自己的记录。 */
class AiRunsTest {
    /** 第一次 chat 卡住，直到 gate 放行（或连接被「断开」）。 */
    class Gated(private val first: AiReply, private val rest: AiReply = AiReply("好了", emptyList())) : AiClient {
        val gate = CountDownLatch(1); val entered = CountDownLatch(1); var calls = 0
        override fun chat(messages: List<AiMessage>, tools: List<AiTool>): AiReply {
            calls++
            if (calls == 1) {
                // 和 UrlConnHttp 一样：停止时把正在等的请求断开
                val unhook = AiCancel.current.get()?.onCancel { gate.countDown() } ?: {}
                entered.countDown()
                try { gate.await(5, TimeUnit.SECONDS) } finally { unhook() }
                if (AiCancel.current.get()?.cancelled == true) throw java.io.IOException("aborted")
                return first
            }
            return rest
        }
        override fun vision(system: String, prompt: String, images: List<AiImage>) = ""
        override fun test() = "OK"
        override fun models() = emptyList<String>()
    }
    private val tz = TimeZone.getTimeZone("Asia/Shanghai")
    private val env = AiEnv(1_790_000_000_000L, tz, emptyList(), { "n_$it" })
    private val st = AppState(todos = listOf(Todo("t1", "背单词")), secStarts = listOf(480), secEnds = listOf(525))
    private val pin = AiReply(null, listOf(AiToolCall("a", AiTools.PIN_TODO, """{"id":"t1"}""")))
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 和 AiChat.launchRun 一样跑一轮：网络在 IO 线程、开关挂在线程上。 */
    private suspend fun turn(a: AiAgent, tok: AiCancel, text: String, applied: MutableList<AiPlan>) = withContext(Dispatchers.IO) {
        AiCancel.current.set(tok)
        try { a.send(text, st, env, "zh", { p -> if (tok.cancelled) null else { applied += p; p.after } }, { !tok.cancelled }) }
        finally { AiCancel.current.set(null) }
    }

    @Test fun stopCancelsAndReturnsIdle() = runBlocking<Unit> {
        val runs = AiRuns(scope())
        val m = Gated(pin); val a = AiAgent(m); val applied = ArrayList<AiPlan>()
        var steps: List<AiAgent.Step>? = null
        val job = runs.start("c1") { tok -> steps = turn(a, tok, "把背单词置顶", applied) }
        assertTrue(m.entered.await(5, TimeUnit.SECONDS))
        assertTrue(runs.running("c1"))
        assertTrue(runs.stop("c1"))
        // 马上空闲，可以再发
        assertFalse(runs.running("c1"))
        withTimeout(5000) { job.join() }
        // 请求被断开：不出错、不出话，模型要的改动没执行，历史里只有用户那句
        assertTrue(steps!!.isEmpty())
        assertTrue(applied.isEmpty())
        assertEquals(listOf(AiRole.USER), a.history.map { it.role })
        assertFalse(runs.stop("c1"))
        // 停了以后同一段对话接着发：正常跑完
        a.noteStopped()
        var steps2: List<AiAgent.Step>? = null
        runs.start("c1") { tok -> steps2 = turn(a, tok, "明天有什么课", applied) }.join()
        assertEquals("好了", (steps2!!.single() as AiAgent.Step.Text).text)
        assertTrue(a.history.any { it.text == AiAgent.STOPPED_NOTE })
    }

    @Test fun stopBeforeToolActionSkipsIt() {
        // 模型已经回了工具调用、还没执行就停了：改动不执行，也不往历史里写
        val tok = AiCancel()
        val m = AiAgentTest.Scripted(pin, "置顶好了")
        val applied = ArrayList<AiPlan>()
        val a = AiAgent(m)
        var calls = 0
        val steps = a.send("置顶", st, env, "zh", { p -> applied += p; p.after }, { calls++; if (calls >= 2) tok.cancel(); !tok.cancelled })
        assertTrue(applied.isEmpty()); assertTrue(steps.isEmpty())
        assertEquals(listOf(AiRole.USER), a.history.map { it.role })
    }

    @Test fun newConversationDuringThinkingIsFresh() = runBlocking<Unit> {
        val runs = AiRuns(scope())
        val old = Gated(AiReply("旧的回答", emptyList())); val a1 = AiAgent(old)
        val j1 = runs.start("old") { tok -> turn(a1, tok, "第一段", ArrayList()) }
        assertTrue(old.entered.await(5, TimeUnit.SECONDS))
        // 新对话：新的 id、新的 agent，马上能发，不等旧的
        val a2 = AiAgent(AiAgentTest.Scripted("新的回答"))
        var s2: List<AiAgent.Step>? = null
        runs.start("new") { tok -> s2 = turn(a2, tok, "第二段", ArrayList()) }.join()
        assertEquals("新的回答", (s2!!.single() as AiAgent.Step.Text).text)
        assertEquals(listOf("第二段", "新的回答"), a2.history.map { it.text })
        assertTrue(runs.running("old"))   // 旧的没被停
        old.gate.countDown(); j1.join()
    }

    @Test fun oldConversationCompletesAndPersistsAfterSwitching() = runBlocking<Unit> {
        val runs = AiRuns(scope())
        var store = emptyList<AiConvo>()
        val lock = Any()
        fun persist(id: String, items: List<SavedItem>, a: AiAgent) { synchronized(lock) { store = AiConvos.upsert(store, AiConvo(id, 1, System.currentTimeMillis(), AiConvos.title(items), items.toList(), a.snapshot())) } }
        val old = Gated(pin, AiReply("置顶好了", emptyList())); val a1 = AiAgent(old)
        val applied = ArrayList<AiPlan>()
        val items1 = arrayListOf(SavedItem(AiConvos.USER, "把背单词置顶"))
        persist("old", items1, a1)
        val j1 = runs.start("old") { tok ->
            val steps = turn(a1, tok, "把背单词置顶", applied)
            for (s in steps) when (s) {
                is AiAgent.Step.Text -> items1 += SavedItem(AiConvos.BOT, s.text)
                is AiAgent.Step.Applied -> items1 += SavedItem(AiConvos.CARD, card = SavedCard(s.edits.map { it.change }, s.failed, AiConvos.APPLIED))
                else -> {}
            }
            persist("old", items1, a1)
        }
        assertTrue(old.entered.await(5, TimeUnit.SECONDS))
        // 切到新对话（旧的不停）
        val a2 = AiAgent(AiAgentTest.Scripted("嗯"))
        runs.start("new") { tok -> turn(a2, tok, "你好", ArrayList()); persist("new", listOf(SavedItem(AiConvos.USER, "你好"), SavedItem(AiConvos.BOT, "嗯")), a2) }.join()
        old.gate.countDown()
        withTimeout(5000) { j1.join() }
        assertFalse(runs.running("old"))
        // 旧对话在后台把改动做完、回完话，存进了它自己的记录
        assertEquals(1, applied.size)
        val saved = AiConvos.parseList(AiConvos.listJson(store)).first { it.id == "old" }
        assertEquals(listOf(AiConvos.USER, AiConvos.BOT, AiConvos.CARD), saved.items.map { it.kind })
        assertEquals("置顶好了", saved.items[1].text)
        assertTrue(saved.history.any { it.role == AiRole.TOOL && it.text!!.startsWith("applied") })
        assertEquals(listOf("你好", "嗯"), store.first { it.id == "new" }.items.map { it.text })
    }

    @Test fun cancelRunsHooksOnceAndLateHooksImmediately() {
        val t = AiCancel(); var n = 0
        val un = t.onCancel { n++ }
        t.onCancel { n += 10 }.invoke()   // 取消登记了的不跑
        t.cancel(); t.cancel()
        assertEquals(1, n); un()
        t.onCancel { n++ }
        assertEquals(2, n)
    }
}
