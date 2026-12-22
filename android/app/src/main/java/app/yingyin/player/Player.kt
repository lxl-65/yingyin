package app.yingyin.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

private fun Context.activityOrNull(): Activity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun clock(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    title: String,
    lines: List<Line>,
    epIdx: Int,
    startMs: Long = 0L,
    lineIdx: Int = 0,
    onBack: () -> Unit,
    onEpChange: (Int, String) -> Unit = { _, _ -> },
    onProgress: (Long, Long) -> Unit = { _, _ -> }
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val exo = remember { ExoPlayer.Builder(ctx).build() }

    // 同一条剧集在不同线路里的候选地址：按集名/集号对齐（不按序号），用户选中的线路排第一。
    var playingEp by remember(epIdx) { mutableIntStateOf(epIdx) }
    val candidates = remember(lines, playingEp, lineIdx) {
        buildPlayCandidates(lines, lineIdx, playingEp)
    }
    val prefIdx = lineIdx.coerceIn(0, maxOf(0, lines.lastIndex))
    val playingEpName = remember(lines, lineIdx, playingEp) {
        lines.getOrNull(prefIdx)?.eps?.getOrNull(playingEp)?.name
            ?: lines.maxByOrNull { it.eps.size }?.eps?.getOrNull(playingEp)?.name
    }
    // 换集必须回到第一条线路；否则上一集停在第 3 条线路时，新集候选变短会永久卡在“没有可播放的集数”。
    var ci by remember(playingEp) { mutableIntStateOf(0) }
    val maxEp = remember(lines, lineIdx) {
        val pref = lines.getOrNull(prefIdx)?.takeIf { it.eps.isNotEmpty() }
            ?: lines.filter { !it.bad }.ifEmpty { lines }.maxByOrNull { it.eps.size }
        pref?.eps?.size ?: 0
    }
    var resumeAt by remember { mutableLongStateOf(startMs.coerceAtLeast(0L)) }
    var stateText by remember { mutableStateOf("准备中") }
    var errText by remember { mutableStateOf<String?>(null) }
    var switching by remember { mutableStateOf(false) }
    var bufferSince by remember { mutableLongStateOf(0L) }
    var lastProgressAt by remember { mutableLongStateOf(0L) }
    // 卡顿看门狗：缓冲时看播放位置是否还在走，而不是只看「位置是不是 0」。
    var lastSeenPos by remember { mutableLongStateOf(-1L) }
    var stalledSince by remember { mutableLongStateOf(0L) }
    // 切线路/换集时是否继续播放：用户在暂停状态切线路或自动切线，不能偷偷恢复成播放。
    var wantPlay by remember { mutableStateOf(true) }

    var controlsVisible by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(startMs.coerceAtLeast(0L)) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var textTrackCount by remember { mutableIntStateOf(0) }
    var audioTrackCount by remember { mutableIntStateOf(0) }
    var textTrackSel by remember { mutableIntStateOf(-1) }
    var audioTrackSel by remember { mutableIntStateOf(-1) }

    fun cycleTrack(type: Int, selected: Int): Int {
        val groups = exo.currentTracks.groups.filter { it.type == type }
        if (groups.isEmpty()) return -1
        val next = if (selected + 1 >= groups.size) -1 else selected + 1
        val builder = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        if (next >= 0) builder.setOverrideForType(TrackSelectionOverride(groups[next].mediaTrackGroup, 0))
        exo.trackSelectionParameters = builder.build()
        return next
    }

    BackHandler { onBack() }

    /** 下一集要按「正在播放的那条线路」的集序找：自动切线后候选来自另一条线路，
     *  各线路集序可能不同（缺集/多花絮），沿用原线路下标会重复或跳过一集。 */
    fun nextInCurrentLine(): Pair<Int, Line>? {
        val cur = candidates.getOrNull(ci) ?: candidates.firstOrNull() ?: return null
        val line = lines.getOrNull(cur.lineIdx) ?: return null
        val key = epKeyOf(cur.ep.name)
        val at = line.eps.indexOfFirst { epKeyOf(it.name) == key }
            .let { if (it >= 0) it else line.eps.indexOfFirst { it.url == cur.ep.url } }
        if (at < 0 || at + 1 >= line.eps.size) return null
        return (at + 1) to line
    }

    fun hasNextEpisode(): Boolean = nextInCurrentLine() != null

    fun nextEpisode() {
        val (next, line) = nextInCurrentLine() ?: return
        resumeAt = 0L
        playingEp = next
        onEpChange(next, line.from)
    }

    DisposableEffect(Unit) {
        val act = ctx.activityOrNull()
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            // 切后台/锁屏时主动暂停，避免外放声音跟着进另一个 App。
            if (event == Lifecycle.Event.ON_STOP) exo.pause()
        }
        (act as? ComponentActivity)?.lifecycle?.addObserver(lifecycleObserver)
        view.keepScreenOn = true
        onDispose {
            // 返回前补一次进度，短于 5 秒的观看也不至于完全丢位置。
            val pos = exo.currentPosition
            val dur = exo.duration
            if (pos > 0L && dur > 0L) onProgress(pos, dur)
            view.keepScreenOn = false
            (act as? ComponentActivity)?.lifecycle?.removeObserver(lifecycleObserver)
            exo.release()
        }
    }

    LaunchedEffect(ci, playingEp) {
        errText = null
        bufferSince = 0L
        stalledSince = 0L
        lastSeenPos = -1L
        textTrackSel = -1
        audioTrackSel = -1
        // 上一集的 TrackSelectionOverride 绑定的是旧 media 的 TrackGroup，必须清掉；
        // 否则换集后仍强制走上一集选的字幕/音轨，而 UI 显示“自动”。
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverrides().build()
        val c = candidates.getOrNull(ci) ?: candidates.firstOrNull()
        if (c == null) {
            errText = "「${playingEpName ?: "第${playingEp + 1}集"}」在可用线路里找不到对应集数，回详情换一条线路"
            return@LaunchedEffect
        }
        exo.stop()
        android.util.Log.d("YYPLAY", "start ep=$playingEp epName=${c.ep.name} cand=${ci + 1}/${candidates.size} prefLine=$lineIdx line=${c.from} url=${c.ep.url}")
        exo.setMediaItem(MediaItem.fromUri(c.ep.url))
        if (resumeAt > 0L) exo.seekTo(resumeAt)
        exo.prepare()
        exo.playWhenReady = wantPlay
        // 续播位置只用于第一次起播；后续切线路用切换前的播放位置，不能每次都跳回 startMs。
        resumeAt = 0L
    }

    LaunchedEffect(playingEp) {
        while (true) {
            val nowMs = System.currentTimeMillis()
            val sec = exo.currentPosition / 1000
            stateText = when (exo.playbackState) {
                Player.STATE_IDLE -> "准备中"
                Player.STATE_BUFFERING -> "缓冲中 ${if (bufferSince > 0L) ((nowMs - bufferSince) / 1000).coerceAtLeast(0L) else 0L}s"
                Player.STATE_READY -> if (exo.isPlaying) "播放中 ${sec}s" else "暂停 ${sec}s"
                Player.STATE_ENDED -> if (playingEp + 1 < maxEp) "播放结束 · 即将下一集" else "播放结束"
                else -> "?"
            }
            isPlaying = exo.isPlaying
            if (!dragging) position = exo.currentPosition.coerceAtLeast(0L)
            duration = exo.duration.coerceAtLeast(0L)
            val tracks = exo.currentTracks
            textTrackCount = tracks.groups.count { it.type == C.TRACK_TYPE_TEXT }
            audioTrackCount = tracks.groups.count { it.type == C.TRACK_TYPE_AUDIO }
            val err = exo.playerError
            // 真正开始播放后每 5 秒回报一次，历史里的进度条和续播才有意义。
            if (exo.isPlaying && exo.duration > 0) {
                val now = System.currentTimeMillis()
                if (now - lastProgressAt > 5_000L) {
                    onProgress(exo.currentPosition, exo.duration)
                    lastProgressAt = now
                }
            }
            if (err != null && !switching) {
                if (ci < candidates.lastIndex) {
                    switching = true
                    wantPlay = exo.playWhenReady
                    bufferSince = 0L
                    resumeAt = exo.currentPosition
                    ci += 1
                    delay(1200)
                    switching = false
                } else {
                    errText = "${err.errorCodeName} · ${err.message}"
                }
            } else if (err == null && !switching) {
                // 卡顿看门狗：缓冲中且「不是用户主动暂停」（playWhenReady=true），
                // 用播放位置是否持续增长判断卡死 —— 续播时位置本来就不是 0，老规则永远切不了。
                // 每条候选只试一次（ci 只增不减），试完报“所有线路都没有响应”，不会无限重试。
                if (exo.playbackState == Player.STATE_BUFFERING && exo.playWhenReady) {
                    val now = System.currentTimeMillis()
                    if (bufferSince == 0L) bufferSince = now
                    val pos = exo.currentPosition
                    if (pos != lastSeenPos) {
                        lastSeenPos = pos
                        stalledSince = now
                    }
                    if (stalledSince == 0L) stalledSince = now
                    if (now - stalledSince > 8_000L) {
                        if (ci < candidates.lastIndex) {
                            switching = true
                            wantPlay = exo.playWhenReady
                            bufferSince = 0L
                            stalledSince = 0L
                            resumeAt = pos
                            ci += 1
                            delay(800)
                            switching = false
                        } else {
                            errText = "所有线路都没有响应"
                        }
                    }
                } else {
                    bufferSince = 0L
                    stalledSince = 0L
                    lastSeenPos = exo.currentPosition
                }
            }
            // 播完自动跳下一集：等 1.2 秒给用户一个“播完了”的缓冲，期间如果拖回进度就不跳。
            if (exo.playbackState == Player.STATE_ENDED && hasNextEpisode() && !switching) {
                delay(1200)
                if (exo.playbackState == Player.STATE_ENDED) nextEpisode()
            }
            delay(500)
        }
    }

    LaunchedEffect(controlsVisible, isPlaying) {
        if (controlsVisible && isPlaying) {
            delay(4200)
            controlsVisible = false
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    player = exo
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                }
            },
            update = { it.resizeMode = resizeMode },
            modifier = Modifier.fillMaxSize()
        )

        // 点画面显示/收起控制层；视频控件不依赖 PlayerView 自带 controller。
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { controlsVisible = !controlsVisible }
        )

        if (controlsVisible || errText != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                        )
                    )
                    .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.ArrowBack, "返回", tint = Color.White, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.width(5.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "$stateText · 第 ${playingEp + 1} 集",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp
                    )
                }
                if (hasNextEpisode()) {
                    Text(
                        "下一集 ›",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable { nextEpisode() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Text(
                    "线路 ${ci + 1}/${candidates.size}",
                    color = Color.White.copy(alpha = 0.76f),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.10f))
                        .clickable {
                            if (candidates.size > 1) {
                                wantPlay = exo.playWhenReady
                                resumeAt = exo.currentPosition
                                ci = (ci + 1) % candidates.size
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            if (controlsVisible) {
                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(30.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayerSeekButton(Icons.Rounded.Replay10, "后退10秒") {
                        exo.seekTo((exo.currentPosition - 10_000L).coerceAtLeast(0L))
                    }
                    Box(
                        Modifier
                            .size(62.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.15f))
                            .clickable {
                                wantPlay = !exo.isPlaying
                                if (exo.isPlaying) exo.pause() else exo.play()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (isPlaying) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    PlayerSeekButton(Icons.Rounded.Forward10, "前进10秒") {
                        val max = exo.duration.coerceAtLeast(0L)
                        val target = exo.currentPosition + 10_000L
                        exo.seekTo(if (max > 0L) target.coerceAtMost(max) else target)
                    }
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f))
                        )
                    )
                    .padding(start = 18.dp, end = 18.dp, top = 28.dp, bottom = 12.dp)
            ) {
                val max = duration.coerceAtLeast(1L).toFloat()
                Slider(
                    value = position.coerceIn(0L, max.toLong()).toFloat(),
                    onValueChange = {
                        dragging = true
                        position = it.toLong()
                    },
                    onValueChangeFinished = {
                        exo.seekTo(position)
                        dragging = false
                    },
                    valueRange = 0f..max,
                    colors = SliderDefaults.colors(
                        thumbColor = Accent,
                        activeTrackColor = Accent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.24f)
                    ),
                    modifier = Modifier.fillMaxWidth().height(24.dp)
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(clock(position), color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                    Text(" / ", color = Color.White.copy(alpha = 0.35f), fontSize = 11.sp)
                    Text(clock(duration), color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    if (audioTrackCount > 1) {
                        Text(
                            if (audioTrackSel >= 0) "音轨 ${audioTrackSel + 1}" else "音轨",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.10f))
                                .clickable { audioTrackSel = cycleTrack(C.TRACK_TYPE_AUDIO, audioTrackSel) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    if (textTrackCount > 0) {
                        Text(
                            if (textTrackSel >= 0) "字幕 ${textTrackSel + 1}" else "字幕",
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.10f))
                                .clickable { textTrackSel = cycleTrack(C.TRACK_TYPE_TEXT, textTrackSel) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        "${speed}x",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable {
                                val next = SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]
                                speed = next
                                exo.setPlaybackSpeed(next)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable {
                                resizeMode = when (resizeMode) {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                    AspectRatioFrameLayout.RESIZE_MODE_FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                }
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.AspectRatio,
                            "画面比例",
                            tint = Color.White.copy(alpha = 0.82f),
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            when (resizeMode) {
                                AspectRatioFrameLayout.RESIZE_MODE_FILL -> "铺满"
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "裁切"
                                else -> "适应"
                            },
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        if (exo.playbackState == Player.STATE_BUFFERING && errText == null) {
            CircularProgressIndicator(color = Accent, modifier = Modifier.align(Alignment.Center))
        }
        errText?.let {
            Text(
                "所有线路都打不开\n$it",
                color = Color(0xFFFF9B8A),
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.Center).padding(24.dp)
            )
        }
    }
}

@Composable
private fun PlayerSeekButton(icon: androidx.compose.ui.graphics.vector.ImageVector, contentDescription: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(46.dp)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(28.dp))
    }
}
