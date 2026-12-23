package app.yingyin.player

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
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

private fun speedLabel(s: Float): String =
    if (s == s.toInt().toFloat()) "${s.toInt()}" else s.toString()

private fun epChipLabel(name: String): String {
    val raw = name.trim()
    val date = Regex("^第?(\\d{4})(\\d{2})(\\d{2})期").find(raw)
    if (date != null) return "${date.groupValues[2]}-${date.groupValues[3]}期"
    return if (raw.length > 8) raw.take(8) else raw
}

/** 播放失败分类：给用户看的标题 + 建议，而不是只甩一串 ExoPlayer 错误码。 */
private data class PlayFailure(
    val kind: String,
    val detail: String,
    val canSwitch: Boolean
)

private fun classifyPlaybackError(err: PlaybackException, tried: Int, total: Int): PlayFailure {
    val (kind, advice) = when (err.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "网络连接失败" to "连不上源站：检查手机网络，或这条线路已经失效"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            "源站返回错误" to "源站拒绝了这个地址（常见 403/404），资源可能已下架或限制外链"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
            "视频地址不存在" to "源站说找不到这个文件（404），这条线路的地址已失效"
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ->
            "返回的不是视频" to "源站返回了网页或其它内容，不是可播放的视频流"
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ->
            "系统拦截了 HTTP 播放" to "Android 9+ 默认禁止明文 HTTP 流量"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
            "没有读取权限" to "系统或源站拒绝了读取这个视频"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ->
            "视频格式不支持" to "播放地址不是有效的 m3u8/mp4 视频流，换一条线路试试"
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ->
            "解码失败" to "这台设备解不了这条视频流（编码/分辨率不支持），换一条线路试试"
        PlaybackException.ERROR_CODE_DRM_UNSPECIFIED,
        PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
        PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR,
        PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
        PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION,
        PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR ->
            "版权保护限制" to "这条流受 DRM 保护，当前设备无法播放"
        else -> "播放出错" to "错误码 ${err.errorCodeName}"
    }
    // 自动切线会把所有候选都试一遍，报错时要说清楚已经试过几条，用户才知道“换线路”还有没有意义。
    val prefix = if (tried > 1) "已试完 $tried/$total 条候选线路。" else ""
    return PlayFailure(kind, prefix + advice, canSwitch = total > 1)
}

private fun timeoutFailure(tried: Int, total: Int) = PlayFailure(
    "线路无响应（超时）",
    (if (tried > 1) "已试完 $tried/$total 条候选线路。" else "") + "8 秒内没有加载出画面，源站可能很慢或已失效",
    canSwitch = total > 1
)

/** 组内的一条真实轨道（Media3 的 group 可以含多条音轨/字幕轨，之前按 group 循环会把它们当成同一条）。 */
private class TrackChoice(val group: TrackGroup, val trackIndex: Int)

private fun trackLabelOf(f: Format, index: Int): String {
    val label = f.label?.takeIf { it.isNotBlank() }
    val lang = f.language?.takeIf { it.isNotBlank() && !it.equals("und", true) }
    return listOfNotNull(label, lang).distinct().joinToString(" · ").ifBlank { "轨道 ${index + 1}" }
}

private fun trackLabelsOf(tracks: Tracks, type: Int): List<String> =
    tracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).map { i -> trackLabelOf(g.getTrackFormat(i), i) }
    }

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    title: String,
    lines: List<Line>,
    epIdx: Int,
    startMs: Long = 0L,
    lineIdx: Int = 0,
    /** 起播提示（例如续播找不到原集名、改从第一集开始），几秒后自动消失。 */
    notice: String = "",
    onBack: () -> Unit,
    onEpChange: (Int, String) -> Unit = { _, _ -> },
    onProgress: (Long, Long) -> Unit = { _, _ -> },
    /** 实际在播的线路/集（自动切线、手动换线、换集都会变）。调用方据此写历史、返回详情，
     *  不能再用进入播放器时的路由参数，否则历史里会一直记着最初那条线。 */
    onActualLine: (lineIdx: Int, from: String, epIdx: Int, epName: String, posMs: Long, durMs: Long) -> Unit =
        { _, _, _, _, _, _ -> }
) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val exo = remember {
        // 显式声明媒体用途并开启音频焦点处理（handleAudioFocus=true）：
        // 来电/其它 App 抢焦点时 ExoPlayer 会按系统焦点策略暂停/恢复，不再只是普通播放器。
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        ExoPlayer.Builder(ctx)
            .setAudioAttributes(attrs, true)
            .build()
    }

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
    // 重试当前线路 / 换线路时手动触发重新起播（ci 不变也要重新 prepare）。
    var reloadTick by remember { mutableIntStateOf(0) }
    var resumeAt by remember { mutableLongStateOf(startMs.coerceAtLeast(0L)) }
    var stateText by remember { mutableStateOf("准备中") }
    var playbackState by remember { mutableIntStateOf(Player.STATE_IDLE) }
    var failure by remember { mutableStateOf<PlayFailure?>(null) }
    var switching by remember { mutableStateOf(false) }
    var bufferSince by remember { mutableLongStateOf(0L) }
    var lastProgressAt by remember { mutableLongStateOf(0L) }
    // 卡顿看门狗：缓冲时看播放位置是否还在走，而不是只看「位置是不是 0」。
    var lastSeenPos by remember { mutableLongStateOf(-1L) }
    var stalledSince by remember { mutableLongStateOf(0L) }
    // 用户意图（想不想播），不是 exo.isPlaying：缓冲期 isPlaying=false，但用户并没有按暂停。
    // 暂停按钮、自动切线、看门狗都以它为准，否则缓冲时点暂停反而会触发 exo.play()。
    var wantPlay by remember { mutableStateOf(true) }

    var controlsVisible by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(startMs.coerceAtLeast(0L)) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    // A15（可选补齐）：倍速偏好记住上次选择，下次进播放器/换集沿用；只接受面板里提供的档位。
    var speed by remember {
        val saved = ctx.getSharedPreferences("yingyin", 0).getFloat("playerSpeed", 1f)
        mutableFloatStateOf(if (SPEEDS.any { it == saved }) saved else 1f)
    }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }

    // 音轨/字幕：按「组内实际轨道」枚举，而不是按 group 个数；字幕有 自动/关闭/指定 三态。
    var audioLabels by remember { mutableStateOf<List<String>>(emptyList()) }
    var textLabels by remember { mutableStateOf<List<String>>(emptyList()) }
    // 0=自动，1=关闭（仅字幕），2=指定轨道
    var audioMode by remember { mutableIntStateOf(0) }
    var audioSel by remember { mutableIntStateOf(-1) }
    var textMode by remember { mutableIntStateOf(0) }
    var textSel by remember { mutableIntStateOf(-1) }

    // 底部面板：音轨 / 字幕 / 倍速 / 选集（同一套面板，避免弹窗遮住画面再叠一层）。
    var panel by remember { mutableStateOf<String?>(null) }
    var epSegment by remember { mutableIntStateOf(0) }

    // 连播：播完给 5 秒倒计时，可立即下一集、取消自动播放；关闭连播后停在片尾。
    var autoNext by remember { mutableStateOf(true) }
    var endedCountdown by remember { mutableIntStateOf(0) }
    var endedAt by remember { mutableLongStateOf(0L) }

    var noticeText by remember { mutableStateOf(notice) }
    LaunchedEffect(notice) {
        noticeText = notice
        if (notice.isNotBlank()) {
            delay(6000L)
            noticeText = ""
        }
    }

    fun currentChoices(type: Int): List<TrackChoice> {
        val out = ArrayList<TrackChoice>()
        exo.currentTracks.groups.filter { it.type == type }.forEach { g ->
            for (i in 0 until g.length) out.add(TrackChoice(g.mediaTrackGroup, i))
        }
        return out
    }

    fun applyTextSelection(mode: Int, idx: Int) {
        val b = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (mode == 1) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else if (mode == 2) {
            val c = currentChoices(C.TRACK_TYPE_TEXT).getOrNull(idx) ?: return
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(c.group, c.trackIndex))
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        }
        exo.trackSelectionParameters = b.build()
        textMode = mode
        textSel = if (mode == 2) idx else -1
    }

    fun applyAudioSelection(mode: Int, idx: Int) {
        val b = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        if (mode == 2) {
            val c = currentChoices(C.TRACK_TYPE_AUDIO).getOrNull(idx) ?: return
            b.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .setOverrideForType(TrackSelectionOverride(c.group, c.trackIndex))
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
        }
        exo.trackSelectionParameters = b.build()
        audioMode = mode
        audioSel = if (mode == 2) idx else -1
    }

    fun reportNow() {
        val pos = exo.currentPosition
        val dur = exo.duration
        if (pos > 0L && dur > 0L) onProgress(pos, dur)
    }

    // 返回前把当前进度同步给调用方（历史记录/详情续播位置），再退出。
    fun exitPlayer() {
        reportNow()
        onBack()
    }

    BackHandler { exitPlayer() }

    /** 下一集要按「正在播放的那条线路」的集序找：自动切线后候选来自另一条线路，
     *  各线路集序可能不同（缺集/多花絮），沿用原线路下标会重复或跳过一集。 */
    fun currentLinePos(): Pair<Int, Line>? {
        val cur = candidates.getOrNull(ci) ?: candidates.firstOrNull() ?: return null
        val line = lines.getOrNull(cur.lineIdx) ?: return null
        val key = epKeyOf(cur.ep.name)
        val at = line.eps.indexOfFirst { epKeyOf(it.name) == key }
            .let { if (it >= 0) it else line.eps.indexOfFirst { it.url == cur.ep.url } }
        if (at < 0) return null
        return at to line
    }

    fun nextInCurrentLine(): Pair<Int, Line>? {
        val (at, line) = currentLinePos() ?: return null
        if (at + 1 >= line.eps.size) return null
        return (at + 1) to line
    }

    fun prevInCurrentLine(): Pair<Int, Line>? {
        val (at, line) = currentLinePos() ?: return null
        if (at - 1 < 0) return null
        return (at - 1) to line
    }

    fun hasNextEpisode(): Boolean = nextInCurrentLine() != null

    fun resetEndedState() {
        endedAt = 0L
        endedCountdown = 0
    }

    fun nextEpisode() {
        val (next, line) = nextInCurrentLine() ?: return
        resetEndedState()
        resumeAt = 0L
        wantPlay = true
        playingEp = next
        onEpChange(next, line.from)
    }

    fun jumpToEpisode(at: Int) {
        val line = currentLinePos()?.second ?: return
        if (line.eps.getOrNull(at) == null) return
        panel = null
        resetEndedState()
        resumeAt = 0L
        wantPlay = true
        playingEp = at
        onEpChange(at, line.from)
    }

    fun prepareSwitch() {
        resumeAt = exo.currentPosition.coerceAtLeast(0L)
        failure = null
        bufferSince = 0L
        stalledSince = 0L
        lastSeenPos = -1L
        resetEndedState()
        reloadTick += 1
    }

    fun retryCurrent() {
        prepareSwitch()
        wantPlay = true
    }

    fun switchToNextCandidate() {
        if (candidates.size <= 1) return
        prepareSwitch()
        wantPlay = true
        ci = (ci + 1) % candidates.size
    }

    DisposableEffect(Unit) {
        val act = ctx.activityOrNull()
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            // 切后台/锁屏时主动暂停，避免外放声音跟着进另一个 App；同时清掉播放意图，
            // 回到前台时按钮显示「播放」，不会误显示成暂停。
            if (event == Lifecycle.Event.ON_STOP) {
                wantPlay = false
                exo.pause()
            }
        }
        (act as? ComponentActivity)?.lifecycle?.addObserver(lifecycleObserver)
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

    // 只在前台真正播放（isPlaying）时保持亮屏：暂停/缓冲停住/播完/报错都要释放，
    // 否则停在播放页不播也常亮，夜里挂着很耗电。
    DisposableEffect(isPlaying) {
        view.keepScreenOn = isPlaying
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(ci, playingEp, lineIdx, reloadTick) {
        failure = null
        bufferSince = 0L
        stalledSince = 0L
        lastSeenPos = -1L
        resetEndedState()
        audioMode = 0
        audioSel = -1
        textMode = 0
        textSel = -1
        panel = null
        // 上一集的 TrackSelectionOverride 绑定的是旧 media 的 TrackGroup，必须清掉；
        // 字幕/音轨的禁用状态也要恢复，否则换集后还沿用上一集的设置而 UI 显示“自动”。
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .build()
        val c = candidates.getOrNull(ci) ?: candidates.firstOrNull()
        if (c == null) {
            failure = PlayFailure(
                "找不到这一集",
                "「${playingEpName ?: "第${playingEp + 1}集"}」在可用线路里找不到对应集数，返回详情换一条线路",
                canSwitch = false
            )
            return@LaunchedEffect
        }
        exo.stop()
        val startPos = resumeAt.coerceAtLeast(0L)
        android.util.Log.d("YYPLAY", "start ep=$playingEp epName=${c.ep.name} cand=${ci + 1}/${candidates.size} prefLine=$lineIdx line=${c.from} url=${c.ep.url}")
        exo.setMediaItem(MediaItem.fromUri(c.ep.url))
        if (startPos > 0L) exo.seekTo(startPos)
        exo.prepare()
        exo.playWhenReady = wantPlay
        // 续播位置只用于第一次起播；后续切线路用切换前的播放位置，不能每次都跳回 startMs。
        resumeAt = 0L
        // 实际在播的线路可能因为自动切线/用户换线已经不是路由里那条：立刻上报，历史跟着改。
        val actualEpIdx = lines.getOrNull(c.lineIdx)?.eps?.indexOfFirst { it.url == c.ep.url }
            ?.takeIf { it >= 0 } ?: playingEp
        onActualLine(c.lineIdx, c.from, actualEpIdx, c.ep.name, startPos, 0L)
    }

    LaunchedEffect(playingEp, candidates) {
        while (true) {
            val nowMs = System.currentTimeMillis()
            val sec = exo.currentPosition / 1000
            val st = exo.playbackState
            playbackState = st
            stateText = when (st) {
                Player.STATE_IDLE -> "准备中"
                Player.STATE_BUFFERING ->
                    if (!wantPlay) "已暂停（取消起播）"
                    else "缓冲中 ${if (bufferSince > 0L) ((nowMs - bufferSince) / 1000).coerceAtLeast(0L) else 0L}s"
                Player.STATE_READY -> when {
                    exo.isPlaying -> "播放中 ${sec}s"
                    !wantPlay -> "已暂停 ${sec}s"
                    else -> "准备播放 ${sec}s"
                }
                Player.STATE_ENDED -> "播放结束"
                else -> "?"
            }
            isPlaying = exo.isPlaying
            if (!dragging) position = exo.currentPosition.coerceAtLeast(0L)
            duration = exo.duration.coerceAtLeast(0L)
            val tracks = exo.currentTracks
            val newTextLabels = trackLabelsOf(tracks, C.TRACK_TYPE_TEXT)
            if (newTextLabels != textLabels) textLabels = newTextLabels
            val newAudioLabels = trackLabelsOf(tracks, C.TRACK_TYPE_AUDIO)
            if (newAudioLabels != audioLabels) audioLabels = newAudioLabels
            val err = exo.playerError
            // 真正开始播放后每 5 秒回报一次，历史里的进度条和续播才有意义。
            if (exo.isPlaying && exo.duration > 0) {
                val now = System.currentTimeMillis()
                if (now - lastProgressAt > 5_000L) {
                    onProgress(exo.currentPosition, exo.duration)
                    lastProgressAt = now
                }
            }
            if (failure == null && !switching) {
                if (err != null) {
                    if (ci < candidates.lastIndex) {
                        switching = true
                        wantPlay = exo.playWhenReady
                        bufferSince = 0L
                        resumeAt = exo.currentPosition
                        ci += 1
                        delay(1200)
                        switching = false
                    } else {
                        failure = classifyPlaybackError(err, ci + 1, candidates.size)
                    }
                } else {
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
                                failure = timeoutFailure(ci + 1, candidates.size)
                            }
                        }
                    } else {
                        bufferSince = 0L
                        stalledSince = 0L
                        lastSeenPos = exo.currentPosition
                    }
                }
            }
            // 播完自动下一集：不再 1.2 秒直接跳，给 5 秒倒计时 + 立即下一集 / 取消 / 连播开关；
            // 用户拖回进度或暂停时 playbackState 变化，倒计时自动作废。
            if (exo.playbackState == Player.STATE_ENDED && !switching && failure == null) {
                if (!autoNext || !hasNextEpisode()) {
                    resetEndedState()
                } else {
                    val now = System.currentTimeMillis()
                    if (endedAt == 0L) endedAt = now
                    val left = 5 - ((now - endedAt) / 1000).toInt()
                    if (left <= 0) {
                        resetEndedState()
                        nextEpisode()
                    } else {
                        endedCountdown = left
                    }
                }
            } else {
                resetEndedState()
            }
            delay(500)
        }
    }

    LaunchedEffect(controlsVisible, isPlaying, panel) {
        if (controlsVisible && isPlaying && panel == null) {
            delay(4200)
            controlsVisible = false
        }
    }

    // 当前实际在播的线路/集（候选线路可能与进入时的 lineIdx 不同）。
    val curPosPair = currentLinePos()
    val curLine = curPosPair?.second
    val curEpAt = curPosPair?.first ?: playingEp
    val curEps = curLine?.eps.orEmpty()

    // A13：平台 MediaSession（minSdk 21 原生可用，不新增依赖）接入播放/暂停/上下集/seek，
    // 锁屏、蓝牙耳机、通知栏媒体控件都能控制播放，并和页面状态双向同步。
    val mediaSession = remember { MediaSession(ctx.applicationContext, "YingyinPlayer") }
    val curEpLabel = curEps.getOrNull(curEpAt)?.name?.takeIf { it.isNotBlank() } ?: "第${curEpAt + 1}集"
    val canSkipPrev = prevInCurrentLine() != null
    val canSkipNext = hasNextEpisode()

    LaunchedEffect(title, curEpLabel) {
        // 元数据：片名 + 当前集名（自动切线/换集后 curEpLabel 变化会跟着更新）。
        mediaSession.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, curEpLabel)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, curEpLabel)
                .build()
        )
    }

    LaunchedEffect(
        mediaSession, playbackState, isPlaying, wantPlay, failure, curEpLabel, speed,
        canSkipPrev, canSkipNext, position / 1000L
    ) {
        // 播放状态同步给系统：锁屏/耳机/车机看到的播放/暂停、当前进度、上下一集能力。
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP or
            (if (canSkipNext) PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_FAST_FORWARD else 0L) or
            (if (canSkipPrev) PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_REWIND else 0L)
        val mediaState = when {
            failure != null -> PlaybackState.STATE_ERROR
            playbackState == Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
            playbackState == Player.STATE_BUFFERING ->
                if (wantPlay) PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PAUSED
            isPlaying -> PlaybackState.STATE_PLAYING
            wantPlay && playbackState == Player.STATE_READY -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        mediaSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    mediaState,
                    exo.currentPosition.coerceAtLeast(0L),
                    if (mediaState == PlaybackState.STATE_PLAYING) speed else 0f,
                    SystemClock.elapsedRealtime()
                )
                .build()
        )
    }

    DisposableEffect(mediaSession) {
        val handler = Handler(Looper.getMainLooper())
        mediaSession.setCallback(object : MediaSession.Callback() {
            override fun onPlay() {
                wantPlay = true
                resetEndedState()
                exo.play()
            }

            override fun onPause() {
                wantPlay = false
                exo.pause()
            }

            override fun onStop() {
                wantPlay = false
                exo.pause()
            }

            override fun onSkipToNext() {
                if (hasNextEpisode()) nextEpisode()
            }

            override fun onSkipToPrevious() {
                prevInCurrentLine()?.let { jumpToEpisode(it.first) }
            }

            override fun onSeekTo(pos: Long) {
                exo.seekTo(pos.coerceAtLeast(0L))
                resetEndedState()
            }
        }, handler)
        mediaSession.isActive = true
        val noisyReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    // 拔出耳机/蓝牙断开：立即暂停并清掉播放意图，不能把声音突然切去外放。
                    wantPlay = false
                    resetEndedState()
                    exo.pause()
                }
            }
        }
        val noisyFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        try {
            ContextCompat.registerReceiver(
                ctx.applicationContext,
                noisyReceiver,
                noisyFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Throwable) {
            // 个别 ROM 注册失败时不让播放页崩；音频焦点暂停仍由 ExoPlayer 负责。
        }
        onDispose {
            try {
                ctx.applicationContext.unregisterReceiver(noisyReceiver)
            } catch (_: Throwable) {
            }
            mediaSession.isActive = false
            mediaSession.setCallback(null)
            mediaSession.release()
        }
    }

    // 倍速偏好（含首次进入播放器时恢复保存的速度）；换集/切线路 ExoPlayer 会保留当前速度，这里也兜底同步。
    LaunchedEffect(speed) {
        exo.setPlaybackSpeed(speed)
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

        if (controlsVisible || failure != null) {
            // 控制层避让状态栏/刘海/导航栏：横屏时刘海在左右两侧，竖屏在上下。
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                        )
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable { exitPlayer() },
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
                        "$stateText · ${epChipLabel(curEps.getOrNull(curEpAt)?.name ?: "第${curEpAt + 1}集")}",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "选集",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable {
                            panel = if (panel == "episodes") null else {
                                epSegment = curEpAt / 50
                                "episodes"
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
                Spacer(Modifier.width(6.dp))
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
                    Spacer(Modifier.width(6.dp))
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
                                val keepIntent = wantPlay
                                prepareSwitch()
                                wantPlay = keepIntent
                                ci = (ci + 1) % candidates.size
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            if (controlsVisible) {
                Row(
                    Modifier
                        .align(Alignment.Center)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                    horizontalArrangement = Arrangement.spacedBy(30.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayerSeekButton(Icons.Rounded.Replay10, "后退10秒") {
                        exo.seekTo((exo.currentPosition - 10_000L).coerceAtLeast(0L))
                        resetEndedState()
                    }
                    Box(
                        Modifier
                            .size(62.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.15f))
                            .clickable {
                                // 用用户意图切换，而不是 exo.isPlaying：缓冲期 isPlaying=false，
                                // 以前这时点“暂停”会被当成“播放”，越点越播。
                                if (wantPlay) {
                                    wantPlay = false
                                    exo.pause()
                                } else {
                                    wantPlay = true
                                    resetEndedState()
                                    exo.play()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (wantPlay) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (wantPlay) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    PlayerSeekButton(Icons.Rounded.Forward10, "前进10秒") {
                        val max = exo.duration.coerceAtLeast(0L)
                        val target = exo.currentPosition + 10_000L
                        exo.seekTo(if (max > 0L) target.coerceAtMost(max) else target)
                        resetEndedState()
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
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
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
                        resetEndedState()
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
                    if (audioLabels.size > 1) {
                        Text(
                            when {
                                audioMode == 2 -> "音轨·${audioLabels.getOrNull(audioSel)?.take(6) ?: (audioSel + 1)}"
                                else -> "音轨·自动"
                            },
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.10f))
                                .clickable { panel = if (panel == "audio") null else "audio" }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    if (textLabels.isNotEmpty()) {
                        Text(
                            when {
                                textMode == 1 -> "字幕·关"
                                textMode == 2 -> "字幕·${textLabels.getOrNull(textSel)?.take(6) ?: (textSel + 1)}"
                                else -> "字幕·自动"
                            },
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.10f))
                                .clickable { panel = if (panel == "text") null else "text" }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        "${speedLabel(speed)}x",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable { panel = if (panel == "speed") null else "speed" }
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

        // 播完后的连播控制：倒计时 + 立即下一集 + 取消自动播放/连播开关。
        if (playbackState == Player.STATE_ENDED && hasNextEpisode() && failure == null && panel == null) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(start = 20.dp, end = 20.dp, bottom = 108.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF14161B).copy(alpha = 0.94f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    if (autoNext) "${endedCountdown.coerceAtLeast(1)} 秒后自动播放下一集"
                    else "已播完 · 连播已关闭",
                    color = Color.White,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PanelChip("立即下一集", active = true) { nextEpisode() }
                    if (autoNext) {
                        PanelChip("取消自动播放") {
                            autoNext = false
                            resetEndedState()
                        }
                    } else {
                        PanelChip("开启连播") { autoNext = true }
                    }
                }
            }
        }

        // 选集/音轨/字幕/倍速面板（从底部弹出，盖在控制层上方）。
        panel?.let { which ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { panel = null }
            ) {
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF16181D).copy(alpha = 0.98f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                        .padding(14.dp)
                ) {
                    when (which) {
                        "speed" -> {
                            PanelTitle("倍速")
                            SPEEDS.forEach { s ->
                                PanelRow(
                                    text = if (s == 1f) "1x · 正常速度" else "${speedLabel(s)}x",
                                    selected = speed == s,
                                    highlight = s == 1f
                                ) {
                                    speed = s
                                    exo.setPlaybackSpeed(s)
                                    // 记住倍速偏好（下次进播放器沿用）
                                    ctx.getSharedPreferences("yingyin", 0).edit().putFloat("playerSpeed", s).apply()
                                    panel = null
                                }
                            }
                        }
                        "audio" -> {
                            PanelTitle("音轨（共 ${audioLabels.size} 条）")
                            PanelRow("自动（跟随片源）", selected = audioMode == 0) {
                                applyAudioSelection(0, -1)
                                panel = null
                            }
                            audioLabels.forEachIndexed { i, label ->
                                PanelRow(label, selected = audioMode == 2 && audioSel == i) {
                                    applyAudioSelection(2, i)
                                    panel = null
                                }
                            }
                        }
                        "text" -> {
                            PanelTitle("字幕（共 ${textLabels.size} 条）")
                            PanelRow("自动（跟随片源）", selected = textMode == 0) {
                                applyTextSelection(0, -1)
                                panel = null
                            }
                            PanelRow("关闭字幕", selected = textMode == 1) {
                                applyTextSelection(1, -1)
                                panel = null
                            }
                            textLabels.forEachIndexed { i, label ->
                                PanelRow(label, selected = textMode == 2 && textSel == i) {
                                    applyTextSelection(2, i)
                                    panel = null
                                }
                            }
                        }
                        "episodes" -> {
                            Column(
                                Modifier
                                    .heightIn(max = 380.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "选集 · ${curLine?.from ?: ""}",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        "第 ${curEpAt + 1}/${curEps.size} 集",
                                        color = Color.White.copy(alpha = 0.6f),
                                        fontSize = 11.sp
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val prev = prevInCurrentLine()
                                    PanelChip("上一集", enabled = prev != null) {
                                        prev?.let { jumpToEpisode(it.first) }
                                    }
                                    val next = nextInCurrentLine()
                                    PanelChip("下一集", enabled = next != null) {
                                        next?.let { jumpToEpisode(it.first) }
                                    }
                                    PanelChip(
                                        if (autoNext) "连播·开" else "连播·关",
                                        active = autoNext
                                    ) {
                                        autoNext = !autoNext
                                        if (!autoNext) resetEndedState()
                                    }
                                }
                                if (curEps.size > 50) {
                                    // 长剧按 50 集分段，避免一次铺几百个按钮。
                                    Spacer(Modifier.height(10.dp))
                                    val segCount = (curEps.size + 49) / 50
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        for (seg in 0 until segCount) {
                                            val from = seg * 50 + 1
                                            val to = minOf(curEps.size, (seg + 1) * 50)
                                            PanelChip(
                                                "$from-$to",
                                                active = epSegment == seg
                                            ) { epSegment = seg }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                val from = (epSegment * 50).coerceIn(0, maxOf(0, curEps.size))
                                val to = minOf(curEps.size, from + 50)
                                (from until to).toList().chunked(4).forEach { row ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        row.forEach { idx ->
                                            val active = idx == curEpAt
                                            Box(
                                                Modifier
                                                    .weight(1f)
                                                    .height(36.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(if (active) Accent else Color.White.copy(alpha = 0.08f))
                                                    .clickable { jumpToEpisode(idx) },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    epChipLabel(curEps.getOrNull(idx)?.name ?: "第${idx + 1}集"),
                                                    color = if (active) Color(0xFF1A0D08) else Color.White.copy(alpha = 0.85f),
                                                    fontSize = 11.sp,
                                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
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

        if (noticeText.isNotBlank()) {
            Text(
                noticeText,
                color = Color(0xFF1A0D08),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(top = 64.dp, start = 20.dp, end = 20.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Accent.copy(alpha = 0.94f))
                    .clickable { noticeText = "" }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        if (playbackState == Player.STATE_BUFFERING && failure == null && wantPlay) {
            CircularProgressIndicator(color = Accent, modifier = Modifier.align(Alignment.Center))
        }

        failure?.let { f ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(24.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF14161B).copy(alpha = 0.95f))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(f.kind, color = Color(0xFFFF9B8A), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    f.detail,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PanelChip("重试当前线路", active = true) { retryCurrent() }
                    if (f.canSwitch && candidates.size > 1) {
                        PanelChip("换一条线路") { switchToNextCandidate() }
                    }
                    PanelChip("返回") { exitPlayer() }
                }
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) {
    Text(
        text,
        color = Color.White,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
    )
}

@Composable
private fun PanelRow(
    text: String,
    selected: Boolean,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Accent.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text,
            color = if (selected) AccentSoft else if (highlight) Color.White else Color.White.copy(alpha = 0.82f),
            fontSize = 13.sp,
            fontWeight = if (selected || highlight) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (selected) Text("当前", color = AccentSoft, fontSize = 11.sp)
    }
}

@Composable
private fun PanelChip(
    text: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (active) Accent
                else Color.White.copy(alpha = if (enabled) 0.12f else 0.04f)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text,
            color = when {
                active -> Color(0xFF1A0D08)
                enabled -> Color.White.copy(alpha = 0.9f)
                else -> Color.White.copy(alpha = 0.3f)
            },
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
        )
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
