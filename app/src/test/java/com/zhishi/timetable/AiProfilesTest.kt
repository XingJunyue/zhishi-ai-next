package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test

/** 多个供应商配置：老的单份设置迁移、增 / 改 / 切换 / 删、删掉当前那份时安全地换一个或变成没有。 */
class AiProfilesTest {
    private val kv get() = AiSettingsTest.MapKv()
    private fun store(m: AiSettingsTest.MapKv) = AiSettingsStore(m, AiSettingsTest.Rev())

    /** 老版本（next-32 及以前）存的样子：单份键，密钥 Keystore 加密。 */
    private fun legacy(m: AiSettingsTest.MapKv, key: String = "sk-old-123456") {
        m.put("base", "https://api.deepseek.com"); m.put("model", "deepseek-chat"); m.put("vision", "qwen-vl")
        m.put("preset", "deepseek"); m.put("key_enc", AiSettingsTest.Rev().encrypt(key))
    }

    @Test fun migratesOldSingleSettingsIntoFirstProfile() {
        val m = kv; legacy(m)
        val s = store(m)
        val ps = s.profiles()
        assertEquals(1, ps.size)
        val p = ps[0]
        assertEquals(AiSettings("https://api.deepseek.com", "sk-old-123456", "deepseek-chat", "qwen-vl", "deepseek"), p.s)
        assertEquals("api.deepseek.com", p.name)
        assertEquals(p.id, s.activeId())
        assertEquals(p.s, s.load())
        // 密钥原样搬过去（还是加密的），没有明文
        assertEquals(m.m["key_enc"], m.m[AiSettingsStore.keyEnc(p.id)])
        assertFalse(m.m.values.any { it.contains("sk-old-123456") })
        assertTrue(s.encrypted())
        // 再读一次 / 重启不会再迁移出第二份
        assertEquals(1, store(m).profiles().size)
        assertEquals(p, store(m).active())
    }

    @Test fun migrationKeepsKeyEvenWhenKeystoreCannotDecryptRightNow() {
        val m = kv; legacy(m)
        // 第一次读时密钥库打不开：配置照样迁移，密钥的密文原样留着
        val broken = AiSettingsStore(m, AiSettingsTest.Broken())
        assertEquals("", broken.load().key)
        assertEquals(1, broken.profiles().size)
        // 密钥库恢复后密钥还在
        assertEquals("sk-old-123456", store(m).load().key)
    }

    @Test fun migratesPlainFallbackKey() {
        val m = kv
        m.put("base", "https://relay.example.com/v1"); m.put("model", "m1")
        m.put("key_plain", java.util.Base64.getEncoder().encodeToString("sk-plain-1".toByteArray()))
        val s = store(m)
        assertEquals("sk-plain-1", s.load().key)
        assertFalse(s.encrypted())
        assertEquals("relay.example.com", s.active()!!.name)
    }

    @Test fun nothingToMigrateWritesNothing() {
        val m = kv; val s = store(m)
        assertTrue(s.profiles().isEmpty()); assertNull(s.activeId()); assertEquals(AiSettings(), s.load())
        assertTrue(m.m.isEmpty())
    }

    @Test fun addSwitchEditDelete() {
        val m = kv; legacy(m)
        val s = store(m)
        val first = s.active()!!
        val (second, enc) = s.add("学校中转", AiSettings("https://relay.example.com/v1", "sk-relay-999999", "glm-4", "", AiPresets.CUSTOM))
        assertTrue(enc)
        assertEquals(listOf(first.id, second.id), s.profiles().map { it.id })
        // 加一份不会自动切换
        assertEquals(first.id, s.activeId()); assertEquals("deepseek-chat", s.load().model)
        // 一键切换：load（AI 每次请求都用它）马上变
        assertTrue(s.setActive(second.id))
        assertEquals("glm-4", s.load().model); assertEquals("sk-relay-999999", s.load().key)
        assertFalse(s.setActive("nope")); assertEquals(second.id, s.activeId())
        // 老的单份键镜像当前那份（降级也能用），密钥仍然不是明文
        assertEquals("https://relay.example.com/v1", m.m["base"]); assertEquals("glm-4", m.m["model"])
        assertFalse(m.m.values.any { it.contains("sk-relay-999999") || it.contains("sk-old-123456") })
        // 编辑不在用的那份不影响当前
        s.upsert(first.copy(name = "DeepSeek 便宜", s = first.s.copy(model = "deepseek-reasoner")))
        assertEquals("glm-4", s.load().model)
        assertEquals("DeepSeek 便宜", s.profiles().first { it.id == first.id }.name)
        assertEquals("deepseek-reasoner", s.profiles().first { it.id == first.id }.s.model)
        // save() 改的是当前那份
        s.save(s.load().copy(visionModel = "glm-4v"))
        assertEquals("glm-4v", s.profiles().first { it.id == second.id }.s.visionModel)
        assertEquals("qwen-vl", s.profiles().first { it.id == first.id }.s.visionModel)
        // 删掉不在用的：当前不变，它的密钥也删掉
        assertEquals(second.id, s.delete(first.id))
        assertEquals(listOf(second.id), s.profiles().map { it.id })
        assertNull(m.m[AiSettingsStore.keyEnc(first.id)])
        // 新 id 不和删掉的重复利用冲突
        val third = s.add("", AiSettings("https://api.openai.com/v1", "sk-3", "gpt-4o-mini")).first
        assertNotEquals(second.id, third.id)
        assertEquals("api.openai.com", third.name)
    }

    @Test fun deletingActivePicksNextThenPreviousThenNone() {
        val m = kv; val s = store(m)
        val a = s.add("A", AiSettings("https://a.example.com", "ka", "ma")).first
        val b = s.add("B", AiSettings("https://b.example.com", "kb", "mb")).first
        val c = s.add("C", AiSettings("https://c.example.com", "kc", "mc")).first
        assertEquals(a.id, s.activeId())   // 第一份自动成为当前
        // 删当前（中间那份）→ 换成它后面的
        s.setActive(b.id)
        assertEquals(c.id, s.delete(b.id)); assertEquals("mc", s.load().model)
        // 删当前（最后一份）→ 换成前面的
        assertEquals(a.id, s.delete(c.id)); assertEquals("ma", s.load().model)
        // 删最后一份 → 没有当前，AI 显示未设置，老键清空，不会被重新「迁移」回来
        assertNull(s.delete(a.id))
        assertTrue(s.profiles().isEmpty()); assertNull(s.activeId())
        assertEquals(AiSettings(), s.load()); assertFalse(s.load().ready)
        assertTrue(listOf("base", "model", "key_enc", "key_plain").none { m.m.containsKey(it) })
        assertTrue(store(m).profiles().isEmpty())
        // 删不存在的不出错
        assertNull(s.delete("p42"))
        // 再保存一份就又能用
        s.save(AiSettings("https://d.example.com", "kd", "md"))
        assertTrue(s.load().ready)
    }

    @Test fun corruptProfilesFallsBackToMirroredLegacy() {
        val m = kv; legacy(m)
        val s = store(m)
        s.add("B", AiSettings("https://b.example.com", "kb", "mb"))
        m.put(AiSettingsStore.K_PROFILES, "{not json")
        // 读不出列表时，从镜像的老键恢复出当前那份，不会变成「未设置」
        assertEquals("deepseek-chat", store(m).load().model)
        assertEquals("sk-old-123456", store(m).load().key)
    }

    @Test fun clearRemovesEveryProfileAndKey() {
        val m = kv; legacy(m)
        val s = store(m)
        s.add("B", AiSettings("https://b.example.com", "kb", "mb"))
        s.clear()
        assertTrue(m.m.isEmpty())
        assertTrue(s.profiles().isEmpty())
    }

    @Test fun defaultNames() {
        assertEquals("api.deepseek.com", AiSettingsStore.defaultName(AiSettings("https://api.deepseek.com", "", "x")))
        assertEquals("relay.example.com", AiSettingsStore.defaultName(AiSettings("relay.example.com/v1", "", "x")))
        assertEquals("qwen-plus", AiSettingsStore.defaultName(AiSettings("", "", "qwen-plus")))
        assertEquals("AI", AiSettingsStore.defaultName(AiSettings()))
    }
}
