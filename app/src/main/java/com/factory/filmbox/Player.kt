package com.factory.filmbox

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.rtsp.RtspMediaSource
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
    val onProgress: (episodeIndex: Int, positionMs: Long) -> Unit = { _, _ -> },
    /** 自动连播/手动下一集时解析下一集地址（同线路）；null 表示地址已可直接播 */
    val resolveEpisode: (suspend (Int) -> Pair<String, Map<String, String>>)? = null,
    /** 直播同名备用线路（与 episodes 一一对应），播放失败自动换下一条 */
    val altUrls: List<List<String>> = emptyList()
)

/** 播放器实例跨页面复用：返回详情不释放、不丢缓冲，重进同一集直接续播 */
object PlayerHolder {
    var player: ExoPlayer? = null
    var url: String = ""
    var softDecode: Boolean = false
    var positionMs: Long = 0
    var isLive: Boolean = false
}

/**
 * Full-screen player: Media3 ExoPlayer (HLS + progressive), speed control,
 * episode/channel switching, resume position, D-pad channel change on TV.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(request: PlayRequest, store: Store, isTv: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(request.index.coerceIn(0, (request.episodes.size - 1).coerceAtLeast(0))) }
    var episodesState by remember { mutableStateOf(request.episodes) }
    var headersState by remember { mutableStateOf(request.headers) }
    var autoNextCancelledFor by remember { mutableIntStateOf(-1) }
    var resolvingNext by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(store.defaultSpeed) }
    var error by remember { mutableStateOf<String?>(null) }
    // 控制条平时不显示：点中间 OK/菜单键才出现，几秒自动消失，上下键直接换台
    var showControls by remember { mutableStateOf(false) }
    var controlsTick by remember { mutableIntStateOf(0) }
    fun pokeControls() { showControls = true; controlsTick++ }
    var channelBanner by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(request.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var pendingSeekMs by remember { mutableStateOf<Long?>(null) }
    var seekJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var playing by remember { mutableStateOf(true) }
    var retriedAlt by remember { mutableStateOf(false) }
    var altIndex by remember { mutableIntStateOf(0) }
    var digitBuffer by remember { mutableStateOf("") }
    var digitJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // 手机默认竖屏播放，手动点「横屏」才横屏全屏；TV 保持横屏大屏
    var landscapeMode by remember { mutableStateOf(isTv) }
    val portrait = !isTv && !landscapeMode
    // 屏幕自适应：默认按屏幕/视频比例自动选（铺满且不变形，裁剪过多自动适应）
    // 手动可切 自适应/适应/填满/拉伸
    var resizeChoice by remember { mutableIntStateOf(-1) } // -1自适应
    var videoAspect by remember { mutableFloatStateOf(16f / 9f) }
    val cfg = LocalConfiguration.current
    val screenAspect = if (cfg.screenHeightDp > 0)
        cfg.screenWidthDp.toFloat() / cfg.screenHeightDp else 16f / 9f
    val resizeMode = when {
        resizeChoice >= 0 -> resizeChoice
        portrait -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        else -> {
            val crop = maxOf(screenAspect, videoAspect) / minOf(screenAspect, videoAspect)
            if (crop <= 1.22f) AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }
    // 硬件加速默认硬解；设置可切软解；硬解失败自动降软解重建播放器
    var softDecode by remember { mutableStateOf(store.softDecode) }
    var playerGen by remember { mutableIntStateOf(0) }
    var resumeAtMs by remember { mutableLongStateOf(request.startPositionMs) }
    // DLNA 投屏
    val scope = rememberCoroutineScope()
    var showCast by remember { mutableStateOf(false) }
    var castDevices by remember { mutableStateOf<List<CastDevice>>(emptyList()) }
    var castSearching by remember { mutableStateOf(false) }
    var castTarget by remember { mutableStateOf<CastDevice?>(null) }
    var castMsg by remember { mutableStateOf<String?>(null) }
    var brightness by remember { mutableFloatStateOf(0.7f) }
    var showBrightness by remember { mutableStateOf(false) }
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    var volume by remember { mutableFloatStateOf(
        audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)) }
    var showVolume by remember { mutableStateOf(false) }
    fun applyVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC,
            (volume * max).toInt().coerceIn(0, max), 0)
        showVolume = true
    }

    val player = remember(playerGen) {
        // 播放器复用：同为直播/点播且同解码方式才复用（缓冲策略不同，混用拖慢直播起播）
        PlayerHolder.player?.takeIf {
            PlayerHolder.softDecode == softDecode && PlayerHolder.isLive == request.isLive
        }?.let { return@remember it }
        PlayerHolder.player?.release(); PlayerHolder.player = null; PlayerHolder.url = ""
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(if (request.isLive) 8000 else 15000)
            .setReadTimeoutMs(if (request.isLive) 15000 else 30000)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                // 直播低起播缓冲：攒够约 0.4 秒就出画，换台不等大缓冲；点播保持大缓冲抗抖动
                if (request.isLive) 15000 else maxOf(store.bufferSeconds, 60) * 1000,
                if (request.isLive) 50000 else maxOf(store.bufferSeconds * 3, 180) * 1000,
                if (request.isLive) 400 else 800,
                if (request.isLive) 800 else 1500
            )
            // 保留已播缓冲：回退/拖回已缓冲区间直接播，不重新加载
            .setBackBuffer(120_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val renderers = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        if (softDecode) {
            // 软解兜底：优先软件解码器（老盒子/花屏时）
            renderers.setMediaCodecSelector(object : MediaCodecSelector {
                override fun getDecoderInfos(
                    mimeType: String, requiresSecureDecoder: Boolean,
                    requiresTunnelingDecoder: Boolean
                ): List<MediaCodecInfo> {
                    val all = MediaCodecUtil.getDecoderInfos(
                        mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                    return all.sortedBy { info ->
                        val n = info.name.lowercase()
                        if (n.startsWith("omx.google") || n.startsWith("c2.android") ||
                            n.contains("sw") || n.contains("ffmpeg")) 0 else 1
                    }
                }
            })
        }
        ExoPlayer.Builder(context.applicationContext, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setLoadControl(loadControl)
            .build().also {
                PlayerHolder.player = it
                PlayerHolder.softDecode = softDecode
                PlayerHolder.isLive = request.isLive
            }
    }

    val preloadedUrls = remember { mutableSetOf<String>() }
    var preloadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    /** 上下换台预加载：后台预热相邻频道的播放列表与首分片（DNS/连接/CDN 缓存），
     *  真换过去时起播更快；只预热不解码，不抢当前播放带宽（小流量 Range 请求） */
    fun preloadAdjacent(center: Int) {
        if (!request.isLive) return
        val targets = listOf(center - 1, center + 1)
            .filter { it in episodesState.indices }
            .map { episodesState[it].second }
            .filter { it.startsWith("http") && it !in preloadedUrls }
        if (targets.isEmpty()) return
        preloadJob?.cancel()
        preloadJob = scope.launch(Dispatchers.IO) {
            for (u in targets) {
                preloadedUrls.add(u)
                runCatching {
                    fun head(url: String, maxBytes: Int): String {
                        var current = url
                        repeat(4) {
                            val conn = (java.net.URL(current).openConnection()
                                as java.net.HttpURLConnection).apply {
                                connectTimeout = 3000; readTimeout = 3000
                                instanceFollowRedirects = false
                                setRequestProperty("User-Agent",
                                    "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                                setRequestProperty("Range", "bytes=0-${maxBytes - 1}")
                                runCatching {
                                    val x = java.net.URL(current)
                                    setRequestProperty("Referer", "${x.protocol}://${x.host}/")
                                }
                                headersState.forEach { (k, v) -> setRequestProperty(k, v) }
                            }
                            try {
                                val code = conn.responseCode
                                if (code in 301..308) {
                                    val loc = conn.getHeaderField("Location")
                                        ?: return ""
                                    current = java.net.URL(java.net.URL(current), loc).toString()
                                    return@repeat
                                }
                                if (code !in 200..299) return ""
                                val buf = ByteArray(maxBytes)
                                var total = 0
                                conn.inputStream.use { input ->
                                    while (total < maxBytes) {
                                        val n = input.read(buf, total, maxBytes - total)
                                        if (n <= 0) break
                                        total += n
                                    }
                                }
                                return String(buf, 0, total, Charsets.UTF_8)
                            } finally { conn.disconnect() }
                        }
                        return ""
                    }
                    val text = head(u, 65536)
                    if (text.contains("#EXTM3U") || text.contains("#EXT-X-")) {
                        val seg = text.lineSequence().map { it.trim() }
                            .firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                        if (seg != null) {
                            val segUrl = java.net.URL(java.net.URL(u), seg).toString()
                            // 变体列表再预热一层到分片
                            val segText = head(segUrl, 65536)
                            if (segText.contains("#EXT")) {
                                val real = segText.lineSequence().map { it.trim() }
                                    .firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                                if (real != null)
                                    head(java.net.URL(java.net.URL(segUrl), real).toString(), 131072)
                            }
                        }
                    }
                }
            }
        }
    }

    fun playAt(i: Int, resumeMs: Long = 0, force: Boolean = false, urlOverride: String? = null) {
        if (episodesState.isEmpty()) return
        index = i.coerceIn(0, episodesState.size - 1)
        if (urlOverride == null) altIndex = 0
        error = null
        LiveCheck.playbackActive = true
        // 换台只闪频道名横幅，不弹控制条挡方向键
        if (request.isLive) {
            channelBanner = "${index + 1} · ${episodesState.getOrNull(index)?.first ?: ""}"
            showControls = false
        }
        val url = urlOverride ?: episodesState[index].second
        // 同一集/同一台且播放器还在：不重新解析、不重新 prepare，保留缓冲直接续播
        if (!force && url.isNotBlank() && url == PlayerHolder.url &&
            player.currentMediaItem != null &&
            player.playbackState != Player.STATE_IDLE
        ) {
            retriedAlt = false
            player.setPlaybackSpeed(speed)
            // 同集返回：不 seek 不重缓冲，画面立即恢复续播（无加载圈）
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.playWhenReady = true
            playing = true
            preloadAdjacent(index)
            return
        }
        retriedAlt = false
        val item = MediaItem.fromUri(url)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(if (request.isLive) 8000 else 15000)
            .setReadTimeoutMs(if (request.isLive) 15000 else 30000)
            .setDefaultRequestProperties(
                buildMap {
                    runCatching {
                        val u = java.net.URL(url)
                        put("Referer", "${u.protocol}://${u.host}/")
                    }
                    putAll(headersState)
                })
        val lower = url.lowercase()
        val source = when {
            lower.startsWith("rtsp://") ->
                RtspMediaSource.Factory().createMediaSource(item)
            lower.contains(".m3u8") || lower.contains("/hls/") ||
                lower.contains("m3u8") ->
                HlsMediaSource.Factory(httpFactory).createMediaSource(item)
            else -> DefaultMediaSourceFactory(httpFactory).createMediaSource(item)
        }
        PlayerHolder.url = url
        player.setMediaSource(source)
        player.setPlaybackSpeed(speed)
        player.prepare()
        if (resumeMs > 3000 && !request.isLive) player.seekTo(resumeMs)
        player.playWhenReady = true
        playing = true
        preloadAdjacent(index)
    }

    /** 下一集（同线路）：先解析地址再播，电视剧/短剧自动连播走这里 */
    fun goNext() {
        val next = index + 1
        if (next >= episodesState.size || resolvingNext) return
        val resolver = request.resolveEpisode
        if (resolver == null) { playAt(next, force = true); return }
        resolvingNext = true
        scope.launch {
            try {
                val (url, headers) = resolver(next)
                episodesState = episodesState.mapIndexed { i, e ->
                    if (i == next) e.first to url else e }
                headersState = headers
                playAt(next, force = true)
            } catch (e: Exception) {
                error = "下一集解析失败：${e.message ?: "未知错误"}。返回换线路试试"
                pokeControls()
            } finally { resolvingNext = false }
        }
    }

    // 遥控器连续左右：先累积目标位置显示，停按 400ms 后只 seek 一次，不卡不跳
    fun seekBy(deltaMs: Long) {
        val base = pendingSeekMs ?: player.currentPosition
        val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val target = (base + deltaMs).coerceIn(0, dur)
        pendingSeekMs = target
        positionMs = target
        pokeControls()
        seekJob?.cancel()
        seekJob = scope.launch {
            delay(400)
            player.seekTo(target)
            delay(600)
            if (pendingSeekMs == target) pendingSeekMs = null
        }
    }

    DisposableEffect(playerGen) {
        val activity = context as? Activity
        val oldOrientation = activity?.requestedOrientation
        if (!isTv) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        // 播放不息屏（点播/直播一样），退出播放页释放
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (videoSize.height > 0) {
                    val a = videoSize.width.toFloat() / videoSize.height *
                        if (videoSize.pixelWidthHeightRatio > 0) videoSize.pixelWidthHeightRatio else 1f
                    if (a > 0.2f && a < 5f) videoAspect = a
                }
            }
            override fun onPlayerError(e: PlaybackException) {
                val decoderError = e.errorCode in listOf(
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                )
                if (decoderError && !softDecode) {
                    softDecode = true; store.softDecode = true
                    resumeAtMs = player.currentPosition.coerceAtLeast(0)
                    error = "硬件加速解码失败，已自动切换软解重试…"
                    playerGen++
                    return
                }
                // 直播同名备用线路：当前线路失败自动换下一条，全失败才报错
                val alts = request.altUrls.getOrNull(index).orEmpty()
                if (request.isLive && altIndex + 1 < alts.size) {
                    altIndex++
                    error = "当前线路播放失败，自动切换备用线路 ${altIndex + 1}/${alts.size}…"
                    playAt(index, force = true, urlOverride = alts[altIndex])
                    // playAt 会清 error，恢复切换提示，播成功后自动消失
                    error = "当前线路播放失败，自动切换备用线路 ${altIndex + 1}/${alts.size}…"
                    return
                }
                // 无扩展名流常被误判：先换一种源类型重试一次，再提示换线路
                val url = episodesState.getOrNull(index)?.second.orEmpty()
                if (!retriedAlt && url.startsWith("http")) {
                    retriedAlt = true
                    val httpFactory = DefaultHttpDataSource.Factory()
                        .setUserAgent("Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
                        .setAllowCrossProtocolRedirects(true)
                        .setDefaultRequestProperties(headersState)
                    val item = MediaItem.fromUri(url)
                    val alt = if (url.lowercase().contains(".m3u8"))
                        ProgressiveMediaSource.Factory(httpFactory).createMediaSource(item)
                    else HlsMediaSource.Factory(httpFactory).createMediaSource(item)
                    player.setMediaSource(alt); player.prepare()
                    player.playWhenReady = true
                    error = "播放重试中（换一种流类型）…"
                } else {
                    error = "播放失败：${e.errorCodeName}。已重试，返回换线路/换站点，或检查片源是否失效。"
                    pokeControls()
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                // 播放成功立即隐藏「播放重试中/切换备用线路」提示与重试按钮
                // （旧版只设 error 从不在成功时清，提示一直挂在画面中间）
                if (state == Player.STATE_READY) error = null
                if (state == Player.STATE_ENDED && !request.isLive &&
                    index < episodesState.size - 1 &&
                    store.autoNext && autoNextCancelledFor != index
                ) {
                    goNext()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (isPlaying) error = null
            }
            override fun onRenderedFirstFrame() { error = null }
        }
        player.addListener(listener)
        playAt(index, resumeAtMs)
        onDispose {
            LiveCheck.playbackActive = false
            preloadJob?.cancel()
            request.onProgress(index, player.currentPosition.coerceAtLeast(0))
            player.removeListener(listener)
            if (PlayerHolder.player === player) {
                // 返回不销毁：暂停保留实例与缓冲，重进同一集续播不重新加载
                PlayerHolder.positionMs = player.currentPosition.coerceAtLeast(0)
                player.pause()
            } else {
                player.release()
            }
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.window?.attributes = activity.window.attributes.apply {
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            @Suppress("DEPRECATION")
            activity?.window?.decorView?.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
            if (!isTv) activity?.requestedOrientation =
                oldOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // 进度刷新只服务点播进度条；直播不更新进度状态，
    // 免得每秒整屏重组拖着频道 chip 一起重画（TV 换台卡顿来源之一）
    LaunchedEffect(Unit) {
        if (request.isLive) return@LaunchedEffect
        while (true) {
            delay(1000)
            if (scrubMs == null && pendingSeekMs == null)
                positionMs = player.currentPosition.coerceAtLeast(0)
            durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
            bufferedMs = player.bufferedPosition.coerceAtLeast(0)
            if (positionMs > 0) request.onProgress(index, positionMs)
        }
    }
    LaunchedEffect(channelBanner) {
        if (channelBanner != null) { delay(2500); channelBanner = null }
    }

    // 播放页全程不息屏（暂停也不释放，退出才释放）；切横竖屏重新应用
    // 横屏/TV 真全屏：隐藏状态栏与导航栏，画面铺满；竖屏恢复系统栏
    LaunchedEffect(landscapeMode) {
        val activity = context as? Activity
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val decor = activity?.window?.decorView
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            activity?.window?.attributes = activity.window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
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

    // 只调本应用窗口亮度，不改系统；退出播放页恢复
    LaunchedEffect(brightness) {
        val activity = context as? Activity
        activity?.window?.attributes = activity.window.attributes.apply {
            screenBrightness = brightness.coerceIn(0.05f, 1f)
        }
    }
    LaunchedEffect(showBrightness) {
        if (showBrightness) { delay(1200); showBrightness = false }
    }
    LaunchedEffect(showVolume) {
        if (showVolume) { delay(1200); showVolume = false }
    }
    LaunchedEffect(showControls, controlsTick) {
        if (showControls) {
            delay(if (isTv) 4000 else 6000)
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
                // 直播上下键永远直接换台，控制条显示时也不被挡（旧版控制条一出
                // 上下键就变成移焦点，换台像失灵）；左右键在控制条显示时移焦点选按钮
                if (request.isLive && ev.nativeKeyEvent.keyCode ==
                    KeyEvent.KEYCODE_CHANNEL_UP) {
                    if (index < episodesState.size - 1) playAt(index + 1)
                    return@onPreviewKeyEvent true
                }
                if (request.isLive && ev.nativeKeyEvent.keyCode ==
                    KeyEvent.KEYCODE_CHANNEL_DOWN) {
                    if (index > 0) playAt(index - 1)
                    return@onPreviewKeyEvent true
                }
                if (showControls && !request.isLive && ev.key in listOf(
                        Key.DirectionUp, Key.DirectionDown,
                        Key.DirectionLeft, Key.DirectionRight
                    )) return@onPreviewKeyEvent false
                if (showControls && request.isLive && ev.key in listOf(
                        Key.DirectionLeft, Key.DirectionRight
                    )) return@onPreviewKeyEvent false
                // 数字键选台（直播）：连按数字，停 1.2 秒或按确定跳到该频道
                val digit = when (ev.key) {
                    Key.Zero, Key.NumPad0 -> 0; Key.One, Key.NumPad1 -> 1
                    Key.Two, Key.NumPad2 -> 2; Key.Three, Key.NumPad3 -> 3
                    Key.Four, Key.NumPad4 -> 4; Key.Five, Key.NumPad5 -> 5
                    Key.Six, Key.NumPad6 -> 6; Key.Seven, Key.NumPad7 -> 7
                    Key.Eight, Key.NumPad8 -> 8; Key.Nine, Key.NumPad9 -> 9
                    else -> null
                }
                if (request.isLive && digit != null) {
                    digitBuffer = (digitBuffer + digit).take(4)
                    digitJob?.cancel()
                    digitJob = scope.launch {
                        delay(1200)
                        val target = digitBuffer.toIntOrNull()?.minus(1)
                        digitBuffer = ""
                        if (target != null && target in episodesState.indices) playAt(target)
                    }
                    return@onPreviewKeyEvent true
                }
                when (ev.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        if (request.isLive && digitBuffer.isNotEmpty()) {
                            digitJob?.cancel()
                            val target = digitBuffer.toIntOrNull()?.minus(1)
                            digitBuffer = ""
                            if (target != null && target in episodesState.indices) playAt(target)
                            true
                        } else if (!showControls) { pokeControls(); true } else false
                    }
                    Key.DirectionUp -> {
                        if (request.isLive && index > 0) { playAt(index - 1); true }
                        else false
                    }
                    Key.DirectionDown -> {
                        if (request.isLive && index < episodesState.size - 1) {
                            playAt(index + 1); true
                        } else false
                    }
                    Key.DirectionLeft -> { seekBy(-15000); true }
                    Key.DirectionRight -> { seekBy(15000); true }
                    Key.MediaPlayPause, Key.Spacebar -> {
                        if (player.isPlaying) player.pause() else player.play(); true
                    }
                    Key.Menu -> { if (showControls) showControls = false else pokeControls(); true }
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

        if (digitBuffer.isNotEmpty()) {
            Box(Modifier.align(Alignment.TopEnd).padding(24.dp)
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(digitBuffer, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    color = Color(0xFFF5B544))
            }
        }
        channelBanner?.let { banner ->
            Box(Modifier.align(Alignment.TopStart).padding(24.dp)
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                .padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text(banner, fontSize = if (isTv) 26.sp else 18.sp,
                    fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
            }
        }
        if (!isTv) {
            Box(
                Modifier.align(Alignment.CenterStart).fillMaxWidth(0.35f)
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            brightness = (brightness - dragAmount / 600f).coerceIn(0.05f, 1f)
                            showBrightness = true
                        }
                    }
            )
        }
        if (!isTv) {
            Box(
                Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.35f)
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            applyVolume(volume - dragAmount / 600f)
                        }
                    }
            )
        }
        if (showVolume) {
            Box(
                Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 22.dp, vertical = 14.dp)
            ) {
                Text("音量 ${(volume * 100).toInt()}%", color = Color.White,
                    fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (showBrightness) {
            Box(
                Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 22.dp, vertical = 14.dp)
            ) {
                Text("亮度 ${(brightness * 100).toInt()}%", color = Color.White,
                    fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        (scrubMs ?: pendingSeekMs)?.let { preview ->
            Box(
                Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xCC000000))
                    .padding(horizontal = 22.dp, vertical = 14.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(fmtTime(preview) + " / " + fmtTime(durationMs),
                        color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text(if (scrubMs != null) "松手跳到这里" else "快进退中…",
                        color = Color(0xFFF5B544), fontSize = 13.sp)
                }
            }
        }
        // 片尾自动连播提示：最后 10 秒倒计时，可取消（电视剧/短剧）
        val remainMs = durationMs - positionMs
        if (!request.isLive && store.autoNext && index < episodesState.size - 1 &&
            autoNextCancelledFor != index && durationMs > 0 &&
            remainMs in 1..10_000 && playing) {
            Column(
                Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0xCC000000))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("${(remainMs / 1000).coerceAtLeast(1)} 秒后自动播放下一集",
                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(episodesState.getOrNull(index + 1)?.first ?: "",
                    color = Color(0xFFF5B544), fontSize = 13.sp)
                Row(Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ControlChip("立即播放") { goNext() }
                    ControlChip("取消连播") { autoNextCancelledFor = index }
                }
            }
        }
        if (resolvingNext) {
            Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(14.dp))
                .background(Color(0xCC000000)).padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text("正在打开下一集…", color = Color.White, fontSize = 15.sp)
            }
        }
        if (error != null) {
            // 重试/切换中的临时提示只显示文字不带按钮，播成功立即消失；
            // 真失败才显示重试/下一台/返回按钮
            val transient = error!!.contains("重试中") || error!!.contains("自动切换") ||
                error!!.contains("已自动切换软解") || error!!.contains("已切")
            Column(
                Modifier.align(Alignment.Center).padding(24.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(error!!, color = Color.White, fontSize = 16.sp)
                if (!transient) Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ControlChip("重试") { playAt(index, positionMs, force = true) }
                    if (index < episodesState.size - 1) ControlChip("下一集/台") {
                        if (request.isLive) playAt(index + 1) else goNext() }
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
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .background(Color(0xCC000000))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(
                    "${request.title} · ${episodesState.getOrNull(index)?.first ?: ""}",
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
                            // 松手才 seek；先把显示位置钉在目标处，等播放器跟上再放开，不跳回
                            scrubMs?.let { target ->
                                positionMs = target
                                player.seekTo(target)
                                scope.launch {
                                    delay(900)
                                    if (scrubMs == target) scrubMs = null
                                }
                            }
                            pokeControls()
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("亮度 ${(brightness * 100).toInt()}%", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = brightness,
                        onValueChange = { brightness = it; showBrightness = true },
                        valueRange = 0.05f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFF5B544),
                            activeTrackColor = Color(0xFFF5B544),
                            inactiveTrackColor = Color(0xFF555B68)
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                    )
                    Text(if (isTv) "菜单键呼出后方向键调" else "左侧上下滑也可调",
                        color = Color(0xFFCCCCCC), fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("音量 ${(volume * 100).toInt()}%", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = volume,
                        onValueChange = { applyVolume(it) },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFF5B544),
                            activeTrackColor = Color(0xFFF5B544),
                            inactiveTrackColor = Color(0xFF555B68)
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                    )
                    Text(if (isTv) "遥控器音量键也可调" else "右侧上下滑也可调",
                        color = Color(0xFFCCCCCC), fontSize = 11.sp)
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
                        ControlChip("-15秒") { seekBy(-15000) }
                        ControlChip("+15秒") { seekBy(15000) }
                    }
                    if (index > 0) ControlChip(if (request.isLive) "上一台" else "上一集") { playAt(index - 1) }
                    if (index < episodesState.size - 1)
                        ControlChip(if (request.isLive) "下一台" else "下一集") {
                            if (request.isLive) playAt(index + 1) else goNext() }
                    val curAlts = request.altUrls.getOrNull(index).orEmpty()
                    if (request.isLive && curAlts.size > 1)
                        ControlChip("线路 ${altIndex + 1}/${curAlts.size} 点换") {
                            altIndex = (altIndex + 1) % curAlts.size
                            playAt(index, force = true, urlOverride = curAlts[altIndex])
                        }
                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                        ControlChip("${s}x", selected = speed == s) {
                            speed = s
                            store.defaultSpeed = s
                            player.setPlaybackSpeed(s)
                        }
                    }
                    ControlChip(
                        when (resizeChoice) {
                            -1 -> "自适应"
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "填满"
                            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "拉伸"
                            else -> "适应"
                        }
                    ) {
                        resizeChoice = when (resizeChoice) {
                            -1 -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                            else -> -1
                        }
                    }
                    ControlChip(if (softDecode) "软解" else "硬解") {
                        softDecode = !softDecode
                        store.softDecode = softDecode
                        resumeAtMs = player.currentPosition.coerceAtLeast(0)
                        error = if (softDecode) "已切软解兜底…" else "已切硬件加速…"
                        playerGen++
                    }
                    ControlChip("投屏") {
                        showCast = true; castMsg = null
                        castSearching = true; castDevices = emptyList()
                        scope.launch {
                            val found = withContext(Dispatchers.IO) { DlnaCast.discover(context) }
                            castDevices = found; castSearching = false
                            if (found.isEmpty()) castMsg =
                                "没发现电视/盒子。请确认电视已开机、和手机连同一 Wi-Fi，且电视支持 DLNA 投屏。"
                        }
                    }
                    if (!isTv) ControlChip(if (landscapeMode) "竖屏" else "横屏") {
                        landscapeMode = !landscapeMode
                        pokeControls()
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
                    Text("遥控器：上下直接换台 · 中间确定键呼出控制条（几秒自动消失）· 返回键退出", color = Color(0xFF999999), fontSize = 12.sp)
                }
            }
    }
    if (showCast) {
        Box(
            Modifier.fillMaxSize().background(Color(0xE6000000))
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(20.dp)
        ) {
            Column(
                Modifier.align(Alignment.Center).fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("DLNA 投屏", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                when {
                    castSearching -> Text("正在搜索同一 Wi-Fi 下的电视/盒子…", color = Color.White)
                    castTarget != null -> {
                        Text("已投屏到「${castTarget!!.name}」", color = Color(0xFFF5B544))
                        castMsg?.let { Text(it, color = Color.White, fontSize = 13.sp) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ControlChip("暂停") {
                                scope.launch(Dispatchers.IO) { DlnaCast.pause(castTarget!!) }
                            }
                            ControlChip("继续") {
                                scope.launch(Dispatchers.IO) { DlnaCast.resume(castTarget!!) }
                            }
                            ControlChip("-15秒") {
                                val t = (positionMs - 15000).coerceAtLeast(0)
                                scope.launch(Dispatchers.IO) { DlnaCast.seek(castTarget!!, t) }
                            }
                            ControlChip("+15秒") {
                                val t = positionMs + 15000
                                scope.launch(Dispatchers.IO) { DlnaCast.seek(castTarget!!, t) }
                            }
                            ControlChip("停止投屏") {
                                val d = castTarget!!
                                scope.launch(Dispatchers.IO) { DlnaCast.stop(d) }
                                castTarget = null; castMsg = "已停止投屏"
                            }
                        }
                    }
                    else -> {
                        castMsg?.let { Text(it, color = Color.White, fontSize = 14.sp) }
                        castDevices.forEach { dev ->
                            ControlChip(dev.name) {
                                val url = episodesState.getOrNull(index)?.second.orEmpty()
                                if (!url.startsWith("http")) {
                                    castMsg = "当前地址不能直接投屏，请先在本机播放成功再投。"
                                } else {
                                    castMsg = "正在投屏到「${dev.name}」…"
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            DlnaCast.cast(dev, url,
                                                "${request.title} ${request.episodes.getOrNull(index)?.first ?: ""}")
                                        }
                                        if (ok) {
                                            castTarget = dev
                                            castMsg = "投屏成功，可暂停/停止/快进退（设备支持范围内）"
                                            if (positionMs > 5000 && !request.isLive) {
                                                withContext(Dispatchers.IO) { DlnaCast.seek(dev, positionMs) }
                                            }
                                        } else castMsg = "投屏失败：设备拒绝或地址不可达，换个设备或检查同一 Wi-Fi。"
                                    }
                                }
                            }
                        }
                        ControlChip("重新搜索") {
                            castSearching = true; castMsg = null
                            scope.launch {
                                val found = withContext(Dispatchers.IO) { DlnaCast.discover(context) }
                                castDevices = found; castSearching = false
                                if (found.isEmpty()) castMsg =
                                    "没发现电视/盒子。请确认电视已开机、和手机连同一 Wi-Fi，且电视支持 DLNA 投屏。"
                            }
                        }
                    }
                }
                ControlChip("关闭") { showCast = false }
            }
        }
        return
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
