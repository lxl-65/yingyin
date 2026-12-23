package app.yingyin.player

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class Source(
    val key: String,
    val name: String,
    val api: String,
    /** 采集站的分类 id，例如 movie -> "1"、series -> "2"。没有它也能搜索，只是分类页只能走本地兜底。 */
    val cats: Map<String, String> = emptyMap(),
    /** 订阅里记录的最近一次响应耗时，数字越小越先参与首屏。 */
    val ms: Int = 0,
    /** 采集站的真实子分类表，格式 "1:movie,2:series,..."；分类页按它一次抓 3 个子类。 */
    val typeMap: String = "",
    /** true = 用户在本机添加的源，可在 App 里编辑/删除；内置源只读。 */
    val custom: Boolean = false
) {
    fun subtypes(cat: String): List<String> {
        if (typeMap.isBlank()) return emptyList()
        return typeMap.split(',').mapNotNull { row ->
            val p = row.split(':', limit = 2)
            if (p.size == 2 && p[1] == cat) p[0] else null
        }.distinct()
    }
}

data class EntryRef(val s: Int, val id: String, val name: String = "", val key: String = "", val api: String = "")

/** 服务端 entries 的 s 是「服务端源表」下标；App 的 sources 顺序可能不同（内置源不含 xj、自定义源排最前），
 *  直接按 s 取会取错源。优先按 api 匹配，其次按 key；带标识却对不上（如 xj 专线不在 App 源表）时返回 null 跳过，
 *  只有 api/key 都没有的旧条目或本地条目才退回下标。 */
fun pickEntrySource(sources: List<Source>, s: Int, api: String = "", key: String = ""): Source? {
    val norm = api.trim().trimEnd('/').lowercase()
    if (norm.isNotEmpty()) {
        sources.firstOrNull { it.api.trim().trimEnd('/').lowercase() == norm }?.let { return it }
        return sources.firstOrNull { key.isNotBlank() && it.key == key }
    }
    if (key.isNotBlank()) return sources.firstOrNull { it.key == key }
    return sources.getOrNull(s)
}

/** 分类分页第 page 页该抓哪个子分类的第几页：子分类按 slot 轮转，避免固定抓第一页导致重复/漏。 */
fun categorySlot(ids: List<String>, page: Int): Pair<String, Int> {
    val slot = (page - 1).coerceAtLeast(0)
    if (ids.isEmpty()) return "" to page
    return ids[slot % ids.size] to (1 + slot / ids.size)
}

/**
 * 测试自定义源的结果：目录（能解析出片库）与播放（第一条视频真能读出媒体内容）分开报。
 * 兼容旧调用：ok/message 仍表示目录测试结果；播放失败不影响保存（只要目录通过就能保存）。
 */
data class SourceTest(
    val ok: Boolean,
    val message: String,
    val ms: Long = 0L,
    val catalogOk: Boolean = ok,
    val catalogMessage: String = message,
    /** null = 没有可测视频/未测，true = 第一条视频可读，false = 播放测试失败。 */
    val playbackOk: Boolean? = null,
    val playbackMessage: String = "",
    val playbackMs: Long = 0L
) {
    val catalogLabel: String get() = if (catalogOk) "目录通过" else "目录失败"
    val playbackLabel: String
        get() = when (playbackOk) {
            true -> "播放通过"
            false -> "播放失败"
            null -> "播放未验证"
        }
    /** 保存只看目录：目录能解析就能先存下来，播放是否验证通过只作为状态展示。 */
    val canSave: Boolean get() = catalogOk
}

/**
 * 分类「筛选补页」的独立游标。每个筛选键（分类 + 类型/地区/年份/排序）各存一份，
 * 换筛选不会沿用别的筛选扫过的页码/去重集合，也不会把它扫过的结果混进来。
 * 只有真的拿到服务端 hasMore=false（或离线分页明确到上限）才把 bottom 置 true；
 * 单轮扫描因性能上限停下时 bottom 仍为 false，下次从 nextPage 接着扫。
 */
data class FilterFill(
    val key: String,
    val nextPage: Int = 1,
    val scannedPages: Int = 0,
    val seenWids: Set<String> = emptySet(),
    val bottom: Boolean = false,
    val offline: Boolean = false,
    val items: List<Item> = emptyList()
)

fun filterFillKey(cat: String, genre: String = "", area: String = "", year: String = "", sort: String = "new"): String =
    listOf(cat.trim(), genre.trim(), area.trim(), year.trim(), sort.trim()).joinToString("|")

/** 只接收游标期待的那一页：旧页/乱序页直接忽略，不推进游标也不污染已见作品集合。 */
fun applyFilterFillPage(
    state: FilterFill,
    page: Int,
    incoming: List<Item>,
    hasMore: Boolean,
    offline: Boolean = state.offline
): FilterFill {
    if (page != state.nextPage) return state
    val fresh = incoming.filter { itemKey(it) !in state.seenWids }.distinctBy { itemKey(it) }
    return state.copy(
        nextPage = page + 1,
        scannedPages = state.scannedPages + 1,
        seenWids = state.seenWids + fresh.map { itemKey(it) },
        bottom = !hasMore,
        offline = offline,
        items = state.items + fresh
    )
}

/** 单轮筛选补页的页数上限：扫满就停（保持 bottom=false/endReached=false），下次用户继续时接着扫。 */
const val FILTER_FILL_MAX_PAGES = 6

/** 进程内保存各筛选进度：离开分类页再回来选同一筛选可接着上次游标继续，不重新从头扫。 */
object FilterFillStore {
    private const val MAX_ENTRIES = 24
    private val map = LinkedHashMap<String, FilterFill>()

    @Synchronized fun get(key: String): FilterFill? = map[key]

    @Synchronized fun put(state: FilterFill) {
        map.remove(state.key)
        map[state.key] = state
        while (map.size > MAX_ENTRIES) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
    }

    @Synchronized fun clear() {
        map.clear()
    }
}

/** 详情页超大选集分段（每 100 集一段），避免一个 item 里一次创建上千个选集按钮。 */
const val EPISODE_PAGE_SIZE = 100

fun episodeSegmentCount(total: Int, pageSize: Int = EPISODE_PAGE_SIZE): Int =
    if (total <= 0 || pageSize <= 0) 0 else (total + pageSize - 1) / pageSize

fun episodeSegmentOf(epIdx: Int, total: Int, pageSize: Int = EPISODE_PAGE_SIZE): Int =
    if (total <= 0 || pageSize <= 0) 0 else epIdx.coerceIn(0, total - 1) / pageSize

/** 某个分段覆盖的 0 起始下标区间；空集合或非法分段返回空区间。 */
fun episodeSegmentRange(total: Int, segment: Int, pageSize: Int = EPISODE_PAGE_SIZE): IntRange {
    val count = episodeSegmentCount(total, pageSize)
    if (count == 0) return IntRange.EMPTY
    val seg = segment.coerceIn(0, count - 1)
    val start = seg * pageSize
    return start until minOf(total, start + pageSize)
}

/** 分类网格按可用内容宽度估算列数：手机竖屏约 3 列，横屏/平板随宽度增加（封顶 6 列）。 */
fun gridColumnsFor(
    contentWidthDp: Float,
    minCardDp: Float = 96f,
    spacingDp: Float = 12f,
    minColumns: Int = 3,
    maxColumns: Int = 6
): Int {
    val lo = minColumns.coerceAtLeast(1)
    val hi = maxColumns.coerceAtLeast(lo)
    if (contentWidthDp <= 0f || minCardDp <= 0f) return lo
    return ((contentWidthDp + spacingDp) / (minCardDp + spacingDp)).toInt().coerceIn(lo, hi)
}

data class Item(
    val id: String,
    val sid: String,
    val name: String,
    val pic: String = "",
    /** 服务器查到的 TMDB 高清海报（卡片 w500 / 详情 w1280）；空串表示没有，用 pic。 */
    val hpic: String = "",
    val year: String = "",
    val remarks: String = "",
    val type: String = "",
    val area: String = "",
    val score: Double = 0.0,
    val srcs: Int = 1,
    val alts: List<Pair<String, String>> = emptyList(),
    /** 网站 /api/list、/api/search 返回的多源条目；有它就走服务器详情。 */
    val entries: List<EntryRef> = emptyList(),
    val lang: String = "",
    /** 合并语种版本时记录 sid:id -> 语种，详情页给线路加“粤语/国语”前缀。 */
    val altLangs: Map<String, String> = emptyMap(),
    /** 完整类型串（vod_class / server type）；type 往往只是分类名，筛选要用这个。 */
    val tags: String = ""
)

data class Episode(val name: String, val url: String)
data class Line(
    val from: String,
    val eps: List<Episode>,
    val quality: String = "",
    val latency: Int = 0,
    val bad: Boolean = false,
    val recommended: Boolean = false,
    /** 服务端 /api/rank 实测高度（0=未知）；不再用线路名猜 4K。 */
    val height: Int = 0,
    /** 实测码率 kbps（0=未知）。 */
    val kbps: Int = 0,
    /** 实测起播耗时 ms（<=0 按 999999 参与排序）。 */
    val startMs: Int = 0,
    /** 服务端确认解析到真实媒体流；直连兜底探测只能置 false。 */
    val verified: Boolean = false,
    /** 服务端测不出码率（如 MP4 无 bit_rate）；kbps<=0 时同样视为未知。 */
    val bitrateUnknown: Boolean = false,
    /** 是否已有探测结论（成功或明确失败）；未全部 probed 不能宣称“最优”。 */
    val probed: Boolean = false
)

// ---------------------------------------------------------------------------
// 片源统一排序规则（与 Web public/source-rank.js、docs/SOURCE-RANKING.md 对齐）
// 优先级：真实可播 > 有效分辨率 > 近优码率门槛 > 起播最快 > 同速比码率。
// ---------------------------------------------------------------------------

private val RANK_TIERS = intArrayOf(2160, 1080, 720, 480, 360, 240)
private val RANK_MIN_KBPS = mapOf(
    2160 to 8000, 1080 to 1800, 720 to 900, 480 to 450, 360 to 250, 240 to 120
)
private const val RANK_GATE_RATIO = 0.7
private const val RANK_SPEED_TIE_MS = 300
const val RANK_DEFAULT_START_MS = 999999

private fun capForBitrate(kbps: Int): Int {
    for (t in RANK_TIERS) if (kbps >= (RANK_MIN_KBPS[t] ?: 0)) return t
    return 240
}

/** 有效分辨率：实测码率低于该档最低合理码率就折算降档；码率未知不猜、不降档。 */
fun effectiveHeight(height: Int, kbps: Int): Int {
    if (height <= 0) return 0
    if (kbps <= 0) return height
    return minOf(height, capForBitrate(kbps))
}

fun effectiveHeight(line: Line): Int = effectiveHeight(line.height, line.kbps)

fun minKbpsForHeight(height: Int): Int {
    for (t in RANK_TIERS) if (height >= t) return RANK_MIN_KBPS[t] ?: 0
    return RANK_MIN_KBPS[240] ?: 120
}

/** 排序后的单条明细：除线路本身外保留有效档位/低码率/门槛出局标记，供测试与 UI 复用。 */
data class RankedLine(
    val line: Line,
    val effectiveHeight: Int,
    val bitrateUnknown: Boolean,
    val lowBitrate: Boolean,
    val gateExcluded: Boolean,
    val verifiedOk: Boolean
)

private data class RankEntry(
    val line: Line,
    val idx: Int,
    val effectiveHeight: Int,
    val bitrateUnknown: Boolean,
    val lowBitrate: Boolean,
    val verifiedOk: Boolean,
    val startMs: Int,
    var gateExcluded: Boolean = false
)

private fun rankEntry(line: Line, idx: Int): RankEntry {
    val h = if (line.height > 0) line.height else 0
    val kbps = if (line.kbps > 0) line.kbps else 0
    val eff = effectiveHeight(h, kbps)
    val start = if (line.startMs > 0) line.startMs else RANK_DEFAULT_START_MS
    return RankEntry(
        line = line,
        idx = idx,
        effectiveHeight = eff,
        bitrateUnknown = kbps <= 0,
        lowBitrate = kbps > 0 && eff > 0 && eff < h,
        verifiedOk = line.verified && h > 0,
        startMs = start
    )
}

private fun compareRankSpeed(a: RankEntry, b: RankEntry): Int {
    val d = a.startMs - b.startMs
    if (kotlin.math.abs(d) > RANK_SPEED_TIE_MS) return d
    if (b.line.kbps != a.line.kbps) return b.line.kbps - a.line.kbps
    return a.idx - b.idx
}

private fun sortRankGroup(group: List<RankEntry>): List<RankEntry> {
    val known = group.filter { !it.bitrateUnknown }
    val maxKbps = known.maxOfOrNull { it.line.kbps } ?: 0
    val eff = group.first().effectiveHeight
    val gate = if (maxKbps > 0) {
        maxOf(minKbpsForHeight(eff).toDouble(), RANK_GATE_RATIO * maxKbps)
    } else 0.0
    val near = known.filter { it.line.kbps.toDouble() >= gate }
        .sortedWith { a, b -> compareRankSpeed(a, b) }
    if (near.isNotEmpty()) {
        val unknown = group.filter { it.bitrateUnknown }
            .sortedWith { a, b -> compareRankSpeed(a, b) }
        val low = group.filter { !it.bitrateUnknown && it.line.kbps.toDouble() < gate }
            .sortedWith { a, b -> compareRankSpeed(a, b) }
        low.forEach { it.gateExcluded = true }
        return near + unknown + low
    }
    // 全组都低于门槛时（例如该档只有一条低码率源）整组按速度保留，不能让未知线路挤掉已测线路。
    return group.sortedWith { a, b -> compareRankSpeed(a, b) }
}

fun rankLinesMeasuredEntries(lines: List<Line>): List<RankedLine> {
    val all = lines.mapIndexed { i, l -> rankEntry(l, i) }
    val verified = all.filter { it.verifiedOk && !it.line.bad }
    val groups = LinkedHashMap<Int, MutableList<RankEntry>>()
    for (x in verified) groups.getOrPut(x.effectiveHeight) { mutableListOf() }.add(x)
    val orderedVerified = ArrayList<RankEntry>()
    for (h in groups.keys.sortedDescending()) orderedVerified.addAll(sortRankGroup(groups[h].orEmpty()))
    val verifiedIdx = verified.map { it.idx }.toSet()
    val rest = all.filter { it.idx !in verifiedIdx }
    val unverified = rest.filter { !it.line.bad }.sortedBy { it.idx }
    val bad = rest.filter { it.line.bad }.sortedBy { it.idx }
    return (orderedVerified + unverified + bad).map {
        RankedLine(
            line = it.line,
            effectiveHeight = it.effectiveHeight,
            bitrateUnknown = it.bitrateUnknown,
            lowBitrate = it.lowBitrate,
            gateExcluded = it.gateExcluded,
            verifiedOk = it.verifiedOk
        )
    }
}

/** 纯排序函数：不碰网络、不改输入，规则与 JS 共享模块逐条一致。 */
fun rankLinesMeasured(lines: List<Line>): List<Line> = rankLinesMeasuredEntries(lines).map { it.line }

/** 全部线路都有探测结论（成功或明确失败）才算测完；测完前不得宣称“最优”。 */
fun isRankComplete(lines: List<Line>): Boolean = lines.isNotEmpty() && lines.all { it.probed }

fun measuredHeightLabel(height: Int): String = when {
    height >= 2160 -> "4K"
    height > 0 -> "${height}P"
    else -> ""
}

/**
 * 线路卡实测主标签：`实测 1080P · 4.0Mbps · 0.6s`；
 * 低码率降档显示 `实测 1080P（码率偏低，折算 480P）`；测不出码率明确写“码率未知”。
 */
fun lineMeasuredLabel(line: Line): String {
    if (!line.verified || line.height <= 0) return ""
    val eff = effectiveHeight(line)
    val head = "实测 ${measuredHeightLabel(line.height)}"
    if (line.kbps > 0 && eff > 0 && eff < line.height) {
        return "$head（码率偏低，折算 ${measuredHeightLabel(eff)}）"
    }
    val parts = mutableListOf(head)
    parts += if (line.kbps > 0) String.format(Locale.US, "%.1fMbps", line.kbps / 1000.0) else "码率未知"
    if (line.startMs > 0) parts += String.format(Locale.US, "%.1fs", line.startMs / 1000.0)
    return parts.joinToString(" · ")
}
data class Detail(
    val item: Item,
    val lines: List<Line>,
    val desc: String,
    val actors: String = "",
    val director: String = "",
    val lang: String = ""
)

/** 分类页的内存缓存：同一切换条件 5 分钟内先出旧内容，再静默刷新。 */
data class CategorySnapshot(
    val items: List<Item>,
    val facets: ServerFacets,
    val alive: Int,
    val sources: Int,
    val at: Long
)

data class UpdateInfo(val versionCode: Int, val versionName: String, val apk: String, val notes: String)

/** 解析一份更新清单；缺 versionCode / 非 JSON 都算无效候选，不能当成“已是最新”提前收工。 */
fun parseUpdateInfo(raw: String?): UpdateInfo? {
    if (raw == null) return null
    return try {
        val j = JSONObject(raw)
        val vc = j.optInt("versionCode", 0)
        if (vc <= 0) null else UpdateInfo(
            vc, j.optString("versionName"), j.optString("apk"), j.optString("notes")
        )
    } catch (e: Exception) {
        null
    }
}

/**
 * 主清单和备用清单可能不同步：第一份能解析的清单未必最新，
 * 所以要遍历所有有效候选，取 versionCode 大于当前版本的最大者。
 */
fun pickLatestUpdate(candidates: List<UpdateInfo>, currentVersionCode: Int): UpdateInfo? =
    candidates.filter { it.versionCode > currentVersionCode }.maxByOrNull { it.versionCode }

fun looksMedia(url: String): Boolean {
    val u = url.lowercase()
    return u.contains(".m3u8") || u.contains(".mp4") || u.contains(".flv") || u.contains(".mkv")
}

// ---- 选集对齐：跨线路换线时用「集名/集号」匹配，不能拿序号硬对（否则缺集就播错集） ----

private val EP_DATE_RE = Regex("""第?\s*(\d{4})(\d{2})(\d{2})\s*期""")
private val EP_CN_RE = Regex("""第\s*(\d{1,4})\s*[集话話期]""")
private val EP_PREFIX_RE = Regex("""(?i)^\s*(?:ep|e)\s*[-_.]?\s*(\d{1,4})\s*$""")
private val EP_NUM_RE = Regex("""^\s*(\d{1,4})\s*[集话話期]?\s*$""")
private val EP_JUNK_RE = Regex("""[\s·:：\-_/\\\.（）()\[\]【】]+""")

private val EP_SEASON_RE = Regex("(?i)第\\s*(\\d{1,2}|[一二三四五六七八九十]{1,3})\\s*季|(?<![A-Za-z0-9])S(\\d{1,2})(?![0-9])")
private val EP_PART_RE = Regex("(上篇|下篇|中篇|上集|下集|前篇|后篇|上|中|下)")
private val EP_SPECIAL_RE = Regex("(?i)番外|特别篇|花絮|预告|彩蛋|(?<![A-Za-z])SP(?![A-Za-z])|OVA|OAD")
private val EP_NUMBERED_RE = Regex("第\\s*\\d{1,4}\\s*[集话話期]|(?i)^\\s*(?:ep|e)\\s*[-_.]?\\s*\\d{1,4}\\s*$|^\\s*\\d{1,4}\\s*$|\\d{1,4}\\s*[集话話期]")

/** 集名归一：保留季、集号、上下篇/特别篇。以前「第1集上/下」都变 n1 会撞号，
 *  解析不确定时宁可让 matchEpisode 返回 null，也不能自动把上集当下集播。 */
fun epKeyOf(name: String): String {
    val t = name.trim()
    if (t.isEmpty()) return ""
    val season = EP_SEASON_RE.find(t)?.let { m ->
        val raw = m.groupValues[1].ifEmpty { m.groupValues[2] }
        val n = raw.toIntOrNull() ?: cnNumber(raw)
        if (n > 0) "s$n:" else ""
    }.orEmpty()
    val part = when {
        Regex("上篇|上集|前篇|上$").containsMatchIn(t) -> "p上"
        Regex("下篇|下集|后篇|下$").containsMatchIn(t) -> "p下"
        Regex("中篇|中集").containsMatchIn(t) || t.endsWith("中") -> "p中"
        else -> ""
    }
    val isSpecial = EP_SPECIAL_RE.containsMatchIn(t)
    val core = when {
        EP_DATE_RE.find(t) != null -> EP_DATE_RE.find(t)!!.let { "d" + it.groupValues[1] + it.groupValues[2] + it.groupValues[3] }
        EP_CN_RE.find(t) != null -> "n" + EP_CN_RE.find(t)!!.groupValues[1].toInt()
        EP_PREFIX_RE.find(t) != null -> "n" + EP_PREFIX_RE.find(t)!!.groupValues[1].toInt()
        EP_NUM_RE.find(t) != null -> "n" + EP_NUM_RE.find(t)!!.groupValues[1].toInt()
        else -> "s" + t.replace(EP_JUNK_RE, "").lowercase()
    }
    val prefix = if (isSpecial) "x" else ""
    val specPart = if (isSpecial) EP_SPECIAL_RE.find(t)!!.value.lowercase() else ""
    return prefix + season + core + (if (specPart.isNotEmpty()) ":$specPart" else "") + (if (part.isNotEmpty()) ":$part" else "")
}

private fun cnNumber(raw: String): Int = raw.toIntOrNull() ?: run {
    val digits = mapOf('一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
    var n = 0; var cur = 0
    for (c in raw) {
        when (c) {
            '十' -> { cur = if (cur == 0) 10 else cur * 10; n += cur; cur = 0 }
            '百' -> { cur = if (cur == 0) 100 else cur * 100; n += cur; cur = 0 }
            else -> cur = digits[c] ?: 0
        }
    }
    n + cur
}

/** 在一条线路里找同一集：按季/集/上下篇身份；一条线路里有重复键说明集身份有歧义，
 *  返回 null（不出索引顶替，也不取第一个猜）。 */
fun matchEpisode(line: Line, epKey: String): Episode? {
    if (epKey.isEmpty()) return null
    val hits = line.eps.filter { epKeyOf(it.name) == epKey }
    return hits.singleOrNull()
}

data class PlayCandidate(val lineIdx: Int, val from: String, val ep: Episode)

/**
 * 播放候选：以 preferredLine 第 epIdx 集为基准到各线路找同一集；
 * preferredLine 永远排第一（用户点的线路必须真的先播），其余按直链优先排。
 * 电影/单集（preferredLine 只有 1 集）时，别的线路只有一个视频也算同一集。
 */
fun buildPlayCandidates(lines: List<Line>, preferredLine: Int, epIdx: Int): List<PlayCandidate> {
    if (lines.isEmpty()) return emptyList()
    val prefIdx = preferredLine.coerceIn(0, lines.lastIndex)
    val prefEp = lines[prefIdx].eps.getOrNull(epIdx)
    val refEp = prefEp ?: lines.maxByOrNull { it.eps.size }?.eps?.getOrNull(epIdx) ?: return emptyList()
    val key = epKeyOf(refEp.name)
    // 只有「像单部正片」的线路才允许拿另一条线路唯一的视频兜底；
    // 连续剧只有一集被收录、或另一条线路只有花絮时，绝不能把那个视频当成同一集播。
    fun featureLike(e: Episode?): Boolean {
        val n = e?.name?.trim().orEmpty()
        if (n.isEmpty() || EP_NUMBERED_RE.containsMatchIn(n)) return false
        return Regex("正片|完整版|电影|HD|BD|蓝光|国语|中字", RegexOption.IGNORE_CASE).containsMatchIn(n) ||
            !Regex("番外|花絮|预告|彩蛋|SP|OVA|OAD|特别", RegexOption.IGNORE_CASE).containsMatchIn(n)
    }
    val singleOk = prefEp != null && lines[prefIdx].eps.size == 1 && featureLike(prefEp)
    val pool = lines.indices.filter { !lines[it].bad }.ifEmpty { lines.indices.toList() }
    val hits = pool.mapNotNull { i ->
        val ep = matchEpisode(lines[i], key) ?: if (singleOk) lines[i].eps.singleOrNull()?.takeIf { featureLike(it) } else null
        if (ep != null) i to ep else null
    }
    val ordered = hits.sortedWith(
        compareByDescending<Pair<Int, Episode>> { it.first == prefIdx }
            .thenByDescending { looksMedia(it.second.url) }
    )
    val seen = HashSet<String>()
    return ordered.mapNotNull { (i, ep) ->
        if (seen.add(ep.url)) PlayCandidate(i, lines[i].from, ep) else null
    }
}

/**
 * 内置种子源：26 个采集源（2026-12-21 在原来 21 源上补了 ffzytv/juliang/wujin/yyzytv/taopian）。
 * 订阅拉取成功会用远程清单覆盖；拉取失败也至少能用这一份离线清单。
 */
val SEED: List<Source> = listOf(
    Source("s0", "光速资源", "http://api.guangsuapi.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "short" to "31"), 3569, "1:movie,2:series,3:variety,4:anime,6:movie,7:series,8:movie,9:movie,10:series,11:movie,12:movie,13:series,14:series,15:series,16:series,20:anime,21:series,22:series,23:series,24:doc,25:movie,31:short,32:movie,37:variety,38:variety,39:variety,40:variety,41:anime,42:anime,43:anime,49:short,51:short,52:series"),
    Source("s1", "非凡5", "http://ffzy5.tv/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "short" to "36"), 2727, "1:movie,2:series,3:variety,4:anime,6:movie,7:series,8:movie,9:movie,10:movie,11:series,12:movie,13:series,14:series,15:series,16:series,20:doc,21:series,22:series,23:series,24:series,25:variety,26:variety,27:variety,28:variety,29:anime,30:anime,31:anime,32:anime,33:anime,34:movie,36:short"),
    Source("s2", "360资源", "https://360zy.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "doc" to "27"), 1282, "1:movie,2:series,3:variety,4:anime,5:movie,6:movie,7:series,8:movie,9:movie,10:movie,11:series,12:movie,13:series,14:series,15:series,16:series,20:movie,22:movie,23:movie,24:movie,25:movie,26:movie,27:doc,28:movie,29:movie,30:series,31:series,32:series,33:series,34:variety,35:variety,36:variety,37:variety,38:anime,39:anime,40:anime,45:movie,46:short,51:short"),
    Source("s3", "百度资源", "https://api.apibdzy.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "doc" to "20"), 0, "1:movie,2:series,3:variety,4:anime,6:movie,7:series,8:movie,9:movie,10:movie,11:series,12:movie,13:series,14:series,15:series,16:series,17:series,18:series,19:series,20:doc,23:series,25:variety,26:variety,27:variety,28:variety,29:anime,30:anime,31:anime,39:movie,44:anime,45:anime,51:movie,54:short,63:anime,65:short"),
    Source("s4", "非凡资源", "https://api.ffzyapi.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "short" to "36"), 2508, "1:movie,2:series,3:variety,4:anime,6:movie,7:series,8:movie,9:movie,10:movie,11:series,12:movie,13:series,14:series,15:series,16:series,20:doc,21:series,22:series,23:series,24:series,25:variety,26:variety,27:variety,28:variety,29:anime,30:anime,31:anime,32:anime,33:anime,34:movie,36:short"),
    Source("s5", "猫眼资源", "https://api.maoyanapi.top/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "doc" to "27"), 738, "1:movie,2:series,3:variety,4:anime,5:movie,6:movie,7:series,8:movie,9:movie,10:movie,11:series,12:movie,13:series,14:series,15:series,16:series,20:movie,22:movie,23:movie,24:movie,25:movie,26:movie,27:doc,28:movie,29:movie,30:series,31:series,32:series,33:series,34:variety,35:variety,36:variety,37:variety,38:anime,39:anime,40:anime,45:movie,46:short,47:short,48:short,49:short,50:short,51:short,52:short,53:short,54:movie,55:anime"),
    Source("s6", "暴风资源", "https://bfzy2.tv/api.php/provide/vod", mapOf("movie" to "20", "series" to "30", "anime" to "39", "variety" to "45", "doc" to "28"), 0, "20:movie,21:movie,22:series,23:movie,24:movie,25:movie,26:series,27:movie,28:doc,29:movie,30:series,31:series,32:series,33:series,34:series,35:series,36:series,37:series,38:series,39:anime,40:anime,41:anime,42:anime,43:anime,44:anime,45:variety,46:variety,47:variety,48:variety,49:variety,50:movie,52:movie,58:short,68:series"),
    Source("s7", "魔都资源", "https://caiji.moduapi.cc/api.php/provide/vod", mapOf("movie" to "7", "series" to "8", "variety" to "9", "short" to "38"), 0, ""),
    Source("s8", "豪华资源", "https://hhzyapi.com/api.php/provide/vod", mapOf("movie" to "2", "series" to "1", "anime" to "17", "variety" to "27", "short" to "38"), 10247, "1:series,2:movie,3:series,4:series,5:series,6:series,7:series,8:movie,9:movie,10:movie,11:series,12:movie,13:movie,14:series,15:movie,16:doc,17:anime,20:series,23:movie,24:anime,25:anime,26:anime,27:variety,28:series,30:variety,31:variety,32:variety,33:variety,34:movie,35:movie,36:movie,37:movie,38:short,39:movie,50:short,52:short,53:series"),
    Source("s9", "爱奇艺资源", "https://iqiyizyapi.com/api.php/provide/vod", mapOf("movie" to "7", "series" to "8", "anime" to "40", "variety" to "9", "short" to "38"), 1509, "1:anime,2:anime,3:anime,4:anime,5:anime,6:anime,7:movie,8:series,9:variety,10:movie,11:series,12:movie,13:movie,14:movie,15:series,16:movie,17:movie,18:movie,19:movie,20:movie,21:movie,22:movie,23:movie,24:doc,25:movie,26:series,27:series,28:series,29:series,30:series,31:series,32:series,33:series,34:variety,35:variety,36:variety,37:variety,38:short,39:movie,40:anime,43:series"),
    Source("s10", "极速资源", "https://jszyapi.com/api.php/provide/vod", mapOf("movie" to "2", "series" to "1", "anime" to "17", "variety" to "27", "short" to "38"), 0, "1:series,2:movie,3:series,4:series,5:series,6:series,7:series,8:movie,9:movie,10:movie,11:series,12:movie,13:movie,14:series,15:movie,16:doc,17:anime,20:series,23:movie,24:anime,25:anime,26:anime,27:variety,28:series,30:variety,31:variety,32:variety,33:variety,34:movie,35:movie,36:movie,37:movie,38:short,39:movie,50:short,53:short,54:series"),
    Source("s11", "红牛资源", "https://www.hongniuzy2.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "doc" to "19", "short" to "30"), 1706, "1:movie,2:series,3:variety,4:anime,5:movie,6:series,7:movie,8:movie,9:movie,10:series,11:movie,12:series,13:series,14:series,15:series,16:series,17:series,18:series,19:doc,20:anime,21:movie,30:short,31:movie,36:anime,37:anime,38:anime,39:variety,40:variety,41:variety,42:variety,48:short,50:short,51:series"),
    Source("s12", "红牛3", "https://www.hongniuzy3.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "3", "doc" to "19", "short" to "30"), 1645, "1:movie,2:series,3:variety,4:anime,5:movie,6:series,7:movie,8:movie,9:movie,10:series,11:movie,12:series,13:series,14:series,15:series,16:series,17:series,18:series,19:doc,20:anime,21:movie,30:short,31:movie,36:anime,37:anime,38:anime,39:variety,40:variety,41:variety,42:variety,48:short,50:short,51:series"),
    Source("s13", "魔都2", "https://www.mdzyapi.com/api.php/provide/vod", mapOf("movie" to "7", "series" to "8", "variety" to "9", "short" to "38"), 0, ""),
    Source("s14", "千里资源", "https://www.qlys.cc/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "4", "variety" to "5", "short" to "3"), 1734, "1:movie,2:series,3:short,4:anime,5:variety,6:series,7:series,8:series,9:series,10:movie,11:movie,12:movie,13:movie,14:movie,15:series,16:series,17:doc,22:series,23:series,24:series"),
    Source("s15", "最大资源", "http://zuidazy.me/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "variety" to "3", "anime" to "4", "doc" to "20", "short" to "54"), 4655, "1:movie,2:series,3:variety,4:anime,6:movie,7:movie,8:movie,9:movie,10:movie,11:movie,12:movie,13:series,14:series,15:series,16:series,17:series,18:series,19:series,20:doc,23:series,25:variety,26:variety,27:variety,28:variety,29:anime,30:anime,31:anime,39:anime,44:anime,45:anime,54:short,62:movie,63:anime,65:short,66:short,68:short,69:short,70:movie,71:movie,75:short"),
    Source("s16", "金鹰资源", "http://jyzyapi.com/provide/vod/from/jinyingm3u8", mapOf("series" to "1", "movie" to "2", "doc" to "16", "anime" to "17", "variety" to "27", "short" to "30"), 0, "1:series,2:movie,3:series,4:series,5:series,6:series,7:series,9:movie,10:movie,11:movie,12:movie,13:movie,14:movie,15:movie,16:doc,17:anime,20:series,23:anime,24:anime,25:anime,26:anime,27:variety,28:series,30:short,36:variety,37:variety,38:variety,39:variety,40:short,41:short,42:short,43:short,44:short,45:short,46:short,48:short"),
    Source("s17", "虎牙资源", "https://huyazy.net/api.php/provide/vod", mapOf("series" to "1", "movie" to "2", "doc" to "16", "anime" to "17", "variety" to "27", "short" to "30"), 0, "1:series,2:movie,3:series,4:series,5:series,6:series,7:series,9:movie,10:movie,11:movie,12:movie,13:movie,14:movie,15:movie,16:doc,17:anime,20:series,23:anime,24:anime,25:anime,26:anime,27:variety,28:series,30:short,38:variety,39:variety,40:variety,41:variety,42:short,43:short,44:short,45:short,46:short,47:short,48:short,50:short"),
    Source("s18", "速播资源", "https://subocj.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "3", "variety" to "4", "doc" to "5", "short" to "27"), 19915, "1:movie,2:series,3:anime,4:variety,5:doc,6:movie,7:movie,8:movie,9:movie,10:movie,11:movie,12:movie,13:anime,14:series,15:series,16:series,17:series,18:series,20:series,21:series,24:anime,25:anime,26:anime,27:short,33:variety,34:variety,35:variety,36:variety,37:short,38:short,39:short,40:short,41:short,42:short,43:short,45:short"),
    Source("s19", "优酷资源", "https://api.ukuapi88.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "variety" to "3", "anime" to "4", "doc" to "24", "short" to "32"), 0, "1:movie,2:series,3:variety,4:anime,6:movie,7:movie,8:movie,9:movie,10:movie,11:movie,12:movie,13:series,14:series,15:series,16:series,20:anime,21:series,22:series,23:series,24:doc,32:short,33:movie,34:movie"),
    Source("s20", "豪虎资源", "https://haohuazy.com/api.php/provide/vod", mapOf("series" to "1", "movie" to "2", "doc" to "16", "anime" to "17", "variety" to "27", "short" to "38"), 0, "1:series,2:movie,3:series,4:series,5:series,6:series,7:series,9:movie,10:movie,11:movie,12:movie,13:movie,14:movie,15:movie,16:doc,17:anime,20:series,23:anime,24:anime,25:anime,26:anime,27:variety,28:series,30:variety,31:variety,32:variety,33:variety,34:movie,35:movie,36:movie,37:movie,38:short,45:short,46:short,47:short,48:short,49:short,50:short,51:short,53:short"),
    Source("ffzytv", "ffzy.tv", "http://ffzy.tv/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "variety" to "3", "anime" to "4", "short" to "36"), 0, "1:movie,2:series,3:variety,4:anime,6:movie,7:movie,8:movie,9:movie,10:movie,11:movie,12:movie,13:series,14:series,15:series,16:series,20:movie,21:series,22:series,23:series,24:series,25:variety,26:variety,27:variety,28:variety,29:anime,30:anime,31:anime,32:anime,33:anime,34:movie,36:short"),
    Source("juliang", "api.juliang.live", "https://api.juliang.live/api/provide/vod", mapOf("movie" to "1", "series" to "2", "anime" to "3", "variety" to "4", "short" to "5", "doc" to "115"), 0, "1:movie,2:series,3:anime,4:variety,5:short,6:,7:,101:movie,102:movie,103:movie,104:movie,105:movie,106:movie,107:movie,108:movie,109:movie,110:movie,111:movie,112:movie,113:movie,114:movie,115:doc,116:anime,117:movie,118:movie,119:movie,120:movie,190:movie,121:,122:movie,199:movie,191:,192:movie,201:series,202:series,203:series,204:series,205:series,206:series,207:series,299:series,208:doc,301:anime,302:anime,303:anime,304:anime,305:anime,306:anime,307:series,399:anime,401:variety,402:variety,403:variety,404:variety,405:variety,406:variety,407:,499:variety,501:short,502:short,503:short,504:short,505:short,506:series,599:short,590:short,601:,602:,603:,604:,605:,701:series"),
    Source("wujin", "api.wujinapi.com", "https://api.wujinapi.com/api.php/provide/vod", mapOf("movie" to "1", "series" to "2", "variety" to "3", "anime" to "4", "doc" to "21", "short" to "41"), 0, "1:movie,2:series,3:variety,4:anime,5:,6:movie,7:movie,8:movie,9:movie,10:movie,11:movie,12:movie,13:series,14:series,15:series,16:series,17:,18:,20:movie,21:doc,22:series,23:series,24:series,25:variety,26:variety,27:variety,28:variety,29:anime,30:anime,31:anime,32:movie,33:anime,34:movie,35:movie,36:movie,37:series,38:,39:,40:,41:short,42:anime,43:anime,44:,45:,46:movie,47:,48:,49:,50:,51:,52:,53:anime,54:,55:series,56:,57:,58:,59:,60:movie,61:series,62:short,63:series,64:"),
    Source("yyzytv", "api.yyzy-tv.vip", "https://api.yyzy-tv.vip/inc/api_mac10_all.php", mapOf("movie" to "1", "series" to "2", "variety" to "3", "anime" to "4", "short" to "83"), 0, "1:movie,2:series,3:variety,4:anime,5:movie,6:movie,7:movie,8:movie,9:movie,10:movie,11:movie,12:series,13:series,14:series,15:series,16:series,17:series,18:series,19:,20:movie,41:anime,54:series,61:movie,62:variety,63:variety,64:variety,65:variety,66:anime,67:anime,68:anime,69:anime,70:anime,78:,79:,80:,81:,83:short,94:,95:series,96:,97:series,98:,99:,100:,101:,102:,103:,104:,105:,106:,107:series,108:,109:,110:,111:,112:,113:,114:,115:,116:,117:series,118:series"),
    Source("taopian", "taopianapi.com", "https://taopianapi.com/cjapi/mc/vod/json.html", mapOf("anime" to "16515072", "variety" to "16449536", "series" to "16318464", "movie" to "15400960", "doc" to "1179648"), 0, "16515072:anime,16449536:variety,16384000:variety,16318464:series,16252928:variety,16187392:variety,16121856:series,16056320:variety,15990784:anime,15925248:anime,15859712:anime,15794176:series,15728640:series,15663104:series,15597568:series,15532032:series,15400960:movie,15335424:movie,15269888:movie,15204352:series,15138816:movie,15073280:anime,15007744:movie,14942208:movie,14876672:movie,14811136:movie,14614528:movie,14548992:movie,8388608:movie,1179648:doc"),
)
private const val UA =
    "Mozilla/5.0 (Linux; Android 11; M2007J3SC) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

fun norm(s: String): String =
    s.replace(Regex("[\\s·:：!！?？,，.。'’\"“”()（）\\[\\]【】《》\\-—_/\\\\|]"), "").lowercase()

/** 去掉片名末尾的语种版本，用来把「同一部片的粤语/国语/英语版」并成一张卡。 */
private val LANG_SUFFIX = Regex(
    "(?i)(?:[\\s·:：\\-—_]*(?:粤语|国语|普通话|英语|英文|日语|韩语|中字|中文字幕|双语|原声|国配|粤配)(?:版|配音|音轨|字幕)?)+\\s*$"
)

fun baseTitle(name: String): String = name.replace(LANG_SUFFIX, "").trim()

fun langOf(name: String): String = when {
    Regex("粤语|canto", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "粤语"
    Regex("国语|国配|mandarin", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "国语"
    Regex("普通话", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "普通话"
    Regex("英语|英文|english", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "英语"
    Regex("日语|japanese", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "日语"
    Regex("韩语|korean", RegexOption.IGNORE_CASE).containsMatchIn(name) -> "韩语"
    else -> ""
}

/** 片名 + 年份 + 粗分类。只留片名+年份会把《三体》剧版/动画版这类同名同年作品并成一张卡。 */
fun itemKey(item: Item): String =
    norm(baseTitle(item.name)) + "|" + item.year.take(4) + "|" + categoryKeyOf(item)

/**
 * 列表层把同片不同语种并成一张卡：
 * 主条目保留原片名，其它语种条目的 sid/id 收进 alts，详情页会一起展开线路。
 */
fun groupLanguageVariants(items: List<Item>): List<Item> {
    val groups = LinkedHashMap<String, MutableList<Item>>()
    items.forEach { item ->
        if (item.name.isBlank()) return@forEach
        groups.getOrPut(itemKey(item)) { mutableListOf() }.add(item)
    }
    val out = groups.values.map { group ->
        val main = group.firstOrNull { baseTitle(it.name) == it.name.trim() } ?: group.first()
        val extra = group.filter { it !== main }
            .flatMap { listOf(it.sid to it.id) + it.alts }
        val extraLangs = group.filter { it !== main }
            .mapNotNull { v ->
                val lg = langOf(v.name)
                if (lg.isBlank()) null else "${v.sid}:${v.id}" to lg
            }.toMap()
        main.copy(
            alts = (main.alts + extra)
                .filter { it.first.isNotBlank() && it.second.isNotBlank() }
                .distinct(),
            altLangs = main.altLangs + extraLangs
        )
    }
    return out
}

object Cms {
    fun url(api: String, t: String = "", pg: Int = 1, wd: String = "", ids: String = ""): String {
        val sb = StringBuilder(api)
        sb.append(if (api.contains("?")) "&" else "?")
        sb.append("ac=").append(if (ids.isNotEmpty()) "detail" else "videolist")
        if (ids.isNotEmpty()) sb.append("&ids=").append(ids) else sb.append("&pg=").append(pg)
        if (t.isNotEmpty()) sb.append("&t=").append(t)
        if (wd.isNotEmpty()) sb.append("&wd=").append(URLEncoder.encode(wd, "UTF-8"))
        return sb.toString()
    }

    fun parseList(json: String?, sid: String): List<Item> {
        if (json == null) return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("list") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = j.optString("vod_id")
                val name = j.optString("vod_name")
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                Item(
                    id = id,
                    sid = sid,
                    name = name,
                    pic = j.optString("vod_pic"),
                    year = j.optString("vod_year"),
                    remarks = j.optString("vod_remarks"),
                    type = j.optString("type_name"),
                    area = j.optString("vod_area"),
                    score = j.optString("vod_score").toDoubleOrNull() ?: 0.0,
                    tags = j.optString("vod_class")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun parseDetail(json: String?, sid: String): Detail? {
        if (json == null) return null
        return try {
            val arr = JSONObject(json).optJSONArray("list") ?: return null
            if (arr.length() == 0) return null
            val j = arr.getJSONObject(0)
            val item = Item(
                id = j.optString("vod_id"),
                sid = sid,
                name = j.optString("vod_name"),
                pic = j.optString("vod_pic"),
                year = j.optString("vod_year"),
                remarks = j.optString("vod_remarks"),
                type = j.optString("type_name"),
                area = j.optString("vod_area"),
                score = j.optString("vod_score").toDoubleOrNull() ?: 0.0,
                lang = j.optString("vod_lang"),
                tags = j.optString("vod_class")
            )
            val froms = j.optString("vod_play_from").split("\$\$\$")
            val urls = j.optString("vod_play_url").split("\$\$\$")
            val lines = ArrayList<Line>()
            for (k in froms.indices) {
                val raw = urls.getOrNull(k) ?: continue
                if (raw.isBlank()) continue
                val eps = raw.split("#").mapNotNull { seg ->
                    if (seg.isBlank()) return@mapNotNull null
                    val p = seg.split("\$", limit = 2)
                    val nm = p.getOrNull(0)?.trim().orEmpty()
                    val u = p.getOrNull(1)?.trim().orEmpty()
                    if (!u.startsWith("http")) null else Episode(nm.ifBlank { "播放" }, u)
                }
                if (eps.isNotEmpty()) {
                    lines.add(Line(froms[k].ifBlank { "线路${k + 1}" }, eps))
                }
            }
            val desc = cleanText(j.optString("vod_content"))
            // 优先把直链 m3u8/mp4 的线路排在前面：很多源的前一条线路是网页播放页，播放器打不开
            val ordered = lines.sortedByDescending { l ->
                l.eps.count { looksMedia(it.url) }.toFloat() / l.eps.size.coerceAtLeast(1)
            }
            Detail(
                item,
                ordered,
                desc,
                actors = j.optString("vod_actor"),
                director = j.optString("vod_director"),
                lang = j.optString("vod_lang")
            )
        } catch (e: Exception) {
            null
        }
    }
}

/** 采集站的简介常带 &nbsp; / HTML 标签；正文里别把实体原样丢给用户。 */
fun cleanText(raw: String): String = raw
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace(Regex("<[^>]+>"), " ")
    .replace(Regex("\\s+"), " ")
    .trim()

object Repo {
    private const val HOME_PAGES = 2
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    /** 搜索只等 3.6 秒：慢源不拖住整页，先回来的先显示。 */
    private val searchHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(2800, TimeUnit.MILLISECONDS)
        .callTimeout(3600, TimeUnit.MILLISECONDS)
        .build()

    /** 分类：源站多、量大，允许 5.5 秒把子分类拉全；详情用更短的 detailHttp。 */
    private val pageHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(4500, TimeUnit.MILLISECONDS)
        .callTimeout(5500, TimeUnit.MILLISECONDS)
        .build()

    /** 详情：单源最多 4 秒，点开即播优先。 */
    private val detailHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(3500, TimeUnit.MILLISECONDS)
        .callTimeout(4000, TimeUnit.MILLISECONDS)
        .build()

    /** 线路体检：只拉第一集的前 1KB，2 秒没回应就判坏。 */
    private val probeHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1000, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .callTimeout(2000, TimeUnit.MILLISECONDS)
        .build()

    var sources by androidx.compose.runtime.mutableStateOf(SEED)
        private set

    var subState by androidx.compose.runtime.mutableStateOf("内置源 · ${SEED.size} 个")
        private set
    var homeItems by androidx.compose.runtime.mutableStateOf<List<Item>>(emptyList())
        private set
    var serverGroups by androidx.compose.runtime.mutableStateOf<List<ServerGroup>>(emptyList())
        private set
    var serverCategories by androidx.compose.runtime.mutableStateOf<List<ServerCategory>>(emptyList())
        private set
    var serverSourceCount by androidx.compose.runtime.mutableStateOf(0)
        private set

    /** 界面上统一用这个数：连上 PC 时以服务端 27 源为准，离线才显示手机内置 26 源。 */
    fun sourceCount(): Int = if (serverSourceCount > 0) serverSourceCount else sources.size
    var serverFeed by androidx.compose.runtime.mutableStateOf<List<Item>>(emptyList())
        private set
    var serverHomeReady by androidx.compose.runtime.mutableStateOf(false)
        private set
    var homeLoading by androidx.compose.runtime.mutableStateOf(false)
    var loadingMore by androidx.compose.runtime.mutableStateOf(false)
    /** 首页加载轮次：每开始一轮（本地/服务端/加载更多）+1，提交前对不上号就丢弃，
     *  避免晚到的离线结果覆盖服务端首页或更新的一轮结果。 */
    private val homeLock = Any()
    private var homeGen = 0L
    /** 并发本地首页加载计数：旧轮次先结束时不能把仍在跑的轮次的 loading 状态清掉。 */
    private val homeLoadingCount = java.util.concurrent.atomic.AtomicInteger(0)
    private var nextHomePage = HOME_PAGES + 1
        private set
    var update by androidx.compose.runtime.mutableStateOf<UpdateInfo?>(null)
        private set
    private var homeCache: List<Item> = emptyList()
    private var homeCacheAt: Long = 0L
    private var homeCuratedCache: Boolean = false
    private val categoryCache = mutableMapOf<String, CategorySnapshot>()
    private val detailCache = mutableMapOf<String, Pair<Long, Detail>>()
    private var cacheCtx: Context? = null
    private var sourcePrefs: SharedPreferences? = null
    private var syncedSources: List<Source>? = null

    /** 本机自定义源；内置 SEED 只读，不会写回订阅。 */
    var customSources by androidx.compose.runtime.mutableStateOf<List<Source>>(emptyList())
        private set

    /** 启动时读本地缓存，第二次开 App 秒开 */
    fun init(ctx: Context) {
        cacheCtx = ctx.applicationContext
        Library.init(ctx.applicationContext)
        sourcePrefs = ctx.applicationContext.getSharedPreferences("yingyin_sources", Context.MODE_PRIVATE)
        loadCustomSources()
        sources = mergeSources(SEED)
        // 远程订阅成功时落盘一份快照；断网重启时先读回它，不能掉回内置种子源。
        sourcePrefs?.getString("subSnapshot", null)?.let { snap ->
            parseSub(snap)?.takeIf { it.isNotEmpty() }?.let { list ->
                syncedSources = list
                sources = mergeSources(list)
                val at = sourcePrefs?.getLong("subAt", 0L) ?: 0L
                val whenText = if (at > 0L) java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(at)) else "上次"
                subState = "上次订阅 · ${sources.size} 个源（$whenText）"
            }
        }
        val sp = ctx.getSharedPreferences("yingyin", Context.MODE_PRIVATE)
        val raw = sp.getString("home", null) ?: return
        homeCacheAt = sp.getLong("homeAt", 0L)
        homeCuratedCache = sp.getBoolean("homeCurated", false)
        homeCache = try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                Item(
                    id = j.optString("id"), sid = j.optString("sid"), name = j.optString("name"),
                    pic = j.optString("pic"), hpic = j.optString("hpic"), year = j.optString("year"),
                    remarks = j.optString("remarks"),
                    type = j.optString("type"), area = j.optString("area"),
                    score = j.optDouble("score", 0.0), srcs = j.optInt("srcs", 1),
                    lang = j.optString("lang"), tags = j.optString("tags"),
                    alts = buildList {
                        val a = j.optJSONArray("alts") ?: org.json.JSONArray()
                        for (ai in 0 until a.length()) {
                            val p = a.optJSONArray(ai) ?: continue
                            add(p.optString(0) to p.optString(1))
                        }
                    },
                    altLangs = buildMap {
                        val a = j.optJSONObject("altLangs") ?: JSONObject()
                        a.keys().forEach { k -> put(k, a.optString(k)) }
                    },
                    // 首页缓存也要存完整来源身份；否则重启离线后详情只能退化成按片名重新搜索。
                    entries = buildList {
                        val e = j.optJSONArray("entries") ?: org.json.JSONArray()
                        for (ei in 0 until e.length()) {
                            val o = e.optJSONObject(ei) ?: continue
                            add(EntryRef(o.optInt("s", -1), o.optString("id"), o.optString("name"), o.optString("key"), o.optString("api")))
                        }
                    }
                )
            }
        } catch (e: Exception) { emptyList() }
        // 旧版本只缓存了每个源第一页（约 100 部），升级后强制刷新一次
        if (homeCache.size < 260) homeCacheAt = 0L
        // 缓存先上屏：首帧不再等“服务器探测 + 片源汇总”。
        if (homeCache.isNotEmpty()) {
            homeItems = groupLanguageVariants(homeCache).filter { Library.showPrivate || !isPrivateItem(it) }
        }
    }

    fun cachedHome(): List<Item> = groupLanguageVariants(homeCache)

    fun categoryCacheKey(cat: String, genre: String, area: String, year: String, sort: String): String =
        "$cat|$genre|$area|$year|$sort"

    fun cachedCategory(key: String): CategorySnapshot? {
        val hit = categoryCache[key] ?: return null
        return if (System.currentTimeMillis() - hit.at < 5 * 60_000L) hit else null
    }

    fun saveCategory(key: String, items: List<Item>, facets: ServerFacets, alive: Int, sources: Int) {
        if (items.isEmpty()) return
        if (categoryCache.size > 24) {
            val oldest = categoryCache.minByOrNull { it.value.at }?.key
            if (oldest != null) categoryCache.remove(oldest)
        }
        categoryCache[key] = CategorySnapshot(items, facets, alive, sources, System.currentTimeMillis())
    }

    fun cachedDetail(item: Item): Detail? {
        val key = "${item.sid}:${item.id}:${item.name}"
        val hit = detailCache[key] ?: return null
        return if (System.currentTimeMillis() - hit.first < 10 * 60_000L) hit.second else null
    }

    fun saveDetail(item: Item, detail: Detail) {
        if (detail.lines.isEmpty()) return
        if (detailCache.size > 30) {
            val oldest = detailCache.minByOrNull { it.value.first }?.key
            if (oldest != null) detailCache.remove(oldest)
        }
        detailCache["${item.sid}:${item.id}:${item.name}"] = System.currentTimeMillis() to detail
    }

    private fun saveCache(ctx: Context, items: List<Item>, curated: Boolean = false) {
        try {
            val arr = org.json.JSONArray()
            items.forEach { it ->
                arr.put(JSONObject().apply {
                    put("id", it.id); put("sid", it.sid); put("name", it.name)
                    put("pic", it.pic); put("hpic", it.hpic); put("year", it.year); put("remarks", it.remarks)
                    put("type", it.type); put("area", it.area)
                    put("score", it.score); put("srcs", it.srcs)
                    put("lang", it.lang); put("tags", it.tags)
                    put("alts", org.json.JSONArray().apply {
                        it.alts.forEach { (s, id) -> put(org.json.JSONArray().put(s).put(id)) }
                    })
                    put("altLangs", JSONObject().apply {
                        it.altLangs.forEach { (k, v) -> put(k, v) }
                    })
                    put("entries", org.json.JSONArray().apply {
                        it.entries.forEach { e ->
                            put(JSONObject().apply {
                                put("s", e.s); put("id", e.id); put("name", e.name); put("key", e.key); put("api", e.api)
                            })
                        }
                    })
                })
            }
            ctx.getSharedPreferences("yingyin", Context.MODE_PRIVATE).edit()
                .putString("home", arr.toString()).putLong("homeAt", homeCacheAt)
                .putBoolean("homeCurated", curated).apply()
        } catch (e: Exception) { }
    }

    private fun text(url: String): String? = fetch(http, url)

    private fun fetch(client: OkHttpClient, url: String): String? = try {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (t: Throwable) {
        null
    }

    /** 搜索专用：协程取消时能真正 cancel OkHttp call，连续换关键词不会占满线程池。 */
    private suspend fun fetchAsync(client: OkHttpClient, url: String): String? =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(Request.Builder().url(url).header("User-Agent", UA).build())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: java.io.IOException) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val body = try {
                        if (response.isSuccessful) response.body?.string() else null
                    } catch (_: Throwable) {
                        null
                    } finally {
                        response.close()
                    }
                    if (cont.isActive) cont.resume(body)
                }
            })
        }

    private fun parseSub(raw: String): List<Source>? {
        return try {
            val arr = JSONObject(raw).optJSONArray("sources") ?: return null
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                val api = j.optString("api")
                if (api.isBlank()) null else {
                    val catsObj = j.optJSONObject("cats")
                    val cats = if (catsObj == null) emptyMap() else buildMap {
                        for (k in catsObj.keys()) {
                            val v = catsObj.optString(k)
                            if (v.isNotBlank()) put(k, v)
                        }
                    }
                    val mapObj = j.optJSONObject("map")
                    val typeMap = if (mapObj == null) "" else buildList {
                        for (k in mapObj.keys()) add("$k:${mapObj.optString(k)}")
                    }.joinToString(",")
                    Source(
                        j.optString("key", "s$i"),
                        // sub.json v5 起显示名在 display_name，name 已废弃（域名在 host）。
                        // 老版本订阅（v3/v4）仍然只有 name，保留兜底以免显示成「源N」。
                        j.optString("display_name").ifBlank { j.optString("name", "源$i") },
                        api,
                        cats,
                        j.optInt("ms", 0),
                        typeMap
                    )
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun sourceKey(api: String) = api.trim().trimEnd('/').lowercase()

    /** 自定义源排最前；地址去重，避免首页重复请求。 */
    private fun mergeSources(base: List<Source>): List<Source> {
        val out = LinkedHashMap<String, Source>()
        // 用户自己加的源排在最前，方便找到、编辑和删除；同名接口以内置源为准。
        customSources.forEach { out[sourceKey(it.api)] = it }
        base.forEach { if (!out.containsKey(sourceKey(it.api))) out[sourceKey(it.api)] = it }
        return out.values.toList()
    }

    private fun loadCustomSources() {
        val raw = sourcePrefs?.getString("custom", "[]") ?: return
        customSources = try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.optJSONObject(i) ?: return@mapNotNull null
                val api = j.optString("api")
                if (api.isBlank()) return@mapNotNull null
                Source(
                    key = j.optString("key", "c$i"),
                    name = j.optString("name", "自定义源"),
                    api = api,
                    custom = true
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun persistCustomSources() {
        val arr = JSONArray()
        customSources.forEach { s ->
            arr.put(JSONObject().apply {
                put("key", s.key)
                put("name", s.name)
                put("api", s.api)
            })
        }
        sourcePrefs?.edit()?.putString("custom", arr.toString())?.apply()
    }

    private fun refreshSources() {
        sources = mergeSources(syncedSources ?: SEED)
        homeCacheAt = 0L
        synchronized(searchCacheLock) { searchCache.clear() }
    }

    fun normalizeSourceApi(raw: String): String {
        var s = raw.trim()
        if (s.isBlank()) return s
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        return s
    }

    /**
     * 自定义源只做本机保存：内置 SEED 和远程订阅都不会被改写。
     * key == null 表示新增；返回 null 表示保存成功，否则返回给界面看的错误。
     */
    fun saveCustomSource(key: String?, name: String, api: String): String? {
        val n = name.trim()
        val a = normalizeSourceApi(api)
        if (n.isBlank()) return "名字不能为空"
        if (a.isBlank()) return "接口地址不能为空"
        val dup = sources.any {
            it.key != key && sourceKey(it.api) == sourceKey(a)
        }
        if (dup) return "这个源已经在列表里了"
        val newKey = key ?: "c${System.currentTimeMillis()}"
        val source = Source(newKey, n, a, custom = true)
        customSources = if (key == null) {
            customSources + source
        } else {
            customSources.map { if (it.key == key) source.copy(key = it.key) else it }
        }
        refreshSources()
        persistCustomSources()
        return null
    }

    fun removeCustomSource(key: String) {
        customSources = customSources.filterNot { it.key == key }
        refreshSources()
        persistCustomSources()
    }

    /**
     * 测试源分两步：先只拉第一页验目录（能解析出片名就算目录通过），
     * 再取详情第一条视频用现成 probeLines/peekBody 验媒体（只读前 1KB，不下载整集）。
     * 目录通过就允许保存；播放失败/未验证只作为状态展示，不拦保存。
     */
    suspend fun testSource(api: String): SourceTest = withContext(Dispatchers.IO) {
        val a = normalizeSourceApi(api)
        if (a.isBlank()) {
            val msg = "接口地址不能为空"
            return@withContext SourceTest(
                false, msg, 0L,
                catalogOk = false, catalogMessage = msg,
                playbackOk = null, playbackMessage = "未测播放"
            )
        }
        val started = System.currentTimeMillis()
        val raw = text(Cms.url(a, pg = 1))
        val ms = System.currentTimeMillis() - started
        if (raw == null) {
            val msg = "连不上，检查地址、网络或 HTTPS"
            return@withContext SourceTest(
                false, msg, ms,
                catalogOk = false, catalogMessage = msg,
                playbackOk = null, playbackMessage = "目录不可用，未测播放"
            )
        }
        val list = Cms.parseList(raw, "test")
        if (list.isEmpty()) {
            val msg = "接口能打开，但没解析到片库；需要 Apple CMS 格式（ac=videolist）"
            return@withContext SourceTest(
                false, msg, ms,
                catalogOk = false, catalogMessage = msg,
                playbackOk = null, playbackMessage = "目录为空，未测播放"
            )
        }
        val catalogMsg = "连接成功，第一页 ${list.size} 部"
        val playStarted = System.currentTimeMillis()
        var playbackOk: Boolean? = null
        var playbackMsg = ""
        try {
            val first = list.first()
            // 用第一条片子的详情找第一条视频：详情只取这一条，避免把整个源扫一遍。
            val detailRaw = fetch(detailHttp, Cms.url(a, ids = first.id))
            val detail = Cms.parseDetail(detailRaw, "test")
            val firstLine = detail?.lines?.firstOrNull { it.eps.isNotEmpty() }
            val ep = firstLine?.eps?.firstOrNull { looksMedia(it.url) } ?: firstLine?.eps?.firstOrNull()
            if (firstLine == null || ep == null) {
                playbackOk = null
                playbackMsg = "详情里没找到可测视频（未验证播放）"
            } else {
                // probeLines 内部就是 Range 请求 + peekBody 前 1KB 判断是否真为媒体流。
                val probed = withTimeoutOrNull(4_500L) {
                    probeLines(listOf(firstLine.copy(eps = listOf(ep))))
                }?.firstOrNull()
                playbackOk = when {
                    probed == null -> null
                    probed.bad -> false
                    else -> true
                }
                playbackMsg = when (playbackOk) {
                    true -> "第一条视频可读（${ep.name} · ${probed?.latency ?: 0}ms）"
                    false -> "第一条视频打不开或不是媒体流（${ep.name}）"
                    else -> "播放测试超时（未验证播放）"
                }
            }
        } catch (_: Throwable) {
            // 目录已通过，播放测试异常只记为失败状态，不能把整个测试判成目录失败。
            playbackOk = false
            playbackMsg = "播放测试出错，无法确认媒体可读"
        }
        SourceTest(
            ok = true,
            message = catalogMsg,
            ms = ms,
            catalogOk = true,
            catalogMessage = catalogMsg,
            playbackOk = playbackOk,
            playbackMessage = playbackMsg,
            playbackMs = System.currentTimeMillis() - playStarted
        )
    }

    suspend fun sync(urls: List<String>): Boolean = withContext(Dispatchers.IO) {
        for (u in urls) {
            val raw = text(u) ?: continue
            val list = parseSub(raw) ?: continue
            if (list.isNotEmpty()) {
                // 远程订阅可能还是旧版；内置 26 源不能被它缩回去。
                // 以 API 去重，远程的同名源优先（带 cats / ms），其余保留内置源。
                val merged = LinkedHashMap<String, Source>()
                SEED.forEach { merged[it.api.trim().trimEnd('/').lowercase()] = it }
                list.forEach { remote ->
                    val k = remote.api.trim().trimEnd('/').lowercase()
                    val base = merged[k]
                    merged[k] = remote.copy(
                        cats = remote.cats.ifEmpty { base?.cats ?: emptyMap() },
                        typeMap = remote.typeMap.ifBlank { base?.typeMap ?: "" },
                        ms = if (remote.ms == 0) base?.ms ?: 0 else remote.ms
                    )
                }
                syncedSources = merged.values.toList()
                sources = mergeSources(syncedSources!!)
                synchronized(searchCacheLock) { searchCache.clear() }
                subState = "远程订阅 · ${sources.size} 个源"
                homeCacheAt = 0L   // 源变了，首页缓存作废
                persistSubSnapshot(syncedSources!!)
                return@withContext true
            }
        }
        // 订阅拿不到时保留上次成功的快照（内存或磁盘），既不回退种子，也告诉用户是旧数据。
        val kept = syncedSources?.size ?: 0
        subState = if (kept > 0) "上次订阅 · $kept 个源（订阅不可达）" else "内置源 · ${sources.size} 个（订阅不可达）"
        false
    }

    /** 把最近一次有效订阅按 parseSub 认得的格式落盘，断网重启可直接恢复。 */
    private fun persistSubSnapshot(list: List<Source>) {
        try {
            val arr = JSONArray()
            list.forEach { s ->
                arr.put(JSONObject().apply {
                    put("key", s.key); put("name", s.name); put("display_name", s.name); put("api", s.api)
                    put("ms", s.ms); put("host", "")
                    put("cats", JSONObject().apply { s.cats.forEach { (k, v) -> put(k, v) } })
                    put("map", JSONObject().apply {
                        s.typeMap.split(',').forEach { row ->
                            val p = row.split(':', limit = 2)
                            if (p.size == 2 && p[1].isNotBlank()) put(p[0], p[1])
                        }
                    })
                })
            }
            sourcePrefs?.edit()?.putString("subSnapshot", JSONObject().put("sources", arr).toString())
                ?.putLong("subAt", System.currentTimeMillis())?.apply()
        } catch (_: Exception) { }
    }

    suspend fun checkUpdate(urls: List<String>): UpdateInfo? = withContext(Dispatchers.IO) {
        // 主清单和备用清单可能新旧不一致：不能解析到第一份有效清单就返回，
        // 要把所有地址都看完，取 versionCode 最大的那个。
        val candidates = ArrayList<UpdateInfo>()
        for (u in urls) {
            val raw = text(u) ?: continue
            parseUpdateInfo(raw)?.let { candidates.add(it) }
        }
        val best = pickLatestUpdate(candidates, BuildConfig.VERSION_CODE)
        update = best
        best
    }

    /** 开始新一轮首页加载：返回本轮编号；旧轮次在提交前对不上号就丢弃。 */
    private fun beginHomeLoad(): Long = synchronized(homeLock) { ++homeGen }

    /** 只有仍是当前轮次才提交首页状态；服务端首页已接管时，本地离线结果默认不再提交。 */
    private fun commitHome(gen: Long, allowServerReady: Boolean = false, commit: () -> Unit): Boolean =
        synchronized(homeLock) {
            if (gen != homeGen) return false
            if (!allowServerReady && serverHomeReady) return false
            commit()
            true
        }

    /** 优先用 PC 放映厅：分类、推荐、搜索、详情全部同源。PC 不在线就完全走本地源。 */
    suspend fun loadServerHome(): Boolean = withContext(Dispatchers.IO) {
        if (!ServerApi.probe()) {
            serverSourceCount = 0
            serverHomeReady = false
            return@withContext false
        }
        val groups = ServerApi.curated()
        if (groups.isEmpty()) return@withContext false
        val cats = ServerApi.meta()
        val n = ServerApi.sourceCount()
        val all = groupLanguageVariants(groups.flatMap { it.items })
            .filter { Library.showPrivate || !isPrivateItem(it) }
        // 服务端首页是一次新轮次：在同一把锁里让在途离线轮次作废并接管首页状态。
        val gen = synchronized(homeLock) {
            val g = ++homeGen
            serverGroups = groups
            serverCategories = cats
            serverSourceCount = n
            serverHomeReady = true
            if (all.isNotEmpty()) homeItems = all
            g
        }
        if (all.isNotEmpty()) {
            // 把今日冷门落盘：下次 PC 不在线时，首页仍显示上次的冷门片单，而不是“最新流”里的足球/短剧。
            cacheCtx?.let { saveCache(it, all, curated = true) }
        }
        val feedItems = ServerApi.list("home", 1)?.items.orEmpty()
        serverFeed = feedItems
        if (feedItems.isNotEmpty()) {
            val feed = groupLanguageVariants(feedItems)
                .filter { Library.showPrivate || !isPrivateItem(it) }
            if (feed.isNotEmpty()) {
                commitHome(gen, allowServerReady = true) { homeItems = merge(all + feed) }
            }
        }
        true
    }

    /** 离线兜底：手机片库没有服务端片单时，也按日期从本地首页缓存里随机挑几部，
     *  只挑片名/类型不明显的条目，避免首页又变成“最新上线”列表。 */
    fun localHomeGroups(): List<ServerGroup> {
        if (homeItems.isEmpty()) return emptyList()
        // 上次连上 PC 时缓存下来的冷门片单：离线优先原样显示，别回退到“最新流”。
        if (homeCuratedCache) return listOf(ServerGroup("all", "上次的冷门", homeItems.take(20)))
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val bad = listOf("解说", "预告", "花絮", "特辑", "幕后", "短剧", "合集", "片段", "抢先")
        val cats = listOf(
            "movie" to "电影", "series" to "电视剧", "anime" to "动漫", "doc" to "纪录片"
        )
        return cats.mapNotNull { (cat, name) ->
            val pool = homeItems
                .filter { categoryKeyOf(it) == cat }
                .filter { it.name.length >= 2 && bad.none { w -> it.name.contains(w) } }
                .filter { it.score >= 7.0 }
                // 首页缓存是很杂的“最新”流：只认明确类型，别把足球/篮球/情感短剧当成电影
                .filter {
                    val raw = "${it.type} ${it.remarks}"
                    when (cat) {
                        "movie" -> listOf("电影", "剧情片", "喜剧片", "动作片", "爱情片", "科幻片", "悬疑片", "犯罪片", "战争片", "恐怖片", "动画电影").any { w -> raw.contains(w) }
                        "series" -> listOf("剧", "电视剧", "连续剧", "美剧", "韩剧", "日剧", "港剧", "台剧").any { w -> raw.contains(w) }
                        "anime" -> listOf("动漫", "动画", "番剧", "国漫", "日漫").any { w -> raw.contains(w) }
                        else -> raw.contains("纪录") || raw.contains("记录")
                    }
                }
                .filter { it.year.toIntOrNull()?.let { y -> y in 1950..2023 } == true }
                .distinctBy { it.name }
                .sortedBy { (day + "|" + cat + "|" + it.name).hashCode() }
                .take(5)
            if (pool.isEmpty()) null else ServerGroup(cat, name, pool)
        }
    }

    suspend fun home(t: String = "", force: Boolean = false): List<Item> = coroutineScope {
        // 每轮本地加载都有编号：晚到的旧轮次、或服务端已接管后的离线结果都不能覆盖当前首页。
        val gen = beginHomeLoad()
        if (t.isBlank() && !force && homeCache.isNotEmpty() && System.currentTimeMillis() - homeCacheAt < 10 * 60_000L) {
            val safe = groupLanguageVariants(homeCache).filter { Library.showPrivate || !isPrivateItem(it) }
            commitHome(gen) { homeItems = safe }
            return@coroutineScope safe
        }
        val src = sources
        val acc = java.util.Collections.synchronizedList(mutableListOf<Item>())
        homeLoadingCount.incrementAndGet()
        homeLoading = true
        try {
            val jobs = src.map { s ->
                async(Dispatchers.IO) {
                    // 首页一次多拉几页，避免只显示每个源第一页的 100 多部
                    val part = ArrayList<Item>()
                    for (pg in 1..HOME_PAGES) {
                        val page = Cms.parseList(text(Cms.url(s.api, t = t, pg = pg)) ?: "", s.key)
                        if (page.isEmpty()) break
                        part.addAll(page)
                    }
                    if (part.isNotEmpty()) {
                        acc.addAll(part)
                        // 有多少先显示多少；但只有本轮仍是当前轮次且服务端没接管时才上屏。
                        commitHome(gen) {
                            homeItems = merge(acc.toList()).filter { Library.showPrivate || !isPrivateItem(it) }
                        }
                    }
                }
            }
            jobs.awaitAll()
        } finally {
            if (homeLoadingCount.decrementAndGet() <= 0) homeLoading = false
        }
        val all = merge(acc.toList())
        val merged = all.filter { Library.showPrivate || !isPrivateItem(it) }
        // 提交前再核对轮次/来源：PC 放映厅已先返回时，本地旧结果不再覆盖它。
        if (!commitHome(gen) { homeItems = merged }) return@coroutineScope homeItems
        nextHomePage = HOME_PAGES + 1
        if (t.isBlank() && all.isNotEmpty()) {
            // 缓存保留完整集合，展示层再按开关隐藏；否则开了私密后缓存里永远没有私密条目。
            homeCache = all
            homeCacheAt = System.currentTimeMillis()
            cacheCtx?.let { saveCache(it, all) }
        }
        merged
    }

    /** 分类“全部”的后续页：按页码直接向各源要，不复用首页第一页。 */
    suspend fun homePage(page: Int): List<Item> = supervisorScope {
        val acc = java.util.Collections.synchronizedList(mutableListOf<Item>())
        sources.map { s ->
            async(Dispatchers.IO) {
                val part = Cms.parseList(fetch(pageHttp, Cms.url(s.api, pg = page)) ?: "", s.key)
                if (part.isNotEmpty()) acc.addAll(part)
            }
        }.awaitAll()
        merge(acc.toList()).filter { Library.showPrivate || !isPrivateItem(it) }
    }

    /** 分类/首页的“加载更多”：每次再向各源要 2 页（从 4 页降下来，请求量砍半），去重后追加。 */
    suspend fun loadMore(): Int = coroutineScope {
        if (loadingMore || homeLoading) return@coroutineScope 0
        loadingMore = true
        val gen = beginHomeLoad()
        try {
            val start = nextHomePage
            val end = start + 1
            nextHomePage = end + 1
            val src = sources
            val acc = java.util.Collections.synchronizedList(mutableListOf<Item>())
            val jobs = src.map { s ->
                async(Dispatchers.IO) {
                    for (pg in start..end) {
                        val page = Cms.parseList(text(Cms.url(s.api, pg = pg)) ?: "", s.key)
                        if (page.isEmpty()) break
                        acc.addAll(page)
                    }
                }
            }
            jobs.awaitAll()
            val before = homeItems.size
            val merged = merge(homeItems + acc.toList())
            // 拉取期间如果又开了新一轮首页加载，这一页结果已经过时，不再提交。
            if (!commitHome(gen, allowServerReady = true) { homeItems = merged }) return@coroutineScope 0
            homeCache = merged
            homeCacheAt = System.currentTimeMillis()
            cacheCtx?.let { saveCache(it, merged) }
            (merged.size - before).coerceAtLeast(0)
        } finally {
            loadingMore = false
        }
    }

    /* ---------------- 搜索：先回来的源先显示，慢源不拖整页 ---------------- */

    private class SearchHit(val at: Long, val items: List<Item>, val ttl: Long)
    private val searchCache = LinkedHashMap<String, SearchHit>()
    private val searchCacheLock = Any()

    private fun cachedSearch(key: String): List<Item>? {
        synchronized(searchCacheLock) {
            val hit = searchCache[key] ?: return null
            if (System.currentTimeMillis() - hit.at > hit.ttl) {
                searchCache.remove(key)
                return null
            }
            return hit.items
        }
    }

    private fun putSearchCache(key: String, items: List<Item>, ttl: Long = 0L) {
        synchronized(searchCacheLock) {
            val real = if (ttl > 0L) ttl else if (items.isEmpty()) 2 * 60_000L else 10 * 60_000L
            searchCache[key] = SearchHit(System.currentTimeMillis(), items, real)
            while (searchCache.size > 24) {
                val first = searchCache.keys.firstOrNull() ?: break
                searchCache.remove(first)
            }
        }
    }

    /**
     * 本地全源搜索。
     *
     * 不依赖家里的电脑。每个源独立超时，谁先回来谁先通过 onPartial 交给界面；
     * 同一个关键词 10 分钟内直接复用，不再打 26 个源。
     */
    suspend fun search(wd: String, onPartial: (List<Item>) -> Unit = {}): List<Item> {
        val q = wd.trim()
        if (q.isBlank()) return emptyList()
        val key = norm(q)
        cachedSearch(key)?.let { return it }

        // 电脑在线时也用 /api/search 搜全网；但手机上新加的自定义源不在 PC 源表里，
        // 必须同时在本机查这几条，再和服务端结果归并，否则在线时自定义源搜不到。
        if (ServerApi.probe()) {
            ServerApi.sourceCount().takeIf { it > 0 }?.let { serverSourceCount = it }
            val sr = ServerApi.search(q)
            if (sr != null && (sr.items.isNotEmpty() || sr.partial)) {
                var clean = filterSearchRelevant(sr.items, q)
                var settled = !sr.partial
                if (sr.partial) {
                    // 服务端到点先给了一部分源（可能暂时是空的）：先上屏但只短缓存 15 秒，
                    // 再等几秒拿完整结果；不能把空的部分结果当最终结果缓存 10 分钟。
                    onPartial(clean)
                    putSearchCache(key, clean, 15_000L)
                    var cur: ServerSearch? = sr
                    var tries = 0
                    while (cur != null && cur.partial && tries < 2) {
                        delay(1400)
                        val nxt = ServerApi.search(q) ?: break
                        if (nxt.items.size >= clean.size) {
                            clean = filterSearchRelevant(nxt.items, q)
                            onPartial(clean)
                        }
                        cur = nxt
                        tries++
                    }
                    settled = cur != null && !cur.partial
                }
                if (customSources.isNotEmpty()) {
                    val extra = searchInSources(customSources, q, if (sr.partial) onPartial else { _ -> })
                    clean = merge(clean + extra)
                    clean = filterSearchRelevant(clean, q)
                    onPartial(clean)
                }
                if (settled) putSearchCache(key, clean) else putSearchCache(key, clean, 15_000L)
                return clean
            }
        }

        val snapshot = sources.sortedWith(
            compareBy { if (it.ms <= 0) Int.MAX_VALUE else it.ms }
        )
        if (snapshot.isEmpty()) return emptyList()

        val found = searchInSources(snapshot, q, onPartial)
        putSearchCache(key, found)
        return found
    }

    /** 对指定源做一次本机全源搜索；PC 在线只用来补自定义源，离线用于全部源。 */
    private suspend fun searchInSources(
        list: List<Source>,
        q: String,
        onPartial: (List<Item>) -> Unit
    ): List<Item> = supervisorScope {
        val acc = java.util.Collections.synchronizedList(mutableListOf<Item>())
        val jobs = list.map { s ->
            async(Dispatchers.IO) {
                val raw = withTimeoutOrNull(3_800) {
                    fetchAsync(searchHttp, Cms.url(s.api, wd = q))
                }
                val page = Cms.parseList(raw, s.key)
                if (page.isNotEmpty()) {
                    acc.addAll(page)
                    val partial = filterSearchRelevant(merge(acc.toList()), q)
                    try {
                        withContext(Dispatchers.Main) { onPartial(partial) }
                    } catch (_: Throwable) {
                        // 页面已经退出时不必让整轮搜索失败
                    }
                }
            }
        }
        jobs.awaitAll()
        filterSearchRelevant(merge(acc.toList()), q)
    }

    /**
     * 不经过 PC 的分类页：按订阅里的 cats 映射向采集站要对应分类，再在手机上去重合并。
     * 返回结构和 /api/list 一样，界面不用分成两套。
     */
    suspend fun category(
        key: String,
        page: Int = 1,
        genre: String = "",
        area: String = "",
        year: String = "",
        onPartial: ((ServerPage) -> Unit)? = null,
        customOnly: Boolean = false
    ): ServerPage = supervisorScope {
        val includePrivate = Library.showPrivate
        if ((key == "home" || key == "all") && !customOnly) {
            // 首页本身已经拉 1..HOME_PAGES；后续页从 HOME_PAGES+1 开始，避免“加载更多”永远重复第一页。
            val all = if (page <= 1) home() else homePage(page + HOME_PAGES - 1)
            val filtered = filterFacets(all, genre, area, year)
            // 离线直连：没有服务端回应数可言，alive 记 0 不拿本地源总数顶替；UI 用 offline 标「离线源」
            return@supervisorScope ServerPage(filtered, 0, sources.size, page, facetsFor(filtered), offline = true)
        }
        if (key == "private" && !customOnly) {
            // 私密分类绕过首页缓存：缓存可能是 showPrivate=false 时生成的，不能拿它当私密列表。
            // 翻页必须按页码取不同批量，否则下一页永远是同一批私密条目。
            val all = if (includePrivate) {
                val raw = if (page <= 1) home(force = true) else homePage(page + HOME_PAGES - 1)
                raw.filter { categoryKeyOf(it) == "private" }
            } else emptyList()
            val filtered = filterFacets(all, genre, area, year)
            return@supervisorScope ServerPage(filtered, 0, sources.size, page, facetsFor(filtered), offline = true, hasMore = page < 20)
        }

        val active = (if (customOnly) customSources else sources).let { list ->
            if (customOnly) list else list.filter { it.subtypes(key).isNotEmpty() || it.cats.containsKey(key) }.ifEmpty { list }
        }
        if (active.isEmpty()) {
            return@supervisorScope ServerPage(emptyList(), 0, if (customOnly) customSources.size else sources.size, page, ServerFacets(), offline = true, hasMore = false)
        }
        val acc = java.util.Collections.synchronizedList(mutableListOf<Item>())
        val aliveSet = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val callback = onPartial
        val jobs = active.flatMap { s ->
            val ids = s.subtypes(key).ifEmpty { listOfNotNull(s.cats[key]).filter { it.isNotBlank() } }
            // 每个子分类各有自己的页码：按 slot 轮转（和网页端服务端同一套思路），
            // 原来「子分类跟着页码换、页码又等于当前页」会让第 3 页以后各种重复/漏。
            val (t, subPage) = categorySlot(ids, page)
            listOf(
                async(Dispatchers.IO) {
                    val raw = withTimeoutOrNull(4_000) {
                        fetch(pageHttp, Cms.url(s.api, t = t, pg = subPage))
                    }
                    val list = Cms.parseList(raw, s.key)
                    if (list.isNotEmpty()) {
                        aliveSet.add(s.key)
                        acc.addAll(list)
                        if (callback != null) {
                            val safe = acc.toList().filter { includePrivate || !isPrivateItem(it) }
                            val base = merge(safe)
                            try {
                                withContext(Dispatchers.Main) {
                                    callback.invoke(ServerPage(filterFacets(base, genre, area, year), aliveSet.size, sources.size, page, facetsFor(base), offline = true))
                                }
                            } catch (_: Throwable) {
                                // 页面退出后忽略
                            }
                        }
                    }
                }
            )
        }
        jobs.awaitAll()
        val safe = acc.toList().filter { includePrivate || !isPrivateItem(it) }
        val base = merge(safe)
        // 离线分页不知道源站何时到底：保留 hasMore 让上层按页数上限推进，
        // 空页可能只是这一批子分类没有匹配，下一批仍有内容。
        ServerPage(filterFacets(base, genre, area, year), aliveSet.size, sources.size, page, facetsFor(base), offline = true, hasMore = page < 20)
    }

    /** 搜索相关性：正片优先，1.0 分切片/解说/衍生短剧不进列表。 */
    private fun filterSearchRelevant(items: List<Item>, wd: String): List<Item> {
        val q = norm(wd)
        val junk = Regex("解说|预告|花絮|幕后|特辑|抢先|速看|片段|短剧|微短剧|合集|reaction|cut", RegexOption.IGNORE_CASE)
        val derivative = Regex("^(之|外传|番外|衍生|短剧|微短剧|合集|解说)")
        val hasGood = items.any { it.score >= 4.0 && it.score < 10.0 }
        return items.filter { it ->
            if (it.score > 0.0 && it.score < 4.0 && hasGood) return@filter false
            if (junk.containsMatchIn(it.name) && !junk.containsMatchIn(wd)) return@filter false
            val t = norm(it.name)
            if (q.isNotBlank() && t.startsWith(q) && t != q) {
                val tail = t.removePrefix(q)
                if (derivative.containsMatchIn(tail) && !derivative.containsMatchIn(q)) return@filter false
            }
            true
        }
    }

    private fun filterFacets(items: List<Item>, genre: String, area: String, year: String): List<Item> {
        return items.filter { item ->
            (genre.isBlank() || item.tags.contains(genre, ignoreCase = true) || item.type.contains(genre, ignoreCase = true)) &&
                (area.isBlank() || item.area.contains(area, ignoreCase = true)) &&
                (year.isBlank() || item.year.startsWith(year))
        }
    }

    fun facetsFor(items: List<Item>): ServerFacets {
        fun labels(select: (Item) -> String, split: Boolean = false): List<String> =
            items.asSequence()
                .map(select)
                .filter { it.isNotBlank() }
                .flatMap { raw ->
                    if (!split) sequenceOf(raw)
                    else raw.split(',', '/', '、').asSequence().map { it.trim() }
                }
                .filter { it.isNotBlank() }
                .groupingBy { it }.eachCount()
                .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .map { it.key }
                .toList()

        fun genre(raw: String): String {
            val t = raw.trim()
            if (t in setOf("电影", "电影片", "电视剧", "连续剧", "剧集", "动漫", "动画", "综艺")) return ""
            return t.removeSuffix("片").ifBlank { t }
        }

        val genres = labels(select = { genre(it.type) }).filter { it.isNotBlank() }.distinct().take(40)
        val areas = labels({ it.area }, split = true).distinct().take(40)
        val years = items.map { it.year.take(4) }.filter { it.length == 4 }.distinct().sortedDescending().take(30)
        return ServerFacets(genres = genres, areas = areas, years = years)
    }

    fun merge(all: List<Item>): List<Item> {
        val groups = LinkedHashMap<String, MutableList<Item>>()
        for (one in all) {
            val k = itemKey(one)
            groups.getOrPut(k) { mutableListOf() }.add(one)
        }
        return groups.values.map { list ->
            val head = list.firstOrNull { baseTitle(it.name) == it.name.trim() }
                ?: list.maxByOrNull { it.score } ?: list.first()
            val alts = list.flatMap { listOf(it.sid to it.id) + it.alts }
                .filter { it.first.isNotBlank() && it.second.isNotBlank() }
                .distinct()
            val langs = list.mapNotNull { one ->
                val lg = langOf(one.name)
                if (lg.isBlank()) null else "${one.sid}:${one.id}" to lg
            }.toMap()
            head.copy(
                srcs = maxOf(list.map { it.sid }.distinct().size, list.maxOfOrNull { it.srcs } ?: 1),
                alts = alts,
                altLangs = head.altLangs + langs
            )
        }.sortedWith(compareByDescending<Item> { it.srcs }.thenByDescending { it.score })
    }

    /** 线路探测地址：优先第一条直链媒体，其次任意一集。 */
    private fun probeUrl(line: Line): String? =
        (line.eps.firstOrNull { looksMedia(it.url) } ?: line.eps.firstOrNull())?.url

    /** 把 /api/rank 的结果填进线路；失败/未验证不能冒充实测最优。 */
    private fun applyRanked(line: Line, q: RankedQuality): Line = line.copy(
        height = q.height.coerceAtLeast(0),
        kbps = q.kbps.coerceAtLeast(0),
        startMs = q.startMs.coerceAtLeast(0),
        verified = q.verified,
        bitrateUnknown = q.bitrateUnknown || q.kbps <= 0,
        probed = true,
        latency = if (q.startMs > 0) q.startMs else line.latency,
        bad = !q.verified,
        recommended = q.verified
    )

    /**
     * 旧直连探测：只确认首集能读到媒体流并记录延迟，测不到分辨率和码率。
     * 结果必须 verified=false / height=0 / kbps=0，只作为服务端不可用时的兜底。
     */
    private suspend fun directProbe(lines: List<Line>, deadline: Long): List<Line> = supervisorScope {
        lines.map { line ->
            async(Dispatchers.IO) {
                val ep = line.eps.firstOrNull { looksMedia(it.url) } ?: line.eps.firstOrNull()
                if (ep == null) return@async line.copy(
                    bad = true, probed = true, verified = false,
                    height = 0, kbps = 0, bitrateUnknown = true
                )
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return@async line.copy(
                    probed = true, verified = false, height = 0, kbps = 0, bitrateUnknown = true
                )
                val t0 = System.currentTimeMillis()
                val call = probeHttp.newCall(
                    Request.Builder()
                        .url(ep.url)
                        .header("User-Agent", UA)
                        .apply { if (!ep.url.contains(".m3u8", true)) header("Range", "bytes=0-1023") }
                        .build()
                )
                // 兜底探测也不能拖过总预算：按剩余时间收紧单次 call 超时。
                try { call.timeout().timeout(left.coerceAtMost(2000L), TimeUnit.MILLISECONDS) } catch (_: Throwable) { }
                val ok = try {
                    call.execute().use { r ->
                        if (r.code !in 200..399) false
                        else {
                            val ct = r.header("Content-Type")?.lowercase().orEmpty()
                            val peek = try { r.peekBody(1024).string() } catch (_: Throwable) { "" }
                            val m3u8 = ep.url.contains(".m3u8", true) || ct.contains("mpegurl")
                            when {
                                m3u8 -> peek.contains("#EXTM3U")
                                ct.startsWith("video/") || ct.contains("octet-stream") || ct.contains("mp4") -> peek.isNotEmpty() && !peek.trimStart().startsWith("<")
                                else -> peek.isNotEmpty() && !peek.trimStart().startsWith("<") && (peek.contains("#EXTM3U") || looksMedia(ep.url))
                            }
                        }
                    }
                } catch (_: Exception) {
                    false
                }
                val ms = (System.currentTimeMillis() - t0).toInt()
                line.copy(
                    latency = ms,
                    bad = !ok,
                    recommended = ok,
                    verified = false,
                    height = 0,
                    kbps = 0,
                    bitrateUnknown = true,
                    probed = true
                )
            }
        }.awaitAll()
    }

    /**
     * 线路实测：优先分批调 PC 服务端 /api/rank（每批 ≤8，总等待 ≤4.5 秒）拿真实分辨率/码率/起播耗时；
     * 服务端不可用/失败/漏返回时才退回直连探测，并明确标未验证，不能把延迟当画质最优。
     */
    private suspend fun probeLines(lines: List<Line>): List<Line> {
        if (lines.isEmpty()) return lines
        val deadline = System.currentTimeMillis() + 4300L
        val out = arrayOfNulls<Line>(lines.size)
        val pending = ArrayList<Int>()
        for (i in lines.indices) {
            if (probeUrl(lines[i]) == null) {
                out[i] = lines[i].copy(
                    bad = true, probed = true, verified = false,
                    height = 0, kbps = 0, bitrateUnknown = true
                )
            } else pending.add(i)
        }

        var pos = 0
        while (pos < pending.size) {
            val batchIdx = pending.subList(pos, minOf(pos + 8, pending.size))
            val urls = batchIdx.map { probeUrl(lines[it]).orEmpty() }
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) break
            val res = try {
                withTimeoutOrNull(left) { ServerApi.postRank(urls) }
            } catch (_: Throwable) {
                null
            }
            if (res == null) break   // 服务端不可用/超时：剩下的全部走直连兜底
            val byUrl = res.associateBy { it.url }
            for ((k, lineIdx) in batchIdx.withIndex()) {
                byUrl[urls[k]]?.let { out[lineIdx] = applyRanked(lines[lineIdx], it) }
            }
            pos += batchIdx.size
        }

        // 服务端没测到（不可用/失败/漏返回/超出总预算）的线路退回直连探测。
        val fallback = lines.indices.filter { out[it] == null }
        if (fallback.isNotEmpty()) {
            val left = deadline - System.currentTimeMillis()
            val direct = if (left > 0) {
                try {
                    withTimeoutOrNull(left) { directProbe(fallback.map { lines[it] }, deadline) } ?: emptyList()
                } catch (_: Throwable) {
                    emptyList()
                }
            } else emptyList()
            for ((k, lineIdx) in fallback.withIndex()) {
                out[lineIdx] = direct.getOrNull(k) ?: lines[lineIdx].copy(
                    verified = false, height = 0, kbps = 0,
                    bitrateUnknown = true, probed = true
                )
            }
        }
        return out.mapIndexed { i, l ->
            l ?: lines[i].copy(
                verified = false, height = 0, kbps = 0,
                bitrateUnknown = true, probed = true
            )
        }
    }

    private fun rankLines(lines: List<Line>): List<Line> = rankLinesMeasured(lines)

    /** 对详情做统一实测排序：已全部 probed 的线路不重复探测；默认首条即 rankLines 结果。 */
    suspend fun probeAndRank(detail: Detail): Detail {
        if (detail.lines.isEmpty()) return detail
        val probed = if (detail.lines.all { it.probed }) detail.lines
        else withTimeoutOrNull(4500) { probeLines(detail.lines) } ?: detail.lines
        return detail.copy(lines = rankLines(probed))
    }

    private fun combineDetails(item: Item, details: List<Detail>): Detail? {
        if (details.isEmpty()) return null
        val lines = details.flatMap { it.lines }
            .distinctBy { "${it.from}|${it.eps.size}|${it.eps.firstOrNull()?.url.orEmpty()}" }
        if (lines.isEmpty()) return null
        val desc = details.map { it.desc }.maxByOrNull { it.length }.orEmpty()
        val actors = details.map { it.actors }.maxByOrNull { it.length }.orEmpty()
        val director = details.map { it.director }.maxByOrNull { it.length }.orEmpty()
        val lang = item.lang.ifBlank { details.map { it.lang }.maxByOrNull { it.length }.orEmpty() }
        return Detail(item, rankLines(lines), desc, actors, director, lang)
    }

    suspend fun detail(item: Item): Detail? = supervisorScope {
        val byKey = sources.associateBy { it.key }
        val normApi = { a: String -> a.trim().trimEnd('/').lowercase() }
        val byApi = sources.associateBy { normApi(it.api) }
        // 服务端条目的 sid / alts 是「服务端源表下标」字符串，App 的源表顺序可能不同（少了 xj、自定义源排最前），
        // 用 /api/meta 缓存的 下标→api 表换算成 App 里的源 key；换算不出来才退回原样（本地源条目 sid 本来就是 key）。
        fun keyOfServerIdx(sid: String): String? {
            val idx = sid.toIntOrNull() ?: return null
            val api = ServerApi.apiForIndex(idx) ?: return null
            return byApi[normApi(api)]?.key
        }

        val tries = buildList<Triple<String, String, String>> {
            if (item.sid.isNotBlank() && item.id.isNotBlank()) {
                add(Triple(keyOfServerIdx(item.sid) ?: item.sid, item.id, langOf(item.name)))
            }
            item.alts.forEach { (sid, id) ->
                add(Triple(keyOfServerIdx(sid) ?: sid, id, item.altLangs["$sid:$id"].orEmpty()))
            }
            item.entries.forEach { e ->
                if (e.id.isNotBlank()) {
                    pickEntrySource(sources, e.s, e.api, e.key)?.let { add(Triple(it.key, e.id, "")) }
                }
            }
        }.filter { it.second.isNotBlank() }.distinctBy { it.first to it.second }

        // 同一部片的多个源同时展开，再合并所有线路——不是只挑一个源的两条线。
        val direct = tries.mapNotNull { (sid, id, lang) ->
            val api = byKey[sid]?.api ?: return@mapNotNull null
            async(Dispatchers.IO) {
                fetch(detailHttp, Cms.url(api, ids = id))?.let { Cms.parseDetail(it, sid) }
                    ?.let { d ->
                        if (lang.isBlank()) d else d.copy(
                            lines = d.lines.map { l ->
                                if (l.from.startsWith(lang)) l else l.copy(from = "$lang · ${l.from}")
                            }
                        )
                    }
            }
        }.awaitAll().filterNotNull().filter { it.lines.isNotEmpty() }

        var details = direct
        // 源站 id 失效时，再用片名在其它源里找一次；仍是并行，最多 5.5 秒。
        // 按片名兜底最怕同名不同片：优先精确同名，并核对年份和粗类别，冲突的候选直接不要。
        if (details.isEmpty()) {
            details = sources.filter { it.key != (tries.firstOrNull()?.first ?: item.sid) }.map { s ->
                async(Dispatchers.IO) {
                    val raw = fetch(detailHttp, Cms.url(s.api, wd = item.name)) ?: return@async null
                    val list = Cms.parseList(raw, s.key)
                    fun kindOf(t: String): String {
                        val x = t.trim()
                        return when {
                            x.isBlank() -> ""
                            Regex("动漫|动画").containsMatchIn(x) -> "anime"
                            Regex("综艺|真人秀|晚会").containsMatchIn(x) -> "show"
                            x.contains("剧") -> "tv"
                            Regex("片|电影").containsMatchIn(x) -> "movie"
                            else -> ""
                        }
                    }
                    val wantYear = item.year.take(4)
                    val wantKind = kindOf(item.type)
                    val candidates = list.mapNotNull { hit ->
                        val a = norm(hit.name)
                        val b = norm(item.name)
                        val exact = a == b
                        if (!exact && !(a.contains(b) || b.contains(a))) return@mapNotNull null
                        val hitYear = hit.year.take(4)
                        if (wantYear.length == 4 && hitYear.length == 4 && wantYear != hitYear) return@mapNotNull null
                        val hk = kindOf(hit.type)
                        if (wantKind.isNotEmpty() && hk.isNotEmpty() && wantKind != hk) return@mapNotNull null
                        val score = (if (exact) 4 else 0) + (if (hitYear == wantYear) 2 else 0) + (if (hk == wantKind) 1 else 0)
                        score to hit
                    }
                    val hit = candidates.maxByOrNull { it.first }?.second ?: return@async null
                    fetch(detailHttp, Cms.url(s.api, ids = hit.id))?.let { Cms.parseDetail(it, s.key) }
                }
            }.awaitAll().filterNotNull().filter { it.lines.isNotEmpty() }
        }

        val merged = combineDetails(item, details)
        if (merged == null) return@supervisorScope null
        // 线路实测总等待上限 4.5 秒：优先服务端 /api/rank，超时/失败才退回直连并标未验证。
        probeAndRank(merged)
    }
}
