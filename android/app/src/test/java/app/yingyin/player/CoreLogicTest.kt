package app.yingyin.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {
    private fun item(
        name: String,
        year: String = "2024",
        sid: String = "s0",
        id: String = "1",
        type: String = "电影",
        remarks: String = ""
    ) = Item(id = id, sid = sid, name = name, year = year, type = type, remarks = remarks)

    @Test fun sameNameDifferentSourceHasDifferentIdentity() {
        val a = item("三体", sid = "s0", id = "1")
        val b = item("三体", sid = "s1", id = "2")
        assertNotEquals(Library.identity(a), Library.identity(b))
    }

    @Test fun sameNameSameYearDifferentCategoryDoesNotMerge() {
        val tv = item("三体", year = "2023", type = "国产剧")
        val anime = item("三体", year = "2023", type = "动漫")
        assertNotEquals(itemKey(tv), itemKey(anime))
    }

    @Test fun genreWordsAreNotMistakenForSeries() {
        assertEquals("movie", categoryKeyOf(item("测试", type = "剧情")))
        assertEquals("movie", categoryKeyOf(item("测试", type = "喜剧")))
    }

    @Test fun privateWordsDoNotKillOrdinaryTitles() {
        assertFalse(isPrivateItem(item("福利院", type = "剧情片")))
        assertFalse(isPrivateItem(item("成人教育", type = "剧情片")))
        assertTrue(isPrivateItem(item("某个伦理片", type = "伦理片")))
    }

    // ---- 选线与选集对齐（0.3.24） ----

    private fun line(from: String, vararg names: String, bad: Boolean = false) =
        Line(from = from, eps = names.mapIndexed { i, n -> Episode(n, "https://x/$from/$i.m3u8") }, bad = bad)

    @Test fun episodeKeysNormalizeDifferentSpellings() {
        assertEquals(epKeyOf("第01集"), epKeyOf("第1集"))
        assertEquals(epKeyOf("第 12 集"), epKeyOf("12"))
        assertEquals("n7", epKeyOf("EP07"))
        assertEquals(epKeyOf("20261010期"), epKeyOf("第20261010期"))
        assertNotEquals(epKeyOf("第1集"), epKeyOf("第2集"))
    }

    @Test fun preferredLinePlaysFirst() {
        val a = line("asrc", "第1集", "第2集")
        val b = line("bsrc", "第1集", "第2集")
        val c = buildPlayCandidates(listOf(a, b), preferredLine = 1, epIdx = 0)
        assertEquals("bsrc", c.first().from)
    }

    @Test fun crossLineMatchingUsesEpisodeNumberNotPosition() {
        // B 缺第 1 集：看第 2 集时必须给 B 自己的「第2集」(下标 0)，不能按下标拿 B[1]（第3集）
        val a = line("asrc", "第1集", "第2集", "第3集")
        val b = line("bsrc", "第2集", "第3集")
        val c = buildPlayCandidates(listOf(a, b), preferredLine = 0, epIdx = 1)
        assertEquals(2, c.size)
        assertEquals("https://x/asrc/1.m3u8", c[0].ep.url)
        assertEquals("https://x/bsrc/0.m3u8", c[1].ep.url)
    }

    @Test fun missingEpisodeOnEveryLineGivesNothing() {
        val a = line("asrc", "第1集")
        val b = line("bsrc", "第1集")
        assertTrue(buildPlayCandidates(listOf(a, b), preferredLine = 0, epIdx = 5).isEmpty())
    }

    @Test fun badLinesAreSkippedAndSingleFeatureMatchesByFallback() {
        val a = line("asrc", "正片")
        val b = line("bsrc", "HD国语")
        val c = buildPlayCandidates(listOf(a, b), preferredLine = 0, epIdx = 0)
        assertEquals(listOf("asrc", "bsrc"), c.map { it.from })
        val badSkipped = buildPlayCandidates(listOf(a, line("csrc", "正片", bad = true)), preferredLine = 0, epIdx = 0)
        assertEquals(listOf("asrc"), badSkipped.map { it.from })
    }
}
