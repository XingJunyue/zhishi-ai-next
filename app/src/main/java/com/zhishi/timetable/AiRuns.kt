package com.zhishi.timetable

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * AI 助手每段对话的请求（纯 Kotlin，单测 AiRunsTest）：
 *  - 请求跑在进程级的 scope 里，按对话 id 记着，不跟着面板 / 当前显示的对话走：开了新对话，旧对话照样想完、改完、存进它自己的记录；
 *  - 停止 = AiCancel.cancel：马上把这段对话标成空闲，正在等的网络请求断开（UrlConnHttp 登记了连接），还没开始的工具改动不再执行；
 *    已经写进去的改动照样出卡片、能撤销。
 */

/** 一次请求的「停止」开关。cancel 之后：onCancel 登记的动作（断开网络连接）马上执行，之后登记的也立刻执行。 */
class AiCancel {
    @Volatile var cancelled = false
        private set
    private val hooks = ArrayList<() -> Unit>()

    fun cancel() {
        val hs = synchronized(this) { if (cancelled) return; cancelled = true; hooks.toList().also { hooks.clear() } }
        hs.forEach { try { it() } catch (e: Throwable) {} }
    }

    /** 登记一个停止时要做的动作，返回「取消登记」。已经停了就立刻执行。 */
    fun onCancel(f: () -> Unit): () -> Unit {
        val now = synchronized(this) { if (cancelled) true else { hooks += f; false } }
        if (now) { try { f() } catch (e: Throwable) {}; return {} }
        return { synchronized(this) { hooks.remove(f) } }
    }

    companion object {
        /** 这条线程上正在跑的请求的开关（传输层用它登记「停止时断开连接」）。 */
        val current = ThreadLocal<AiCancel?>()
    }
}

/** 每段对话最多一个正在跑的请求。scope = 进程级（界面关了也接着跑）。 */
class AiRuns(private val scope: CoroutineScope) {
    private class Run(val token: AiCancel) { var job: Job? = null }
    private val runs = HashMap<String, Run>()

    fun running(id: String): Boolean = synchronized(runs) { runs.containsKey(id) }
    fun ids(): Set<String> = synchronized(runs) { runs.keys.toSet() }

    /** 开始一个请求（这段对话之前那个先停掉）。返回协程，可以 join 等它跑完。 */
    fun start(id: String, work: suspend (AiCancel) -> Unit): Job {
        stop(id)
        val r = Run(AiCancel())
        synchronized(runs) { runs[id] = r }
        val j = scope.launch { try { work(r.token) } finally { synchronized(runs) { if (runs[id] === r) runs.remove(id) } } }
        r.job = j
        return j
    }

    /** 停掉这段对话正在跑的请求；没有在跑返回 false。协程本身不取消：它看到 cancelled 后自己收尾（已经写进去的改动照样出卡片）。 */
    fun stop(id: String): Boolean {
        val r = synchronized(runs) { runs.remove(id) } ?: return false
        r.token.cancel()
        return true
    }

    fun stopAll() { ids().forEach { stop(it) } }
}
