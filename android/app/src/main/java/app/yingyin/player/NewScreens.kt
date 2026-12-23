package app.yingyin.player

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.util.Locale

// ---------------------------------------------------------------------------
// 轻量片库：收藏 / 观看记录（只存本机，不上传）
// ---------------------------------------------------------------------------

data class HomeSectionV2(val key: String, val title: String, val items: List<Item>)

private val SECTION_TITLES = linkedMapOf(
    "movie" to "热门电影",
    "series" to "热播剧集",
    "anime" to "动漫新番",
    "variety" to "综艺现场",
    "doc" to "纪录片",
    "short" to "短剧精选"
)

/** 与网站 server.js 的 NSFW_RE 同一套词根，但去掉「福利/写真/成人」这种裸词，
 *  必须带片/视频/资源等后缀才算，避免把《福利院》《成人教育》误杀。 */
private val PRIVATE_RE = Regex(
    "伦理片?|三级片?|情色|色情|成人(?:片|动漫|视频|网站|小说)|福利(?:片|视频|资源|姬|社)|" +
    "写真(?:集|视频|图|套)|里番|肉番|女优|无码|有码|麻豆|自拍|偷拍|激情|艳舞|擦边"
)

fun isPrivateItem(item: Item): Boolean {
    val meta = "${item.type} ${item.remarks}".lowercase(Locale.getDefault())
    if (PRIVATE_RE.containsMatchIn(meta)) return true
    // 片名只在出现明确的成人词时才判，裸「写真」「福利」不算。
    val name = item.name.lowercase(Locale.getDefault())
    return PRIVATE_RE.containsMatchIn(name)
}

/** 与网站 server.js 的 NAME_RULES 对齐，顺序不能乱：短剧在电视剧之前。 */
fun categoryKeyOf(item: Item): String {
    if (isPrivateItem(item)) return "private"
    val meta = "${item.type} ${item.remarks}".lowercase(Locale.getDefault())
    val t = meta.ifBlank { item.name.lowercase(Locale.getDefault()) }
    return when {
        listOf("纪录", "记录").any { t.contains(it) } -> "doc"
        listOf("短剧", "爽剧", "微短剧", "反转剧").any { t.contains(it) } -> "short"
        listOf("动漫", "动画", "番剧", "国漫", "日漫").any { t.contains(it) } -> "anime"
        listOf("综艺", "真人秀", "脱口秀").any { t.contains(it) } -> "variety"
        listOf(
            "连续剧", "电视剧", "国产剧", "港剧", "韩剧", "美剧", "日剧", "台剧",
            "海外剧", "泰剧", "欧美剧", "香港剧", "韩国剧", "台湾剧", "日本剧",
            "剧情剧", "悬疑剧", "都市剧"
        ).any { t.contains(it) } -> "series"
        listOf(
            "电影", "动作片", "喜剧片", "爱情片", "科幻片", "恐怖片", "剧情片",
            "战争片", "犯罪片", "悬疑片", "冒险片", "奇幻片", "武侠片",
            "枪战片", "灾难片"
        ).any { t.contains(it) } -> "movie"
        t.endsWith("片") -> "movie"
        else -> "movie"
    }
}

/** 首页「最新上线」只收综艺、电视剧、电影；短剧等回各自分类。 */
fun isHomeFeedItem(item: Item): Boolean = categoryKeyOf(item) in setOf("variety", "series", "movie")

fun categoryTitleOf(key: String): String = when (key) {
    "private" -> "私密"
    "all" -> "全部片单"
    else -> SECTION_TITLES[key] ?: "精选片单"
}

fun buildHomeSections(items: List<Item>): List<HomeSectionV2> {
    val buckets = linkedMapOf<String, MutableList<Item>>()
    for (item in items) {
        if (categoryKeyOf(item) == "private") continue
        buckets.getOrPut(categoryKeyOf(item)) { mutableListOf() }.add(item)
    }
    val out = ArrayList<HomeSectionV2>()
    for ((key, title) in SECTION_TITLES) {
        val list = buckets[key]?.sortedWith(compareByDescending<Item> { it.srcs }.thenByDescending { it.score })
        if (!list.isNullOrEmpty()) out.add(HomeSectionV2(key, title, list))
    }
    if (out.isEmpty() && items.isNotEmpty()) out.add(HomeSectionV2("all", "精选片单", items.take(20)))
    return out
}

fun pickHero(items: List<Item>): Item? =
    items.filterNot { isPrivateItem(it) }
        .filter { it.pic.isNotBlank() }
        .maxWithOrNull(compareBy<Item> { it.srcs }.thenBy { it.score })
        ?: items.firstOrNull { !isPrivateItem(it) }

// ---------------------------------------------------------------------------
// 根路由
// ---------------------------------------------------------------------------

sealed interface AppRouteV2 {
    data object Home : AppRouteV2
    data object Categories : AppRouteV2
    data object Search : AppRouteV2
    data object Me : AppRouteV2
    data object Sources : AppRouteV2
    data object History : AppRouteV2
    data object Favorites : AppRouteV2
    data class Category(val key: String, val title: String) : AppRouteV2
    data class Detail(
        val item: Item,
        val resumeEp: Int = 0,
        val resumeLine: String = "",
        val resumePositionMs: Long = 0L,
        val autoPlay: Boolean = false,
        /** 上次看的集名（历史记录里存的真实集名）：线路集序调整后按集名对齐，不再只认下标。 */
        val resumeEpName: String = ""
    ) : AppRouteV2
    data class Play(
        val item: Item,
        val title: String,
        val lines: List<Line>,
        val epIdx: Int,
        val startMs: Long = 0L,
        val lineIdx: Int = 0,
        /** 进入播放器时的一次性提示（例如续播找不到原集名、改从头播）。 */
        val notice: String = ""
    ) : AppRouteV2
}

@Composable
fun YingyinAppV2() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        Repo.init(ctx.applicationContext)
        val subs = BuildConfig.SUB_URLS.split(",").map { it.trim() }.filter { it.isNotBlank() }
        if (subs.isNotEmpty()) Repo.sync(subs)
        Repo.checkUpdate(BuildConfig.VERSION_URL.split(",").map { it.trim() }.filter { it.isNotBlank() })
    }

    // 用路由栈保存来路：分类/搜索/我的 → 详情 → 播放，返回时逐层退回，不再一律回首页。
    var stack by remember { mutableStateOf<List<AppRouteV2>>(listOf(AppRouteV2.Home)) }
    fun go(next: AppRouteV2) { stack = stack + next }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }
    fun tab(next: AppRouteV2) { stack = listOf(next) }
    // 播放器里实际在播的线路/集/进度：切候选线路或换集后都会变。
    // 返回详情、写历史必须用这份「实际值」，不能再用进入播放器时的路由参数（否则历史一直记着最初那条线）。
    var playActualLineIdx by remember { mutableIntStateOf(0) }
    var playActualLine by remember { mutableStateOf("") }
    var playActualEpIdx by remember { mutableIntStateOf(0) }
    var playActualEpName by remember { mutableStateOf("") }
    var playActualPosMs by remember { mutableLongStateOf(0L) }
    var playActualDurMs by remember { mutableLongStateOf(0L) }
    val route = stack.last()
    val routeKey = when (val r = route) {
        is AppRouteV2.Category -> "category:${r.key}"
        is AppRouteV2.Detail -> "detail:${r.item.sid}:${r.item.id}:${r.resumeEp}:${r.resumeLine}:${r.resumeEpName}"
        is AppRouteV2.Play -> "play:${r.item.sid}:${r.item.id}"
        else -> route.toString()
    }
    val saveableStates = rememberSaveableStateHolder()

    BackHandler(enabled = stack.size > 1) { back() }

    val updateInfo = Repo.update
    var dismissedUpdate by rememberSaveable {
        mutableStateOf(ctx.getSharedPreferences("yingyin", 0).getInt("dismissedUpdate", 0))
    }
    // 「稍后」只本次启动不再弹（不落盘）；「忽略此版本」才持久化。打开下载页失败也不算忽略。
    var snoozedUpdate by remember { mutableStateOf(0) }
    fun dismissUpdate(versionCode: Int) {
        dismissedUpdate = versionCode
        ctx.getSharedPreferences("yingyin", 0).edit().putInt("dismissedUpdate", versionCode).apply()
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        AppBackdropV2()
        // 保留每个页面的 rememberSaveable 状态：搜索页从详情返回后还能看到原查询和结果。
        saveableStates.SaveableStateProvider(routeKey) {
            when (val r = route) {
            AppRouteV2.Home -> HomeScreenV2(
                onSearch = { go(AppRouteV2.Search) },
                onMe = { go(AppRouteV2.Me) },
                onResume = { entry ->
                    go(AppRouteV2.Detail(
                        entry.item,
                        entry.epIdx,
                        entry.lineName,
                        entry.positionMs,
                        autoPlay = true,
                        resumeEpName = entry.epName
                    ))
                },
                onHistory = { go(AppRouteV2.History) },
                onOpenItem = { go(AppRouteV2.Detail(it)) }
            )

            AppRouteV2.Categories -> CategoriesScreenV2(
                onCategory = { key, title -> go(AppRouteV2.Category(key, title)) },
                onBack = { back() }
            )

            AppRouteV2.Search -> SearchScreenV2(
                onOpen = { go(AppRouteV2.Detail(it)) },
                onBack = { if (stack.size > 1) back() else tab(AppRouteV2.Home) }
            )

            AppRouteV2.Me -> MeScreenV2(
                onSources = { go(AppRouteV2.Sources) },
                onHistory = { go(AppRouteV2.History) },
                onFavorites = { go(AppRouteV2.Favorites) }
            )

            AppRouteV2.Sources -> SourcesScreenV2(onBack = { back() })

            AppRouteV2.History -> HistoryScreenV2(
                onBack = { back() },
                onResume = { entry ->
                    go(AppRouteV2.Detail(
                        entry.item,
                        entry.epIdx,
                        entry.lineName,
                        entry.positionMs,
                        autoPlay = true,
                        resumeEpName = entry.epName
                    ))
                }
            )

            AppRouteV2.Favorites -> FavoritesScreenV2(
                onBack = { back() },
                onOpen = { go(AppRouteV2.Detail(it)) }
            )

            is AppRouteV2.Category -> {
                var unlocked by remember(r.key) { mutableStateOf(false) }
                if (r.key == "private" && !unlocked) {
                    PrivateGateV2(onBack = { back() }, onUnlock = { unlocked = true })
                } else {
                    CategoryScreenServerV2(
                        key = r.key,
                        title = r.title,
                        onOpen = { go(AppRouteV2.Detail(it)) },
                        onBack = { back() }
                    )
                }
            }

            is AppRouteV2.Detail -> DetailScreenV2(
                item = r.item,
                resumeEp = r.resumeEp,
                resumeLine = r.resumeLine,
                resumePositionMs = r.resumePositionMs,
                autoPlay = r.autoPlay,
                resumeEpName = r.resumeEpName,
                onBack = { back() },
                onPlay = { lines, idx, line, startMs, notice ->
                    val li = lines.indexOfFirst { it === line }.let { if (it >= 0) it else lines.indexOf(line).coerceAtLeast(0) }
                    val epName = line.eps.getOrNull(idx)?.name ?: "第${idx + 1}集"
                    Library.record(r.item, line.from, idx, epName)
                    playActualLineIdx = li
                    playActualLine = line.from
                    playActualEpIdx = idx
                    playActualEpName = epName
                    playActualPosMs = startMs
                    playActualDurMs = 0L
                    go(AppRouteV2.Play(r.item, r.item.name, lines, idx, startMs, li, notice))
                }
            )

            is AppRouteV2.Play -> PlayerScreen(
                title = r.title,
                lines = r.lines,
                epIdx = r.epIdx,
                startMs = r.startMs,
                lineIdx = r.lineIdx,
                notice = r.notice,
                onBack = {
                    // 返回详情用播放器持续上报的「实际线路/集/进度」：切过候选线路、自动切线、换集之后，
                    // 进入时的 r.lineIdx / r.epIdx 已经不代表用户刚看的内容了。
                    val curLineIdx = playActualLineIdx.coerceIn(0, maxOf(0, r.lines.lastIndex))
                    val curLineName = playActualLine.ifBlank { r.lines.getOrNull(curLineIdx)?.from.orEmpty() }
                    val curEpIdx = playActualEpIdx
                    val curEpName = playActualEpName.ifBlank {
                        r.lines.getOrNull(curLineIdx)?.eps?.getOrNull(curEpIdx)?.name.orEmpty()
                    }
                    stack = stack.dropLast(2) + AppRouteV2.Detail(
                        r.item,
                        curEpIdx,
                        curLineName,
                        playActualPosMs,
                        resumeEpName = curEpName
                    )
                },
                onEpChange = { nextEp, lineName ->
                    // 换集后保留「正在播的这条线路」：按正在播的线路名找下标，别再跳回最初选的 r.lineIdx 去重试坏线
                    val curIdx = r.lines.indexOfFirst { it.from == lineName }.let { if (it >= 0) it else r.lineIdx }
                    val epName = r.lines.getOrNull(curIdx)?.eps?.getOrNull(nextEp)?.name ?: "第${nextEp + 1}集"
                    // 换集必须同步写历史；否则进度是第 2 集的，历史却还记着第 1 集。
                    // Library.record 只在 epIdx 相同时保留进度：跨线路换集时新旧下标可能碰巧相同，这里显式清零。
                    val epChanged = playActualEpName.isNotBlank() && epKeyOf(playActualEpName) != epKeyOf(epName)
                    Library.record(r.item, lineName, nextEp, epName)
                    if (epChanged) Library.updateProgress(r.item, 0L, 0L)
                    playActualLineIdx = curIdx
                    playActualLine = lineName
                    playActualEpIdx = nextEp
                    playActualEpName = epName
                    playActualPosMs = 0L
                    playActualDurMs = 0L
                    stack = stack.dropLast(1) + AppRouteV2.Play(r.item, r.title, r.lines, nextEp, 0L, curIdx)
                },
                onProgress = { pos, dur ->
                    playActualPosMs = pos
                    playActualDurMs = dur
                    Library.updateProgress(r.item, pos, dur)
                },
                onActualLine = { li, from, ei, epName, posMs, durMs ->
                    // 播放器每次真正起播（含自动切线/手动换线）都会上报：历史立即改成实际线路，
                    // 不能等换集才更新，否则中途退出历史还记着进入时那条线。
                    val epChanged = playActualEpName.isNotBlank() && epKeyOf(playActualEpName) != epKeyOf(epName)
                    val prevDur = if (posMs > 0L && durMs <= 0L) {
                        Library.history.firstOrNull { Library.identity(it.item) == Library.identity(r.item) }?.durationMs ?: 0L
                    } else durMs
                    playActualLineIdx = li
                    playActualLine = from
                    playActualEpIdx = ei
                    playActualEpName = epName
                    if (epChanged) {
                        playActualPosMs = posMs.coerceAtLeast(0L)
                        playActualDurMs = 0L
                    } else {
                        if (posMs > 0L) playActualPosMs = posMs
                        if (durMs > 0L) playActualDurMs = durMs
                    }
                    Library.record(r.item, from, ei, epName)
                    if (epChanged) Library.updateProgress(r.item, 0L, 0L)
                    if (posMs > 0L) Library.updateProgress(r.item, posMs, if (durMs > 0L) durMs else prevDur)
                }
            )
        }
        }

        if (route is AppRouteV2.Home || route is AppRouteV2.Categories ||
            route is AppRouteV2.Search || route is AppRouteV2.Me) {
            BottomBarV2(
                active = when (route) {
                    AppRouteV2.Categories -> "categories"
                    AppRouteV2.Search -> "search"
                    AppRouteV2.Me -> "me"
                    else -> "home"
                },
                onHome = { tab(AppRouteV2.Home) },
                onCategories = { tab(AppRouteV2.Categories) },
                onSearch = { tab(AppRouteV2.Search) },
                onMe = { tab(AppRouteV2.Me) }
            )
        }

        if (updateInfo != null && updateInfo.versionCode > dismissedUpdate && updateInfo.versionCode > snoozedUpdate) {
            UpdateDialogV2(
                info = updateInfo,
                onSnooze = { snoozedUpdate = updateInfo.versionCode },
                onIgnore = { dismissUpdate(updateInfo.versionCode) }
            )
        }
    }
}

@Composable
private fun AppBackdropV2() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Bg)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Accent.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(size.width * 0.1f, size.height * 0.02f),
                radius = size.width * 0.95f
            ),
            radius = size.width * 0.95f,
            center = Offset(size.width * 0.1f, size.height * 0.02f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0xFF23405B).copy(alpha = 0.13f), Color.Transparent),
                center = Offset(size.width * 0.95f, size.height * 0.58f),
                radius = size.width * 0.8f
            ),
            radius = size.width * 0.8f,
            center = Offset(size.width * 0.95f, size.height * 0.58f)
        )
    }
}

@Composable
private fun BottomBarV2(
    active: String,
    onHome: () -> Unit,
    onCategories: () -> Unit,
    onSearch: () -> Unit,
    onMe: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier
                .padding(horizontal = 18.dp, vertical = 10.dp)
                .navigationBarsPadding()
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(Panel.copy(alpha = 0.97f))
                .border(1.dp, Stroke.copy(alpha = 0.8f), RoundedCornerShape(26.dp))
                .padding(vertical = 7.dp, horizontal = 8.dp)
        ) {
            TabItemV2("首页", Icons.Outlined.Home, active == "home", Modifier.weight(1f), onHome)
            TabItemV2("分类", Icons.Outlined.GridView, active == "categories", Modifier.weight(1f), onCategories)
            TabItemV2("搜索", Icons.Outlined.Search, active == "search", Modifier.weight(1f), onSearch)
            TabItemV2("我的", Icons.Outlined.Person, active == "me", Modifier.weight(1f), onMe)
        }
    }
}

@Composable
private fun TabItemV2(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) Accent else TextDim,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            color = if (selected) Accent else TextDim,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

// ---------------------------------------------------------------------------
// 通用组件
// ---------------------------------------------------------------------------

@Composable
private fun WordmarkV2() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("影视仓", color = TextMain, fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(Modifier.width(7.dp))
        Text(
            "v${BuildConfig.VERSION_NAME}",
            color = AccentSoft,
            fontSize = 11.sp,
            letterSpacing = 0.8.sp,
            modifier = Modifier
                .border(1.dp, Accent.copy(alpha = 0.55f), RoundedCornerShape(5.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun CoverImage(
    url: String?,
    name: String,
    modifier: Modifier = Modifier,
    fallbackSize: Int = 24,
    year: String = "",
    hpic: String? = null
) {
    Box(modifier.background(CardBg)) {
        Box(
            Modifier
                .matchParentSize()
                .background(Brush.linearGradient(listOf(Accent.copy(alpha = 0.20f), Panel, CardBg))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                name.trim().take(2).ifBlank { "影" },
                color = TextDim.copy(alpha = 0.42f),
                fontFamily = Serif,
                fontSize = fallbackSize.sp,
                fontWeight = FontWeight.Bold
            )
        }
        val ctx = LocalContext.current
        // 服务器按片名查好的 TMDB 海报：列表用 pic(w500)，大图/详情背景用 hpic(w1280)；没有才用源站 270 宽小图
        val artUrl = (if (fallbackSize >= 30) hpic?.takeIf { it.isNotBlank() } else null) ?: url
        var rawFallback by remember(artUrl) { mutableStateOf(false) }
        var retry by remember(artUrl) { mutableStateOf(0) }
        val scope = rememberCoroutineScope()
        // 只有 PC 在线（刚探测成功）才把封面交给 /img 代理；否则直接取原图，不再每张图白等 1.5 秒超时。
        val pcOnline = ServerApi.isOnline()
        val proxyUrl = remember(artUrl, pcOnline) {
            if (artUrl.isNullOrBlank() || !pcOnline) artUrl else ServerApi.imageProxy(artUrl)
        }
        // 慢图床（短剧的 ukuapi88 等）服务端抓一张要 3–8 秒：代理第一次会回 503 并在后台继续抓，
        // 这里隔 1.2 秒带 r=n 再请求代理（最多 3 次），通常第二次就命中服务端磁盘缓存，不用退回源站直连。
        val dataUrl = when {
            retry > 0 -> proxyUrl?.let { it + (if ('?' in it) "&" else "?") + "r=" + retry }
            !rawFallback -> proxyUrl
            else -> artUrl
        }
        val request = remember(dataUrl, rawFallback, retry) {
            if (dataUrl.isNullOrBlank()) null else ImageRequest.Builder(ctx)
                .data(dataUrl)
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36")
                .apply {
                    if (dataUrl != artUrl && ServerApi.password().isNotBlank()) {
                        addHeader("X-Yingyin-Password", ServerApi.password())
                    }
                }
                .addHeader("Referer", runCatching {
                    val u = java.net.URL(artUrl ?: "")
                    "${u.protocol}://${u.host}/"
                }.getOrDefault(""))
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
            onError = {
                when {
                    retry == 0 && !rawFallback && artUrl != null && proxyUrl != artUrl -> rawFallback = true
                    retry < 3 -> scope.launch { delay(1200L); retry += 1 }
                    else -> {}
                }
            }
        )
    }
}

@Composable
private fun RoundIconButtonV2(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Panel.copy(alpha = 0.86f))
            .border(1.dp, Stroke.copy(alpha = 0.8f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, tint = TextMain, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun TopBarV2(onSearch: () -> Unit, onMe: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 20.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WordmarkV2()
        Spacer(Modifier.weight(1f))
        RoundIconButtonV2(Icons.Outlined.Search, "搜索", onSearch, Modifier.padding(end = 9.dp))
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Accent, Color(0xFFD94D66))))
                .clickable(onClick = onMe),
            contentAlignment = Alignment.Center
        ) {
            Text("影", color = Color(0xFF1D0C08), fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

@Composable
private fun SectionTitleV2(
    title: String,
    count: Int? = null,
    onMore: (() -> Unit)? = null,
    unit: String = "部"
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        Text(title, color = TextMain, fontFamily = Serif, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        if (count != null && count > 0) {
            Spacer(Modifier.width(7.dp))
            Text("$count $unit", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(bottom = 2.dp))
        }
        Spacer(Modifier.weight(1f))
        if (onMore != null) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onMore)
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("查看全部", color = TextSub, fontSize = 12.sp)
                Icon(Icons.Outlined.ChevronRight, "查看全部", tint = TextSub, modifier = Modifier.size(13.dp))
            }
        }
    }
}

@Composable
private fun BadgeV2(
    text: String,
    accent: Boolean = true,
    modifier: Modifier = Modifier,
    color: Color? = null
) {
    Text(
        text,
        color = color ?: if (accent) AccentSoft else TextSub,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color?.copy(alpha = 0.14f) ?: if (accent) AccentDark.copy(alpha = 0.9f) else Panel)
            .border(
                1.dp,
                color?.copy(alpha = 0.35f) ?: if (accent) Accent.copy(alpha = 0.25f) else Stroke,
                RoundedCornerShape(5.dp)
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
private fun PosterCardV2(
    item: Item,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier
            // A23：卡片宽度交给外层（网格 fillMaxWidth / 横滑行 118dp），不在这里锁死宽度，
            // 否则自适应列数时卡片不会跟着列宽铺开。
            .clickable(onClick = onClick)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(RoundedCornerShape(13.dp))
                .background(CardBg)
        ) {
            CoverImage(
                url = item.pic,
                name = item.name,
                modifier = Modifier.fillMaxSize(),
                fallbackSize = 20,
                year = item.year,
                hpic = item.hpic
            )
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.62f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.78f)
                        )
                    )
            )
            if (item.srcs > 1) {
                BadgeV2("多源", modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            Column(Modifier.align(Alignment.BottomStart).padding(8.dp)) {
                if (item.score > 0) {
                    Text("★ ${"%.1f".format(Locale.US, item.score)}", color = AccentSoft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                if (item.remarks.isNotBlank()) {
                    Text(item.remarks, color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            item.name,
            color = TextMain,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            // 标题完整显示（不截断），触控热区覆盖封面+标题整卡。
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(3.dp))
        Text(
            listOf(item.year, item.type).filter { it.isNotBlank() }.joinToString(" · "),
            color = TextDim,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CategoryChipsV2(onCategory: (String, String) -> Unit) {
    val visible = CATEGORY_INFOS.filter { info -> info.key != "private" || Library.showPrivate }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(visible) { info ->
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Panel.copy(alpha = 0.9f))
                    .border(1.dp, info.accent.copy(alpha = 0.22f), RoundedCornerShape(50))
                    .clickable { onCategory(info.key, info.title) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(info.icon, info.title, tint = info.accent, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(5.dp))
                Text(info.title, color = TextSub, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun PosterRowV2(items: List<Item>, onOpen: (Item) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(items) { item ->
            PosterCardV2(item, modifier = Modifier.width(118.dp), onClick = { onOpen(item) })
        }
    }
}

// ---------------------------------------------------------------------------
// 首页
// ---------------------------------------------------------------------------

@Composable
fun HomeScreenV2(
    onSearch: () -> Unit,
    onMe: () -> Unit,
    onResume: (WatchEntry) -> Unit,
    onHistory: () -> Unit,
    onOpenItem: (Item) -> Unit
) {
    val latest = Library.visibleHistory.firstOrNull()
    // 用两个列表本身（数据身份/内容相等）做 remember key：以前只记数量，数量不变但内容换了一批时不刷新。
    val picks = remember(Repo.serverGroups, Repo.homeItems) {
        if (Repo.serverGroups.isNotEmpty()) Repo.serverGroups else Repo.localHomeGroups()
    }

    // 首页不再只有“继续观看”：先把 PC 的今日冷门拿下来；PC 不在线就用手机缓存随机挑。
    LaunchedEffect(Unit) {
        if (Repo.serverGroups.isEmpty()) Repo.loadServerHome()
        if (Repo.homeItems.isEmpty()) Repo.home()
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 110.dp),
        contentPadding = PaddingValues(bottom = 20.dp)
    ) {
        item { TopBarV2(onSearch, onMe) }

        if (latest == null) {
            item { EmptyHomeV2(onSearch) }
        } else {
            item { SectionTitleV2("继续观看", onMore = onHistory) }
            item { ContinueCardV2(latest, onOpen = { onResume(latest) }) }
        }

        if (picks.isNotEmpty()) {
            item { SectionTitleV2("今日冷门", count = picks.sumOf { it.items.size }, unit = "部") }
            item {
                Text(
                    "每天从片库里随机换一批 · 不按排行榜，专挑容易错过的片",
                    color = TextDim, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )
            }
            picks.forEach { group ->
                item { SectionTitleV2(group.name, count = group.items.size) }
                item { PosterRowV2(group.items, onOpenItem) }
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(top = 30.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("— 片源会变，好片不会 —", color = TextDim, fontSize = 12.sp, letterSpacing = 1.sp)
                Spacer(Modifier.height(6.dp))
                Text("影视仓 · 你的私人片库", color = TextDim.copy(alpha = 0.7f), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun ContinueCardV2(entry: WatchEntry, onOpen: () -> Unit) {
    Row(
        Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .border(1.dp, Stroke.copy(alpha = 0.75f), RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(58.dp)
                .height(82.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(CardBg)
        ) {
            CoverImage(entry.item.pic, entry.item.name, Modifier.fillMaxSize(), fallbackSize = 22, year = entry.item.year, hpic = entry.item.hpic)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.item.name, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(5.dp))
            Text(
                historySubV2(entry),
                color = TextSub,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(9.dp))
            val progress = if (entry.durationMs > 0L) {
                (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.height(2.dp).weight(1f).clip(CircleShape).background(Stroke)) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(CircleShape).background(Accent))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(35.dp).clip(CircleShape).background(Accent),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.PlayArrow, "继续播放", tint = Color(0xFF1B0B05), modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun EmptyHomeV2(onSearch: () -> Unit) {
    // A19：首次无历史只留一条紧凑搜索引导，不再用大块「还没有观看记录」占住首屏；
    // 下面的「今日冷门」推荐直接成为首屏主体，看过之后这里自然换成「继续观看」卡片。
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Panel.copy(alpha = 0.6f))
            .border(1.dp, Stroke.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            .clickable(onClick = onSearch)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Search, "搜索", tint = Accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            "第一次来？搜一部想看的，进度会自动记住",
            color = TextDim,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "去搜索",
            color = AccentSoft,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(vertical = 4.dp)
        )
    }
}

// ---------------------------------------------------------------------------
// 搜索
// ---------------------------------------------------------------------------

@Composable
fun SearchScreenV2(onOpen: (Item) -> Unit, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Item>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var searchSeq by remember { mutableStateOf(0) }
    var lastQuery by remember { mutableStateOf("") }
    // 当前 results / loading 属于哪个「已提交的词」：改字后还没重新搜时，旧词结果不再显示，
    // 避免「输入框写着新词、列表却是上一个词的结果」这种无归属状态。
    var resultsFor by remember { mutableStateOf("") }
    var searchError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun doSearch() {
        val q = query.trim()
        if (q.isBlank()) return
        if (loading && q == lastQuery) return
        lastQuery = q
        resultsFor = q
        searchJob?.cancel()
        val seq = searchSeq + 1
        searchSeq = seq
        results = emptyList()
        searchError = null
        searched = true
        loading = true
        searchJob = scope.launch {
            try {
                val found = Repo.search(q) { partial ->
                    // 只认本次请求的 seq：用户又提交了新词时，旧词的回包直接丢弃。
                    if (seq == searchSeq) {
                        results = if (Library.showPrivate) partial
                        else partial.filterNot { categoryKeyOf(it) == "private" }
                    }
                }
                if (seq == searchSeq) {
                    results = if (Library.showPrivate) found
                    else found.filterNot { categoryKeyOf(it) == "private" }
                }
            } catch (e: Exception) {
                if (seq == searchSeq) {
                    results = emptyList()
                    searchError = "搜索失败，检查网络后重试"
                }
            } finally {
                if (seq == searchSeq) loading = false
            }
        }
    }

    // 从详情返回搜索时，页面会被重新组合；用保存的 query 自动回填缓存结果，避免搜索页变空。
    LaunchedEffect(Unit) {
        if (query.isNotBlank() && results.isEmpty()) doSearch()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 110.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("搜索", color = TextMain, fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Row(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Close, "关闭搜索", tint = TextSub, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("取消", color = TextSub, fontSize = 12.sp)
            }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(24.dp))
            Text("找到想看的。", color = TextMain, fontFamily = Serif, fontSize = 33.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("片名、演员、类型，一次搜 ${Repo.sourceCount()} 个源", color = TextSub, fontSize = 11.sp)
            Spacer(Modifier.height(17.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(15.dp))
                    .background(Panel)
                    .border(1.dp, if (query.isNotEmpty()) Accent.copy(alpha = 0.55f) else Stroke, RoundedCornerShape(15.dp))
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Search, "搜索", tint = TextSub, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(9.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = TextMain, fontSize = 13.sp),
                    cursorBrush = SolidColor(Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text("片名、演员、类型", color = TextDim, fontSize = 13.sp)
                            inner()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Outlined.Close,
                        "清空",
                        tint = TextSub,
                        modifier = Modifier.size(17.dp).clickable {
                            searchJob?.cancel()
                            searchSeq += 1
                            query = ""
                            results = emptyList()
                            resultsFor = ""
                            searched = false
                            loading = false
                            lastQuery = ""
                            searchError = null
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    Modifier.clip(RoundedCornerShape(9.dp)).background(Accent).clickable { doSearch() }.padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Text("搜索", color = Color(0xFF1B0B05), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // 结果只属于已提交的词：输入框改字后、重新提交前，不显示旧词的结果/加载状态。
        val typedQuery = query.trim()
        val showingResults = typedQuery.isNotEmpty() && resultsFor == typedQuery

        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 160.dp)) {
            if (query.isBlank()) {
                item {
                    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 26.dp)) {
                        Text("热门搜索", color = TextMain, fontFamily = Serif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(10.dp))
                    }
                }
                item {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        val hot = listOf("庆余年", "斗破苍穹", "漫长的季节", "狂飙", "三体", "繁花", "流浪地球", "甄嬛传")
                        hot.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                                row.forEach { name ->
                                    Text(
                                        name,
                                        color = TextMain,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(Panel)
                                            .border(1.dp, Stroke, RoundedCornerShape(50))
                                            .clickable { query = name; doSearch() }
                                            .padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    SectionTitleV2("最近热播", count = Repo.homeItems.filterNot { categoryKeyOf(it) == "private" }.take(8).size)
                }
                items(Repo.homeItems.filterNot { categoryKeyOf(it) == "private" }.take(8)) { item ->
                    SearchResultRowV2(item, onOpen)
                }
            } else if (!showingResults) {
                item {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 30.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("按搜索键查找「$typedQuery」", color = TextMain, fontFamily = Serif, fontSize = 17.sp)
                        Spacer(Modifier.height(7.dp))
                        Text(
                            if (loading && resultsFor.isNotEmpty()) "「$resultsFor」还在搜，点搜索会用新词重新查"
                            else "改过关键词后，不再显示上一个词的结果",
                            color = TextSub, fontSize = 11.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "搜索",
                            color = Color(0xFF1B0B05),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Accent)
                                .clickable { doSearch() }
                                .padding(horizontal = 18.dp, vertical = 8.dp)
                        )
                    }
                }
            } else {
                if (loading) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(color = Accent, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(9.dp))
                            Text(
                                if (results.isEmpty()) "正在搜 ${Repo.sourceCount()} 个源…"
                                else "已到 ${results.size} 条，仍在补后面的源…",
                                color = TextSub,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                if (results.isNotEmpty()) {
                    item { SectionTitleV2("搜索结果", count = results.size) }
                    items(results) { item -> SearchResultRowV2(item, onOpen) }
                } else if (searched && !loading) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                if (searchError != null) "搜索没有完成" else "没有找到「$typedQuery」",
                                color = TextMain, fontFamily = Serif, fontSize = 18.sp
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                searchError ?: "换个片名或减少关键词试试",
                                color = TextSub, fontSize = 11.sp
                            )
                            if (searchError != null) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    "重试",
                                    color = Accent,
                                    fontSize = 11.sp,
                                    modifier = Modifier.clickable { doSearch() }.padding(8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRowV2(item: Item, onOpen: (Item) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onOpen(item) }
            .padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.width(54.dp).height(76.dp).clip(RoundedCornerShape(9.dp)).background(CardBg)
        ) {
            CoverImage(item.pic, item.name, Modifier.fillMaxSize(), fallbackSize = 20, year = item.year, hpic = item.hpic)
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(item.year, item.type, areaLabelV2(item.area)).filter { it.isNotBlank() }.joinToString(" · "),
                color = TextSub,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BadgeV2(if (item.srcs > 1) "多源" else "单源")
                if (item.score > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text("★ ${"%.1f".format(Locale.US, item.score)}", color = AccentSoft, fontSize = 11.sp)
                }
            }
        }
        Icon(Icons.Outlined.ChevronRight, "查看详情", tint = TextDim, modifier = Modifier.size(18.dp))
    }
}

// ---------------------------------------------------------------------------
// 分类总览
// ---------------------------------------------------------------------------

private data class CategoryInfoV2(
    val key: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color
)

private val CATEGORY_INFOS = listOf(
    CategoryInfoV2("movie", "电影", "动作 / 剧情 / 科幻", Icons.Outlined.Movie, Color(0xFFFF8A5B)),
    CategoryInfoV2("series", "电视剧", "国产 / 日韩 / 欧美", Icons.Outlined.Tv, Color(0xFF7FB4FF)),
    CategoryInfoV2("anime", "动漫", "番剧 / 动画电影", Icons.Outlined.AutoAwesome, Color(0xFFB49BFF)),
    CategoryInfoV2("variety", "综艺", "真人秀 / 脱口秀", Icons.Outlined.Mic, Color(0xFFFFC46B)),
    CategoryInfoV2("doc", "纪录片", "纪实 / 自然 / 人文", Icons.Outlined.Public, Color(0xFF71D7B2)),
    CategoryInfoV2("short", "短剧", "爽剧 / 微短剧 / 反转", Icons.Outlined.Bolt, Color(0xFFFF7E9D)),
    CategoryInfoV2("private", "私密", "默认隐藏 · 设置里开启", Icons.Outlined.Lock, Color(0xFF9A7BFF))
)

@Composable
fun CategoriesScreenV2(onCategory: (String, String) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 110.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("分类", color = TextMain, fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("${if (Repo.serverSourceCount > 0) Repo.serverSourceCount else Repo.sources.size} 个源 · 与网页端同款分类", color = TextDim, fontSize = 12.sp, letterSpacing = 0.3.sp)
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("按类型找片。", color = TextMain, fontFamily = Serif, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("电影 / 电视剧 / 动漫 / 综艺 / 纪录片 / 短剧", color = TextSub, fontSize = 11.sp)
            Spacer(Modifier.height(18.dp))
        }
        val visible = CATEGORY_INFOS.filter { info ->
            info.key != "private" || Library.showPrivate
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(visible) { info ->
                CategoryTileV2(
                    info = info,
                    count = 0,
                    onClick = { onCategory(info.key, info.title) }
                )
            }
        }
    }
}

@Composable
private fun CategoryTileV2(info: CategoryInfoV2, count: Int, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.linearGradient(
                    listOf(info.accent.copy(alpha = 0.18f), Panel.copy(alpha = 0.94f))
                )
            )
            .border(1.dp, info.accent.copy(alpha = 0.22f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(info.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(info.icon, info.title, tint = info.accent, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.weight(1f))
            if (info.key == "private") BadgeV2("18+", color = info.accent)
        }
        Spacer(Modifier.weight(1f))
        Text(info.title, color = TextMain, fontFamily = Serif, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(info.subtitle, color = TextSub, fontSize = 11.sp)
    }
}

// ---------------------------------------------------------------------------
// 分类筛选
// ---------------------------------------------------------------------------

private val ALL_GENRES_V2 = listOf(
    "动作", "爱情", "剧情", "喜剧", "犯罪", "悬疑", "科幻", "奇幻", "恐怖", "惊悚",
    "冒险", "战争", "历史", "武侠", "灾难", "家庭", "儿童", "古装", "运动", "音乐"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterRowV2(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    if (options.isEmpty()) return
    // 地区/年份可能有几十个值：默认只铺前 10 个，超过时给「更多」展开全部（面板限高可滚动），
    // 以前直接 take(10) 把后面的值永久藏掉了。
    var expanded by rememberSaveable(label) { mutableStateOf(false) }
    val head = options.take(10)
    val overflow = options.size > head.size
    // 展开后收起时，已选中的值如果不在前 10 里也要保留可见，否则用户看不到当前选了什么。
    val shown = if (expanded || !overflow) options
    else if (selected.isNotEmpty() && selected !in head) head + selected
    else head
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.width(38.dp)) {
            Text(
                label,
                color = TextDim,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
            if (overflow) {
                Text(
                    if (expanded) "收起" else "更多",
                    color = Accent,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .padding(top = 5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 3.dp)
                )
            }
        }
        val scrollState = rememberScrollState()
        Box(
            Modifier
                .weight(1f)
                .then(
                    if (expanded && overflow) Modifier.heightIn(max = 132.dp).verticalScroll(scrollState)
                    else Modifier
                )
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChipV2("全部", selected.isEmpty()) { onSelect("") }
                shown.forEach { option ->
                    FilterChipV2(option, selected == option) { onSelect(option) }
                }
            }
        }
    }
}

@Composable
private fun FilterChipV2(text: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(27.dp)
            .clip(RoundedCornerShape(50))
            .background(if (active) Accent else Panel)
            .border(1.dp, if (active) Accent else Stroke, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (active) Color(0xFF1A0D08) else TextSub, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun CategoryScreenServerV2(
    key: String,
    title: String,
    onOpen: (Item) -> Unit,
    onBack: () -> Unit
) {
    var items by remember(key) { mutableStateOf<List<Item>>(emptyList()) }
    var baseItems by remember(key) { mutableStateOf<List<Item>>(emptyList()) }
    var page by remember(key) { mutableStateOf(1) }
    var alive by remember(key) { mutableStateOf(0) }
    var sources by remember(key) { mutableStateOf(0) }
    var loading by remember(key) { mutableStateOf(true) }
    var loadingMore by remember(key) { mutableStateOf(false) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var genre by remember(key) { mutableStateOf("") }
    var area by remember(key) { mutableStateOf("") }
    var year by remember(key) { mutableStateOf("") }
    var sort by remember(key) { mutableStateOf("new") }
    var dGenre by remember(key) { mutableStateOf("") }
    var dArea by remember(key) { mutableStateOf("") }
    var dYear by remember(key) { mutableStateOf("") }
    var dSort by remember(key) { mutableStateOf("new") }
    var facets by remember(key) { mutableStateOf(ServerFacets()) }
    var loadSeq by remember(key) { mutableStateOf(0) }
    var fillSeq by remember(key) { mutableStateOf(0) }
    // 当前持有 loadingMore 的筛选补页 token：旧筛选的作废任务不能提前把新筛选的加载中转成 false。
    var fillOwner by remember(key) { mutableStateOf(0) }
    var endReached by remember(key) { mutableStateOf(false) }
    var offlineState by remember(key) { mutableStateOf(false) }
    var moreError by remember(key) { mutableStateOf<String?>(null) }
    var filtersOpen by remember(key) { mutableStateOf(false) }
    var filterWasScrolled by remember(key) { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    // 上滑看片时筛选自动收起；回到顶部再展开。默认收起，避免一屏 2/3 全是筛选。
    LaunchedEffect(key) {
        snapshotFlow { gridState.firstVisibleItemIndex }.collect { idx ->
            if (idx > 2) {
                filterWasScrolled = true
                filtersOpen = false
            } else if (idx == 0 && filterWasScrolled) {
                filtersOpen = true
                filterWasScrolled = false
            }
        }
    }

    fun sortList(list: List<Item>, s: String): List<Item> = when (s) {
        // score<=0 表示源站没给评分：两个方向都沉底，不能当 0 分排到「评分↑」最前面
        "score" -> list.sortedWith(compareBy({ if (it.score > 0.0) 0 else 1 }, { -it.score }))
        "score_asc" -> list.sortedWith(compareBy({ if (it.score > 0.0) 0 else 1 }, { it.score }))
        "hot" -> list.sortedByDescending { it.srcs }
        else -> list
    }

    fun filtered(base: List<Item>, g: String, a: String, y: String, s: String): List<Item> =
        sortList(
            groupLanguageVariants(base.filter { item ->
                (g.isBlank() || item.tags.contains(g, ignoreCase = true) || item.type.contains(g, ignoreCase = true)) &&
                    (a.isBlank() || item.area.contains(a, ignoreCase = true)) &&
                    (y.isBlank() || item.year.startsWith(y))
            }),
            s
        )

    fun catKey(): String = if (key == "all") "home" else key
    fun filterActive(): Boolean = genre.isNotBlank() || area.isNotBlank() || year.isNotBlank() || sort != "new"
    fun activeFillKey(): String = filterFillKey(catKey(), genre, area, year, sort)
    fun activeFill(): FilterFill? = FilterFillStore.get(activeFillKey())

    // 当前展示 = 未筛选底池 + 当前筛选自己的游标结果；只按当前筛选条件重算，
    // 换筛选后旧筛选扫到的结果不会混进来（各自游标独立保存在 FilterFillStore）。
    fun refreshItems() {
        val pool = (baseItems + activeFill()?.items.orEmpty()).distinctBy { itemKey(it) }
        items = filtered(pool, genre, area, year, sort)
    }

    suspend fun load(p: Int, append: Boolean) {
        if (append && (loadingMore || loading)) return
        val my = ++loadSeq
        // 记下发起时的筛选序号：partial 二次补池只在期间没有换过筛选时才重跑，避免把带筛选状态刷掉。
        val filterAtStart = fillSeq
        // 底池缓存：不带筛选。筛选只在这份底池上内存过滤，绝不为每个 chip 再打一遍源站。
        val cacheKey = Repo.categoryCacheKey(key, "", "", "", "new")
        if (!append) {
            Repo.cachedCategory(cacheKey)?.let { hit ->
                baseItems = groupLanguageVariants(hit.items)
                facets = hit.facets
                alive = hit.alive
                sources = hit.sources
                refreshItems()
            }
            // 没有分类缓存时，先用首页缓存里的同分类卡片垫上。
            if (baseItems.isEmpty()) {
                val seed = Repo.homeItems.filter { key == "all" || categoryKeyOf(it) == key }
                if (seed.isNotEmpty()) {
                    baseItems = groupLanguageVariants(seed)
                    facets = Repo.facetsFor(baseItems)
                    refreshItems()
                }
            }
        }
        if (append) loadingMore = true else loading = true
        if (!append && !filterActive()) endReached = false
        try {
            val cat = if (key == "all") "home" else key
            val online = ServerApi.probe()
            val res = if (online) ServerApi.list(cat, p, "", "", "", "new") else null
            if (my != loadSeq) return
            if (res == null && append && online) {
                // 「加载更多」时 PC 服务端这次没回成：保留已看到的列表，页尾给重试文案；
                // 不能像首屏那样静默切到本地源（会突然把列表换成另一套源、丢掉当前位置）。
                moreError = "加载更多失败，点我重试"
                return
            }
            if (res != null) {
                // PC 源表里没有手机自定义源：在线时也要把自定义源这一页并进来，否则在线分类看不到它们。
                var incoming = res.items
                if (Repo.customSources.isNotEmpty() && key != "private") {
                    val extra = try { Repo.category(cat, p, "", "", "", customOnly = true) } catch (_: Exception) { null }
                    if (extra != null && extra.items.isNotEmpty()) incoming = Repo.merge(incoming + extra.items)
                }
                baseItems = groupLanguageVariants(if (append) (baseItems + incoming).distinctBy { itemKey(it) } else incoming)
                refreshItems()
                // 服务端 hasMore 说了算：筛选把本页过滤空了也可能还有下一页，不能只看 items 空不空
                endReached = if (filterActive()) activeFill()?.bottom ?: false else !res.hasMore
                offlineState = false
                moreError = null
                alive = res.alive
                sources = res.sources
                facets = if (res.facets.genres.isNotEmpty() || res.facets.areas.isNotEmpty() || res.facets.years.isNotEmpty()) res.facets else Repo.facetsFor(baseItems)
                page = p
                error = null
                Repo.saveCategory(cacheKey, baseItems, facets, alive, sources)
                if (res.partial && !append) {
                    // 服务端先给了一屏，后台还在汇总；2.6 秒后静默补一次完整池子。
                    // 如果用户已经应用了筛选，这次补池不能再把带筛选的结果覆盖回首页。
                    scope.launch {
                        delay(2600)
                        if (my == loadSeq && filterAtStart == fillSeq) load(1, false)
                    }
                }
            } else {
                // PC 不在线：手机直接拉源；每到一个源就先上屏，不再等 21 个源全部回完。
                val local = Repo.category(cat, p, "", "", "", onPartial = if (append) null else { partial ->
                    if (my == loadSeq) {
                        baseItems = groupLanguageVariants(partial.items)
                        facets = partial.facets
                        alive = partial.alive
                        sources = partial.sources
                        refreshItems()
                    }
                })
                if (my != loadSeq) return
                val localItems = local.items.ifEmpty {
                    Repo.homeItems.filter { key == "all" || categoryKeyOf(it) == key }
                }
                baseItems = groupLanguageVariants(if (append) (baseItems + localItems).distinctBy { itemKey(it) } else localItems)
                refreshItems()
                // 离线分页：空页可能是这一批子分类没匹配，不能立刻判到底；由 hasMore（页数上限内为真）决定。
                endReached = if (filterActive()) activeFill()?.bottom ?: false else !local.hasMore
                // 源响应数保留真实值（0 就是 0 个源回应）；以前 0 会被本地源总数顶掉，看起来像“都回应了”。
                alive = local.alive
                sources = local.sources
                offlineState = true
                moreError = null
                facets = if (local.facets.genres.isNotEmpty() || local.facets.areas.isNotEmpty() || local.facets.years.isNotEmpty()) {
                    local.facets
                } else {
                    Repo.facetsFor(baseItems)
                }
                page = p
                error = if (items.isEmpty()) "这个分类暂时没有加载到内容，换一个分类或稍后重试" else null
                Repo.saveCategory(cacheKey, baseItems, facets, alive, sources)
            }
        } catch (e: Exception) {
            if (my == loadSeq) {
                if (!append && items.isEmpty()) error = "分类加载失败，检查网络后重试"
                if (append) moreError = "加载更多失败，点我重试"
            }
        } finally {
            if (my == loadSeq) {
                loading = false
                loadingMore = false
            }
        }
    }

    /**
     * 筛选补页：每种筛选条件（分类 + 类型/地区/年份/排序）各自维护独立游标（FilterFillStore），
     * 从上次保存的 nextPage 接着扫，直到这一轮补到新片或服务端 hasMore=false（离线分页到上限）；
     * 换筛选只用新筛选自己的状态，不混旧结果。单轮页数上限扫满但没到底时保留游标、endReached 保持 false。
     */
    fun fillFiltered(token: Int) {
        // 请求开始时定格当前生效筛选；加载期间用户拨草稿不影响在途分页。
        val g = genre
        val a = area
        val y = year
        val s = sort
        val cat = catKey()
        val fk = filterFillKey(cat, g, a, y, s)
        fillOwner = token
        scope.launch {
            var wait = 0
            // 首屏基础底池还在加载时先等它，避免底池和补页交替覆盖；旧筛选在途任务靠 token 作废。
            while (loading && wait < 24 && token == fillSeq) {
                delay(250)
                wait++
            }
            if (token != fillSeq || fillOwner != token) return@launch
            loadingMore = true
            var scannedThisRun = 0
            try {
                var st = FilterFillStore.get(fk) ?: FilterFill(fk)
                // 回到同一筛选先展示该筛选自己已补到的页（不混别的筛选结果）。
                if (st.items.isNotEmpty()) {
                    val pool = (baseItems + st.items).distinctBy { itemKey(it) }
                    items = filtered(pool, g, a, y, s)
                    facets = Repo.facetsFor(pool)
                }
                endReached = st.bottom
                var offline = st.offline || offlineState
                while (token == fillSeq && fillOwner == token && !st.bottom && scannedThisRun < FILTER_FILL_MAX_PAGES) {
                    val p = st.nextPage
                    // 已经知道离线就不每页再等一次 PC 超时；在线失败则退回本地源分页，并把游标记住是离线模式。
                    val online = if (offline) null else ServerApi.list(cat, p, g, a, y, s)
                    if (token != fillSeq || fillOwner != token) break
                    val useOffline = online == null
                    if (useOffline) offline = true
                    val res = if (online != null) online else {
                        offlineState = true
                        Repo.category(cat, p, g, a, y)
                    }
                    if (token != fillSeq || fillOwner != token) break
                    val before = st.items.size
                    // applyFilterFillPage 门控乱序页并去重已见 wid；nextPage 只由这一页推进。
                    st = applyFilterFillPage(st, p, res.items, res.hasMore, offline = useOffline)
                    FilterFillStore.put(st)
                    scannedThisRun++
                    endReached = st.bottom
                    val added = st.items.size - before
                    if (res.items.isNotEmpty() || added > 0) {
                        // 当前展示 = 未筛选底池 + 本筛选游标结果；统一按当前筛选重排再上屏。
                        val pool = (baseItems + st.items).distinctBy { itemKey(it) }
                        items = filtered(pool, g, a, y, s)
                        facets = Repo.facetsFor(pool)
                        alive = maxOf(alive, res.alive)
                        sources = maxOf(sources, res.sources)
                        moreError = null
                    }
                    if (added > 0) break // 本轮到找到新内容即可停；下次加载更多从 nextPage 接着扫。
                    if (st.bottom) break
                    // 空页或整页重复且服务端还有下一页：继续扫，受单轮页数上限约束。
                    delay(60)
                }
                // 单轮上限用完且 st.bottom=false：游标保留在 FilterFillStore，endReached 保持 false，不谎报到底。
            } catch (_: Throwable) {
                if (token == fillSeq && fillOwner == token) moreError = "加载更多失败，点我重试"
            } finally {
                // 只有仍属当前筛选的最新补页任务才清 loadingMore，作废的旧任务不能放行新分页。
                if (token == fillSeq && fillOwner == token) loadingMore = false
            }
        }
    }

    fun applyDraft() {
        genre = dGenre; area = dArea; year = dYear; sort = dSort
        filtersOpen = false
        moreError = null
        // 换筛选（或点查找）保留各筛选自己的游标表，但当前展示只用新筛选 key 的补页结果 + 底池重算；
        // 上一筛选补到的结果不进新筛选展示（除非它本来就是能通过新条件的底池/缓存）。
        val fk = filterFillKey(catKey(), genre, area, year, sort)
        val saved = FilterFillStore.get(fk)
        error = null
        if (baseItems.isNotEmpty()) {
            val pool = (baseItems + saved?.items.orEmpty()).distinctBy { itemKey(it) }
            items = filtered(pool, genre, area, year, sort)
            facets = Repo.facetsFor(pool)
            endReached = saved?.bottom ?: false
            fillFiltered(++fillSeq)
        } else {
            // 底池还没来：先让默认分类加载；加载完不覆盖筛选游标状态（endReached 由 saved 保留）。
            endReached = saved?.bottom ?: false
            scope.launch { load(1, false) }
            // 补页任务会先等底池加载完，再从该筛选自己的游标继续扫。
            fillFiltered(++fillSeq)
        }
    }

    LaunchedEffect(key) {
        Repo.cachedCategory(Repo.categoryCacheKey(key, "", "", "", "new"))?.let { hit ->
            baseItems = groupLanguageVariants(hit.items)
            facets = hit.facets
            alive = hit.alive
            sources = hit.sources
            refreshItems()
            loading = false
        }
        load(1, false)
    }

    // 滑到距底部约 8 张时自动续拉，不把“加载更多”当成用户的活儿。
    // 筛选时续扫走独立游标（fillFiltered），不能拿底池页号 page 当筛选页号。
    LaunchedEffect(gridState, page, loading, loadingMore, endReached, items.size) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                val minCount = if (filterActive()) 10 else 30
                if (items.size >= minCount && last >= items.lastIndex - 8 && !endReached && !loading && !loadingMore) {
                    if (filterActive()) fillFiltered(++fillSeq)
                    else scope.launch { load(page + 1, true) }
                }
            }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RoundIconButtonV2(Icons.Outlined.ArrowBack, "返回", onBack)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = TextMain, fontFamily = Serif, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (loading) "正在汇总各源…"
                    else if (error != null) error!!
                    // 离线直连：没有服务端回应数，明确标「离线源」而不是显示 0/26 或拿总数顶替
                    else if (offlineState) "${items.size} 部已加载${if (loadingMore) " · 后台补充中…" else ""} · 离线（本地源）"
                    else "${items.size} 部已加载${if (loadingMore) " · 后台补充中…" else ""} · ${alive}/${sources} 个源有回应",
                    color = if (error != null) Color(0xFFFF8A7A) else TextDim,
                    fontSize = 11.sp,
                    maxLines = 2
                )
            }
            if (loading) CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Accent, strokeWidth = 2.dp)
        }
        Spacer(Modifier.height(8.dp))
        val activeFilter = listOf(
            dGenre.takeIf { it.isNotBlank() }?.let { "类型 $it" },
            dArea.takeIf { it.isNotBlank() }?.let { "地区 $it" },
            dYear.takeIf { it.isNotBlank() },
            when (dSort) { "score" -> "评分↓"; "score_asc" -> "评分↑"; "hot" -> "最热"; else -> null }
        ).filterNotNull()
        val pending = dGenre != genre || dArea != area || dYear != year || dSort != sort
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .heightIn(min = 48.dp)
                .clickable {
                    if (filtersOpen) {
                        if (pending) applyDraft() else filtersOpen = false
                    } else {
                        filtersOpen = true
                    }
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("筛选", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(9.dp))
            Text(
                when {
                    pending -> "待应用：" + (if (activeFilter.isEmpty()) "全部" else activeFilter.joinToString(" / "))
                    activeFilter.isEmpty() -> "类型 · 地区 · 年份 · 排序"
                    else -> activeFilter.joinToString(" / ")
                },
                color = if (pending) Accent else if (activeFilter.isEmpty()) TextDim else TextSub,
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            Text(if (filtersOpen) "收起" else "展开", color = TextDim, fontSize = 11.sp)
        }
        if (filtersOpen && (facets.genres.isNotEmpty() || facets.areas.isNotEmpty() || facets.years.isNotEmpty())) {
            // 采集站的 facets 偶尔只回前几个；悬疑/科幻/奇幻/儿童这些必须能点到，
            // 所以用内置全集兜底，再与服务器返回的并集。
            val genreOptions = (facets.genres + ALL_GENRES_V2).distinct()
            // 只改草稿，不发请求；点“应用筛选”才一次性内存过滤。
            FilterRowV2("类型", genreOptions, dGenre) { dGenre = it }
            FilterRowV2("地区", facets.areas, dArea) { dArea = it }
            FilterRowV2("年份", facets.years, dYear) { dYear = it }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("排序", color = TextDim, fontSize = 11.sp, modifier = Modifier.width(34.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { FilterChipV2("最新", dSort == "new") { dSort = "new" } }
                    item { FilterChipV2("评分 ↓", dSort == "score") { dSort = "score" } }
                    item { FilterChipV2("评分 ↑", dSort == "score_asc") { dSort = "score_asc" } }
                    item { FilterChipV2("最热", dSort == "hot") { dSort = "hot" } }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (pending) Accent else Color.White.copy(alpha = 0.05f))
                        .clickable { if (pending) applyDraft() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (pending) "应用筛选 · 立即刷新" else "筛选已应用",
                        color = if (pending) Color(0xFF0B0B0E) else TextDim,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "重置",
                    color = TextSub,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .clickable {
                            dGenre = ""; dArea = ""; dYear = ""; dSort = "new"
                            applyDraft()
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
        if (items.isEmpty() && !loading) {
            val hasFilter = filterActive()
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        error ?: when {
                            hasFilter && !endReached -> "这个筛选暂时还没扫到内容"
                            hasFilter -> "这个筛选没有匹配的内容"
                            else -> "这个分类暂时没有内容"
                        },
                        color = TextSub, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        when {
                            hasFilter && !endReached -> "继续查找"
                            hasFilter -> "换个条件试试"
                            else -> "重试"
                        },
                        color = if (hasFilter && endReached) TextDim else Accent,
                        fontSize = 11.sp,
                        modifier = Modifier.clickable(enabled = loadingMore.not() && !(hasFilter && endReached)) {
                            if (hasFilter) fillFiltered(++fillSeq)
                            else scope.launch { load(1, false) }
                        }.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        } else {
            // A23：按可用宽度和最小卡片宽度自适应列数（手机竖屏约 3 列，横屏/平板自动更多列，封顶 6 列）。
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val columns = gridColumnsFor(
                    contentWidthDp = (maxWidth - 40.dp).value,
                    minCardDp = 96f,
                    spacingDp = 12f,
                    minColumns = 3,
                    maxColumns = 6
                )
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items) { item ->
                        PosterCardV2(item, modifier = Modifier.fillMaxWidth(), onClick = { onOpen(item) })
                    }
                    if (loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
                            }
                        }
                    } else if (!endReached && !loading) {
                        // 自动续拉要等条数够才触发；不足一屏或没到自动阈值时这里给手动入口。
                        // 筛选时点这个走独立筛选游标（fillFiltered）继续补，不拿底池页码 page 当筛选页码。
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    moreError ?: if (filterActive()) "继续加载筛选结果" else "加载更多",
                                    color = if (moreError != null) Color(0xFFFF8A7A) else Accent,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !loading) {
                                            if (filterActive()) {
                                                fillFiltered(++fillSeq)
                                            } else {
                                                moreError = null
                                                scope.launch { load(page + 1, true) }
                                            }
                                        }
                                        .padding(horizontal = 18.dp, vertical = 10.dp)
                                )
                            }
                        }
                    } else if (endReached && items.isNotEmpty()) {
                        // 只在真实到底（服务端 hasMore=false 或离线明确到上限）时显示，不谎报到底。
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                Text("没有更多了", color = TextDim, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivateGateV2(onBack: () -> Unit, onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RoundIconButtonV2(Icons.Outlined.ArrowBack, "返回", onBack)
            Spacer(Modifier.width(12.dp))
            Text("私密片单", color = TextMain, fontFamily = Serif, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(Color(0xFF9A7BFF).copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Lock, "私密内容", tint = Color(0xFFB9A5FF), modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text("只放在这一个地方", color = TextMain, fontFamily = Serif, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(9.dp))
            Text(
                "这类内容不会混进首页、普通分类和搜索结果。\n仅限成年人，且只保存在本机。",
                color = TextSub, fontSize = 11.sp, lineHeight = 19.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF9A7BFF)).clickable(onClick = onUnlock),
                contentAlignment = Alignment.Center
            ) {
                Text("我已满 18 岁，进入", color = Color(0xFF120B24), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "返回",
                color = TextSub,
                fontSize = 11.sp,
                modifier = Modifier.clickable(onClick = onBack).padding(10.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 详情
// ---------------------------------------------------------------------------

/** 兼容旧记录：以前存的是「线路 3」，新记录存采集站真实来源名。 */
private fun resumeLineIndex(lines: List<Line>, resumeLine: String): Int {
    if (lines.isEmpty() || resumeLine.isBlank()) return 0
    val exact = lines.indexOfFirst { it.from == resumeLine }
    if (exact >= 0) return exact
    val byName = lines.indexOfFirst { it.from.contains(resumeLine, true) || resumeLine.contains(it.from, true) }
    if (byName >= 0) return byName
    val n = Regex("""线路\s*(\d+)""").find(resumeLine)?.groupValues?.getOrNull(1)?.toIntOrNull()
    return if (n != null && n in 1..lines.size) n - 1 else 0
}

// ---------------------------------------------------------------------------
// 画质标签：区分「源站声明」与「实测」
// ---------------------------------------------------------------------------

/**
 * 画质信息来源区分：服务端 quality 字段明确写了「实测」才算测过；
 * 只写 4K/1080P、或线路名里带 4K，都只是源站声明，不能直接当已验证的画质。
 * 声明和实测都没有时给「画质待确认」，不再笼统显示「高清」。
 */
internal data class QualityInfo(val declared: String, val measured: Boolean, val known: Boolean) {
    val shortLabel: String
        get() = when {
            measured && declared.isNotBlank() -> "$declared 实测"
            declared.isNotBlank() -> "$declared 声明"
            known -> "画质已测"
            else -> "画质待确认"
        }
}

private val QUALITY_RES_RE = Regex("""(?i)(2160p?|4k|1080p?|720p?|480p?|超清|高清|蓝光|\bhd\b)""")

private fun normalizeQualityWord(raw: String): String = when (raw.lowercase()) {
    "4k", "2160", "2160p" -> "4K"
    "1080", "1080p" -> "1080P"
    "720", "720p" -> "720P"
    "480", "480p" -> "480P"
    "hd" -> "HD"
    "超清" -> "超清"
    "高清" -> "高清"
    "蓝光" -> "蓝光"
    else -> ""
}

/** 画质按线路解析一次：quality 字段里的清晰度字样优先，其次才看线路名（from）。 */
internal fun qualityInfoOf(line: Line): QualityInfo {
    val raw = line.quality.trim()
    val head = raw.substringBefore("·").trim()
    val inQuality = QUALITY_RES_RE.find(head)?.value.orEmpty()
    val inName = QUALITY_RES_RE.find(line.from)?.value.orEmpty()
    val declared = normalizeQualityWord(inQuality).ifBlank { normalizeQualityWord(inName) }
    val unknown = raw.isBlank() || raw.contains("未测") || raw.contains("未知")
    val measured = !unknown && (raw.contains("实测") || raw.contains("已测"))
    val known = measured || declared.isNotBlank()
    return QualityInfo(declared, measured, known)
}

/**
 * 按集名/集号找同一集；只有确认匹配才返回下标，找不到返回 -1。
 * 不能像旧逻辑那样退回旧下标：线路集序变了会把旧进度套到另一集上。
 */
internal fun epIndexByName(line: Line?, epName: String): Int {
    if (line == null) return -1
    val want = epKeyOf(epName)
    if (epName.isBlank() || want.isEmpty()) return -1
    return line.eps.indexOfFirst { epKeyOf(it.name) == want }
}

@Composable
fun DetailScreenV2(
    item: Item,
    onBack: () -> Unit,
    onPlay: (List<Line>, Int, Line, Long, String) -> Unit,
    resumeEp: Int = 0,
    resumeLine: String = "",
    resumePositionMs: Long = 0L,
    autoPlay: Boolean = false,
    resumeEpName: String = ""
) {
    val cached = remember(item.sid, item.id) { Repo.cachedDetail(item) }
    var detail by remember(item.sid, item.id) { mutableStateOf(cached) }
    var loading by remember(item.sid, item.id) { mutableStateOf(cached == null) }
    var loadError by remember(item.sid, item.id) { mutableStateOf<String?>(null) }
    var reloadTick by remember(item.sid, item.id) { mutableStateOf(0) }
    var selectedLine by remember(item.sid, item.id) { mutableStateOf(0) }
    var selectedEp by remember(item.sid, item.id) { mutableStateOf(0) }
    // 用户手动选过线路/集之后，后台刷新回来的新数据不能再把选择重置回历史位置。
    var userPicked by remember(item.sid, item.id) { mutableStateOf(false) }
    // 已开播（含续播自动起播）后只重排列表，不把用户正在看的线路切走。
    var playStarted by remember(item.sid, item.id) { mutableStateOf(false) }
    // A17：超大选集分段显示（每 100 集一段），只渲染当前段的选集按钮，不再一次创建全部上千个。
    var epSegment by remember(item.sid, item.id) { mutableStateOf(0) }
    var descOpen by remember(item.sid, item.id) { mutableStateOf(false) }
    var favorite by remember(item.sid, item.id) { mutableStateOf(Library.isFavorite(item)) }
    var autoPlayed by remember(item.sid, item.id) { mutableStateOf(false) }
    // 切线路时如果新线路没有当前这一集，回退到相近集后给一句提示，而不是悄悄跳到第一集。
    var lineSwitchHint by remember(item.sid, item.id) { mutableStateOf<String?>(null) }

    /** 续播初始定位：集名确认匹配就用匹配到的下标；找不到原集名只按旧下标就近定位（夹在线路集数内），
     *  播放时间会归零——不能让旧进度落到另一集上。 */
    fun initialEpIndex(line: Line?): Int {
        if (line == null) return 0
        val hit = epIndexByName(line, resumeEpName)
        if (hit >= 0) return hit
        return resumeEp.coerceIn(0, maxOf(0, line.eps.lastIndex))
    }

    LaunchedEffect(item.sid, item.id, reloadTick) {
        val hadDetail = detail != null
        if (!hadDetail) loading = true
        loadError = null
        val online = try { ServerApi.probe() } catch (e: Exception) { false }
        val fresh = try {
            if (online && item.entries.isNotEmpty()) {
                val fromServer = ServerApi.detail(item)?.takeIf { it.lines.isNotEmpty() }
                // 服务端详情也走同一套 App 侧实测排序：/api/rank 拿分辨率/码率，失败才退回直连。
                if (fromServer != null) Repo.probeAndRank(fromServer) else Repo.detail(item)
            } else {
                Repo.detail(item)
            }
        } catch (e: Exception) { null }
        if (fresh != null && fresh.lines.isNotEmpty()) {
            val prevLineName = detail?.lines?.getOrNull(selectedLine)?.from
            val prevEpName = detail?.lines?.getOrNull(selectedLine)?.eps?.getOrNull(selectedEp)?.name
            detail = fresh
            Repo.saveDetail(item, fresh)
            if (!hadDetail || (!userPicked && !playStarted)) {
                selectedLine = resumeLineIndex(fresh.lines, resumeLine)
                selectedEp = initialEpIndex(fresh.lines.getOrNull(selectedLine))
            } else {
                // 已手动选线/已开播：按线路名找回同一条线，列表重排也不自动切走。
                val keep = prevLineName?.let { name -> fresh.lines.indexOfFirst { it.from == name } } ?: -1
                selectedLine = (if (keep >= 0) keep else selectedLine).coerceIn(0, fresh.lines.lastIndex)
                val nl = fresh.lines[selectedLine]
                val hit = epIndexByName(nl, prevEpName.orEmpty())
                selectedEp = if (hit >= 0) hit else selectedEp.coerceIn(0, maxOf(0, nl.eps.lastIndex))
            }
            loadError = null
        } else if (!hadDetail) {
            loadError = "线路加载失败，检查网络后重试"
        }
        loading = false
    }

    val shown = detail?.item ?: item
    val lines = detail?.lines.orEmpty()
    val line = lines.getOrNull(selectedLine)
    val episodes = line?.eps.orEmpty()
    val maxEpisodes = lines.maxOfOrNull { it.eps.size } ?: 0
    val qualityInfos = lines.map { qualityInfoOf(it) }
    val qualityOrder = listOf("4K", "1080P", "720P", "480P", "超清", "高清", "HD", "蓝光")
    val bestMeasured = qualityOrder.firstOrNull { res -> qualityInfos.any { it.measured && it.declared == res } }
    val bestDeclared = qualityOrder.firstOrNull { res -> qualityInfos.any { it.declared == res } }
    val headerBadge = when {
        lines.isEmpty() -> "整理中"
        bestMeasured != null -> "$bestMeasured 实测"
        bestDeclared != null -> "$bestDeclared 声明"
        qualityInfos.any { it.known } -> "画质已测"
        else -> "画质待确认"
    }
    val score = shown.score
    val metaParts = buildList {
        shown.year.take(4).takeIf { it.length == 4 }?.let(::add)
        shown.area.takeIf { it.isNotBlank() }?.let { add(areaLabelV2(it)) }
        shown.type.split(',', '，', '/').map { it.trim() }.filter { it.isNotBlank() }
            .distinct().take(3).forEach(::add)
        (detail?.lang ?: shown.lang).takeIf { it.isNotBlank() }?.let(::add)
    }
    val meta = metaParts.joinToString(" · ")
    // 选中/正在播的集换了分段（续播定位、换线路、跳集）时，自动切到包含它的分段，保证当前集可见。
    LaunchedEffect(selectedEp, selectedLine, episodes.size) {
        epSegment = episodeSegmentOf(selectedEp, episodes.size)
    }

    // 从「最近观看」点进来时直接续播；缓存里的线路也可立即起播，不再等 8 秒汇总。
    LaunchedEffect(item.sid, item.id, loading, detail, autoPlay) {
        if (autoPlay && !autoPlayed && !loading && line != null && episodes.isNotEmpty()) {
            autoPlayed = true
            playStarted = true
            val idx = selectedEp.coerceIn(0, episodes.lastIndex)
            val rlIdx = resumeLineIndex(lines, resumeLine)
            val confirmed = epIndexByName(line, resumeEpName)
            // 只有「同一线路 + 集名确认匹配」才恢复上次进度；
            // 找不到原集名时从头开始，并把原因作为提示带进播放器。
            val start = if (selectedLine == rlIdx && confirmed >= 0 && idx == confirmed) resumePositionMs else 0L
            val notice = when {
                resumeEpName.isNotBlank() && confirmed < 0 ->
                    "上次看到「$resumeEpName」，这条线路里找不到这一集，已定位到「${episodes.getOrNull(idx)?.name ?: "第${idx + 1}集"}」从头播放"
                resumePositionMs > 0L && start == 0L ->
                    "已换线路，从「${episodes.getOrNull(idx)?.name ?: "第${idx + 1}集"}」开头播放"
                else -> ""
            }
            onPlay(lines, idx, line, start, notice)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
        item(key = "detail-head") {
            Box(Modifier.fillMaxWidth().height(292.dp)) {
                if (shown.pic.isNotBlank()) {
                    CoverImage(
                        url = shown.pic,
                        name = shown.name,
                        modifier = Modifier.fillMaxSize().alpha(0.26f),
                        fallbackSize = 54,
                        year = shown.year,
                        hpic = shown.hpic
                    )
                }
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to Bg.copy(alpha = 0.12f),
                            0.42f to Bg.copy(alpha = 0.30f),
                            0.72f to Bg.copy(alpha = 0.86f),
                            1f to Bg
                        )
                    )
                )
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RoundIconButtonV2(Icons.Outlined.ArrowBack, "返回", onBack)
                    Spacer(Modifier.weight(1f))
                    RoundIconButtonV2(
                        if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        "收藏",
                        {
                            Library.toggleFavorite(item)
                            favorite = Library.isFavorite(item)
                        }
                    )
                }
                Row(
                    Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Box(
                        Modifier
                            .width(112.dp)
                            .height(166.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CardBg)
                            .border(1.dp, Stroke, RoundedCornerShape(14.dp))
                    ) {
                        CoverImage(shown.pic, shown.name, Modifier.fillMaxSize(), fallbackSize = 34, year = shown.year, hpic = shown.hpic)
                        if (shown.remarks.isNotBlank()) {
                            Box(
                                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                    .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f)))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    shown.remarks.take(14),
                                    color = TextMain,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(15.dp))
                    Column(Modifier.weight(1f).padding(bottom = 2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BadgeV2(headerBadge)
                            if (score > 0.0) {
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    "★ ${String.format(Locale.US, "%.1f", score)}",
                                    color = AccentSoft,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            shown.name,
                            color = TextMain,
                            fontFamily = Serif,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 29.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(7.dp))
                        if (meta.isNotBlank()) {
                            Text(
                                meta,
                                color = TextSub,
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(
                            if (lines.isEmpty()) "线路整理中" else if (maxEpisodes > 0) "${lines.size} 条线路 · 最多 ${maxEpisodes} 集" else "${lines.size} 条线路",
                            color = TextDim,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        item(key = "detail-body") {
            Column(Modifier.padding(horizontal = 20.dp)) {
                val d = detail
                if (d == null) {
                    Spacer(Modifier.height(10.dp))
                    DetailLoadingCardV2(loading, loadError) { reloadTick++ }
                } else {
                    val dLines = d.lines
                    val lineIdx = selectedLine.coerceIn(0, maxOf(0, dLines.lastIndex))
                    val currentLine = dLines.getOrNull(lineIdx)
                    val eps = currentLine?.eps.orEmpty()
                    val playIdx = selectedEp.coerceIn(0, maxOf(0, eps.lastIndex))
                    val lineResumeIdx = resumeLineIndex(dLines, resumeLine)
                    // 只有「同一线路 + 集名确认匹配」才续播旧进度；找不到原集名时从头开始，不能拿旧下标套旧进度。
                    val confirmedIdx = epIndexByName(currentLine, resumeEpName)
                    val playStart = if (lineIdx == lineResumeIdx && confirmedIdx >= 0 && playIdx == confirmedIdx) resumePositionMs else 0L
                    val playNotice = when {
                        resumeEpName.isNotBlank() && confirmedIdx < 0 && lineIdx == lineResumeIdx ->
                            "上次看到「$resumeEpName」，这条线路里找不到这一集，已定位到「${eps.getOrNull(playIdx)?.name ?: "第${playIdx + 1}集"}」从头播放"
                        resumePositionMs > 0L && lineIdx != lineResumeIdx ->
                            "已换到「${currentLine?.from.orEmpty()}」，从这一集开头播放"
                        else -> ""
                    }

                    if (currentLine != null && eps.isNotEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().height(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Accent)
                                .clickable {
                                    playStarted = true
                                    onPlay(dLines, playIdx, currentLine, playStart, playNotice)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "▶  立即播放 · ${episodeChipLabel(eps.getOrNull(playIdx)?.name ?: "第${playIdx + 1}集")}",
                                color = Color(0xFF1A0D08),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(13.dp))
                    }

                    if (dLines.isEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        DetailLoadingCardV2(false, "这部暂时没有可用线路，换一部或稍后重试", onRetry = { reloadTick++ })
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text("播放线路", color = TextMain, fontFamily = Serif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(7.dp))
                            Text("${dLines.size} 条", color = TextDim, fontSize = 11.sp, modifier = Modifier.padding(bottom = 2.dp))
                            Spacer(Modifier.weight(1f))
                            // 全部线路都有探测结论（成功或明确失败）才叫“最优”；否则只能叫“当前最优”。
                            val probedCount = dLines.count { it.probed }
                            val rankComplete = isRankComplete(dLines) && dLines.any { it.verified && it.height > 0 && !it.bad }
                            Text(
                                if (rankComplete) "最优" else "测速中 $probedCount/${dLines.size} · 当前最优",
                                color = if (rankComplete) AccentSoft else TextDim,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "当前：${lineLangV2(dLines[lineIdx]).ifBlank { "线路 ${lineIdx + 1}" }} · ${dLines[lineIdx].eps.size} 集",
                            color = AccentSoft,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(6.dp))
                        // 切线路时新线路没有当前这一集，会回退到相近集；必须明说跳到了哪一集，不能悄悄换。
                        lineSwitchHint?.let { hint ->
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 7.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Accent.copy(alpha = 0.12f))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(hint, color = AccentSoft, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "知道了",
                                    color = Accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable { lineSwitchHint = null }.padding(4.dp)
                                )
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            items(dLines.size) { idx ->
                                val l = dLines[idx]
                                val active = idx == lineIdx
                                val q = qualityInfoOf(l)
                                val measured = lineMeasuredLabel(l)
                                Column(
                                    Modifier
                                        .width(150.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(if (active) AccentDark else Panel)
                                        .border(1.dp, if (active) Accent.copy(alpha = 0.55f) else Stroke.copy(alpha = 0.75f), RoundedCornerShape(11.dp))
                                        .clickable {
                                            userPicked = true
                                            // 记住「当前集身份」（集名），新线路里有同一集就保留；没有才回退并提示。
                                            // 旧逻辑按 idx 重置成第 1 集或旧下标，切线路就丢当前集。
                                            val curName = eps.getOrNull(playIdx)?.name.orEmpty()
                                            selectedLine = idx
                                            val same = epIndexByName(l, curName)
                                            if (same >= 0) {
                                                selectedEp = same
                                                lineSwitchHint = null
                                            } else {
                                                val fallback = playIdx.coerceIn(0, maxOf(0, l.eps.lastIndex))
                                                selectedEp = fallback
                                                lineSwitchHint = if (curName.isBlank()) null else
                                                    "「${l.from}」没有「$curName」这一集，已切到它最接近的「${l.eps.getOrNull(fallback)?.name ?: "第${fallback + 1}集"}」"
                                            }
                                        }
                                        .padding(horizontal = 11.dp, vertical = 10.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            lineLangV2(l).ifBlank { "线路 ${idx + 1}" },
                                            color = if (active) AccentSoft else TextMain,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (q.declared == "4K") {
                                            Spacer(Modifier.width(5.dp))
                                            // 源站声明 4K 不等于实测 4K：标签上直接写明来源，别让用户误以为是验证过的画质。
                                            BadgeV2(if (q.measured) "4K 实测" else "4K 声明")
                                        }
                                    }
                                    Spacer(Modifier.height(5.dp))
                                    val lineMeta = buildList {
                                        // 实测画质优先展示分辨率/码率/耗时；低码率会明确写“折算”而不是假高清。
                                        if (measured.isNotBlank()) add(measured)
                                        // 4K 已在上方徽标展示；其它清晰度/未知状态在这里说明来源。
                                        else if (q.declared != "4K") add(q.shortLabel)
                                        add("${l.eps.size} 集")
                                    }.joinToString(" · ")
                                    Text(
                                        lineMeta,
                                        color = if (active) AccentSoft.copy(alpha = 0.8f) else TextDim,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                    if (d.desc.isNotBlank()) {
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Panel)
                                .border(1.dp, Stroke.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                .padding(14.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("简介", color = TextMain, fontFamily = Serif, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                if (d.desc.length > 90) {
                                    Text(
                                        if (descOpen) "收起" else "展开",
                                        color = AccentSoft,
                                        fontSize = 12.sp,
                                        modifier = Modifier
                                            .clickable { descOpen = !descOpen }
                                            .minimumInteractiveComponentSize()
                                    )
                                }
                            }
                            Spacer(Modifier.height(7.dp))
                            Text(
                                d.desc,
                                color = TextSub,
                                fontSize = 11.sp,
                                lineHeight = 18.sp,
                                maxLines = if (descOpen) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    val infoRows = buildList {
                        shown.year.take(4).takeIf { it.length == 4 }?.let { add("年份" to it) }
                        shown.area.takeIf { it.isNotBlank() }?.let { add("地区" to areaLabelV2(it)) }
                        shown.type.takeIf { it.isNotBlank() }?.let { add("类型" to it) }
                        (detail?.lang ?: shown.lang).takeIf { it.isNotBlank() }?.let { add("语言" to it) }
                        detail?.director?.takeIf { it.isNotBlank() }?.let { add("导演" to it) }
                        detail?.actors?.takeIf { it.isNotBlank() }?.let { add("主演" to it) }
                    }
                    if (infoRows.isNotEmpty()) {
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Panel)
                                .border(1.dp, Stroke.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            infoRows.forEachIndexed { i, (k, v) ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                                    Text(k, color = TextDim, fontSize = 12.sp, modifier = Modifier.width(44.dp))
                                    Text(
                                        v,
                                        color = TextSub,
                                        fontSize = 10.5.sp,
                                        lineHeight = 16.sp,
                                        maxLines = if (k == "主演") 3 else 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (i < infoRows.lastIndex) {
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(Stroke.copy(alpha = 0.45f)))
                                }
                            }
                        }
                    }

                        val segCount = episodeSegmentCount(eps.size)
                        val curSeg = epSegment.coerceIn(0, maxOf(0, segCount - 1))
                        val segRange = episodeSegmentRange(eps.size, curSeg)
                        val selectedSeg = episodeSegmentOf(playIdx, eps.size)
                        Row(
                            Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("选集", color = TextMain, fontFamily = Serif, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(7.dp))
                            Text("${eps.size} 集", color = TextDim, fontSize = 11.sp)
                            Spacer(Modifier.weight(1f))
                            if (segCount > 1) {
                                Text(
                                    "第 ${segRange.first + 1}-${segRange.last + 1} 集",
                                    color = AccentSoft,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        if (eps.isEmpty()) {
                            Text("这条线路暂时没有选集，换一条线路试试", color = TextDim, fontSize = 12.sp)
                        } else {
                            // 分段切换条：每 100 集一个段，点击切换当前段；浏览别的段时可一键回到正在播的集所在段。
                            if (segCount > 1) {
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (curSeg != selectedSeg) {
                                        item(key = "back-current") {
                                            FilterChipV2(
                                                "回当前 ${episodeChipLabel(eps.getOrNull(playIdx)?.name ?: "第${playIdx + 1}集")}",
                                                active = false
                                            ) { epSegment = selectedSeg }
                                        }
                                    }
                                    items(segCount) { seg ->
                                        val r = episodeSegmentRange(eps.size, seg)
                                        FilterChipV2(
                                            "${r.first + 1}-${r.last + 1}",
                                            active = seg == curSeg
                                        ) { epSegment = seg }
                                    }
                                }
                            }
                            // 只渲染当前分段的集（每段 <=100），不再把所有集一次性塞进一个 item。
                            eps.subList(segRange.first, segRange.last + 1).chunked(4).forEachIndexed { rowIdx, row ->
                                Row(
                                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    row.forEachIndexed { i, ep ->
                                        val idx = segRange.first + rowIdx * 4 + i
                                        val selected = idx == playIdx
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .height(39.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (selected) AccentDark else Panel)
                                                .border(1.dp, if (selected) Accent else Stroke, RoundedCornerShape(8.dp))
                                                .clickable {
                                                    userPicked = true
                                                    selectedEp = idx
                                                    val hit = epIndexByName(currentLine, resumeEpName)
                                                    val keep = lineIdx == lineResumeIdx && hit >= 0 && idx == hit
                                                    onPlay(
                                                        dLines, idx, currentLine!!,
                                                        if (keep) resumePositionMs else 0L,
                                                        ""
                                                    )
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                episodeChipLabel(ep.name),
                                                color = if (selected) AccentSoft else TextSub,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailLoadingCardV2(
    loading: Boolean,
    message: String?,
    onRetry: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Panel)
            .border(1.dp, Stroke.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (loading) {
            CircularProgressIndicator(
                Modifier.size(20.dp),
                color = Accent,
                strokeWidth = 2.dp
            )
            Spacer(Modifier.height(10.dp))
            Text("正在汇总线路，通常几秒", color = TextSub, fontSize = 12.sp)
        } else {
            Text(message ?: "线路加载失败", color = TextSub, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                "重新加载",
                color = AccentSoft,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onRetry).padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

private fun episodeChipLabel(name: String): String {
    val raw = name.trim()
    val date = Regex("^第?(\\d{4})(\\d{2})(\\d{2})期").find(raw)
    if (date != null) return "${date.groupValues[2]}-${date.groupValues[3]}期"
    return if (raw.length > 8) raw.take(8) else raw
}

@Composable
private fun DetailStatV2(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Panel)
            .border(1.dp, Stroke.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, color = TextMain, fontFamily = Serif, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(label, color = TextDim, fontSize = 11.sp)
    }
}

private fun lineLangV2(line: Line): String {
    val hay = "${line.from} ${line.quality} ${line.eps.firstOrNull()?.name.orEmpty()}".lowercase()
    return when {
        hay.contains("粤语") || hay.contains("canto") -> "粤语"
        hay.contains("国语") || hay.contains("国配") || hay.contains("mandarin") -> "国语"
        hay.contains("英语") || hay.contains("english") -> "英语"
        hay.contains("日语") || hay.contains("japanese") -> "日语"
        hay.contains("韩语") || hay.contains("korean") -> "韩语"
        else -> ""
    }
}

private fun historySubV2(entry: WatchEntry): String {
    val pct = if (entry.durationMs > 0L) {
        ((entry.positionMs * 100L / entry.durationMs).coerceIn(0L, 100L)).toInt()
    } else -1
    return buildList {
        if (entry.lineName.isNotBlank()) add(prettyLineNameV2(entry.lineName))
        if (entry.epName.isNotBlank()) add(entry.epName)
        if (pct >= 0) add("已看 $pct%")
    }.joinToString(" · ").ifBlank { "继续观看" }
}

/** 采集站有的写「大陆」、有的写「中国大陆」，界面上统一成一个说法。 */
private fun areaLabelV2(raw: String): String = raw.split(',', '，', '/')
    .map { it.trim() }
    .filter { it.isNotBlank() }
    .joinToString(" / ") { if (it == "大陆") "中国大陆" else it }


private fun prettyLineNameV2(raw: String): String {
    val hay = raw.lowercase()
    return when {
        hay.contains("粤语") || hay.contains("canto") -> "粤语线路"
        hay.contains("国语") || hay.contains("国配") || hay.contains("mandarin") -> "国语线路"
        hay.contains("英语") || hay.contains("english") -> "英语线路"
        hay.contains("日语") || hay.contains("japanese") -> "日语线路"
        hay.contains("韩语") || hay.contains("korean") -> "韩语线路"
        hay.contains("m3u8") || hay.contains("http") || hay.contains(".com") || hay.contains(".net") -> "默认线路"
        else -> raw
    }
}

// ---------------------------------------------------------------------------
// 我的
// ---------------------------------------------------------------------------

@Composable
private fun MeScreenV2(
    onSources: () -> Unit,
    onHistory: () -> Unit,
    onFavorites: () -> Unit
) {
    val history = Library.visibleHistory
    val favorites = Library.visibleFavorites
    val update = Repo.update
    var pcOnline by remember { mutableStateOf(ServerApi.isOnline()) }
    var pcNeedsPw by remember { mutableStateOf(ServerApi.authRequired) }
    var pcChecking by remember { mutableStateOf(true) }
    var showPcLogin by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // 不强制重探：成功结果有 5 分钟缓存；失败立即返回但界面先显示「检查中」而不是先闪一下未连接。
        try {
            pcOnline = ServerApi.probe(force = false)
            pcNeedsPw = ServerApi.authRequired
        } finally {
            pcChecking = false
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 110.dp),
        contentPadding = PaddingValues(bottom = 20.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("我的", color = TextMain, fontFamily = Serif, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("本机片单", color = TextDim, fontSize = 11.sp, letterSpacing = 1.sp)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(62.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Accent, Color(0xFFD94D66)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("影", color = Color(0xFF1D0C08), fontFamily = Serif, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("本机用户", color = TextMain, fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("${Repo.sourceCount()} 个源 · ${if (pcOnline) "电脑片库已连接" else "手机直连片库"}", color = TextSub, fontSize = 12.sp)
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MeStatV2("${favorites.size}", "收藏", Modifier.weight(1f))
                MeStatV2("${history.size}", "看过", Modifier.weight(1f))
                MeStatV2("${Repo.sourceCount()}", "片源", Modifier.weight(1f))
            }
        }

        update?.let { up -> item { UpdateCardV2(up) } }

        item { SectionTitleV2("我的片单") }
        item {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Panel)
                    .border(1.dp, Stroke.copy(alpha = 0.7f), RoundedCornerShape(15.dp))
            ) {
                MeEntryRowV2(
                    icon = Icons.Outlined.PlayArrow,
                    title = "最近观看",
                    value = if (history.isEmpty()) "还没有记录" else "${history.size} 部",
                    hint = if (history.isEmpty()) "点开一部片，播放记录会留在这里" else "点进去选上次看到的位置",
                    onClick = onHistory
                )
                Box(Modifier.fillMaxWidth().height(1.dp).background(Stroke.copy(alpha = 0.5f)))
                MeEntryRowV2(
                    icon = Icons.Outlined.FavoriteBorder,
                    title = "我的收藏",
                    value = if (favorites.isEmpty()) "还没有收藏" else "${favorites.size} 部",
                    hint = if (favorites.isEmpty()) "详情页点右上角的心，就会留在这里" else "都在里面，慢慢挑",
                    onClick = onFavorites
                )
            }
        }

        item { SectionTitleV2("播放源", count = Repo.sourceCount(), unit = "个") }
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onSources() }
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Mint))
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "${Repo.sourceCount()} 个源 · ${if (pcOnline) "电脑片库已连接" else "手机直连片库"}",
                        color = TextMain,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "内置源只读；自定义源可添加、编辑、测试和删除。",
                        color = TextDim,
                        fontSize = 11.sp,
                        lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text("管理", color = AccentSoft, fontSize = 12.sp)
                Icon(Icons.Outlined.ChevronRight, "管理播放源", tint = TextDim, modifier = Modifier.size(17.dp))
            }
        }

        item { SectionTitleV2("电脑连接") }
        item {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Panel)
                    .border(1.dp, Stroke.copy(alpha = 0.7f), RoundedCornerShape(15.dp))
            ) {
                MeEntryRowV2(
                    icon = Icons.Outlined.Tv,
                    title = "PC 放映厅",
                    value = when {
                        pcChecking -> "检查中…"
                        pcOnline -> "已连接"
                        pcNeedsPw -> "需要密码"
                        else -> "未连接"
                    },
                    hint = when {
                        pcChecking -> "正在确认电脑放映厅在不在线…"
                        pcOnline -> "已连 ${ServerApi.currentBase().removePrefix("http://")} · 点这里改地址或换密码"
                        pcNeedsPw -> "已连 ${ServerApi.currentBase().removePrefix("http://")} · 点这里输入电脑上的局域网密码"
                        else -> "地址 ${ServerApi.currentBase().removePrefix("http://")} · 点这里连接或改地址"
                    },
                    onClick = { showPcLogin = true }
                )
            }
        }

        item { SectionTitleV2("设置") }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("显示「私密」分类", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text("默认关闭。关闭时这类内容不出现在首页、分类页和搜索结果里；打开后分类页才多一个入口。", color = TextDim, fontSize = 11.sp, lineHeight = 14.sp)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = Library.showPrivate,
                    onCheckedChange = { Library.updateShowPrivate(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF1D0C08),
                        checkedTrackColor = Accent,
                        uncheckedThumbColor = TextDim,
                        uncheckedTrackColor = Panel
                    )
                )
            }
        }

        item {
            Column(Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("影视仓 ${BuildConfig.VERSION_NAME} · 本地片库", color = TextDim, fontSize = 11.sp)
                Spacer(Modifier.height(4.dp))
                Text("片单只保存在本机；搜索时会把片名发给各片源站", color = TextDim.copy(alpha = 0.7f), fontSize = 11.sp)
            }
        }
    }

    if (showPcLogin) {
        PcLoginDialogV2(
            onDismiss = { showPcLogin = false },
            onSuccess = {
                pcOnline = true
                pcNeedsPw = false
                showPcLogin = false
            }
        )
    }
}

@Composable
private fun PcLoginDialogV2(
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf(ServerApi.password()) }
    var pcAddr by remember { mutableStateOf(ServerApi.currentBase()) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var tip by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = Panel,
        titleContentColor = TextMain,
        textContentColor = TextSub,
        title = { Text("连接电脑放映厅", fontFamily = Serif, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text(
                    "电脑上先运行 start.bat，手机连同一个 Wi-Fi。密码在电脑的 data/密码.txt 里。地址默认 192.168.5.4:8899，换了电脑就在这里改。",
                    color = TextSub,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = pcAddr,
                    onValueChange = { pcAddr = it; msg = "" },
                    label = { Text("电脑地址（IP:端口）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    enabled = !busy && tip.isBlank(),
                    onClick = {
                        scope.launch {
                            busy = true; msg = ""
                            tip = "正在找电脑…"
                            val hit = ServerApi.discover()
                            if (hit.isEmpty()) {
                                tip = ""
                                msg = "没找到电脑：确认电脑开着放映厅、手机和电脑连的是同一个 Wi-Fi"
                            } else {
                                pcAddr = hit[0]
                                tip = "找到电脑：${hit[0]}，已填进上面的地址"
                            }
                            busy = false
                        }
                    },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) { Text("自动找电脑（同一 Wi-Fi）", fontSize = 12.sp) }
                if (tip.isNotBlank()) {
                    Text(tip, color = TextSub, fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pw,
                    onValueChange = { pw = it; msg = "" },
                    label = { Text("局域网密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth()
                )
                if (msg.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(msg, color = Color(0xFFE38B7A), fontSize = 11.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        msg = ""
                        if (!ServerApi.setBase(ctx, pcAddr)) {
                            busy = false
                            msg = "地址格式不对，例：192.168.5.4:8899"
                            return@launch
                        }
                        val ok = ServerApi.login(ctx, pw)
                        busy = false
                        if (ok) onSuccess()
                        else msg = if (ServerApi.authRequired) "密码不对，再试一次" else "连不上：电脑没开，地址不对，或不在同一个 Wi-Fi"
                    }
                }
            ) { Text(if (busy) "连接中…" else "连接") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun MeEntryRowV2(
    icon: ImageVector,
    title: String,
    value: String,
    hint: String,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, title, tint = AccentSoft, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(7.dp))
                Text(value, color = TextSub, fontSize = 12.sp)
            }
            Spacer(Modifier.height(3.dp))
            Text(hint, color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ChevronRight, "查看详情", tint = TextDim, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun HistoryScreenV2(
    onBack: () -> Unit,
    onResume: (WatchEntry) -> Unit
) {
    val history = Library.visibleHistory
    var confirmClear by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 40.dp)
    ) {
        item { SubPageBarV2("最近观看", if (history.isEmpty()) "还没有观看记录" else "${history.size} 部 · 按最近看的排", onBack) }
        if (history.isNotEmpty()) {
            item {
                Text(
                    "清空全部观看记录",
                    color = TextSub,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { confirmClear = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                )
            }
        }
        if (history.isEmpty()) {
            item { MeEmptyV2("还没有观看记录", "点开一部片，播放记录会留在这里") }
        } else {
            items(history) { entry ->
                WatchRowV2(entry.item, historySubV2(entry), onDelete = { Library.removeHistory(entry) }) { onResume(entry) }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部观看记录？") },
            text = { Text("只删除这台手机上的观看记录和进度，不影响收藏。") },
            confirmButton = {
                TextButton(onClick = { Library.clearHistory(); confirmClear = false }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun FavoritesScreenV2(
    onBack: () -> Unit,
    onOpen: (Item) -> Unit
) {
    val favorites = Library.visibleFavorites
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 40.dp)
    ) {
        item { SubPageBarV2("我的收藏", if (favorites.isEmpty()) "还没有收藏" else "${favorites.size} 部", onBack) }
        if (favorites.isEmpty()) {
            item { MeEmptyV2("还没有收藏", "在详情页点右上角的心，就会留在这里") }
        } else {
            items(favorites) { item ->
                WatchRowV2(item, item.type.ifBlank { "收藏" }, onDelete = { Library.removeFavorite(item) }) { onOpen(item) }
            }
        }
    }
}

@Composable
private fun SubPageBarV2(title: String, subtitle: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RoundIconButtonV2(Icons.Outlined.ArrowBack, "返回", onBack)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = TextMain, fontFamily = Serif, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = TextDim, fontSize = 11.sp)
        }
    }
}

@Composable
private fun UpdateDialogV2(info: UpdateInfo, onSnooze: () -> Unit, onIgnore: () -> Unit) {
    val ctx = LocalContext.current
    var actionError by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onSnooze) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF1B1E27), Panel)))
                .border(1.dp, Accent.copy(alpha = 0.42f), RoundedCornerShape(22.dp))
                .padding(22.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.AutoAwesome, "新版本", tint = Color(0xFF1D0C08), modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("发现新版本", color = AccentSoft, fontSize = 12.sp, letterSpacing = 1.4.sp)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "影视仓 ${info.versionName}",
                        color = TextMain,
                        fontFamily = Serif,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                info.notes.ifBlank { "修复已知问题，优化播放体验。" },
                color = TextSub,
                fontSize = 12.sp,
                lineHeight = 19.sp
            )
            Spacer(Modifier.height(12.dp))
            Text("下载后覆盖安装即可，收藏和观看记录会保留。", color = TextDim, fontSize = 12.sp, lineHeight = 16.sp)
            Spacer(Modifier.height(20.dp))
            actionError?.let {
                Text(it, color = Color(0xFFE28A75), fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "稍后",
                    color = TextSub,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onSnooze)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "忽略此版本",
                    color = TextDim,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onIgnore)
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .background(Accent)
                        .clickable {
                            if (openUpdate(ctx, info)) {
                                onIgnore()
                            } else {
                                actionError = "没能打开下载页，请稍后再试"
                            }
                        }
                        .padding(horizontal = 18.dp, vertical = 11.dp)
                ) {
                    Text("去下载", color = Color(0xFF1D0C08), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun UpdateCardV2(info: UpdateInfo) {
    val ctx = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF321B13), Panel)))
            .border(1.dp, Accent.copy(alpha = 0.42f), RoundedCornerShape(16.dp))
            .clickable { openUpdate(ctx, info) }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.AutoAwesome, "新版本", tint = AccentSoft, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text("发现新版本 ${info.versionName}", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text("点这里下载覆盖安装，记录会保留", color = TextSub, fontSize = 11.sp)
        }
        Icon(Icons.Outlined.ChevronRight, "查看更新", tint = AccentSoft, modifier = Modifier.size(17.dp))
    }
}

private fun openUpdate(ctx: android.content.Context, info: UpdateInfo): Boolean {
    val url = info.apk.ifBlank { "https://github.com/lxl-65/yingyin/releases/latest" }
    return runCatching {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    }.getOrDefault(false)
}

@Composable
private fun MeStatV2(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(13.dp)).background(Panel).border(1.dp, Stroke.copy(alpha = 0.7f), RoundedCornerShape(13.dp)).padding(vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, color = TextMain, fontFamily = Serif, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(3.dp))
        Text(label, color = TextDim, fontSize = 11.sp)
    }
}

@Composable
private fun MeEmptyV2(title: String, sub: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(title, color = TextSub, fontSize = 11.sp)
        Spacer(Modifier.height(3.dp))
        Text(sub, color = TextDim, fontSize = 11.sp)
    }
}

@Composable
private fun WatchRowV2(item: Item, sub: String, onDelete: (() -> Unit)? = null, onClick: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(48.dp).height(67.dp).clip(RoundedCornerShape(8.dp)).background(CardBg)) {
            CoverImage(item.pic, item.name, Modifier.fillMaxSize(), fallbackSize = 20, year = item.year, hpic = item.hpic)
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(sub, color = TextSub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onDelete != null) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).clickable { confirmDelete = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Close, "删除", tint = TextDim, modifier = Modifier.size(17.dp))
            }
        }
        Icon(Icons.Outlined.ChevronRight, "查看详情", tint = TextDim, modifier = Modifier.size(17.dp))
    }
    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这一条？", color = TextMain, fontFamily = Serif, fontSize = 17.sp) },
            text = { Text(item.name, color = TextSub, fontSize = 12.sp, maxLines = 2) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) {
                    Text("删除", color = Accent, fontSize = 13.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("取消", color = TextSub, fontSize = 13.sp)
                }
            },
            containerColor = CardBg
        )
    }
}
