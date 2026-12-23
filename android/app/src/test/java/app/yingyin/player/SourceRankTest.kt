package app.yingyin.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android 与 Web 共享片源排序规则的纯函数测试。
 * fixture 从 C:\AI\demo\yingyin\tests\fixtures\source-rank-fixtures.json 拷贝到 test resources，
 * 两端用同一份场景，避免口径漂移；本测试不发任何网络请求。
 *
 * 注意：本地单测里的 org.json 是 Android stub（调用即抛 RuntimeException），
 * 所以这里用极简解析读取 fixture 的固定字段，不依赖 org.json。
 */
class SourceRankTest {
    private data class FixtureLine(
        val id: String,
        val height: Int,
        val kbps: Int,
        val startMs: Int,
        val verified: Boolean,
        val probed: Boolean
    )

    private val fixtureText: String by lazy {
        javaClass.classLoader?.getResourceAsStream("source-rank-fixtures.json")
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: error("缺少测试 fixture: source-rank-fixtures.json")
    }

    private fun linesOf(key: String): List<Line> {
        val block = Regex("\"$key\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL)
            .find(fixtureText)?.groupValues?.get(1)
            ?: error("fixture 缺少场景 $key")
        val objs = Regex("\\{(.*?)}", RegexOption.DOT_MATCHES_ALL).findAll(block).map { it.groupValues[1] }.toList()
        return objs.map { body ->
            fun str(name: String): String =
                Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1).orEmpty()
            fun int(name: String): Int =
                Regex("\"$name\"\\s*:\\s*(-?\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            fun bool(name: String): Boolean =
                Regex("\"$name\"\\s*:\\s*(true|false)").find(body)?.groupValues?.get(1) == "true"
            val f = FixtureLine(
                id = str("id"),
                height = int("height"),
                kbps = int("kbps"),
                startMs = int("startMs"),
                verified = bool("verified"),
                probed = bool("probed")
            )
            Line(
                from = f.id,
                eps = emptyList(),
                height = f.height,
                kbps = f.kbps,
                startMs = f.startMs,
                verified = f.verified,
                probed = f.probed
            )
        }
    }

    private fun ids(lines: List<Line>): List<String> = lines.map { it.from }

    @Test fun highResolutionWithEnoughBitrateBeatsFaster720p() {
        // 1080P/2500kbps/900ms 必须排在 720P/5000kbps/200ms 前：先比有效分辨率，再比速度。
        val ranked = rankLinesMeasured(linesOf("highResVsHighBitrate"))
        assertEquals(listOf("1080p-2500", "720p-5000"), ids(ranked))
        val top = ranked.first()
        assertEquals(1080, effectiveHeight(top))
        assertEquals("实测 1080P · 2.5Mbps · 0.9s", lineMeasuredLabel(top))
    }

    @Test fun lowBitrateFakeHdFoldsTo480AndLosesTo720p() {
        // 1080P 只有 500kbps 折算成 480P，不能拿假 1080P 赢真 720P。
        val entries = rankLinesMeasuredEntries(linesOf("lowBitrateFakeHD"))
        assertEquals(listOf("720p-2000", "1080p-500"), entries.map { it.line.from })
        val fake = entries.first { it.line.from == "1080p-500" }
        assertEquals(480, fake.effectiveHeight)
        assertTrue(fake.lowBitrate)
        assertEquals("实测 1080P（码率偏低，折算 480P）", lineMeasuredLabel(fake.line))
        val real = entries.first { it.line.from == "720p-2000" }
        assertEquals(720, real.effectiveHeight)
        assertFalse(real.lowBitrate)
    }

    @Test fun bitrateGateKeepsNearBestAndMarksLowBitrateExcluded() {
        // 同为 1080P：5000/2000ms、4000/600ms、2000/300ms -> 4000 最快第一，2000 低于 3.5M 门槛出局。
        val entries = rankLinesMeasuredEntries(linesOf("bitrateGate"))
        assertEquals(
            listOf("1080p-4000", "1080p-5000", "1080p-2000"),
            entries.map { it.line.from }
        )
        assertFalse(entries[0].gateExcluded)
        assertFalse(entries[1].gateExcluded)
        assertTrue(entries[2].gateExcluded)
    }

    @Test fun speedTieWithin300msPrefersHigherBitrate() {
        // 500ms 与 700ms 差 200ms（≤300ms）视作同速，同档内码率高的 4000 在前。
        val ranked = rankLinesMeasured(linesOf("speedTie"))
        assertEquals(listOf("bitrate-higher", "faster-slightly"), ids(ranked))
    }

    @Test fun singleLowBitrateLineStaysAheadOfUnknownLine() {
        // 该档只有一条低码率已测线路时仍保留它（折算 720P 并标 lowBitrate），不能被未知线路挤掉。
        val entries = rankLinesMeasuredEntries(linesOf("singleLow"))
        assertEquals(listOf("only-low", "unknown-1"), entries.map { it.line.from })
        val low = entries.first()
        assertEquals(720, low.effectiveHeight)
        assertTrue(low.lowBitrate)
        assertTrue(low.verifiedOk)
        assertFalse(entries[1].verifiedOk)
    }

    @Test fun incompleteProbeMakesRankIncomplete() {
        // 只要有一条线路还没 probed，就不能宣称“全片源最优”。
        val incomplete = linesOf("incomplete")
        assertFalse(isRankComplete(incomplete))
        assertTrue(isRankComplete(linesOf("highResVsHighBitrate")))
        assertTrue(isRankComplete(linesOf("singleLow")))
        assertFalse(isRankComplete(emptyList()))
    }
}
