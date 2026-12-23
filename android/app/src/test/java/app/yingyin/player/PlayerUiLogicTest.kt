package app.yingyin.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第三轮评审 UI/播放器纯逻辑单测：画质来源区分(A14)、按集名对齐换集(A04/A05)。 */
class PlayerUiLogicTest {
    private fun line(from: String, eps: List<String>, quality: String = "") =
        Line(from = from, eps = eps.mapIndexed { i, n -> Episode(n, "https://x/$from/$i.m3u8") }, quality = quality)

    @Test fun declaredQualityIsNotTreatedAsMeasured() {
        // 线路名里带 4K、quality 为空：只是源站声明，不能算实测
        val byName = qualityInfoOf(line("小鸡4K", listOf("第1集")))
        assertEquals("4K", byName.declared)
        assertFalse(byName.measured)
        assertEquals("4K 声明", byName.shortLabel)

        // quality 里写 4K 但没写实测：仍是声明
        val byField = qualityInfoOf(line("非凡资源", listOf("第1集"), quality = "4K"))
        assertEquals("4K", byField.declared)
        assertFalse(byField.measured)
        assertEquals("4K 声明", byField.shortLabel)
    }

    @Test fun measuredQualityNeedsExplicitMeasuredMark() {
        val measured = qualityInfoOf(line("非凡资源", listOf("第1集"), quality = "4K·实测"))
        assertEquals("4K", measured.declared)
        assertTrue(measured.measured)
        assertEquals("4K 实测", measured.shortLabel)

        val hd = qualityInfoOf(line("非凡资源", listOf("第1集"), quality = "1080P·实测"))
        assertEquals("1080P", hd.declared)
        assertEquals("1080P 实测", hd.shortLabel)
    }

    @Test fun unknownQualityShowsPendingInsteadOfFakeHd() {
        val unknown = qualityInfoOf(line("非凡资源", listOf("第1集")))
        assertEquals("", unknown.declared)
        assertFalse(unknown.measured)
        assertFalse(unknown.known)
        assertEquals("画质待确认", unknown.shortLabel)

        // 未测/未知字样不能当实测，即使线路名带 4K
        val untested = qualityInfoOf(line("小鸡4K", listOf("第1集"), quality = "未测"))
        assertFalse(untested.measured)
        assertEquals("4K 声明", untested.shortLabel)
    }

    @Test fun episodeLookupMatchesByNameNotIndex() {
        // 线路 B 少了第 1 集，集序整体前移：按名字对齐才能找到同一集，不能沿用旧下标
        val a = line("A", listOf("第1集", "第2集", "第3集"))
        val b = line("B", listOf("第2集", "第3集"))
        assertEquals(2, epIndexByName(a, "第3集"))
        assertEquals(1, epIndexByName(b, "第3集"))
        // 新线路里没有这一集：返回 -1，让调用方走“从头/回退并提示”，而不是悄悄套旧下标
        assertEquals(-1, epIndexByName(b, "第1集"))
        assertEquals(-1, epIndexByName(b, ""))
        assertEquals(-1, epIndexByName(null, "第1集"))
    }
}
