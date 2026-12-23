package app.yingyin.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第三轮补齐项（A13/A17/A19/A22/A23/A24）的纯逻辑单测。 */
class Round3CompletionTest {
    private fun item(name: String, id: String = name) = Item(id = id, sid = "s0", name = name, year = "2024", type = "国产剧")

    // ---- A22 筛选补页：每种筛选独立游标、去重、乱序页忽略、只有 hasMore=false 才到底 ----

    @Test fun filterFillDedupesSeenWorksAndMarksBottomOnlyWhenHasMoreFalse() {
        val key = filterFillKey("tv", "科幻", "大陆", "2024", "score")
        val start = FilterFill(key)
        assertEquals(1, start.nextPage)
        assertFalse(start.bottom)

        val p1 = applyFilterFillPage(start, 1, listOf(item("三体1"), item("三体2")), hasMore = true)
        assertEquals(2, p1.nextPage)
        assertEquals(1, p1.scannedPages)
        assertFalse("hasMore=true 不能标到底", p1.bottom)
        assertEquals(listOf("三体1", "三体2"), p1.items.map { it.name })

        // 第 2 页带回一个已见作品 + 一个新作品：去重后只新增一个，但仍推进游标
        val p2 = applyFilterFillPage(p1, 2, listOf(item("三体2"), item("三体3")), hasMore = true)
        assertEquals(3, p2.nextPage)
        assertEquals(2, p2.scannedPages)
        assertEquals(listOf("三体1", "三体2", "三体3"), p2.items.map { it.name })
        assertFalse(p2.bottom)

        // 服务端 hasMore=false 才把 bottom 置 true
        val p3 = applyFilterFillPage(p2, 3, listOf(item("三体4")), hasMore = false)
        assertEquals(4, p3.nextPage)
        assertTrue(p3.bottom)
        assertEquals(4, p3.items.size)
    }

    @Test fun filterFillIgnoresStaleOrOutOfOrderPages() {
        val key = filterFillKey("movie", "", "", "", "new")
        val s1 = applyFilterFillPage(FilterFill(key), 1, listOf(item("甲", "1")), hasMore = true)
        // 旧页/跳页（当前游标要求第 2 页，却回来第 1 或第 4 页）整页忽略，不推进、不混入
        val stale = applyFilterFillPage(s1, 1, listOf(item("旧页", "9")), hasMore = false)
        assertEquals(s1, stale)
        val jump = applyFilterFillPage(s1, 4, listOf(item("跳页", "8")), hasMore = false)
        assertEquals(s1, jump)
        // 空页 hasMore=true：推进游标但仍不标到底
        val empty = applyFilterFillPage(s1, 2, emptyList(), hasMore = true)
        assertEquals(3, empty.nextPage)
        assertEquals(2, empty.scannedPages)
        assertFalse(empty.bottom)
        assertEquals(1, empty.items.size)
    }

    @Test fun filterFillKeysSeparateEachFilterCombination() {
        val a = filterFillKey("tv", "科幻", "大陆", "2024", "score")
        val b = filterFillKey("tv", "爱情", "大陆", "2024", "score")
        val c = filterFillKey("movie", "科幻", "大陆", "2024", "score")
        val same = filterFillKey(" tv ", "科幻", "大陆", "2024", "score")
        assertTrue(a != b && a != c && b != c)
        assertEquals(a, same)
        FilterFillStore.clear()
        FilterFillStore.put(FilterFill(a, nextPage = 5, scannedPages = 4, bottom = false))
        FilterFillStore.put(FilterFill(b, nextPage = 2, scannedPages = 1, bottom = true))
        // 不同筛选各自保存进度，互不覆盖
        assertEquals(5, FilterFillStore.get(a)?.nextPage)
        assertFalse(FilterFillStore.get(a)!!.bottom)
        assertEquals(2, FilterFillStore.get(b)?.nextPage)
        assertTrue(FilterFillStore.get(b)!!.bottom)
        assertNull(FilterFillStore.get(c))
        FilterFillStore.clear()
        assertNull(FilterFillStore.get(a))
    }

    // ---- A24 源测速：目录与播放分开，目录通过但播放失败/未验证仍可保存 ----

    @Test fun sourceTestSeparatesCatalogAndPlaybackStatusAndAllowsSavingUnverifiedPlayback() {
        val catalogPassPlaybackFail = SourceTest(
            ok = true, message = "连接成功，第一页 12 部", ms = 800,
            catalogOk = true, catalogMessage = "连接成功，第一页 12 部",
            playbackOk = false, playbackMessage = "第一条视频打不开或不是媒体流", playbackMs = 1200
        )
        assertEquals("目录通过", catalogPassPlaybackFail.catalogLabel)
        assertEquals("播放失败", catalogPassPlaybackFail.playbackLabel)
        assertTrue("目录通过就允许保存，播放失败只展示状态", catalogPassPlaybackFail.canSave)

        val pending = SourceTest(
            ok = true, message = "连接成功", catalogOk = true, catalogMessage = "连接成功",
            playbackOk = null, playbackMessage = "详情里没找到可测视频（未验证播放）"
        )
        assertEquals("播放未验证", pending.playbackLabel)
        assertTrue(pending.canSave)

        val catalogFail = SourceTest(
            false, "连不上，检查地址、网络或 HTTPS",
            catalogOk = false, catalogMessage = "连不上，检查地址、网络或 HTTPS"
        )
        assertEquals("目录失败", catalogFail.catalogLabel)
        assertEquals("播放未验证", catalogFail.playbackLabel)
        assertFalse(catalogFail.canSave)

        // 旧构造调用兼容：ok 同时作为目录结果
        val legacyOk = SourceTest(true, "连接成功，第一页 3 部", 10)
        assertTrue(legacyOk.catalogOk)
        assertEquals("目录通过", legacyOk.catalogLabel)
        val legacyBad = SourceTest(false, "接口地址不能为空")
        assertFalse(legacyBad.catalogOk)
    }

    @Test fun sourceTestStoreKeepsLatestResultPerNormalizedApi() {
        SourceTestStore.clear()
        val r = SourceTest(
            true, "连接成功", 10L,
            catalogOk = true, catalogMessage = "连接成功",
            playbackOk = false, playbackMessage = "第一条视频打不开"
        )
        // 地址没写协议也按同一接口归一保存，源列表能取回并显示「目录通过 · 播放失败」
        SourceTestStore.put("my.example.com/api.php/provide/vod", r)
        assertEquals("目录通过 · 播放失败", SourceTestStore.get("https://my.example.com/api.php/provide/vod")?.let { "${it.catalogLabel} · ${it.playbackLabel}" })
        assertNull(SourceTestStore.get("https://other.example.com/api.php/provide/vod"))
        SourceTestStore.clear()
    }

    // ---- A17 详情页超大选集：每 100 集一段，定位当前集所在段，不丢尾部集 ----

    @Test fun episodeSegmentsCoverAllEpisodesAndFollowSelectedEpisode() {
        assertEquals(0, episodeSegmentCount(0))
        assertEquals(1, episodeSegmentCount(1))
        assertEquals(3, episodeSegmentCount(300))
        assertEquals(10, episodeSegmentCount(1000))
        assertEquals(11, episodeSegmentCount(1001))

        assertEquals(0, episodeSegmentOf(0, 1000))
        assertEquals(0, episodeSegmentOf(99, 1000))
        assertEquals(1, episodeSegmentOf(100, 1000))
        assertEquals(9, episodeSegmentOf(999, 1000))
        // 越界下标夹到有效范围，不能算到不存在的段
        assertEquals(9, episodeSegmentOf(5000, 1000))
        assertEquals(0, episodeSegmentOf(-3, 1000))
        assertEquals(0, episodeSegmentOf(0, 0))

        val first = episodeSegmentRange(1000, 0)
        assertEquals(0, first.first)
        assertEquals(99, first.last)
        val tail = episodeSegmentRange(1000, 9)
        assertEquals(900, tail.first)
        assertEquals(999, tail.last)
        // 最后一段不足 100 集也要包含真实最后一集
        val partial = episodeSegmentRange(250, 2)
        assertEquals(200, partial.first)
        assertEquals(249, partial.last)
        assertTrue(episodeSegmentRange(0, 0).isEmpty())

        // 所有分段区间并起来正好覆盖全部集且无重复
        val all = buildList {
            for (seg in 0 until episodeSegmentCount(1000)) addAll(episodeSegmentRange(1000, seg))
        }
        assertEquals((0 until 1000).toList(), all)
    }

    // ---- A23 分类网格自适应列数：手机竖屏约 3 列，横屏/平板更多列 ----

    @Test fun categoryGridColumnsAdaptToAvailableWidth() {
        // 360dp 手机：内容宽 320dp -> 3 列
        assertEquals(3, gridColumnsFor(320f))
        // 极窄屏也保底 3 列，不因为估算成 2 列把卡片挤爆
        assertEquals(3, gridColumnsFor(240f))
        // 横屏手机/小平板（内容宽 480dp）-> 4 列
        assertEquals(4, gridColumnsFor(480f))
        // 平板内容宽 760dp -> 封顶 6 列
        assertEquals(6, gridColumnsFor(760f))
        // 宽度未知时退回最小列数
        assertEquals(3, gridColumnsFor(0f))
    }
}
