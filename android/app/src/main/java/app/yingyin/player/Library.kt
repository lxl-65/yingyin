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
        // 旧版本把「来源 sid:id」当身份，同一部片换个来源就会重复；现在按作品归并键读入并去重。
        // 旧 JSON 没有 hpic/tags 等新字段也没关系，itemFromJson 会按默认值补齐，旧收藏/历史照样读得出。
        favorites = readItems(sp.getString("favorites", "[]")).distinctBy { identity(it) }
        history = readHistory(sp.getString("history", "[]")).distinctBy { identity(it.item) }
        showPrivate = sp.getBoolean("showPrivate", false)
    }

    /** 收藏/历史按「作品」认人：归一化片名 + 年份 + 粗分类，与首页归并共用 itemKey。
     *  不再带来源 sid/源内 id —— 归并后的主来源会随返回顺序变化，带来源会让同一部片换源后收藏/历史对不上。
     *  粗分类用来区分同名同年的剧版/动画版；旧记录没有额外字段，读入时现算即可兼容。 */
    fun identity(item: Item): String = itemKey(item)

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
        // 同一集才保留进度：优先按季/集/上下篇身份核对，旧记录没集名才退回下标比较。
        val sameEp = old != null && if (old.epName.isNotBlank() && epName.isNotBlank())
            epKeyOf(old.epName) == epKeyOf(epName) else old.epIdx == epIdx
        val keepProgress = sameEp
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

    /**
     * 收藏/历史 Item 的落盘字段快照：JSON 只是传输层，字段读写都经过这对纯函数。
     * 单测因此不用依赖 Android 的 JSONObject 就能验证往返；新增展示字段时也只需改这一处。
     */
    internal fun itemToSnapshot(item: Item): Map<String, Any?> = linkedMapOf(
        "id" to item.id,
        "sid" to item.sid,
        "name" to item.name,
        "pic" to item.pic,
        "hpic" to item.hpic,
        "year" to item.year,
        "remarks" to item.remarks,
        "type" to item.type,
        "area" to item.area,
        "score" to item.score,
        "srcs" to item.srcs,
        "lang" to item.lang,
        "tags" to item.tags,
        "alts" to item.alts.map { listOf(it.first, it.second) },
        "altLangs" to item.altLangs.toMap(),
        "entries" to item.entries.map { linkedMapOf("s" to it.s, "id" to it.id, "name" to it.name, "key" to it.key, "api" to it.api) }
    )

    /** 旧记录缺少的字段（hpic/tags 等）按默认值补空，不要求先迁移 JSON。 */
    internal fun itemFromSnapshot(m: Map<String, Any?>): Item = Item(
        id = m["id"] as? String ?: "",
        sid = m["sid"] as? String ?: "",
        name = m["name"] as? String ?: "",
        pic = m["pic"] as? String ?: "",
        hpic = m["hpic"] as? String ?: "",
        year = m["year"] as? String ?: "",
        remarks = m["remarks"] as? String ?: "",
        type = m["type"] as? String ?: "",
        area = m["area"] as? String ?: "",
        score = (m["score"] as? Number)?.toDouble() ?: 0.0,
        srcs = (m["srcs"] as? Number)?.toInt() ?: 1,
        lang = m["lang"] as? String ?: "",
        tags = m["tags"] as? String ?: "",
        alts = (m["alts"] as? List<*>)?.mapNotNull { row ->
            val p = row as? List<*> ?: return@mapNotNull null
            (p.getOrNull(0)?.toString() ?: "") to (p.getOrNull(1)?.toString() ?: "")
        } ?: emptyList(),
        altLangs = (m["altLangs"] as? Map<*, *>)?.entries?.mapNotNull { e ->
            val k = e.key?.toString() ?: return@mapNotNull null
            k to (e.value?.toString() ?: "")
        }?.toMap() ?: emptyMap(),
        entries = (m["entries"] as? List<*>)?.mapNotNull { row ->
            val e = row as? Map<*, *> ?: return@mapNotNull null
            EntryRef(
                s = (e["s"] as? Number)?.toInt() ?: 0,
                id = e["id"] as? String ?: "",
                name = e["name"] as? String ?: "",
                key = e["key"] as? String ?: "",
                api = e["api"] as? String ?: ""
            )
        } ?: emptyList()
    )

    private fun toJsonValue(v: Any?): Any = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply { v.forEach { (k, x) -> put(k.toString(), toJsonValue(x)) } }
        is List<*> -> JSONArray().apply { v.forEach { put(toJsonValue(it)) } }
        else -> v
    }

    private fun itemJson(item: Item): JSONObject = JSONObject().apply {
        itemToSnapshot(item).forEach { (k, v) -> put(k, toJsonValue(v)) }
    }

    private fun itemFromJson(j: JSONObject): Item {
        val alts = buildList {
            val arr = j.optJSONArray("alts") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.optJSONArray(i) ?: continue
                add(listOf(p.optString(0), p.optString(1)))
            }
        }
        val altLangs = buildMap {
            val o = j.optJSONObject("altLangs") ?: JSONObject()
            o.keys().forEach { k -> put(k, o.optString(k)) }
        }
        val entries = buildList {
            val arr = j.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                add(mapOf("s" to e.optInt("s"), "id" to e.optString("id"), "name" to e.optString("name")))
            }
        }
        // 旧记录没有 hpic/tags 字段：optString 返回空串，展示层自动回退到 pic / type。
        return itemFromSnapshot(mapOf(
            "id" to j.optString("id"),
            "sid" to j.optString("sid"),
            "name" to j.optString("name"),
            "pic" to j.optString("pic"),
            "hpic" to j.optString("hpic"),
            "year" to j.optString("year"),
            "remarks" to j.optString("remarks"),
            "type" to j.optString("type"),
            "area" to j.optString("area"),
            "score" to j.optDouble("score", 0.0),
            "srcs" to j.optInt("srcs", 1),
            "lang" to j.optString("lang"),
            "tags" to j.optString("tags"),
            "alts" to alts,
            "altLangs" to altLangs,
            "entries" to entries
        ))
    }
}
