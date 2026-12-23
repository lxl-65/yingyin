package app.yingyin.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

    @Test fun sameWorkFromDifferentSourcesHasStableIdentity() {
        // 同一部片从不同源返回：归并后的主来源会随返回顺序变化，收藏/历史身份不能跟着变
        val a = item("三体", year = "2023", sid = "s0", id = "1", type = "国产剧")
        val b = item("三体", year = "2023", sid = "s1", id = "2", type = "国产剧")
        assertEquals(Library.identity(a), Library.identity(b))
        // 粤语版/国语版也只是同一部作品的不同版本
        val cantonese = item("三体 粤语", year = "2023", sid = "s2", id = "3", type = "国产剧")
        assertEquals(Library.identity(a), Library.identity(cantonese))
    }

    @Test fun sameTitleDifferentYearOrCategoryKeepsDistinctIdentity() {
        val movie = item("三体", year = "2023", type = "电影")
        val series = item("三体", year = "2023", type = "国产剧")
        val older = item("三体", year = "2022", type = "电影")
        assertNotEquals(Library.identity(movie), Library.identity(series))
        assertNotEquals(Library.identity(movie), Library.identity(older))
    }

    @Test fun favoriteSerializationRoundTripKeepsDisplayFields() {
        val original = Item(
            id = "42", sid = "s3", name = "流浪地球", pic = "https://img/small.jpg",
            hpic = "https://img/w1280.jpg", year = "2019", remarks = "HD国语", type = "电影",
            area = "大陆", score = 8.4, srcs = 3, lang = "国语", tags = "科幻,灾难",
            alts = listOf("s1" to "7"), altLangs = mapOf("s1:7" to "粤语"),
            entries = listOf(EntryRef(1, "7", "非凡"))
        )
        val back = Library.itemFromSnapshot(Library.itemToSnapshot(original))
        assertEquals(original, back)
        // 旧收藏 JSON 没有 hpic/tags：读入补默认值，不能崩也不能丢其它字段
        val legacy = Library.itemToSnapshot(original) - "hpic" - "tags"
        val restored = Library.itemFromSnapshot(legacy)
        assertEquals("", restored.hpic)
        assertEquals("", restored.tags)
        assertEquals(original.pic, restored.pic)
        assertEquals(original.type, restored.type)
        assertEquals(original.area, restored.area)
        assertEquals(original.entries, restored.entries)
    }

    @Test fun updateCheckPicksHighestVersionAcrossManifests() {
        val primaryOld = UpdateInfo(29, "0.3.24", "https://a/old.apk", "")
        val backupNew = UpdateInfo(31, "0.3.26", "https://b/new.apk", "修复")
        val middle = UpdateInfo(30, "0.3.25", "https://c/mid.apk", "")
        assertEquals(backupNew, pickLatestUpdate(listOf(primaryOld, backupNew, middle), currentVersionCode = 28))
        // 只有不高于当前版本的清单时不算有更新
        assertNull(pickLatestUpdate(listOf(primaryOld, middle), currentVersionCode = 30))
        // 无效候选不能挡住后面的新版本
        assertEquals(backupNew, pickLatestUpdate(listOf(UpdateInfo(0, "", "", ""), backupNew), currentVersionCode = 30))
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

    @Test fun episodeIdentityKeepsPartAndSeasonAndRefusesAmbiguity() {
        // 上/下集不能撞成同一集
        assertNotEquals(epKeyOf("第1集上"), epKeyOf("第1集下"))
        assertTrue(epKeyOf("第1集上").contains("p上"))
        assertTrue(epKeyOf("第1集下").contains("p下"))
        // 同集号不同季不能混
        assertNotEquals(epKeyOf("第1季 第1集"), epKeyOf("第2季 第1集"))
        // 一条线路里重复键（两个第1集）有歧义，不能自动取第一个
        val dup = line("a", "第1集", "第1集")
        assertNull(matchEpisode(dup, epKeyOf("第1集")))
    }

    @Test fun seriesSingleEpisodeDoesNotFallBackToExtraOrDifferentLine() {
        // 只有一集被收录的连续剧不能拿别的线路唯一视频（花絮）兜底
        val a = line("asrc", "第1集")
        val b = line("bsrc", "花絮")
        val c = buildPlayCandidates(listOf(a, b), preferredLine = 0, epIdx = 0)
        assertEquals(listOf("asrc"), c.map { it.from })
        // 单集正片仍可互相兜底
        val movieA = line("ma", "正片")
        val movieB = line("mb", "HD中字")
        assertEquals(listOf("ma", "mb"), buildPlayCandidates(listOf(movieA, movieB), 0, 0).map { it.from })
    }

    // ---- 来源下标错位（评审第四节风险 2）与分页 slot（第四节风险 4） ----

    @Test fun serverEntryIndexResolvesByApiNotPosition() {
        // 服务端源表第 21 位是 xj，App 的源表没有 xj，第 21 位是 ffzytv：按 s 直接取会抓错源
        val appSources = (0 until 26).map { i -> Source("k$i", "源$i", "https://api$i.example.com/api.php/provide/vod") }
        val picked = pickEntrySource(appSources, s = 21, api = "https://api21.example.com/api.php/provide/vod/")
        assertEquals("k21", picked?.key)
        // 带 api 就按 api 找，哪怕下标完全不对（例如服务端源表多了/少了源）
        val byApi = pickEntrySource(appSources, s = 3, api = "https://api7.example.com/api.php/provide/vod")
        assertEquals("k7", byApi?.key)
        // 带 api 但 App 源表里没有这个源（例如 xj 专线）：宁可跳过，也不能按下标抓成别的源
        assertNull(pickEntrySource(appSources, s = 21, api = "http://127.0.0.1:8899/api/xjcms", key = "xj"))
        // 只有 key 能对上时按 key
        assertEquals("k21", pickEntrySource(appSources, s = 2, key = "k21")?.key)
        // 没有 api/key 的旧条目才退回下标
        assertEquals("k3", pickEntrySource(appSources, s = 3)?.key)
        // 自定义源排最前导致整体右移，也能靠 api 找回
        val withCustom = listOf(Source("c0", "自定义", "https://my.example.com/api.php/provide/vod")) + appSources
        assertEquals("k21", pickEntrySource(withCustom, s = 21, api = "https://api21.example.com/api.php/provide/vod")?.key)
    }

    @Test fun categorySlotRotatesSubCategoriesWithOwnPageNumbers() {
        val ids = listOf("1", "2", "3")
        assertEquals("1" to 1, categorySlot(ids, 1))
        assertEquals("2" to 1, categorySlot(ids, 2))
        assertEquals("3" to 1, categorySlot(ids, 3))
        assertEquals("1" to 2, categorySlot(ids, 4))
        assertEquals("2" to 2, categorySlot(ids, 5))
        assertEquals("" to 7, categorySlot(emptyList(), 7))
    }
}
