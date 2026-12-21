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
}
