package com.factory.filmbox

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

data class PlayRequest(
    val title: String,
    val episodes: List<Pair<String, String>>, // name to url, current line or channel list
    val index: Int,
    val startPositionMs: Long = 0,
    val isLive: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val onProgress: (episodeIndex: Int, positionMs: Long) -> Unit = { _, _ -> }
)

/**
 * Full-screen player: Media3 ExoPlayer (HLS + progressive), speed control,
 * episode/channel switching, resume position, D-pad channel change on TV.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(request: PlayRequest, store: Store, isTv: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(request.index.coerceIn(0, (request.episodes.size - 1).coerceAtLeast(0))) }
    var speed by remember { mutableFloatStateOf(store.defaultSpeed) }
    var error by remember { mutableStateOf<String?>(null) }
    var showControls by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(request.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var playing by remember { mutableStateOf(true) }
    var retriedAlt by remember { mutableStateOf(false) }
    // 手机默认竖屏播放，手动点「横屏」才横屏全屏；TV 保持横屏大屏
    var landscapeMode by remember { mutableStateOf(isTv) }
    val portrait = !isTv && !landscapeMode
    // 画面比例：0适应 1裁剪填满 2拉伸，横屏/TV 全屏铺满
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_ZOOM) }

    val player = remember {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(30000)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                store.bufferSeconds * 1000,
                (store.bufferSeconds * 2).coerceAtLeast(60) * 1000,
                2500, 5000
            )
            .build()
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setLoadControl(loadControl)
            .build()
    }

    fun playAt(i: Int, resumeMs: Long = 0) {
        if (request.episodes.isEmpty()) return
        index = i.coerceIn(0, request.episodes.size - 1)
        error = null; retriedAlt = false
        val url = request.episodes[index].second
        val item = MediaItem.fromUri(url)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(
                buildMap {
                    runCatching {
                        val u = java.net.URL(url)
                        put("Referer", "${u.protocol}://${u.host}/")
                    }
                    putAll(request.headers)
                })
        val lower = url.lowercase()
        val source = if (lower.contains(".m3u8") || lower.contains("/hls/") ||
            lower.contains("m3u8")) {
            HlsMediaSource.Factory(httpFactory).createMediaSource(item)
        } else {
            DefaultMediaSourceFactory(httpFactory).createMediaSource(item)
        }
        player.setMediaSource(source)
        player.setPlaybackSpeed(speed)
        player.prepare()
        if (resumeMs > 3000 && !request.isLive) player.seekTo(resumeMs)
        player.playWhenReady = true
        playing = true
    }

    DisposableEffect(Unit) {
        val activity = context as? Activity
        val oldOrientation = activity?.requestedOrientation
        if (!isTv) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        // 播放不息屏（点播/直播一样），退出播放页释放
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                // 无扩展名流常被误判：先换一种源类型重试一次，再提示换线路
                val url = request.episodes.getOrNull(index)?.second.orEmpty()
                if (!retriedAlt && url.startsWith("http")) {
                    retriedAlt = true
                    val httpFactory = DefaultHttpDataSource.Factory()
                        .setUserAgent("Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                        .setAllowCrossProtocolRedirects(true)
                        .setDefaultRequestProperties(request.headers)
                    val item = MediaItem.fromUri(url)
                    val alt = if (url.lowercase().contains(".m3u8"))
                        ProgressiveMediaSource.Factory(httpFactory).createMediaSource(item)
                    else HlsMediaSource.Factory(httpFactory).createMediaSource(item)
                    player.setMediaSource(alt); player.prepare()
                    player.playWhenReady = true
                    error = "播放重试中（换一种流类型）…"
                } else {
                    error = "播放失败：${e.errorCodeName}。已重试，返回换线路/换站点，或检查片源是否失效。"
                    showControls = true
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && !request.isLive &&
                    index < request.episodes.size - 1
                ) {
                    playAt(index + 1)
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(listener)
        playAt(index, request.startPositionMs)
        onDispose {
            request.onProgress(index, player.currentPosition.coerceAtLeast(0))
            player.removeListener(listener)
            player.release()
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            @Suppress("DEPRECATION")
            activity?.window?.decorView?.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
            if (!isTv) activity?.requestedOrientation =
                oldOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            positionMs = player.currentPosition.coerceAtLeast(0)
            durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
            bufferedMs = player.bufferedPosition.coerceAtLeast(0)
            if (positionMs > 0 && !request.isLive) request.onProgress(index, positionMs)
        }
    }

    // 播放页全程不息屏（暂停也不释放，退出才释放）；切横竖屏重新应用
    // 横屏/TV 真全屏：隐藏状态栏与导航栏，画面铺满；竖屏恢复系统栏
    LaunchedEffect(landscapeMode) {
        val activity = context as? Activity
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val decor = activity?.window?.decorView
        if (landscapeMode) {
            @Suppress("DEPRECATION")
            decor?.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        } else {
            @Suppress("DEPRECATION")
            decor?.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    LaunchedEffect(showControls) {
        if (showControls) {
            delay(6000)
            showControls = false
        }
    }

    BackHandler { onBack() }

    val rootFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }
    val rootModifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                // 控制条显示时方向键留给焦点移动选按钮；隐藏时上下换台/左右快进退
                if (showControls && ev.key in listOf(
                        Key.DirectionUp, Key.DirectionDown,
                        Key.DirectionLeft, Key.DirectionRight
                    )) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        if (!showControls) { showControls = true; true } else false
                    }
                    Key.DirectionUp -> {
                        if (request.isLive && index > 0) { playAt(index - 1); showControls = true; true }
                        else false
                    }
                    Key.DirectionDown -> {
                        if (request.isLive && index < request.episodes.size - 1) {
                            playAt(index + 1); showControls = true; true
                        } else false
                    }
                    Key.DirectionLeft -> {
                        if (!request.isLive) { player.seekTo((player.currentPosition - 15000).coerceAtLeast(0)); true }
                        else false
                    }
                    Key.DirectionRight -> {
                        if (!request.isLive) { player.seekTo(player.currentPosition + 15000); true }
                        else false
                    }
                    Key.MediaPlayPause, Key.Spacebar -> {
                        if (player.isPlaying) player.pause() else player.play(); true
                    }
                    Key.Menu -> { showControls = !showControls; true }
                    else -> false
                }
            }
    val videoContent: @Composable () -> Unit = {
      Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    setResizeMode(resizeMode)
                    keepScreenOn = true
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { it.setResizeMode(resizeMode); it.keepScreenOn = true },
            modifier = Modifier.fillMaxSize().clickable { if (!portrait) showControls = !showControls }
        )

        if (error != null) {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(error!!, color = Color.White, fontSize = 16.sp)
                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ControlChip("重试") { playAt(index, positionMs) }
                    if (index < request.episodes.size - 1) ControlChip("下一集/台") { playAt(index + 1) }
                    ControlChip("返回") { onBack() }
                }
            }
        }
      }
    }
    val controlsContent: @Composable (Modifier) -> Unit = { controlsModifier ->
            Column(
                controlsModifier
                    .fillMaxWidth()
                    .background(Color(0xCC000000))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    "${request.title} · ${request.episodes.getOrNull(index)?.first ?: ""}",
                    color = Color.White, fontSize = if (isTv) 20.sp else 16.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1
                )
                if (request.isLive) {
                    Text("● 直播", color = Color(0xFFF5B544), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                } else {
                    // 播放进度条：可拖动，显示已播/总时长与缓冲进度
                    val shownMs = scrubMs ?: positionMs
                    Slider(
                        value = if (durationMs > 0) shownMs.toFloat() / durationMs else 0f,
                        onValueChange = { v -> scrubMs = (v * durationMs).toLong() },
                        onValueChangeFinished = {
                            scrubMs?.let { player.seekTo(it) }
                            scrubMs = null
                            showControls = true
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFF5B544),
                            activeTrackColor = Color(0xFFF5B544),
                            inactiveTrackColor = Color(0xFF555B68)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(fmtTime(shownMs), color = Color.White, fontSize = 13.sp)
                        Text(
                            "缓冲 ${fmtTime(bufferedMs)} / ${fmtTime(durationMs)}",
                            color = Color(0xFFCCCCCC), fontSize = 13.sp
                        )
                    }
                }
                FlowRow(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ControlChip(if (playing) "暂停" else "播放") {
                        if (player.isPlaying) player.pause() else player.play()
                    }
                    if (!request.isLive) {
                        ControlChip("-15秒") { player.seekTo((player.currentPosition - 15000).coerceAtLeast(0)) }
                        ControlChip("+15秒") { player.seekTo(player.currentPosition + 15000) }
                    }
                    if (index > 0) ControlChip(if (request.isLive) "上一台" else "上一集") { playAt(index - 1) }
                    if (index < request.episodes.size - 1)
                        ControlChip(if (request.isLive) "下一台" else "下一集") { playAt(index + 1) }
                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                        ControlChip("${s}x", selected = speed == s) {
                            speed = s
                            store.defaultSpeed = s
                            player.setPlaybackSpeed(s)
                        }
                    }
                    ControlChip(
                        when (resizeMode) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "填满"
                            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "拉伸"
                            else -> "适应"
                        }
                    ) {
                        resizeMode = when (resizeMode) {
                            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    }
                    if (!isTv) ControlChip(if (landscapeMode) "竖屏" else "横屏") {
                        landscapeMode = !landscapeMode
                        showControls = true
                        (context as? Activity)?.requestedOrientation =
                            if (landscapeMode) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    ControlChip("返回") { onBack() }
                }
                if (request.episodes.size > 1) {
                    if (portrait) {
                        FlowRow(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            request.episodes.forEachIndexed { i, ep ->
                                ControlChip(ep.first, selected = i == index) { playAt(i) }
                            }
                        }
                    } else {
                        LazyRow(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(request.episodes) { i, ep ->
                                ControlChip(ep.first, selected = i == index) { playAt(i) }
                            }
                        }
                    }
                }
                if (isTv) {
                    Text("遥控器：上下换台 · 左右快进退 · 确定/菜单键呼出控制条 · 返回键退出", color = Color(0xFF999999), fontSize = 12.sp)
                }
            }
    }
    if (portrait) {
        // 竖屏：视频在上（16:9），选集/线路/控制在下可滚动
        Column(rootModifier) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) { videoContent() }
            controlsContent(
                Modifier.weight(1f).verticalScroll(rememberScrollState())
            )
        }
    } else {
        Box(rootModifier) {
            videoContent()
            if (showControls) controlsContent(Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
fun ControlChip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    focused -> Color(0xFFF5B544)
                    selected -> Color(0xFFF5B544).copy(alpha = 0.45f)
                    else -> Color(0xFF2A2F3A)
                }
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text, color = if (focused) Color(0xFF1A1405) else Color.White, fontSize = 14.sp, maxLines = 1)
    }
}

fun fmtTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
