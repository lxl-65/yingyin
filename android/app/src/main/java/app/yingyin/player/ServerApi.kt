package app.yingyin.player

import android.content.Context
import android.util.Base64
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** PC 上的「放映厅」服务。App 优先读它，这样分类、详情、线路和网站完全同源。 */
const val DEFAULT_SERVER_BASE = "http://192.168.5.4:8899"
/** 可在「我的 → 电脑连接」里改；改地址后 probe 缓存会立刻失效。 */
@Volatile var SERVER_BASE = DEFAULT_SERVER_BASE

data class ServerCategory(val key: String, val name: String, val hidden: Boolean)
data class ServerGroup(val cat: String, val name: String, val items: List<Item>)
data class ServerFacets(
    val genres: List<String> = emptyList(),
    val areas: List<String> = emptyList(),
    val years: List<String> = emptyList()
)

data class ServerSearch(
    val items: List<Item>,
    /** 服务端到点先给了手里有的（还剩源在汇总）→ 不能当最终结果长缓存，稍后再取一次。 */
    val partial: Boolean = false
)

data class ServerPage(
    val items: List<Item>,
    val alive: Int,
    val sources: Int,
    val page: Int,
    val facets: ServerFacets = ServerFacets(),
    val partial: Boolean = false,
    /** 服务端说还有下一页（/api/list 的 hasMore）；老服务端没给字段时视为 true。 */
    val hasMore: Boolean = true,
    /** 手机离线直连本地源（没经过 PC 服务端）：UI 不显示 alive/sources 计数。 */
    val offline: Boolean = false
)

/** 服务端 /api/rank 单条实测结果：分辨率、真实码率、起播耗时与是否确认到媒体流。 */
data class RankedQuality(
    val url: String = "",
    val height: Int = 0,
    val width: Int = 0,
    val kbps: Int = 0,
    val startMs: Int = 0,
    val verified: Boolean = false,
    val bitrateUnknown: Boolean = false,
    val error: String = ""
)

object ServerApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    /** 只用来判断“家里那台电脑此刻在不在”，失败时最多等 1.5 秒。 */
    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(800, TimeUnit.MILLISECONDS)
        .readTimeout(1200, TimeUnit.MILLISECONDS)
        .callTimeout(1500, TimeUnit.MILLISECONDS)
        .build()

    /** 批量实测排序：详情页最多等 4.5 秒，服务端慢或没升级就尽快失败退回直连探测。 */
    private val rankClient = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(4000, TimeUnit.MILLISECONDS)
        .callTimeout(4200, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var probeAt = 0L
    /** Compose state：探测成功/失败会触发依赖它的封面重新选择直连或代理。 */
    private var probeOk by mutableStateOf(false)
    @Volatile private var savedPw = ""
    @Volatile var authRequired = false
        private set

    /** 服务端源表 下标→api（/api/meta 刷新）：服务端 entries 的 s 是服务端源表下标，App 源表顺序不同。 */
    private val idxApi = java.util.concurrent.ConcurrentHashMap<Int, String>()

    fun init(ctx: Context) {
        val sp: SharedPreferences = ctx.getSharedPreferences("yingyin_server", Context.MODE_PRIVATE)
        sp.getString("server_base", null)?.takeIf { it.isNotBlank() }?.let { SERVER_BASE = it }
        val enc = sp.getString("password_enc", "").orEmpty()
        val legacy = sp.getString("password", "").orEmpty()
        savedPw = when {
            enc.isNotBlank() -> SecretBox.decrypt(enc)
            legacy.isNotBlank() -> {
                // 老版本存的是明文密码：读出来后就地加密并删掉明文键。
                sp.edit().putString("password_enc", SecretBox.encrypt(legacy)).remove("password").apply()
                legacy
            }
            else -> ""
        }
    }

    fun password(): String = savedPw

    fun currentBase(): String = SERVER_BASE

    /** 校验并保存 PC 地址。允许只填 192.168.x.x:8899，会自动补 http://。 */
    fun setBase(ctx: Context, raw: String): Boolean {
        var text = raw.trim().trimEnd('/')
        if (text.isBlank()) return false
        if (!text.startsWith("http://") && !text.startsWith("https://")) text = "http://$text"
        val url = text.toHttpUrlOrNull() ?: return false
        if (url.host.isBlank()) return false
        SERVER_BASE = url.toString().trimEnd('/')
        ctx.getSharedPreferences("yingyin_server", Context.MODE_PRIVATE)
            .edit().putString("server_base", SERVER_BASE).apply()
        probeAt = 0L
        probeOk = false
        authRequired = false
        return true
    }

    /** 封面优先走 PC 的 /img 缓存：局域网命中磁盘图，比手机直连源站快得多。
     *  源站直连失败时由调用方回退原 URL。 */
    fun imageProxy(raw: String): String {
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) return raw
        val b = Base64.encodeToString(
            raw.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$SERVER_BASE/img?u=$b"
    }

    fun hasPassword(): Boolean = savedPw.isNotBlank()

    /** 局域网「自动找电脑」：广播 YYDISCOVER（UDP 8898），放映厅服务回 {app:"yingyin",port:8899}。
        2.5 秒内没回包就返回空。只找，不改地址——改地址仍走 setBase。 */
    suspend fun discover(timeoutMs: Long = 2500): List<String> = withContext(Dispatchers.IO) {
        val found = LinkedHashSet<String>()
        var sock: java.net.DatagramSocket? = null
        try {
            sock = java.net.DatagramSocket()
            sock.broadcast = true
            sock.soTimeout = 400
            val msg = "YYDISCOVER".toByteArray()
            val targets = LinkedHashSet<java.net.InetAddress>()
            targets.add(java.net.InetAddress.getByName("255.255.255.255"))
            try {   // 有些路由挡 255.255.255.255，再往各网卡的子网广播地址各发一份
                val nics = java.net.NetworkInterface.getNetworkInterfaces()
                while (nics != null && nics.hasMoreElements()) {
                    val n = nics.nextElement()
                    if (!n.isUp || n.isLoopback) continue
                    for (ia in n.interfaceAddresses) { val bw = ia.broadcast; if (bw != null) targets.add(bw) }
                }
            } catch (e: Exception) { }
            for (t in targets) { try { sock.send(java.net.DatagramPacket(msg, msg.size, t, 8898)) } catch (e: Exception) { } }
            val deadline = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(512)
            while (System.currentTimeMillis() < deadline) {
                val pkt = java.net.DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                    val j = JSONObject(String(pkt.data, 0, pkt.length))
                    if (j.optString("app") == "yingyin") found.add(pkt.address.hostAddress + ":" + j.optInt("port", 8899))
                } catch (e: java.net.SocketTimeoutException) {
                } catch (e: Exception) { }
            }
        } catch (e: Exception) {
        } finally {
            try { sock?.close() } catch (e: Exception) { }
        }
        found.toList()
    }

    /** 登录成功后只存 Android Keystore 加密后的密文，下次打开不用再输。 */
    fun rememberPassword(ctx: Context, pw: String) {
        savedPw = pw
        val sp = ctx.getSharedPreferences("yingyin_server", Context.MODE_PRIVATE)
        sp.edit().putString("password_enc", SecretBox.encrypt(pw)).remove("password").apply()
    }

    private fun Request.Builder.auth(): Request.Builder = apply {
        if (savedPw.isNotBlank()) header("X-Yingyin-Password", savedPw)
    }

    /**
     * PC 服务是增强项，不是运行前提。
     * 朋友手机不在同一个 Wi-Fi 时，1.5 秒内失败并直接走本地源，不拖首页和详情。
     */
    suspend fun probe(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        // 注意：失败不能缓存 5 分钟。以前冷启动 Wi-Fi 还没连上时 probe 一次失败，
        // 之后 5 分钟内的分类/详情全部误走「手机直连 26 个源」的慢路径，
        // 表现就是网页秒开、App 每次转 8 秒。失败只在本次放行，下一次立刻重试；
        // 成功才缓存 5 分钟。
        val ttl = if (probeOk) 5 * 60_000L else 0L
        if (!force && now - probeAt < ttl) return@withContext probeOk
        probeOk = try {
            val req = Request.Builder()
                .url("$SERVER_BASE/api/meta")
                .header("User-Agent", "YingyinApp/${BuildConfig.VERSION_NAME}")
                .auth()
                .build()
            val code = probeClient.newCall(req).execute().use { it.code }
            authRequired = code == 401
            code in 200..299
        } catch (_: Exception) {
            false
        }
        probeAt = now
        probeOk
    }

    /** 用密码试连一次；成功就记住，之后所有 PC 请求自动带密码头。 */
    suspend fun login(ctx: Context, pw: String): Boolean = withContext(Dispatchers.IO) {
        val p = pw.trim()
        if (p.isEmpty()) return@withContext false
        try {
            val req = Request.Builder()
                .url("$SERVER_BASE/api/meta")
                .header("User-Agent", "YingyinApp/${BuildConfig.VERSION_NAME}")
                .header("X-Yingyin-Password", p)
                .build()
            val code = client.newCall(req).execute().use { it.code }
            if (code in 200..299) {
                rememberPassword(ctx, p)
                authRequired = false
                probeOk = true
                probeAt = System.currentTimeMillis()
                true
            } else {
                authRequired = code == 401
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isOnline(): Boolean = probeOk

    /**
     * 批量实测排序：POST /api/rank，一次最多 8 条（服务端限制）。
     * 返回 null 表示服务端不可用/没升级/超时/解析失败，调用方必须退回直连探测并标未验证，
     * 不能把“没测到”当成“已测最优”。
     */
    suspend fun postRank(urls: List<String>): List<RankedQuality>? = withContext(Dispatchers.IO) {
        val list = urls.filter { it.isNotBlank() }.take(8)
        if (list.isEmpty()) return@withContext emptyList()
        try {
            val body = JSONObject().apply {
                put("urls", JSONArray().apply { list.forEach { put(it) } })
            }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("$SERVER_BASE/api/rank")
                .header("User-Agent", "YingyinApp/${BuildConfig.VERSION_NAME}")
                .auth()
                .post(body)
                .build()
            rankClient.newCall(req).execute().use { r ->
                if (r.code == 401) authRequired = true
                if (!r.isSuccessful) return@withContext null
                val raw = r.body?.string() ?: return@withContext null
                val arr = JSONObject(raw).optJSONArray("lines") ?: return@withContext null
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            RankedQuality(
                                url = o.optString("url"),
                                height = o.optInt("height", 0),
                                width = o.optInt("width", 0),
                                kbps = o.optInt("kbps", 0),
                                startMs = o.optInt("startMs", 0),
                                verified = o.optBoolean("verified", false),
                                bitrateUnknown = o.optBoolean("bitrateUnknown", false),
                                error = o.optString("error", "")
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun get(path: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$SERVER_BASE$path")
                .header("User-Agent", "YingyinApp/${BuildConfig.VERSION_NAME}")
                .auth()
                .build()
            client.newCall(req).execute().use { r ->
                if (r.code == 401) authRequired = true
                if (r.isSuccessful) r.body?.string() else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun item(o: JSONObject): Item {
        val entries = o.optJSONArray("entries") ?: JSONArray()
        val refs = buildList {
            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                val s = e.optInt("s", -1)
                val id = e.optString("id")
                if (s >= 0 && id.isNotEmpty()) {
                    // 新服务端直接带 key/api；老服务端只有 s，用 /api/meta 缓存的下标→api 表补上，
                    // 这样 Data.detail 的本地兜底不会因为 App 源表顺序不同而抓错源。
                    val api = e.optString("api").ifBlank { idxApi[s].orEmpty() }
                    add(EntryRef(s, id, e.optString("name"), e.optString("key"), api))
                }
            }
        }
        val first = refs.firstOrNull()
        val type = o.optString("tn").ifBlank { o.optString("type") }
        return Item(
            id = first?.id ?: o.optString("id"),
            sid = first?.s?.toString() ?: "",
            name = o.optString("title").ifBlank { o.optString("name") },
            pic = o.optString("pic").ifBlank {
                o.optJSONArray("pics")?.optString(0) ?: ""
            },
            hpic = o.optString("hpic"),
            year = o.optString("year"),
            remarks = o.optString("remarks"),
            type = type,
            area = o.optString("area"),
            score = o.optString("score").toDoubleOrNull() ?: 0.0,
            srcs = refs.size.coerceAtLeast(1),
            entries = refs,
            lang = o.optString("lang"),
            tags = o.optString("type")
        )
    }

    suspend fun meta(): List<ServerCategory> {
        val raw = get("/api/meta") ?: return emptyList()
        return try {
            val o = JSONObject(raw)
            // 记下服务端源表 下标→api：服务端 entries 的 s 是这张表的下标，App 自己的源表顺序不一样。
            o.optJSONArray("sources")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val idx = s.optInt("i", -1)
                    val api = s.optString("api")
                    if (idx >= 0 && api.isNotBlank()) idxApi[idx] = api
                }
            }
            val arr = o.optJSONArray("cats") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    add(ServerCategory(c.optString("key"), c.optString("name"), c.optBoolean("hidden", false)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 服务端源表下标 → 源 api（来自最近一次 /api/meta；没有就返回 null，调用方退回下标）。 */
    fun apiForIndex(idx: Int): String? = idxApi[idx]

    suspend fun sourceCount(): Int {
        val raw = get("/api/meta") ?: return 0
        return try {
            JSONObject(raw).optJSONArray("sources")?.length() ?: 0
        } catch (_: Exception) {
            0
        }
    }

    suspend fun curated(): List<ServerGroup> {
        val raw = get("/api/curated") ?: return emptyList()
        return try {
            val arr = JSONObject(raw).optJSONArray("groups") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i) ?: continue
                    val list = g.optJSONArray("items") ?: JSONArray()
                    val items = buildList {
                        for (j in 0 until list.length()) list.optJSONObject(j)?.let { add(item(it)) }
                    }
                    if (items.isNotEmpty()) add(ServerGroup(g.optString("cat"), g.optString("name"), items))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun list(
        cat: String,
        page: Int = 1,
        genre: String = "",
        area: String = "",
        year: String = "",
        sort: String = ""
    ): ServerPage? {
        if (cat == "private" && !Library.showPrivate) return null
        val q = StringBuilder("/api/list?cat=${URLEncoder.encode(cat, "UTF-8")}&page=$page")
        if (cat == "private") q.append("&nsfw=1")
        if (genre.isNotBlank()) q.append("&g=${URLEncoder.encode(genre, "UTF-8")}")
        if (area.isNotBlank()) q.append("&area=${URLEncoder.encode(area, "UTF-8")}")
        if (year.isNotBlank()) q.append("&year=${URLEncoder.encode(year, "UTF-8")}")
        if (sort.isNotBlank()) q.append("&sort=${URLEncoder.encode(sort, "UTF-8")}")
        val raw = get(q.toString()) ?: return null
        return try {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(item(it)) }
            }
            val f = o.optJSONObject("facets")
            fun facet(name: String): List<String> {
                val a = f?.optJSONArray(name) ?: return emptyList()
                return buildList {
                    for (i in 0 until a.length()) {
                        val pair = a.optJSONArray(i) ?: continue
                        val v = pair.optString(0)
                        if (v.isNotEmpty()) add(v)
                    }
                }
            }
            ServerPage(
                items = items,
                alive = o.optInt("alive"),
                sources = o.optInt("total"),
                page = page,
                facets = ServerFacets(facet("genres"), facet("areas"), facet("years")),
                partial = o.optBoolean("partial"),
                hasMore = if (o.has("hasMore")) o.optBoolean("hasMore") else page < 50
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun search(wd: String): ServerSearch? {
        val raw = get("/api/search?wd=${URLEncoder.encode(wd, "UTF-8")}") ?: return null
        return try {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("items") ?: return ServerSearch(emptyList(), false)
            val list = buildList {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(item(it)) }
            }
            // partial 以前在这里被扔掉：服务端先给的部分结果会被当成完整结果缓存 10 分钟。
            ServerSearch(list, o.optBoolean("partial"))
        } catch (_: Exception) {
            null
        }
    }

    suspend fun detail(item: Item): Detail? {
        if (item.entries.isEmpty() && item.alts.isEmpty()) return null
        // entries 只是主条目；groupLanguageVariants 把粤语/国语版本收进了 alts，
        // 服务器详情必须一起请求，否则合并后的语种线路会在在线模式下整组消失。
        val pairs = (item.entries.map { it.s.toString() to it.id } + item.alts)
            .filter { it.second.isNotBlank() }
            .distinct()
            .take(8)
            .joinToString(",") { "${it.first}:${it.second}" }
        val raw = get("/api/detail?list=${URLEncoder.encode(pairs, "UTF-8")}") ?: return null
        return try {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("lines") ?: return null
            val firstS = item.entries.firstOrNull()?.s ?: -1
            val firstId = item.entries.firstOrNull()?.id.orEmpty()
            val lines = buildList {
                for (i in 0 until arr.length()) {
                    val l = arr.optJSONObject(i) ?: continue
                    val epsArr = l.optJSONArray("eps") ?: JSONArray()
                    val eps = buildList {
                        for (j in 0 until epsArr.length()) {
                            val e = epsArr.optJSONObject(j) ?: continue
                            val url = e.optString("url")
                            if (url.isNotEmpty()) add(Episode(e.optString("n", "第${j + 1}集"), url))
                        }
                    }
                    if (eps.isEmpty()) continue
                    val srcS = l.optInt("s", -1)
                    val srcId = l.optString("id")
                    val lg = item.altLangs["$srcS:$srcId"].orEmpty()
                        .ifBlank {
                            if (srcS == firstS && srcId == firstId) item.lang else ""
                        }
                    val rawName = l.optString("name", l.optString("srcName"))
                    add(
                        Line(
                            from = if (lg.isNotBlank() && !rawName.startsWith(lg)) "$lg · $rawName" else rawName,
                            eps = eps,
                            quality = l.optString("q"),
                            latency = l.optInt("lat", 0),
                            bad = l.optBoolean("bad", false),
                            recommended = l.optBoolean("rec", false),
                            height = l.optInt("height", 0),
                            kbps = l.optInt("kbps", 0),
                            startMs = l.optInt("startMs", 0),
                            verified = l.optBoolean("verified", false),
                            bitrateUnknown = l.optBoolean("bitrateUnknown", false),
                            probed = l.optBoolean("probed", false)
                        )
                    )
                }
            }.sortedWith(
                compareBy<Line> { it.bad }
                    .thenByDescending { it.recommended }
                    .thenBy { if (it.quality.isBlank()) 1 else 0 }
                    .thenBy { it.latency }
            )
            Detail(
                item = item.copy(
                    name = o.optString("title", item.name),
                    pic = o.optString("pic", item.pic),
                    hpic = o.optString("hpic", item.hpic),
                    year = o.optString("year", item.year),
                    area = o.optString("area", item.area),
                    type = o.optString("type", item.type),
                    remarks = o.optString("remarks", item.remarks),
                    score = o.optString("score").toDoubleOrNull() ?: item.score,
                    lang = o.optString("lang", item.lang),
                    srcs = o.optJSONArray("sources")?.length() ?: item.srcs
                ),
                lines = lines,
                desc = cleanText(o.optString("content")),
                actors = o.optString("actor"),
                director = o.optString("director"),
                lang = o.optString("lang", item.lang)
            )
        } catch (_: Exception) {
            null
        }
    }
}
