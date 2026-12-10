package com.zhishi.timetable

/*
 * AI 设置的存取（纯 Kotlin，有单测）：键值存储和加密都是接口，安卓那层用 SharedPreferences + Android Keystore。
 * 这是「自带接口」专用的；以后换托管后端时连同 AiSettingsScreen 一起去掉即可。
 */

/** 最小的键值存储。 */
interface AiKv {
    fun get(k: String): String?
    fun put(k: String, v: String?)
}

/** 密钥加密。encrypt 失败返回 null（存储就退回不加密，并记 enc = false）。 */
interface AiCipher {
    fun encrypt(plain: String): String?
    fun decrypt(stored: String): String?
}

/** 一份「供应商配置」：名字 + 一整套接口设置（地址、密钥、模型、看图模型、预设）。 */
data class AiProfile(val id: String, val name: String, val s: AiSettings)

/**
 * 多个供应商配置（2026-12，next-33 起）。存在同一个 prefs `ai` 里：
 *  - `profiles` = JSON 数组 [{id, name, base, model, vision, preset}]（不含密钥）；`active` = 当前用的那份的 id。
 *  - 每份的密钥单独存：`key_enc@<id>`（Keystore AES-GCM）或 `key_plain@<id>`（密钥库不可用时的退路，base64）。
 *  - 老版本的单份设置（`base` / `model` / `vision` / `preset` / `key_enc` / `key_plain`）第一次读时迁移成第一份配置
 *    （密钥原样搬过去，不用解密，所以密钥库暂时打不开也不丢）；之后这几个老键一直镜像「当前」那份，降级回老版本也照样能用。
 *  - 密钥只在这里加解密，不打日志。
 */
class AiSettingsStore(private val kv: AiKv, private val cipher: AiCipher) {
    companion object {
        const val K_BASE = "base"; const val K_MODEL = "model"; const val K_VISION = "vision"; const val K_PRESET = "preset"
        const val K_KEY = "key_enc"; const val K_PLAIN = "key_plain"
        const val K_PROFILES = "profiles"; const val K_ACTIVE = "active"
        fun keyEnc(id: String) = "$K_KEY@$id"
        fun keyPlain(id: String) = "$K_PLAIN@$id"
        private val LEGACY = listOf(K_BASE, K_MODEL, K_VISION, K_PRESET, K_KEY, K_PLAIN)
        /** 没起名字时的默认名：预设名（不是自定义时）→ 接口地址的域名 → 模型名。 */
        fun defaultName(s: AiSettings): String {
            val host = try { java.net.URI(s.base.trim().let { if (it.contains("://")) it else "https://$it" }).host } catch (x: Exception) { null }
            return host?.takeIf { it.isNotBlank() && s.base.isNotBlank() } ?: s.model.trim().ifBlank { "AI" }
        }
    }

    private class Meta(val id: String, val name: String, val base: String, val model: String, val vision: String, val preset: String)

    private fun readMeta(): List<Meta>? {
        val raw = kv.get(K_PROFILES) ?: return null
        return try {
            val a = org.json.JSONArray(raw)
            (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
                Meta(o.getString("id"), o.optString("name"), o.optString("base"), o.optString("model"), o.optString("vision"), o.optString("preset", AiPresets.CUSTOM)) } }
        } catch (x: Exception) { null }
    }
    private fun writeMeta(list: List<Meta>) {
        val a = org.json.JSONArray()
        for (m in list) a.put(org.json.JSONObject().put("id", m.id).put("name", m.name).put("base", m.base).put("model", m.model).put("vision", m.vision).put("preset", m.preset))
        kv.put(K_PROFILES, a.toString())
    }

    /** 老的单份设置 → 第一份配置。只在还没有（或读不出）`profiles` 时做一次；没有老设置就什么都不写。 */
    private fun meta(): List<Meta> {
        readMeta()?.let { return it }
        val has = listOf(K_BASE, K_MODEL, K_VISION, K_KEY, K_PLAIN).any { !kv.get(it).isNullOrBlank() }
        if (!has) { if (kv.get(K_PROFILES) != null) { writeMeta(emptyList()); kv.put(K_ACTIVE, null) }; return emptyList() }
        val id = "p1"
        val base = kv.get(K_BASE).orEmpty(); val model = kv.get(K_MODEL).orEmpty(); val preset = kv.get(K_PRESET) ?: AiPresets.CUSTOM
        val m = Meta(id, defaultName(AiSettings(base, "", model, "", preset)), base, model, kv.get(K_VISION).orEmpty(), preset)
        // 密钥原样搬（不解密）：加密的还是加密的
        kv.put(keyEnc(id), kv.get(K_KEY)); kv.put(keyPlain(id), kv.get(K_PLAIN))
        writeMeta(listOf(m)); kv.put(K_ACTIVE, id)
        return listOf(m)
    }

    private fun keyOf(id: String): String =
        kv.get(keyEnc(id))?.let { cipher.decrypt(it) } ?: kv.get(keyPlain(id))?.let { try { String(java.util.Base64.getDecoder().decode(it)) } catch (x: Exception) { null } } ?: ""
    private fun profileOf(m: Meta) = AiProfile(m.id, m.name, AiSettings(m.base, keyOf(m.id), m.model, m.vision, m.preset))

    /** 全部配置（按添加顺序），带解密后的密钥。 */
    fun profiles(): List<AiProfile> = meta().map { profileOf(it) }
    /** 当前用的那份的 id；没有配置 = null。 */
    fun activeId(): String? { val l = meta(); val a = kv.get(K_ACTIVE); return l.firstOrNull { it.id == a }?.id ?: l.firstOrNull()?.id }
    fun active(): AiProfile? { val l = meta(); val a = activeId() ?: return null; return l.firstOrNull { it.id == a }?.let { profileOf(it) } }

    /** 当前那份的设置（AI 助手、截图识别都用它）；没有配置 = 空设置。 */
    fun load(): AiSettings = active()?.s ?: AiSettings()

    /** 改当前那份（没有就新建一份并设为当前）。返回密钥是不是加密存的。 */
    fun save(s: AiSettings): Boolean {
        val a = active()
        return upsert(AiProfile(a?.id ?: newId(), a?.name ?: defaultName(s), s)).second
    }

    private fun newId(): String {
        val n = meta().mapNotNull { it.id.removePrefix("p").toIntOrNull() }.maxOrNull() ?: 0
        return "p${n + 1}"
    }

    /** 新加一份（不切换；如果这是唯一的一份就自动成为当前）。返回新配置和密钥是否加密。 */
    fun add(name: String, s: AiSettings): Pair<AiProfile, Boolean> = upsert(AiProfile(newId(), name, s))

    /** 按 id 新建或更新；名字空着就用默认名。返回存下来的配置和密钥是否加密。 */
    fun upsert(p: AiProfile): Pair<AiProfile, Boolean> {
        val s = p.s
        val m = Meta(p.id, p.name.trim().ifBlank { defaultName(s) }, s.base.trim(), s.model.trim(), s.visionModel.trim(), s.preset)
        val list = meta().toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) list[i] = m else list += m
        writeMeta(list)
        val enc = putKey(p.id, s.key.trim())
        if (activeIdRaw() == null) kv.put(K_ACTIVE, p.id)
        mirror()
        return profileOf(m) to enc
    }
    private fun activeIdRaw(): String? { val a = kv.get(K_ACTIVE); return meta().firstOrNull { it.id == a }?.id }

    private fun putKey(id: String, k: String): Boolean {
        if (k.isEmpty()) { kv.put(keyEnc(id), null); kv.put(keyPlain(id), null); return true }
        val enc = cipher.encrypt(k)
        return if (enc != null) { kv.put(keyEnc(id), enc); kv.put(keyPlain(id), null); true }
        else { kv.put(keyEnc(id), null); kv.put(keyPlain(id), java.util.Base64.getEncoder().encodeToString(k.toByteArray())); false }
    }

    /** 一键切换：下一次请求就用它。id 不存在返回 false。 */
    fun setActive(id: String): Boolean {
        if (meta().none { it.id == id }) return false
        kv.put(K_ACTIVE, id); mirror(); return true
    }

    /** 删除一份。删的是当前那份时换成它后面的一份（没有就前面的），一份都不剩 = 没有当前（AI 显示「未设置」）。返回删除后的当前 id。 */
    fun delete(id: String): String? {
        val list = meta().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return activeId()
        val wasActive = activeId() == id
        list.removeAt(i)
        writeMeta(list)
        kv.put(keyEnc(id), null); kv.put(keyPlain(id), null)
        if (wasActive) kv.put(K_ACTIVE, (list.getOrNull(i) ?: list.getOrNull(i - 1))?.id)
        mirror()
        return activeId()
    }

    /** 老的单份键镜像当前那份（降级回老版本还能用）；密钥按存储的原样抄，不解密。 */
    private fun mirror() {
        val a = activeId()?.let { id -> meta().firstOrNull { it.id == id } }
        if (a == null) { for (k in LEGACY) kv.put(k, null); return }
        kv.put(K_BASE, a.base); kv.put(K_MODEL, a.model); kv.put(K_VISION, a.vision); kv.put(K_PRESET, a.preset)
        kv.put(K_KEY, kv.get(keyEnc(a.id))); kv.put(K_PLAIN, kv.get(keyPlain(a.id)))
    }

    /** 所有配置的密钥都是加密存的（没有一份退回明文）。 */
    fun encrypted(): Boolean = meta().none { kv.get(keyPlain(it.id)) != null } && kv.get(K_PLAIN) == null
    /** 这一份的密钥是不是加密存的。 */
    fun encrypted(id: String): Boolean = kv.get(keyPlain(id)) == null

    /** 清除全部 AI 设置（所有配置和密钥）。 */
    fun clear() {
        val ids = (readMeta() ?: emptyList()).map { it.id }
        for (id in ids) { kv.put(keyEnc(id), null); kv.put(keyPlain(id), null) }
        for (k in LEGACY + listOf(K_PROFILES, K_ACTIVE)) kv.put(k, null)
    }
}

/** 密钥在界面上的样子：只露最后 4 位。 */
fun maskKey(k: String): String = if (k.isBlank()) "" else if (k.length <= 8) "••••" else "••••••" + k.takeLast(4)

/** 出错时给用户看的话（按错误种类，不直接甩英文报错）。visionHint = 这次带了图片、又没单独设看图模型。 */
fun aiErrorText(e: Throwable, visionHint: Boolean = false): String = when (e) {
    is AiError.NotConfigured -> tr("还没设置 AI 接口：去「AI 设置」填好接口地址、密钥和模型")
    is AiError.Auth -> tr("密钥不对或没有权限（{0}），检查一下「AI 设置」里的 API Key", e.code)
    is AiError.RateLimit -> tr("请求太频繁或额度用完了，稍后再试")
    is AiError.Network -> tr("连不上 AI 接口，检查网络和接口地址")
    is AiError.NotFound -> tr("接口地址或模型名不对（404），检查「AI 设置」")
    is AiError.NoVision -> tr("这个模型看不了图片：在「AI 设置」里填一个能看图的「看图模型」")
    is AiError.Server -> when {
        e.code == 503 || Regex("upstream_rejected|暂时不可用|unavailable|overloaded", RegexOption.IGNORE_CASE).containsMatchIn(e.detail) -> tr("模型暂时不可用，稍后重试或换个模型")
        else -> tr("AI 接口出错了（{0}），稍后再试", e.code) + (if (visionHint) "\n" + tr("如果对话模型看不了图片，请在「AI 设置」里单独填一个「看图模型」") else "")
    }
    is AiError.BadResponse -> tr("AI 的回复读不懂，再试一次")
    else -> tr("出错了：{0}", e.message ?: e.javaClass.simpleName)
}
