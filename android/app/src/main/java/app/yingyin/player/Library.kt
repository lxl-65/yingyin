package app.yingyin.player

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** 只在手机本地保存：收藏、观看记录。不上传，不写账号信息。 */
data class WatchEntry(
    val item: Item,
    val lineName: String,
    val epIdx: Int,
    val epName: String,
    val at: Long,
    /** 最近一次播放位置/总时长，用于“继续观看”的真实进度和续播。 */
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

object Library {
    private var prefs: SharedPreferences? = null

    var favorites by mutableStateOf<List<Item>>(emptyList())
        private set

    var history by mutableStateOf<List<WatchEntry>>(emptyList())
        private set

    /** 与网站一致：私密分类默认关闭；关闭时首页/搜索/分类都不露出。 */
    var showPrivate by mutableStateOf(false)
        private set

    /** 关闭私密时，连历史/收藏也不展示；数据仍保留，重新打开开关可见。 */
    val visibleFavorites: List<Item>
        get() = if (showPrivate) favorites else favorites.filterNot { isPrivateItem(it) }

    val visibleHistory: List<WatchEntry>
        get() = if (showPrivate) history else history.filterNot { isPrivateItem(it.item) }

    fun init(ctx: Context) {
        if (prefs != null) return
        val sp = ctx.getSharedPreferences("yingyin_library", Context.MODE_PRIVATE)
        prefs = sp
        favorites = readItems(sp.getString("favorites", "[]"))
        history = readHistory(sp.getString("history", "[]"))
        showPrivate = sp.getBoolean("showPrivate", false)
    }

    /** 收藏/历史必须用「片名 + 年份 + 来源 + 源内 id」认人。
     *  只用片名会把同名同年的两部片合成一部，删一个连另一个也没了。 */
    fun identity(item: Item): String =
        listOf(norm(baseTitle(item.name)), item.year.take(4), item.sid, item.id).joinToString("|")

    fun isFavorite(item: Item): Boolean =
        favorites.any { identity(it) == identity(item) }

    fun toggleFavorite(item: Item) {
        favorites = if (isFavorite(item)) {
            favorites.filterNot { identity(it) == identity(item) }
        } else {
            listOf(item.copy()) + favorites.filterNot { identity(it) == identity(item) }
        }
        persist()
    }

    fun removeFavorite(item: Item) {
        favorites = favorites.filterNot { identity(it) == identity(item) }
        persist()
    }

    fun removeHistory(entry: WatchEntry) {
        history = history.filterNot { identity(it.item) == identity(entry.item) }
        persist()
    }

    fun record(item: Item, lineName: String, epIdx: Int, epName: String) {
        val old = history.firstOrNull { identity(it.item) == identity(item) }
        // 从“最近观看”回到同一集时，record 不能把已有进度清零；
        // 换集才从 0 开始，和播放器的 startMs 逻辑保持一致。
        val keepProgress = old != null && old.epIdx == epIdx
        val entry = WatchEntry(
            item,
            lineName,
            epIdx,
            epName,
            System.currentTimeMillis(),
            positionMs = if (keepProgress) old!!.positionMs else 0L,
            durationMs = if (keepProgress) old!!.durationMs else 0L
        )
        history = (listOf(entry) + history.filterNot { identity(it.item) == identity(item) })
            .take(30)
        persist()
    }

    fun updateProgress(item: Item, positionMs: Long, durationMs: Long) {
        val idx = history.indexOfFirst { identity(it.item) == identity(item) }
        if (idx < 0) return
        val old = history[idx]
        history = history.toMutableList().also {
            it[idx] = old.copy(positionMs = positionMs.coerceAtLeast(0L), durationMs = durationMs.coerceAtLeast(0L))
        }
        persist()
    }

    fun clearHistory() {
        history = emptyList()
        persist()
    }

    fun updateShowPrivate(on: Boolean) {
        showPrivate = on
        persist()
    }

    private fun persist() {
        val sp = prefs ?: return
        sp.edit()
            .putString("favorites", itemsJson(favorites).toString())
            .putString("history", historyJson().toString())
            .putBoolean("showPrivate", showPrivate)
            .apply()
    }

    private fun readItems(raw: String?): List<Item> = try {
        val arr = JSONArray(raw ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { itemFromJson(it) }
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun readHistory(raw: String?): List<WatchEntry> = try {
        val arr = JSONArray(raw ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val j = arr.optJSONObject(i) ?: return@mapNotNull null
            val item = j.optJSONObject("item")?.let { itemFromJson(it) } ?: return@mapNotNull null
            WatchEntry(
                item = item,
                lineName = j.optString("line", ""),
                epIdx = j.optInt("epIdx", 0),
                epName = j.optString("epName", ""),
                at = j.optLong("at", 0L),
                positionMs = j.optLong("positionMs", 0L),
                durationMs = j.optLong("durationMs", 0L)
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun itemsJson(items: List<Item>): JSONArray {
        val arr = JSONArray()
        items.forEach { arr.put(itemJson(it)) }
        return arr
    }

    private fun historyJson(): JSONArray {
        val arr = JSONArray()
        history.forEach { entry ->
            arr.put(JSONObject().apply {
                put("item", itemJson(entry.item))
                put("line", entry.lineName)
                put("epIdx", entry.epIdx)
                put("epName", entry.epName)
                put("at", entry.at)
                put("positionMs", entry.positionMs)
                put("durationMs", entry.durationMs)
            })
        }
        return arr
    }

    private fun itemJson(item: Item): JSONObject = JSONObject().apply {
        put("id", item.id)
        put("sid", item.sid)
        put("name", item.name)
        put("pic", item.pic)
        put("year", item.year)
        put("remarks", item.remarks)
        put("type", item.type)
        put("area", item.area)
        put("score", item.score)
        put("srcs", item.srcs)
        put("lang", item.lang)
        put("alts", JSONArray().apply {
            item.alts.forEach { (s, id) -> put(JSONArray().put(s).put(id)) }
        })
        put("altLangs", JSONObject().apply {
            item.altLangs.forEach { (k, v) -> put(k, v) }
        })
        put("entries", JSONArray().apply {
            item.entries.forEach { e ->
                put(JSONObject().apply {
                    put("s", e.s)
                    put("id", e.id)
                    put("name", e.name)
                })
            }
        })
    }

    private fun itemFromJson(j: JSONObject): Item = Item(
        id = j.optString("id"),
        sid = j.optString("sid"),
        name = j.optString("name"),
        pic = j.optString("pic"),
        year = j.optString("year"),
        remarks = j.optString("remarks"),
        type = j.optString("type"),
        area = j.optString("area"),
        score = j.optDouble("score", 0.0),
        srcs = j.optInt("srcs", 1),
        lang = j.optString("lang"),
        alts = buildList {
            val arr = j.optJSONArray("alts") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.optJSONArray(i) ?: continue
                add(p.optString(0) to p.optString(1))
            }
        },
        altLangs = buildMap {
            val o = j.optJSONObject("altLangs") ?: JSONObject()
            o.keys().forEach { k -> put(k, o.optString(k)) }
        },
        entries = buildList {
            val arr = j.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                add(EntryRef(e.optInt("s"), e.optString("id"), e.optString("name")))
            }
        }
    )
}
