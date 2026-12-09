package com.zhishi.timetable

import org.junit.Assert.*
import org.junit.Test

/** 更新器认的发布命名（UpdateScheme）要和 CI 发布的一致：正式版 next-<N> + zhishi-ai-next-<N>.apk，预发布 / 草稿不算。 */
class UpdateSchemeTest {
    private fun api(tag: String, pre: Boolean = false, draft: Boolean = false, assets: List<String> = listOfNotNull(UpdateScheme.codeOf(tag)?.let { UpdateScheme.asset(it) })) =
        UpdateScheme.Api(tag, "知时 AI Next $tag", "notes $tag", draft, pre, assets)

    @Test fun naming() {
        assertEquals("XingJunyue/zhishi-ai-next", UpdateScheme.REPO)
        assertEquals(UpdateScheme.REPO, Updater.REPO)
        assertEquals("next-12", UpdateScheme.tag(12))
        assertEquals("zhishi-ai-next-12.apk", UpdateScheme.asset(12))
        assertEquals("https://github.com/XingJunyue/zhishi-ai-next/releases/download/next-12/zhishi-ai-next-12.apk", UpdateScheme.apkUrl(12))
        assertEquals(12, UpdateScheme.codeOf("next-12"))
        assertNull(UpdateScheme.codeOf("ai-12")); assertNull(UpdateScheme.codeOf("next-12b")); assertNull(UpdateScheme.codeOf("v12"))
        assertEquals(12, UpdateScheme.codeOfUrl(UpdateScheme.apkUrl(12)))
        assertEquals(12, UpdateScheme.codeOfUrl("https://ghfast.top/" + UpdateScheme.apkUrl(12)))
        assertEquals(7, UpdateScheme.codeOfLocation("https://github.com/XingJunyue/zhishi-ai-next/releases/tag/next-7"))
        assertNull(UpdateScheme.codeOfLocation("https://github.com/XingJunyue/zhishi-ai-next/releases"))
    }

    @Test fun skipsPrereleasesAndDrafts() {
        // 老的滚动预发布 next-1 和更大的预发布都不算；草稿不算；没带安装包的不算
        val r = UpdateScheme.pick(listOf(api("next-1", pre = true), api("next-30", pre = true), api("next-25", draft = true),
            api("next-20", assets = emptyList()), api("next-9"), api("next-11"), api("preview")))
        assertNotNull(r); r!!
        assertEquals(11, r.code)
        assertEquals("notes next-11", r.body())
        assertEquals(UpdateScheme.apkUrl(11), r.url)
        assertNull(UpdateScheme.pick(listOf(api("next-1", pre = true))))
        assertNull(UpdateScheme.pick(emptyList()))
    }
    private fun Release.body() = notes
}
