package com.factory.filmbox

import android.Manifest
import android.app.Application
import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class FilmBoxApp : Application() {
    override fun onCreate() { super.onCreate(); SiteEngine.init(this) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uiMode = getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        // TV 智能识别：电视系统 / 无触屏盒子 / 大屏横屏设备自动进 TV 大屏布局
        val cfg = resources.configuration
        val isTv = uiMode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            !packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) ||
            (cfg.smallestScreenWidthDp >= 600 &&
                cfg.orientation == Configuration.ORIENTATION_LANDSCAPE &&
                !packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY))
        setContent { FilmBoxRoot(isTv) }
    }
}

sealed interface Screen {
    data object Home : Screen
    data object Live : Screen
    data object LiveManage : Screen
    data object Mine : Screen
    data object Settings : Screen
    data object Import : Screen
    data class ScanQr(val live: Boolean = false) : Screen
    data object PushReceive : Screen
    data class PushToTv(val url: String) : Screen
    data class SiteHome(val site: Site) : Screen
    data class Search(val keyword: String) : Screen
    data class Detail(val site: Site, val vod: Vod) : Screen
    data class Play(val request: PlayRequest) : Screen
}

fun isShortDramaCat(name: String): Boolean =
    listOf("短剧", "微短剧", "短视频剧", "竖屏剧", "小程序剧").any { it in name }

@Composable
fun posterMinDp(isTv: Boolean): androidx.compose.ui.unit.Dp {
    val cfg = LocalConfiguration.current
    return when {
        isTv -> 138.dp
        cfg.screenWidthDp >= 840 -> 124.dp
        cfg.screenWidthDp >= 600 -> 108.dp
        cfg.orientation == Configuration.ORIENTATION_LANDSCAPE -> 88.dp
        else -> 96.dp
    }
}

/** 站点 Referer：海报图床防盗链认站点域名，取图时带上 */
fun siteReferer(site: Site?): String =
    site?.api?.let { CmsApi.originOf(it) }?.takeIf { it.isNotBlank() }?.plus("/") ?: ""

@Composable
fun FilmBoxRoot(isTv: Boolean) {
    val context = LocalContext.current
    val store = remember { Store(context) }
    var dark by remember { mutableStateOf(store.themeDark) }
    var bigText by remember { mutableStateOf(store.bigText) }
    var displayMode by remember { mutableStateOf(store.displayMode) }
    val effectiveTv = when (displayMode) {
        "tv" -> true; "phone" -> false; else -> isTv
    }
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(
            primary = Color(0xFFF5B544), onPrimary = Color(0xFF1A1405),
            background = Color(0xFF0E1220), surface = Color(0xFF1A2136),
            onBackground = Color(0xFFF2F4FA), onSurface = Color(0xFFF2F4FA),
            error = Color(0xFFFF9D94)
        ) else lightColorScheme(
            primary = Color(0xFFB97A0F), onPrimary = Color.White,
            background = Color(0xFFF7F5EF), surface = Color.White,
            onBackground = Color(0xFF1C1A14), onSurface = Color(0xFF1C1A14),
            error = Color(0xFFB3261E)
        )
    ) {
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(
                density.density,
                density.fontScale * if (bigText) 1.3f else 1f
            )
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                AppShell(effectiveTv, store, dark, bigText,
                    onTheme = { dark = it; store.themeDark = it },
                    onBigText = { bigText = it; store.bigText = it },
                    onDisplayMode = { displayMode = it; store.displayMode = it })
            }
        }
    }
}

@Composable
fun UpdateDialog(info: UpdateInfo, autoDownload: Boolean = false, isTv: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Int?>(null) }
    var speedKBps by remember { mutableStateOf(0L) }
    var channel by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var downloaded by remember { mutableStateOf<java.io.File?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var cancelled by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var autoRetried by remember { mutableStateOf(false) }
    val laterFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }
    fun startDownload() {
        if (progress != null || downloaded != null) return
        cancelled = false; failed = false
        progress = 0; msg = null
        job = scope.launch {
            try {
                downloaded = withContext(Dispatchers.IO) {
                    AppUpdate.download(context, info, isCancelled = { cancelled }) { pct, speed, ch ->
                        progress = pct; speedKBps = speed; channel = ch
                    }
                }
                progress = null
                msg = "新版已自动下载好，点「立即安装」升级（系统会让你确认）。"
                runCatching { confirmFocus.requestFocus() }
            } catch (e: Exception) {
                progress = null
                if (!cancelled && !autoRetried) {
                    // 失败自动重试一次，再失败才等用户点重试，并报清原因
                    autoRetried = true
                    msg = "下载失败：${e.message ?: "网络问题"}。正在自动重试一次…"
                    delay(2500)
                    if (!cancelled) startDownload()
                } else if (!cancelled) {
                    failed = true
                    msg = "下载失败：${e.message ?: "网络问题"}。点「重试下载」再试，不影响继续看。"
                    runCatching { confirmFocus.requestFocus() }
                }
            }
        }
    }
    fun later() {
        cancelled = true
        job?.cancel()
        android.widget.Toast.makeText(context, "已延后，明天再提醒更新", android.widget.Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    LaunchedEffect(info.version) {
        if (autoDownload) startDownload()
        // TV 遥控器：焦点先落「下载并安装/立即安装」，方向键可切到以后再说
        delay(350)
        runCatching { confirmFocus.requestFocus() }
    }
    AlertDialog(
        onDismissRequest = { later() },
        title = { Text("发现新版 v${info.version}", fontSize = if (isTv) 26.sp else 20.sp) },
        text = {
            Column {
                Text(info.notes.ifBlank { "有新版本可用，建议更新。" }, fontSize = 13.sp)
                progress?.let {
                    Spacer(Modifier.height(12.dp))
                    // TV 大进度条 + 大百分比 + 速度，沙发上看得清
                    if (isTv) {
                        Text("$it%", fontSize = 44.sp, fontWeight = FontWeight.Bold,
                            color = Color(0xFFF5B544))
                        Spacer(Modifier.height(6.dp))
                    }
                    LinearProgressIndicator(
                        progress = { it / 100f },
                        Modifier.fillMaxWidth().height(if (isTv) 18.dp else 8.dp)
                            .clip(RoundedCornerShape(9.dp)))
                    val speedText = when {
                        speedKBps >= 1024 -> "%.1f MB/s".format(speedKBps / 1024.0)
                        speedKBps > 0 -> "$speedKBps KB/s"
                        else -> ""
                    }
                    Text("下载中 $it%" +
                        (if (speedText.isNotBlank()) " · $speedText" else "") +
                        (if (channel.isNotBlank()) " · $channel" else ""),
                        fontSize = if (isTv) 18.sp else 13.sp)
                }
                msg?.let { Spacer(Modifier.height(8.dp)); Text(it, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = progress == null,
                modifier = Modifier.heightIn(min = 48.dp).focusRequester(confirmFocus),
                onClick = {
                    val file = downloaded
                    if (file != null) {
                        val hint = runCatching { AppUpdate.install(context, file) }
                            .getOrElse { "安装失败：${it.message ?: it.javaClass.simpleName}，请重试" }
                        if (hint != null) msg = hint else onDismiss()
                    } else startDownload()
                }
            ) { Text(
                when {
                    downloaded != null -> "立即安装"
                    failed -> "重试下载"
                    progress != null -> "下载中…"
                    else -> "下载并安装"
                },
                fontSize = if (isTv) 20.sp else 15.sp) }
        },
        dismissButton = {
            // 下载中也能点：旧版这里被禁用，点了没反应
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp).focusRequester(laterFocus),
                onClick = { later() }
            ) { Text("以后再说", fontSize = if (isTv) 20.sp else 15.sp) }
        }
    )
}

@Composable
fun AppShell(isTv: Boolean, store: Store, dark: Boolean, bigText: Boolean, onTheme: (Boolean) -> Unit, onBigText: (Boolean) -> Unit, onDisplayMode: (String) -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current
    // 首次打开预置可选种子直播源（无种子包什么都不做）；已保存源覆盖升级保留
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            LiveSeed.ensure(appContext, store)
            ConfigSeed.ensure(appContext, store)
            SourceSeed.ensure(appContext, store)
        }
    }
    // 默认进直播/首页（设置可选，TV 智能）
    var screen by remember {
        mutableStateOf<Screen>(if (store.startScreen == "live") Screen.Live else Screen.Home)
    }
    // 返回层级：播放→详情/列表→首页→退出确认，记住来路逐级返回
    var backStack by remember { mutableStateOf<List<Screen>>(emptyList()) }
    var lastScreen by remember { mutableStateOf<Screen?>(null) }
    var popping by remember { mutableStateOf(false) }
    var showExit by remember { mutableStateOf(false) }
    LaunchedEffect(screen) {
        val last = lastScreen
        if (!popping && last != null && last != screen && last !is Screen.Play)
            backStack = (backStack + last).takeLast(12)
        popping = false
        lastScreen = screen
    }
    var config by remember { mutableStateOf<BoxConfig?>(null) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var warehouses by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var dismissedUpdateVer by remember { mutableStateOf(store.dismissedUpdateVer) }
    // 启动后延迟检查不阻塞首页；失败自动重试（国内网络常抽风），结果记下来设置页可见；
    // 发现新版立即弹窗（播放中先攒着，退出播放再弹，不打断看片）
    LaunchedEffect(Unit) {
        if (store.autoUpdate) {
            delay(800)
            for (attempt in 0..2) {
                try {
                    val info = withContext(Dispatchers.IO) { AppUpdate.check(appContext) }
                    store.lastUpdateCheckAt = System.currentTimeMillis()
                    store.lastUpdateCheckMsg = if (info == null)
                        "已是最新版 v${AppUpdate.currentVersion(appContext)}"
                    else "发现新版 v${info.version}"
                    if (info != null && !(info.version == store.dismissedUpdateVer && System.currentTimeMillis() < store.dismissedUpdateUntil)) updateInfo = info
                    break
                } catch (e: Exception) {
                    store.lastUpdateCheckAt = System.currentTimeMillis()
                    store.lastUpdateCheckMsg = "检查失败：${e.message ?: "网络问题"}"
                    if (attempt < 2) delay(if (attempt == 0) 8000 else 20000)
                }
            }
        }
    }

    // 探测一条源是否可用：能拉取并解析出配置（或多仓仓库列表）才算可用
    suspend fun probeSource(url: String): Pair<BoxConfig?, List<Pair<String, String>>> {
        val raw = withContext(Dispatchers.IO) {
            if (url.startsWith("local:")) ConfigSeed.readLocal(appContext, url)
            else Http.get(url, 8000)
        }
        return try {
            val parsed = withContext(Dispatchers.Default) { ConfigParser.parse(url, raw) }
            // 原文落盘：下次冷启动先秒显，后台拉新版只比哈希
            withContext(Dispatchers.IO) { store.saveConfigCache(url, raw) }
            parsed to emptyList()
        } catch (e: MultiWarehouseException) {
            null to e.warehouses
        }
    }

    fun loadConfig(url: String, save: Boolean = true, pendingEntries: List<SourceEntry> = emptyList(),
                   silent: Boolean = false) {
        if (url.isBlank()) return
        // silent=后台更新检测：已有缓存秒显时不转圈、不弹消息、不抢页面
        if (!silent) { loading = true; message = null }
        scope.launch {
            try {
                if (pendingEntries.isNotEmpty()) {
                    // 批量导入/推送：先检测，可用保留、不可用不导入不保存
                    val results = coroutineScope {
                        pendingEntries.map { entry -> async(Dispatchers.IO) {
                            val start = System.currentTimeMillis()
                            runCatching { probeSource(entry.url) }
                                .fold({ Triple(entry, it, System.currentTimeMillis() - start) },
                                    { Triple(entry, null, -1L) })
                        } }.awaitAll()
                    }
                    results.forEach { (e, _, ms) -> store.saveSourceHealth(e.url, ms) }
                    val usable = results.filter { it.second != null }
                    val skipped = results.size - usable.size
                    if (usable.isEmpty()) {
                        message = "导入失败：${results.size} 条源全部不可用，未导入未保存。" +
                            "上次成功的配置还在，换一份清单重试。"
                        screen = if (config != null) Screen.Settings else Screen.Import
                        return@launch
                    }
                    // 只保存可用源
                    val usableEntries = usable.map { it.first }
                    store.sourceEntries = (usableEntries + store.sourceEntries)
                        .distinctBy { it.url }
                        .sortedWith(compareByDescending<SourceEntry> { it.multi })
                    val firstConfig = usable.firstOrNull { it.second!!.first != null }
                    if (firstConfig != null) {
                        val parsed = firstConfig.second!!.first!!
                        config = parsed; warehouses = emptyList()
                        store.configUrls = (listOf(parsed.url) + store.configUrls).distinct()
                        store.activeConfigUrl = parsed.url
                        message = "导入成功：可用 ${usable.size} 条已保留" +
                            (if (skipped > 0) "，跳过不可用 $skipped 条" else "") +
                            "。当前「${firstConfig.first.name}」${parsed.sites.size} 个站点"
                        screen = Screen.Home
                    } else {
                        warehouses = usable.first().second!!.second
                        message = "可用 ${usable.size} 条已保留" +
                            (if (skipped > 0) "，跳过不可用 $skipped 条" else "") +
                            "。这是多仓，选一个仓库导入"
                        screen = Screen.Import
                    }
                    return@launch
                }
                // 单条导入/切换：不可用不保存，并自动提示切换到可用源
                val start = System.currentTimeMillis()
                try {
                    val (parsed, wh) = probeSource(url)
                    store.saveSourceHealth(url, System.currentTimeMillis() - start)
                    if (parsed == null) {
                        warehouses = wh
                        message = "这是多仓配置，共 ${wh.size} 个仓库，选一个导入（成功后才保存）"
                        screen = Screen.Import
                        return@launch
                    }
                    // 后台检测且源清单没变：保留现有配置对象，不触发重新融合
                    val unchanged = silent && config?.url == url &&
                        store.sourceListHash(config!!) == store.sourceListHash(parsed)
                    if (!unchanged) { config = parsed; warehouses = emptyList() }
                    if (save) {
                        store.configUrls = (listOf(url) + store.configUrls).distinct()
                        store.activeConfigUrl = url
                        var merged = store.sourceEntries
                            .sortedWith(compareByDescending<SourceEntry> { it.multi })
                        if (merged.none { it.url == url }) {
                            merged = merged + SourceEntry(
                                parsed.name.ifBlank { "我的配置" }, url, false)
                        }
                        store.sourceEntries = merged
                    }
                    if (!silent) {
                        message = "配置可用，已导入：${parsed.sites.size} 个站点 · ${parsed.lives.size} 个直播源"
                        screen = Screen.Home
                    }
                } catch (e: Exception) {
                    // 后台检测失败：缓存配置继续用，不切源、不打扰
                    if (silent && config != null) return@launch
                    store.saveSourceHealth(url, -1L)
                    // 当前源不可用：自动找下一条可用源切换，失败不保存为当前
                    val candidates = store.sourceEntries.filter { it.url != url }
                    var switched: String? = null
                    for (cand in candidates) {
                        val cs = System.currentTimeMillis()
                        val r = runCatching { probeSource(cand.url) }.getOrNull()
                        store.saveSourceHealth(cand.url,
                            if (r != null) System.currentTimeMillis() - cs else -1L)
                        if (r?.first != null) {
                            config = r.first; warehouses = emptyList()
                            store.activeConfigUrl = cand.url
                            store.configUrls =
                                (listOf(cand.url) + store.configUrls).distinct()
                            switched = cand.name
                            break
                        }
                    }
                    message = if (switched != null)
                        "源不可用，未保存为当前。已自动切换到可用源「$switched」"
                    else "源不可用，未导入未保存：${e.message ?: e.javaClass.simpleName}。" +
                        "去设置重新检测或换一条源"
                    screen = if (config != null) Screen.Home else Screen.Import
                }
            } finally {
                loading = false
            }
        }
    }

    // 手机推送过来的文本：单条地址直接导入，整份清单存源列表并导入多仓优先的第一条
    fun handlePush(text: String): String {
        val trimmed = text.trim()
        if (trimmed == "update" || trimmed == "更新" || trimmed.startsWith("update:") ||
            trimmed.startsWith("更新提醒")) {
            // 手机推送更新提醒到 TV：立即检查更新，有新版弹窗自动下载
            scope.launch {
                runCatching {
                    val info = withContext(Dispatchers.IO) { AppUpdate.check(appContext) }
                    if (info != null) updateInfo = info
                    else message = "已是最新版 v${AppUpdate.currentVersion(appContext)}"
                }.onFailure { message = "检查更新失败：${it.message ?: "网络问题"}" }
            }
            return "已收到更新提醒，电视正在检查更新，有新版会自动弹窗下载。"
        }
        val parsed = SourceListParser.parse(text)
        val single = text.lines().count { it.isNotBlank() } == 1 &&
            text.trim().startsWith("http") && !text.trim().contains(" ")
        return when {
            single -> { loadConfig(text.trim()); "已收到配置地址，电视正在导入。" }
            parsed.isNotEmpty() -> {
                loadConfig(parsed.first().url, pendingEntries = parsed)
                "已收到 ${parsed.size} 条源，电视正在检测，可用才保留、不可用不导入。"
            }
            else -> "没识别到源地址，请粘贴单条配置地址或整份源清单再推送。"
        }
    }

    // 重开秒显：先读落盘的配置原文直接进首页（融合结果也落盘，见 HomeScreen），
    // 再后台静默拉新版配置比源清单哈希——没变什么都不做，变了后台重融合不阻塞。
    // 没缓存（首次/缓存损坏）才走正常加载并显示进度。
    LaunchedEffect(Unit) {
        // 种子先落本机再读缓存，避免私人版首次打开抢跑
        withContext(Dispatchers.IO) {
            LiveSeed.ensure(appContext, store)
            ConfigSeed.ensure(appContext, store)
            SourceSeed.ensure(appContext, store)
        }
        val active = store.activeConfigUrl.ifBlank {
            store.configUrls.firstOrNull() ?: store.sourceEntries.firstOrNull()?.url ?: ""
        }
        if (active.isBlank()) return@LaunchedEffect
        val cached = withContext(Dispatchers.IO) {
            store.loadConfigCache(active)?.let { raw ->
                runCatching { ConfigParser.parse(active, raw) }.getOrNull()
            }
        }
        if (cached != null && cached.sites.isNotEmpty()) {
            config = cached
            loadConfig(active, save = false, silent = true)
        } else loadConfig(active, save = false)
    }

    BackHandler(enabled = screen !is Screen.Play) {
        when {
            screen is Screen.Home -> showExit = true
            backStack.isNotEmpty() -> {
                popping = true
                screen = backStack.last()
                backStack = backStack.dropLast(1)
            }
            else -> { popping = true; screen = Screen.Home }
        }
    }
    if (showExit) {
        // 退出弹窗焦点高对比：选中放大+白底深字+粗白边，未选中灰暗，
        // 一眼分清选哪个；默认停在「继续看」，遥控器左右键切换
        Dialog(onDismissRequest = { showExit = false }) {
            Surface(shape = RoundedCornerShape(18.dp),
                color = Color(0xFF17171C)) {
                Column(Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("退出影视盒子？", fontSize = 22.sp,
                        fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(Modifier.height(8.dp))
                    Text("确定要退出吗？", fontSize = 15.sp,
                        color = Color(0xFFBBBBBB))
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        val keepFocus = remember { FocusRequester() }
                        LaunchedEffect(Unit) {
                            runCatching { keepFocus.requestFocus() }
                        }
                        ExitChoice("继续看", keepFocus) { showExit = false }
                        ExitChoice("退出", null) {
                            showExit = false
                            (appContext as? android.app.Activity)?.finish()
                        }
                    }
                }
            }
        }
    }

    if (screen !is Screen.Play) updateInfo?.let { info ->
        UpdateDialog(info, autoDownload = true, isTv = isTv) {
            dismissedUpdateVer = info.version
            store.dismissedUpdateVer = info.version
            store.dismissedUpdateUntil = System.currentTimeMillis() + 24 * 3600 * 1000L
            updateInfo = null
        }
    }
    var beforePlay by remember { mutableStateOf<Screen>(Screen.Home) }
    LaunchedEffect(screen) { if (screen !is Screen.Play) beforePlay = screen }
    val current = screen
    if (current is Screen.Play) {
        PlayerScreen(current.request, store, isTv) { screen = beforePlay }
        return
    }

val tabs = listOf("首页" to Screen.Home, "直播" to Screen.Live, "我的" to Screen.Mine, "设置" to Screen.Settings)
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Row(Modifier.fillMaxSize()) {
        if (isTv || landscape) {
            Column(
                Modifier.width(if (isTv) 180.dp else 120.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("影视盒子", fontSize = if (isTv) 26.sp else 20.sp, fontWeight = FontWeight.Bold,
                    color = Color(0xFFF5B544))
                Text((if (isTv) "TV版 v" else "v") + AppUpdate.currentVersion(LocalContext.current), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                Spacer(Modifier.height(12.dp))
                val navFocus = remember { tabs.map { FocusRequester() } }
                var navFocusDone by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    // 只在启动时落一次焦点；选中切换后焦点停当前项，不回弹首页
                    if (isTv && !navFocusDone) {
                        navFocusDone = true
                        runCatching { navFocus[0].requestFocus() }
                    }
                }
                tabs.forEachIndexed { i, (label, target) ->
                    NavItem(label, selected = screen == target, big = isTv,
                        modifier = Modifier.focusRequester(navFocus[i])
                    ) { ScreenCache.navFocusLabel = label; screen = target }
                }
                Spacer(Modifier.weight(1f))
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (!isTv && !landscape) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("影视盒子", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF5B544))
                    Spacer(Modifier.width(8.dp))
                    Text("v" + AppUpdate.currentVersion(LocalContext.current), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                }
            }
            if (loading) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(20.dp).height(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("加载中…", fontSize = 14.sp)
                }
            }
            message?.let { msg ->
                LaunchedEffect(msg) {
                    kotlinx.coroutines.delay(6000); if (message == msg) message = null
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(msg, Modifier.weight(1f), fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f))
                    TextButton(onClick = { message = null }) { Text("关闭") }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (val s = screen) {
                    Screen.Home -> HomeScreen(isTv, config,
                        onImport = { screen = Screen.Settings },
                        onSite = { screen = Screen.SiteHome(it) },
                        onSearch = { screen = Screen.Search(it) },
                        onHistoryPlay = { item ->
                            screen = Screen.Play(
                                PlayRequest(
                                    item.vodName, listOf(item.episodeName to item.episodeUrl), 0,
                                    item.positionMs
                                )
                            )
                        },
                        store = store,
                        onVod = { site, vod -> screen = Screen.Detail(site, vod) },
                        onSwitchSource = { loadConfig(it) },
                        onClearConfig = { config = null; message = "源配置已删除，导入新的配置就能继续看。" })
                    Screen.Live -> LiveScreen(isTv, config, store,
                        onManage = { screen = Screen.LiveManage }
                    ) { req -> screen = Screen.Play(req) }
                    Screen.LiveManage -> LiveManageScreen(isTv, store, config,
                        onBack = { screen = Screen.Live },
                        onScan = { screen = Screen.ScanQr(live = true) },
                        onUse = { entry ->
                            if (store.liveEntries.none { it.url == entry.url })
                                store.liveEntries = listOf(entry) + store.liveEntries
                            store.activeLiveUrl = entry.url
                            ScreenCache.live = null
                            screen = Screen.Live
                        })
                    Screen.Mine -> MineScreen(isTv, store, config,
                        onOpen = { site, vod -> screen = Screen.Detail(site, vod) },
                        onPlayHistory = { item ->
                            screen = Screen.Play(
                                PlayRequest(item.vodName, listOf(item.episodeName to item.episodeUrl), 0, item.positionMs)
                            )
                        })
                    Screen.Settings -> SettingsScreen(isTv, store, dark, onTheme, bigText, onBigText,
                        onDisplayMode = onDisplayMode,
                        onImport = { screen = Screen.Import },
                        onLoadConfig = { loadConfig(it) },
                        onClearConfig = { config = null; message = "源配置已删除，导入新的配置就能继续看。" },
                        onPushReceive = { screen = Screen.PushReceive },
                        onLiveManage = { screen = Screen.LiveManage },
                        config = config)
                    Screen.Import -> ImportScreen(isTv, store, warehouses,
                        onImport = { url, pending -> loadConfig(url, pendingEntries = pending) },
                        onScan = { screen = Screen.ScanQr() },
                        onPushReceive = { screen = Screen.PushReceive },
                        onBack = { screen = Screen.Home })
                    Screen.PushReceive -> PushReceiveScreen(
                        onPush = { handlePush(it) },
                        onBack = { screen = Screen.Import })
                    is Screen.PushToTv -> PushToTvScreen(s.url, store,
                        onBack = { screen = Screen.Import })
                    is Screen.ScanQr -> ScanQrScreen(
                        onResult = { value ->
                            when {
                                // 直播源扫码：单条地址或整份清单都走直播导入（先检测）
                                s.live -> {
                                    screen = Screen.LiveManage
                                    scope.launch {
                                        message = runCatching {
                                            importLiveText(appContext, store, value)
                                        }.getOrElse { "直播源导入失败，未保存" }
                                    }
                                }
                                // 扫到电视的推送二维码就进推送页，普通配置二维码照常导入
                                Regex("https?://[^/]+/\\?t=\\d+").containsMatchIn(value) ->
                                    screen = Screen.PushToTv(value)
                                else -> loadConfig(value)
                            }
                        },
                        onBack = { screen = if (s.live) Screen.LiveManage else Screen.Import })
                    is Screen.SiteHome -> SiteHomeScreen(isTv, s.site, config?.spider.orEmpty(),
                        onVod = { screen = Screen.Detail(s.site, it) },
                        onBack = { screen = Screen.Home })
                    is Screen.Search -> SearchScreen(isTv, s.keyword, config, store,
                        onVod = { site, vod -> screen = Screen.Detail(site, vod) },
                        onBack = { screen = Screen.Home })
                    is Screen.Detail -> DetailScreen(isTv, s.site, s.vod, store, config?.spider.orEmpty(), config?.parses.orEmpty(),
                        allSites = config?.sites.orEmpty(),
                        onPlay = { req -> screen = Screen.Play(req) },
                        onBack = { screen = Screen.Home })
                    is Screen.Play -> Unit
                }
            }
            if (!isTv && !landscape) {
                Row(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    tabs.forEach { (label, target) ->
                        NavItem(label, selected = screen == target, big = false) { screen = target }
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "删除",
                  onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title) }, text = { Text(text) },
        confirmButton = { Button(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
fun NavItem(label: String, selected: Boolean, big: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.07f else 1f, label = "navFocus")
    Box(
        modifier.scale(scale).clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    focused -> Color(0xFF1A1405)
                    selected -> Color(0xFFF5B544).copy(alpha = 0.32f)
                    else -> Color.Transparent
                }
            )
            .border(
                if (focused) 3.dp else 0.dp,
                if (focused) Color.White else Color.Transparent,
                RoundedCornerShape(10.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = if (big) 14.dp else 10.dp)
    ) {
        Text(label, fontSize = if (big) 20.sp else 16.sp,
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Normal,
            color = when {
                focused -> Color(0xFFF5B544)
                selected -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
            })
    }
}

/** 退出弹窗按钮：聚焦=放大 1.15+白底+深字+3dp 白边，未聚焦=深灰底灰字 */
@Composable
fun ExitChoice(text: String, focusRequester: FocusRequester?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.15f else 1f, label = "exitFocus")
    Box(
        Modifier.scale(scale).clip(RoundedCornerShape(14.dp))
            .background(if (focused) Color.White else Color(0xFF2C2C33))
            .border(if (focused) 3.dp else 1.dp,
                if (focused) Color.White else Color(0xFF55555F),
                RoundedCornerShape(14.dp))
            .then(if (focusRequester != null)
                Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .padding(horizontal = 34.dp, vertical = 15.dp)
    ) {
        Text(text, fontSize = 19.sp, maxLines = 1,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal,
            color = if (focused) Color(0xFF111111) else Color(0xFF9A9AA3))
    }
}

@Composable
fun Chip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "chipFocus")
    Box(
        Modifier.scale(scale).clip(RoundedCornerShape(20.dp))
            .background(
                when {
                    focused -> Color(0xFF1A1405)
                    selected -> Color(0xFFF5B544).copy(alpha = 0.32f)
                    else -> MaterialTheme.colorScheme.surface
                }
            )
            .border(
                if (focused) 3.dp else 1.dp,
                if (focused) Color.White
                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                RoundedCornerShape(20.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text, fontSize = 13.sp, maxLines = 1,
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Normal,
            color = when {
                focused -> Color(0xFFF5B544)
                selected -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
            })
    }
}

/** 海报缓存：内存 LRU + 磁盘缓存 + 并发限流 + 同图去重 + 缩略图解码。
 *  取图多策略：站点 Referer（防盗链图床认这个）-> 图床 Referer -> 无 Referer
 *  -> 换 http/https；每种策略都验图片魔数，防盗链返回的 200 HTML 拦截页
 *  不算成功、继续换策略（旧版首个 200 就收，拦截页解码失败整图报废）。
 *  加载跑在自己的作用域里，海报滚出屏幕取消等待不会杀掉共享加载，
 *  下次滚回来直接命中缓存，不闪不重载。 */
object PosterCache {
    private val mem = object : android.util.LruCache<String, android.graphics.Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceIn(8 * 1024, 64 * 1024)) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount / 1024
    }
    private val inflight = ConcurrentHashMap<String, kotlinx.coroutines.Deferred<android.graphics.Bitmap?>>()
    private val gate = Semaphore(12)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var cacheDir: File? = null
    /** 每张海报最近一次失败原因，长按海报可看，不再一片空白不知道为什么 */
    val lastError = ConcurrentHashMap<String, String>()
    /** 每张图重试轮次：长按重试从下一组 UA/Referer 策略开始，不原地重复 */
    private val retryRound = ConcurrentHashMap<String, Int>()

    fun init(context: Context) {
        if (cacheDir == null) {
            // 持久目录（filesDir）：系统清缓存/重启不丢已下好的海报；
            // 旧 cacheDir 里的图顺手迁过来，不重复下载
            val dir = File(context.filesDir, "posters").apply { mkdirs() }
            runCatching {
                File(context.cacheDir, "posters").listFiles()?.forEach { f ->
                    val dest = File(dir, f.name)
                    if (!dest.exists()) f.copyTo(dest)
                }
            }
            cacheDir = dir
        }
    }
    fun peek(url: String): android.graphics.Bitmap? = mem.get(CmsApi.normalizeUrl(url))

    private fun diskFile(url: String): File? {
        val dir = cacheDir ?: return null
        val hash = MessageDigest.getInstance("MD5").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        return File(dir, hash)
    }
    private fun decodeSampled(bytes: ByteArray): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 360 && bounds.outHeight / (sample * 2) >= 480) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample })
    }
    /** 图片魔数校验：jpg/png/webp/gif/bmp/avif/heic，HTML 拦截页过不了 */
    private fun isImageBytes(b: ByteArray): Boolean {
        if (b.size < 12) return false
        fun s(from: Int, len: Int) = String(b, from, len, Charsets.US_ASCII)
        return (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) ||          // jpg
            s(0, 8) == "\u0089PNG\r\n\u001A\n" ||                              // png
            (s(0, 4) == "RIFF" && s(8, 4) == "WEBP") ||                       // webp
            s(0, 4) == "GIF8" || (b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte()) ||
            s(4, 4) == "ftyp"                                                  // avif/heic
    }
    /** 单次请求：跟随最多 5 次重定向，返回的不是图片也算失败、让上层换策略 */
    private val userAgents = listOf(
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")

    private fun fetchOnce(startUrl: String, referer: String?,
                          ua: String = userAgents[0]): Pair<ByteArray?, String> {
        var current = startUrl
        repeat(6) {
            try {
                val conn = URL(current).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 5000; conn.readTimeout = 7000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", ua)
                conn.setRequestProperty("Accept",
                    "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
                if (!referer.isNullOrBlank()) conn.setRequestProperty("Referer", referer)
                val code = conn.responseCode
                when {
                    code in listOf(301, 302, 303, 307, 308) -> {
                        val loc = conn.getHeaderField("Location"); conn.disconnect()
                        if (loc.isNullOrBlank()) return null to "重定向无地址($code)"
                        current = CmsApi.normalizeUrl(
                            URL(URL(current), loc.replace("&amp;", "&")).toString())
                    }
                    code in 200..299 -> {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        conn.disconnect()
                        return when {
                            bytes.isEmpty() -> null to "返回空内容"
                            isImageBytes(bytes) -> bytes to ""
                            else -> null to "被防盗链拦截（返回的不是图片）"
                        }
                    }
                    else -> { conn.disconnect(); return null to "HTTP $code" }
                }
            } catch (e: Exception) {
                return null to (e.javaClass.simpleName + ": " + (e.message ?: "网络错误"))
            }
        }
        return null to "重定向太多"
    }

    /** 多策略依次试：Referer（站点/图床/无）× UA（手机/电视/桌面）×
     *  http/https 轮换；重试轮次决定起始策略，长按重试换一组打法。
     *  每种都验魔数，防盗链 200 拦截页不算成功。 */
    private fun fetch(url: String, siteReferer: String,
                      round: Int = 0): Pair<ByteArray?, String> {
        val hostReferer = CmsApi.originOf(url).let { if (it.isBlank()) null else "$it/" }
        val swapped = if (url.startsWith("https://")) "http://" + url.removePrefix("https://")
            else "https://" + url.removePrefix("http://")
        val siteRef = siteReferer.takeIf { it.isNotBlank() }
        val combos = listOf(
            Triple(url, siteRef, userAgents[0]),
            Triple(url, hostReferer, userAgents[0]),
            Triple(url, null, userAgents[1]),
            Triple(url, siteRef, userAgents[2]),
            Triple(swapped, siteRef, userAgents[0]),
            Triple(url, hostReferer, userAgents[2]),
            Triple(swapped, null, userAgents[1]),
            Triple(url, null, userAgents[2])
        ).distinct()
        val start = if (combos.isEmpty()) 0 else round % combos.size
        val strategies = combos.drop(start) + combos.take(start)
        var reason = ""
        for ((u, ref, ua) in strategies) {
            val (bytes, err) = fetchOnce(u, ref, ua)
            if (bytes != null) return bytes to ""
            reason = err
        }
        return null to reason
    }

    suspend fun load(context: Context, rawUrl: String, force: Boolean = false,
                     referer: String = ""): android.graphics.Bitmap? {
        init(context)
        val (clean, embeddedRef) = CmsApi.splitPicReferer(rawUrl)
        // 相对路径（/upload/...）按站点根拼接：referer 就是站点源地址
        val base = referer.ifBlank { embeddedRef }
        val url = CmsApi.normalizeUrl(clean, base)
        if (!url.startsWith("http")) {
            val msg = if (url.isBlank()) "站点没给海报地址" else "海报地址不完整：$url"
            lastError[rawUrl] = msg; lastError[url] = msg
            return null
        }
        if (!force) mem.get(url)?.let { return it }
        val siteRef = referer.ifBlank { embeddedRef }
        // 共享加载跑在缓存自己的作用域：单个海报滚出屏幕取消等待，
        // 不会把同图其他等待者和已下载进度一起杀掉
        val task = scope.async {
            try {
                gate.withPermit {
                    if (!force) mem.get(url)?.let { return@withPermit it }
                    val file = diskFile(url)
                    if (!force && file != null && file.exists() && file.length() > 0) {
                        val raw = runCatching { file.readBytes() }.getOrNull()
                        // 魔数校验清毒缓存：旧版存的拦截页/半截文件删掉重下
                        val cached = raw?.takeIf { isImageBytes(it) }
                            ?.let { decodeSampled(it) }
                        if (cached != null) { mem.put(url, cached); return@withPermit cached }
                        runCatching { file.delete() }
                    }
                    if (force) runCatching { file?.delete() }
                    val round = if (force)
                        retryRound.merge(url, 1) { a, b -> a + b } ?: 1 else 0
                    val (bytes, err) = fetch(url, siteRef, round)
                    val decoded = bytes?.let { decodeSampled(it) }
                    if (decoded == null) {
                        val msg = if (bytes != null) "下载到了但解码失败（格式不支持）" else err
                        lastError[url] = msg; lastError[rawUrl] = msg
                    } else { lastError.remove(url); lastError.remove(rawUrl) }
                    if (decoded != null && bytes != null) {
                        mem.put(url, decoded)
                        // 成功写持久目录：先写临时文件再改名，断电不留半截毒缓存
                        runCatching {
                            if (file != null) {
                                val tmp = File(file.parentFile, file.name + ".tmp")
                                tmp.writeBytes(bytes); tmp.renameTo(file)
                            }
                        }
                        runCatching {
                            val files = cacheDir?.listFiles()?.sortedBy { it.lastModified() }
                                ?: emptyList()
                            var total = files.sumOf { it.length() }
                            for (f in files) { if (total <= 120L * 1024 * 1024) break
                                total -= f.length(); f.delete() }
                        }
                    }
                    decoded
                }
            } finally { inflight.remove(url) }
        }
        val existing = if (force) null else inflight.putIfAbsent(url, task)
        if (existing != null) { task.cancel(); return existing.await() }
        if (force) inflight[url] = task
        return task.await()
    }
    fun preload(context: Context, urls: List<String>, referer: String = "") {
        urls.filter { it.isNotBlank() }.distinct().take(18).forEach { u ->
            if (peek(u) == null) scope.launch { load(context, u, referer = referer) }
        }
    }
}

/** 页面状态缓存：返回首页/搜索/直播/站点页秒显上次内容，不重新加载转圈 */
object ScreenCache {
    data class HomeState(val configUrl: String, val siteKey: String, val cats: List<Category>,
        val vods: List<Vod>, val cat: String?, val keyword: String,
        val filterType: String?, val filterYear: String?, val filterRegion: String?,
        val scrollIndex: Int, val scrollOffset: Int, val at: Long,
        val siteKeys: List<String> = emptyList())
    var home: HomeState? = null
    data class SearchState(val results: List<Pair<Site, Vod>>, val failed: Int,
        val scrollIndex: Int, val scrollOffset: Int)
    val search = mutableMapOf<String, SearchState>()
    data class LiveState(val configUrl: String, val channels: List<Channel>,
        val group: String?, val sourceName: String, val programmes: List<Programme>,
        val scrollIndex: Int, val scrollOffset: Int)
    var live: LiveState? = null
    // 遥控器焦点记忆：返回页面恢复到上次焦点位置
    var liveFocusUrl: String = ""
    // 直播页焦点区域记忆：切源条 / 频道区，返回直播页恢复到离开时那一处
    var liveSourceFocusUrl: String = ""
    var liveFocusArea: String = ""
    var homeFocusId: String = ""
    var navFocusLabel: String = ""
    data class SiteState(val cats: List<Category>, val vods: List<Vod>,
        val selected: String?, val page: Int)
    val siteHome = mutableMapOf<String, SiteState>()
    val detailLine = mutableMapOf<String, Int>()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Poster(url: String, modifier: Modifier = Modifier, title: String = "",
           referer: String = "", onClick: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bitmap by remember(url) { mutableStateOf(PosterCache.peek(url)) }
    var failed by remember(url) { mutableStateOf(false) }
    var showInfo by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url, referer) {
        if (bitmap == null && url.isNotBlank()) {
            // 首试失败自动再试一次（弱网/图床抖动），不用用户长按重试
            repeat(2) { attempt ->
                bitmap = PosterCache.load(context, url, referer = referer)
                if (bitmap != null) return@LaunchedEffect
                if (attempt == 0) delay(1200)
            }
            failed = bitmap == null
        } else if (url.isBlank()) failed = true
    }
    Box(modifier.background(Brush.verticalGradient(listOf(
            MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.background)))
        .combinedClickable(onClick = onClick, onLongClick = { if (bitmap == null) showInfo = true }),
        contentAlignment = Alignment.Center) {
        val bmp = bitmap
        if (bmp != null) {
            Image(bmp.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(8.dp)) {
                Text(title.ifBlank { "影视" }, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    fontSize = 14.sp, fontWeight = FontWeight.Bold)
                if (failed) Text("海报未加载·长按看原因", fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
            }
        }
    }
    if (showInfo) {
        val key = CmsApi.normalizeUrl(url)
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("海报加载失败") },
            text = { Text("片名：${title.ifBlank { "—" }}\n地址：${key.ifBlank { url.ifBlank { "（站点没给海报地址）" } }}\n原因：${PosterCache.lastError[key] ?: PosterCache.lastError[url] ?: "未知，点重试再试一次"}",
                fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    showInfo = false; failed = false
                    scope.launch {
                        bitmap = PosterCache.load(context, url, force = true, referer = referer)
                        failed = bitmap == null
                    }
                }) { Text("重试加载") }
            },
            dismissButton = { TextButton(onClick = { showInfo = false }) { Text("关闭") } }
        )
    }
}

@Composable
fun SectionTitle(text: String, sub: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(20.dp).clip(RoundedCornerShape(2.dp))
            .background(Color(0xFFF5B544)))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        if (sub.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(sub, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
        }
    }
}

@Composable
fun VodCard(vod: Vod, isTv: Boolean, referer: String = "", onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val focusReq = remember { FocusRequester() }
    // 不自动抢焦点：遥控器焦点停在当前项，方向键按布局走，不回弹
    val scale by animateFloatAsState(if (focused) 1.1f else 1f, label = "posterFocus")
    Column(
        Modifier.scale(scale)
            .shadow(if (focused) 18.dp else 6.dp, RoundedCornerShape(12.dp),
                ambientColor = Color(0xFFF5B544), spotColor = Color(0xFFF5B544))
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                if (focused) 3.dp else 0.dp,
                if (focused) Color.White else Color.Transparent,
                RoundedCornerShape(12.dp)
            )
            .focusRequester(focusReq)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused && vod.id.isNotBlank()) ScreenCache.homeFocusId = vod.id
            }
            .clickable { onClick() }
            .padding(4.dp)
    ) {
        Box {
            Poster(vod.pic, Modifier.fillMaxWidth().aspectRatio(0.72f).clip(RoundedCornerShape(10.dp)),
                vod.name, vod.picReferer.ifBlank { referer }, onClick)
            if (vod.remarks.isNotBlank()) {
                Text(
                    vod.remarks, fontSize = 11.sp, color = Color.White, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomStart)
                        .background(Color(0xB3000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            if (vod.score.isNotBlank() && vod.score != "0" && vod.score != "0.0") {
                Text("★ " + vod.score, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    color = Color(0xFF1A1405), maxLines = 1,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .background(Color(0xFFF5B544), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Text(vod.name, fontSize = if (isTv) 16.sp else 14.sp, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        val sub = listOf(vod.year, vod.area, vod.typeName).filter { it.isNotBlank() }.joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, maxLines = 1,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
    }
}

@Composable
fun VodGrid(vods: List<Vod>, isTv: Boolean, referer: String = "", onVod: (Vod) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(posterMinDp(isTv)),
        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(vods, key = { it.id + it.name }) { vod -> VodCard(vod, isTv, referer) { onVod(vod) } }
    }
}

@Composable
fun HomeScreen(
    isTv: Boolean, config: BoxConfig?, store: Store,
    onImport: () -> Unit, onSite: (Site) -> Unit, onSearch: (String) -> Unit,
    onHistoryPlay: (HistoryItem) -> Unit,
    onVod: (Site, Vod) -> Unit,
    onSwitchSource: (String) -> Unit, onClearConfig: () -> Unit
) {
    // 源融合单入口：首页聚合全部可用站点，不用切源；站点管理在设置里。
    var hiddenKeys by remember(config?.url) {
        mutableStateOf(config?.let { store.hiddenSiteKeys(it.url) } ?: emptySet())
    }
    var notice by remember { mutableStateOf<String?>(null) }
    val cachedHome = remember { ScreenCache.home?.takeIf { it.configUrl == (config?.url ?: "") } }
    var keyword by remember { mutableStateOf(cachedHome?.keyword ?: "") }
    var showFilters by remember { mutableStateOf(false) }
    val homeListState = rememberLazyListState(
        cachedHome?.scrollIndex ?: 0, cachedHome?.scrollOffset ?: 0)
    LaunchedEffect(homeListState) {
        snapshotFlow { homeListState.firstVisibleItemIndex to homeListState.firstVisibleItemScrollOffset }
            .collect { (i, o) -> ScreenCache.home = ScreenCache.home?.copy(scrollIndex = i, scrollOffset = o) }
    }
    val history = remember { store.history() }
    val scope = rememberCoroutineScope()
    val sites = remember(config, hiddenKeys) {
        val all = config?.sites?.filter { it.key !in hiddenKeys } ?: emptyList()
        val health = config?.let { store.siteHealth(it.url) } ?: emptyMap()
        Fusion.rankSites(all, health)
    }
    var fusionCat by remember { mutableStateOf(cachedHome?.cat ?: "推荐") }
    // 源清单哈希：变了才后台重融合，没变打开直接用落盘融合结果秒显
    val srcHash = remember(config, hiddenKeys) {
        config?.let { store.sourceListHash(it, hiddenKeys) } ?: ""
    }
    // 落盘融合缓存（含海报地址）：进程被杀/重开也秒显，不再每次「正在融合」
    val diskFusion = remember(config?.url) {
        config?.let { store.loadFusionCache(it.url, cachedHome?.cat ?: "推荐") }
    }
    var fused by remember(config?.url) {
        mutableStateOf<List<Pair<Site, Vod>>>(
            if (config == null) emptyList()
            else {
                val byKey = sites.associateBy { it.key }
                val mem = if (cachedHome != null)
                    cachedHome.vods.zip(cachedHome.siteKeys).mapNotNull { (vod, key) ->
                        byKey[key]?.let { it to vod }
                    } else emptyList()
                // 内存缓存可能没海报，落盘的有海报时优先落盘
                val disk = diskFusion?.items?.mapNotNull { (key, vod) ->
                    byKey[key]?.let { it to vod }
                } ?: emptyList()
                when {
                    disk.isNotEmpty() && mem.count { it.second.pic.isNotBlank() } <
                        disk.count { it.second.pic.isNotBlank() } -> disk
                    mem.isNotEmpty() -> mem
                    else -> disk
                }
            }
        )
    }
    var okSites by remember(config?.url) { mutableIntStateOf(diskFusion?.okSites ?: 0) }
    var homeLoading by remember { mutableStateOf(false) }
    var homeError by remember { mutableStateOf<String?>(null) }
    var filterType by remember { mutableStateOf(cachedHome?.filterType) }
    var filterYear by remember { mutableStateOf(cachedHome?.filterYear) }
    var filterRegion by remember { mutableStateOf(cachedHome?.filterRegion) }
    fun saveHomeCache() {
        ScreenCache.home = ScreenCache.HomeState(config?.url ?: "", "fusion",
            emptyList(), fused.map { it.second }, fusionCat, keyword,
            filterType, filterYear, filterRegion,
            homeListState.firstVisibleItemIndex, homeListState.firstVisibleItemScrollOffset,
            System.currentTimeMillis(), fused.map { it.first.key })
    }
    var fusionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    // 海报补图回填：融合列表无图条目按站批量查详情补海报，补完回填并落盘，
    // 融合缓存含海报地址，下次打开海报直接显示、不丢
    fun backfillPosters(catName: String, saveCache: Boolean = true) {
        val cfg = config ?: return
        if (fused.none { it.second.pic.isBlank() && it.second.id.isNotBlank() }) return
        scope.launch {
            val filled = runCatching { Fusion.enrichMissing(cfg, fused) }.getOrNull()
                ?: return@launch
            if (fusionCat != catName) return@launch
            if (filled.count { it.second.pic.isNotBlank() } >
                fused.count { it.second.pic.isNotBlank() }) {
                fused = filled
                saveHomeCache()
                if (saveCache) {
                    val hash = srcHash; val ok = okSites
                    withContext(Dispatchers.IO) {
                        store.saveFusionCache(cfg.url, catName, hash, ok, filled)
                    }
                }
            }
        }
    }
    fun loadFusion(catName: String, silentIn: Boolean = false, force: Boolean = false) {
        val cfg = config ?: return
        val replacing = force || catName != fusionCat
        var replaceFinal = replacing
        fusionCat = catName
        var silent = silentIn
        // 非强制时先查落盘缓存：有就秒显该分类（含海报），只在源清单变了
        // 或缓存太旧时后台静默刷新；首次融合（无缓存）才显示进度
        if (!force) {
            val disk = store.loadFusionCache(cfg.url, catName)
            if (disk != null) {
                val byKey = sites.associateBy { it.key }
                val items = disk.items.mapNotNull { (key, vod) -> byKey[key]?.let { it to vod } }
                if (items.isNotEmpty()) {
                    fused = items; okSites = disk.okSites; homeError = null
                    saveHomeCache(); backfillPosters(catName)
                    val stale = System.currentTimeMillis() - disk.at > 6 * 3600_000L
                    if (disk.hash != srcHash) replaceFinal = true
                    if (disk.hash == srcHash && !stale) return
                    // 源清单变了/太旧：落到下面后台静默重融合，不阻塞不弹进度
                    silent = true
                }
            }
        }
        // 永不白屏：当前分类还没内容时，先拿落盘的「推荐」缓存垫上屏，
        // 融合结果回来再替换；没有缓存才显示融合进度
        if (fused.isEmpty() && catName != "推荐") {
            val rec = store.loadFusionCache(cfg.url, "推荐")
            val byKey = sites.associateBy { it.key }
            val items = rec?.items?.mapNotNull { (key, vod) ->
                byKey[key]?.let { it to vod } } ?: emptyList()
            if (items.isNotEmpty()) {
                fused = items
                notice = "正在拉「$catName」内容，先显示上次的推荐…"
            }
        }
        if (!silent && fused.isEmpty()) homeLoading = true
        if (!silent) homeError = null
        fusionJob?.cancel()
        fusionJob = scope.launch {
            try {
                val keywordCat = Fusion.categories.firstOrNull { it.first == catName }?.second ?: ""
                // 增量融合：最快几站先出内容直接上屏，其余后台补，不等全站超时
                var firstPartial = true
                fun mergeInto(snapshot: List<Pair<Site, Vod>>): List<Pair<Site, Vod>> {
                    if (firstPartial && replacing) return snapshot
                    val byKey = snapshot.associateBy { Fusion.dedupeKey(it.second) }
                    val kept = fused.map { pair ->
                        val fresh = byKey[Fusion.dedupeKey(pair.second)]
                        if (pair.second.pic.isBlank() && fresh != null &&
                            fresh.second.pic.isNotBlank())
                            pair.first to pair.second.copy(
                                pic = fresh.second.pic,
                                picReferer = pair.second.picReferer.ifBlank {
                                    fresh.second.picReferer })
                        else pair
                    }
                    val have = kept.map { Fusion.dedupeKey(it.second) }.toSet()
                    return kept + snapshot.filter { Fusion.dedupeKey(it.second) !in have }
                }
                val agg = Fusion.aggregateHome(cfg, sites, keywordCat,
                    onPartial = { snapshot, okSoFar ->
                        withContext(Dispatchers.Main) {
                            if (fusionCat == catName && snapshot.isNotEmpty()) {
                                fused = mergeInto(snapshot)
                                firstPartial = false
                                okSites = okSoFar
                                homeLoading = false; homeError = null
                            }
                        }
                    },
                    onSite = { site, ms, okSite ->
                        // 真实耗时记健康：快的下次先跑，失败/超时的排最后跳过
                        store.saveSiteHealth(cfg.url, site.key, if (okSite) ms else -1L)
                    })
                if (fusionCat != catName) return@launch
                val list = agg.items; val ok = agg.okSites
                if (list.isNotEmpty()) {
                    // 源清单变了/手动刷新：最终以新融合为准（海报从旧列表带过来不丢），
                    // 增量过程先合并上屏不闪空
                    fused = if (replaceFinal) {
                        val oldPics = fused.associate {
                            Fusion.dedupeKey(it.second) to it.second }
                        list.map { pair ->
                            val old = oldPics[Fusion.dedupeKey(pair.second)]
                            if (pair.second.pic.isBlank() && old != null &&
                                old.pic.isNotBlank())
                                pair.first to pair.second.copy(pic = old.pic,
                                    picReferer = pair.second.picReferer.ifBlank {
                                        old.picReferer })
                            else pair
                        }
                    } else mergeInto(list)
                    okSites = ok; homeError = null
                    if (agg.fallbackOnly && catName != "推荐") {
                        // 只有推荐兜底：先看内容，不落该分类缓存，下次打开还会重试专属内容
                        notice = "「$catName」专属内容暂时没拉到，先显示各站推荐兜底。${agg.diag}"
                        backfillPosters(catName, saveCache = false)
                    } else {
                        notice = null
                        val hash = srcHash; val toSave = fused
                        withContext(Dispatchers.IO) {
                            store.saveFusionCache(cfg.url, catName, hash, ok, toSave)
                        }
                        backfillPosters(catName)
                    }
                } else if (fused.isEmpty()) {
                    // 全部站试完仍没内容：回退任一分类落盘缓存，实在没有才报错带诊断
                    val anyCache = listOf("推荐", "电影", "电视剧", "综艺", "动漫", "短剧")
                        .firstNotNullOfOrNull { store.loadFusionCache(cfg.url, it) }
                    val byKey = sites.associateBy { it.key }
                    val items = anyCache?.items?.mapNotNull { (key, vod) ->
                        byKey[key]?.let { it to vod } } ?: emptyList()
                    if (items.isNotEmpty()) {
                        fused = items; homeError = null
                        notice = "这次没拉到新内容，先显示上次缓存。${agg.diag}"
                        backfillPosters(catName, saveCache = false)
                    } else {
                        homeError = "全部站都试过仍没拉到内容。${agg.diag}。点刷新重试，或去设置检测源/换个网络。"
                    }
                } else if (!silent) {
                    notice = "这次刷新没拉到新内容，继续显示现有内容。${agg.diag}"
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (!silent && fused.isEmpty()) homeError = e.message ?: "加载失败"
            } finally {
                homeLoading = false; saveHomeCache()
            }
        }
    }
    val homeContext = LocalContext.current
    LaunchedEffect(fused) {
        fused.take(18).forEach { (site, vod) ->
            PosterCache.preload(homeContext, listOf(vod.pic),
                vod.picReferer.ifBlank { siteReferer(site) })
        }
    }
    LaunchedEffect(config?.url, hiddenKeys, srcHash) {
        if (config == null || sites.isEmpty()) return@LaunchedEffect
        // 有落盘/内存融合结果就秒显；loadFusion 内部比哈希，没变直接返回，
        // 变了后台静默重融合。无缓存才首次融合显示进度。
        loadFusion(fusionCat, silentIn = fused.isNotEmpty())
    }
    LazyColumn(
        state = homeListState,
        modifier = Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.background)))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = keyword, onValueChange = { keyword = it; saveHomeCache() },
                    // 占位字下半截被裁根因：48dp 高 + 默认内边距/字体行高
                    // 挤压。加高到 56dp、字号行高对齐并关字体内边距，
                    // 手机/TV 都完整显示；输入文字同一样式不裁切。
                    placeholder = { Text("搜电影/电视剧/短剧", fontSize = 14.sp,
                        lineHeight = 20.sp, maxLines = 1, softWrap = false,
                        style = androidx.compose.ui.text.TextStyle(
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                                includeFontPadding = false))) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp,
                        lineHeight = 20.sp,
                        platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                            includeFontPadding = false)),
                    singleLine = true,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (keyword.isNotBlank()) onSearch(keyword.trim())
                        else notice = "先输入片名再搜索"
                    })
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    if (keyword.isNotBlank()) onSearch(keyword.trim())
                    else notice = "先输入片名再搜索"
                }, modifier = Modifier.height(56.dp),
                    shape = RoundedCornerShape(24.dp)) { Text("搜索") }
            }
        }
        notice?.let { item { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) } }
        if (config == null) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface).padding(20.dp)
                ) {
                    Text("还没有导入片源配置", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "影视盒子是空壳播放器，不预置任何片源。粘贴或扫码导入你自己的 TVBox/CatVod 配置地址（JSON），" +
                            "站点会自动融合成一个入口，首页聚合、聚合搜索、自动选快线路。多仓配置也能导入。",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = onImport) { Text("导入配置") }
                }
            }
        }
        if (config != null) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("融合源", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Text(
                        if (okSites > 0) "$okSites/${sites.size} 站可用 · 已去重"
                        else "${sites.size} 站聚合中",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
                    Chip("刷新") { loadFusion(fusionCat, force = true) }
                    Chip("设置配") { onImport() }
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Fusion.categories, key = { it.first }) { (name, _) ->
                        Chip(name, selected = fusionCat == name) { loadFusion(name) }
                    }
                }
            }
            if (history.isNotEmpty()) {
                item { SectionTitle("继续观看", "接着上次进度看") }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(history.take(20)) { item ->
                            Column(Modifier.width(if (isTv) 150.dp else 110.dp)
                                .clickable { onHistoryPlay(item) }) {
                                Poster(item.pic, Modifier.fillMaxWidth().aspectRatio(0.72f)
                                    .clip(RoundedCornerShape(8.dp)), item.vodName) { onHistoryPlay(item) }
                                Text(item.vodName, fontSize = 13.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                                Text("${item.episodeName} · ${fmtTime(item.positionMs)}", fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
                            }
                        }
                    }
                }
            }
            if (fused.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val summary = listOfNotNull(filterType?.plus("片"), filterYear, filterRegion)
                                .joinToString(" · ")
                            Chip((if (showFilters) "筛选 ▴" else "筛选 ▾") +
                                if (summary.isNotBlank()) "：$summary" else "",
                                selected = summary.isNotBlank()) { showFilters = !showFilters }
                            if (summary.isNotBlank()) Chip("清除") {
                                filterType = null; filterYear = null; filterRegion = null; saveHomeCache()
                            }
                        }
                        if (showFilters) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { Chip("类型：全部", selected = filterType == null) { filterType = null } }
                                items(listOf("动作", "战争", "动画", "喜剧", "爱情", "科幻", "悬疑", "剧情", "犯罪", "纪录")) { t ->
                                    Chip(t + "片", selected = filterType == t) {
                                        filterType = if (filterType == t) null else t
                                    }
                                }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { Chip("年份：全部", selected = filterYear == null) { filterYear = null } }
                                items(listOf("2026", "2025", "2024", "2023", "2022", "2021", "2020", "2019", "更早")) { y ->
                                    Chip(y, selected = filterYear == y) {
                                        filterYear = if (filterYear == y) null else y; showFilters = false; saveHomeCache()
                                    }
                                }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item { Chip("地区：全部", selected = filterRegion == null) { filterRegion = null } }
                                items(listOf("中国", "大陆", "香港", "台湾", "美国", "韩国", "日本", "印度", "英国", "法国", "泰国")) { r ->
                                    Chip(r, selected = filterRegion == r) {
                                        filterRegion = if (filterRegion == r) null else r; showFilters = false; saveHomeCache()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            when {
                homeLoading && fused.isEmpty() -> item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(20.dp).height(20.dp))
                        Spacer(Modifier.width(10.dp)); Text("正在融合 ${sites.size} 站内容…")
                    }
                }
                homeError != null && fused.isEmpty() -> item {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface).padding(18.dp)) {
                        Text("融合源没拉到内容", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("$homeError",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { loadFusion(fusionCat, force = true) }) { Text("重试") }
                            Button(onClick = onImport) { Text("去设置检测源") }
                        }
                    }
                }
                fused.isEmpty() -> item {
                    Text("这个分类暂时没有内容，换个分类试试。", fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
                }
                else -> {
                    val shown = fused.filter { (_, v) ->
                        (filterType == null || filterType!! in v.typeName || filterType!! in v.name) &&
                        (filterYear == null || if (filterYear == "更早")
                            (v.year.toIntOrNull() ?: 9999) < 2019 else v.year == filterYear) &&
                        (filterRegion == null || filterRegion!! in v.area)
                    }
                    val heroPair = fused.firstOrNull { it.second.pic.isNotBlank() }
                    if (heroPair != null && fusionCat == "推荐" && filterType == null &&
                        filterYear == null && filterRegion == null) {
                        val (heroSite, hero) = heroPair
                        item {
                            Box(
                                Modifier.fillMaxWidth()
                                    .height(if (isTv) 260.dp else 150.dp)
                                    .shadow(14.dp, RoundedCornerShape(18.dp))
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onVod(heroSite, hero) }
                            ) {
                                Poster(hero.pic, Modifier.fillMaxSize(), hero.name,
                                    hero.picReferer.ifBlank { siteReferer(heroSite) }) { onVod(heroSite, hero) }
                                Box(Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(listOf(
                                        Color.Transparent, Color(0xE6000000)))))
                                Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                                    Text("今日推荐", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        color = Color(0xFFF5B544))
                                    Text(hero.name, fontSize = if (isTv) 32.sp else 24.sp,
                                        fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                    val meta = listOf(
                                        if (hero.score.isNotBlank() && hero.score != "0") "★ " + hero.score else "",
                                        hero.year, hero.area, hero.typeName, hero.remarks
                                    ).filter { it.isNotBlank() }.joinToString(" · ")
                                    if (meta.isNotBlank()) Text(meta, fontSize = 13.sp,
                                        color = Color(0xFFDDDDDD), maxLines = 1)
                                    Spacer(Modifier.height(10.dp))
                                    Box(Modifier.clip(RoundedCornerShape(20.dp))
                                        .background(Color(0xFFF5B544))
                                        .clickable { onVod(heroSite, hero) }
                                        .padding(horizontal = 18.dp, vertical = 9.dp)) {
                                        Text("▶ 立即播放", fontWeight = FontWeight.Bold,
                                            color = Color(0xFF1A1405))
                                    }
                                }
                            }
                        }
                    }
                    item {
                        SectionTitle(fusionCat,
                            "融合 ${sites.size} 站 · ${shown.size} 部（已去重）")
                    }
                    if (shown.isEmpty()) {
                        item {
                            Text("当前已加载内容里没有符合筛选的片，换个分类或清除筛选。",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
                        }
                    }
                    item {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(posterMinDp(isTv)),
                            modifier = Modifier.height(if (isTv) 640.dp else 720.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(shown, key = { it.first.key + "|" + it.second.id + it.second.name }) { (site, vod) ->
                                VodCard(vod, isTv, siteReferer(site)) { onVod(site, vod) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SiteHomeScreen(isTv: Boolean, site: Site, spider: String, onVod: (Vod) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val cachedSite = remember { ScreenCache.siteHome[site.key] }
    var categories by remember { mutableStateOf(cachedSite?.cats ?: emptyList()) }
    var vods by remember { mutableStateOf(cachedSite?.vods ?: emptyList()) }
    var selected by remember { mutableStateOf(cachedSite?.selected) }
    var page by remember { mutableIntStateOf(cachedSite?.page ?: 1) }
    var loading by remember { mutableStateOf(cachedSite == null) }
    fun saveSiteCache() { ScreenCache.siteHome[site.key] =
        ScreenCache.SiteState(categories, vods, selected, page) }
    var error by remember { mutableStateOf<String?>(null) }

    fun loadHome() {
        loading = true; error = null
        scope.launch {
            try {
                val (cats, list) = withContext(Dispatchers.IO) { CmsApi.home(site, spider) }
                categories = if (site.categories.isNotEmpty())
                    cats.filter { it.name in site.categories }.ifEmpty { cats } else cats
                vods = list; selected = null; page = 1; saveSiteCache()
            } catch (e: Exception) {
                error = e.message ?: "加载失败"
            } finally { loading = false }
        }
    }

    fun loadCategory(cat: Category) {
        loading = true; error = null; selected = cat.id; page = 1
        scope.launch {
            try {
                vods = withContext(Dispatchers.IO) { CmsApi.category(site, cat.id, 1, spider) }
                saveSiteCache()
            } catch (e: Exception) { error = e.message ?: "加载失败" }
            finally { loading = false }
        }
    }

    LaunchedEffect(site.key) { if (cachedSite == null) loadHome() }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Text(site.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(SiteEngine.kindLabel(site) + "站点", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Chip("刷新") { if (selected == null) loadHome() else
                categories.firstOrNull { it.id == selected }?.let { loadCategory(it) } }
        }
        if (categories.isNotEmpty()) {
            LazyRow(
                Modifier.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item { Chip("最新", selected = selected == null) { loadHome() } }
                items(categories) { cat ->
                    Chip(cat.name, selected = selected == cat.id) { loadCategory(cat) }
                }
            }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface).padding(20.dp)
            ) {
                Text("这个站点没打开", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("$error\n站点可能失效或需要换一条源，换个站点通常就能看。",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { loadHome() }) { Text("重试") }
                    Button(onClick = onBack) { Text("换个站点") }
                }
            }
            vods.isEmpty() -> Text("这个分类暂时没有内容", Modifier.padding(16.dp))
            else -> {
                Box(Modifier.weight(1f)) { VodGrid(vods, isTv, siteReferer(site), onVod) }
                if (selected != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Chip("上一页") {
                            if (page > 1) {
                                page--; loading = true
                                scope.launch {
                                    try {
                                        vods = withContext(Dispatchers.IO) {
                                            CmsApi.category(site, selected!!, page, spider)
                                        }
                                    } catch (e: Exception) { error = e.message }
                                    finally { loading = false }
                                }
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Text("第 $page 页")
                        Spacer(Modifier.width(12.dp))
                        Chip("下一页") {
                            page++; loading = true
                            scope.launch {
                                try {
                                    val next = withContext(Dispatchers.IO) {
                                        CmsApi.category(site, selected!!, page, spider)
                                    }
                                    if (next.isNotEmpty()) vods = next else page--
                                } catch (e: Exception) { error = e.message; page-- }
                                finally { loading = false }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SearchScreen(
    isTv: Boolean, keyword: String, config: BoxConfig?, store: Store,
    onVod: (Site, Vod) -> Unit, onBack: () -> Unit
) {
    val cacheKey = keyword + "|" + (config?.url ?: "")
    // 空结果不缓存：旧版空结果也进缓存，返回再搜直接命中空、永远搜不到。
    // 命中时若为空一律当没缓存重新拉；有结果才秒显（返回不重搜）。
    val cachedSearch = remember {
        ScreenCache.search[cacheKey]?.takeIf { it.results.isNotEmpty() }
            .also { if (it == null) ScreenCache.search.remove(cacheKey) }
    }
    var results by remember { mutableStateOf(cachedSearch?.results ?: emptyList()) }
    var searchTriples by remember { mutableStateOf<List<Triple<Site, Vod, Long>>>(emptyList()) }
    var loading by remember { mutableStateOf(cachedSearch == null) }
    var doneSites by remember { mutableIntStateOf(0) }
    var failedSites by remember { mutableIntStateOf(cachedSearch?.failed ?: 0) }
    var retryTick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val searchGridState = rememberLazyGridState(
        cachedSearch?.scrollIndex ?: 0, cachedSearch?.scrollOffset ?: 0)
    val hidden = config?.let { store.hiddenSiteKeys(it.url) } ?: emptySet()
    // 融合站全搜：不再只搜 searchable=1 子集（很多站标 0 其实能搜，
    // 只搜子集是「不能正常搜索」主因）。已删站不搜、成人站仍过滤；
    // searchable 的排前面先出结果，其余站随后增量补上。
    val sitesToSearch = remember(config, hidden) {
        val all = config?.sites?.filter {
            it.key !in hidden && !AdultFilter.isAdult(it.name, it.key, it.api)
        } ?: emptyList()
        val health = config?.let { store.siteHealth(it.url) } ?: emptyMap()
        Fusion.rankSites(all, health)
            .sortedByDescending { it.searchable }
    }
    val totalSites = sitesToSearch.size

    LaunchedEffect(keyword, config?.url, retryTick) {
        if (cachedSearch != null && retryTick == 0) {
            // 返回秒显；海报若还有缺的后台补一次回填
            val cfg = config
            if (cfg != null && results.any { it.second.pic.isBlank() && it.second.id.isNotBlank() }) {
                val filled = runCatching { Fusion.enrichMissing(cfg, results) }.getOrNull()
                if (filled != null && filled.count { it.second.pic.isNotBlank() } >
                    results.count { it.second.pic.isNotBlank() }) {
                    results = filled
                    ScreenCache.search[cacheKey] = ScreenCache.SearchState(filled,
                        failedSites, searchGridState.firstVisibleItemIndex,
                        searchGridState.firstVisibleItemScrollOffset)
                }
            }
            return@LaunchedEffect
        }
        loading = true; results = emptyList(); searchTriples = emptyList()
        doneSites = 0; failedSites = 0
        ScreenCache.search.remove(cacheKey)
        if (sitesToSearch.isEmpty()) { loading = false; return@LaunchedEffect }
        // 逐站增量上屏：并发 12，哪站先返回先合并显示，不等全部；
        // 单站只搜不补海报（enrich=false）+ 12 秒超时，慢站超时只丢
        // 该站、已返回结果保留；海报后台批量补图回填不阻塞上屏。
        val sem = Semaphore(12)
        val triplesLock = Any()
        var enrichJob: kotlinx.coroutines.Job? = null
        fun scheduleEnrich() {
            val cfg = config ?: return
            enrichJob?.cancel()
            enrichJob = scope.launch {
                kotlinx.coroutines.delay(600)
                val cur = results
                if (cur.none { it.second.pic.isBlank() && it.second.id.isNotBlank() })
                    return@launch
                val filled = runCatching { Fusion.enrichMissing(cfg, cur) }
                    .getOrNull() ?: return@launch
                // 只回填海报/评分等，不动顺序与条目，焦点不跳
                val byKey = filled.associateBy { it.first.key + "|" + it.second.id }
                val merged = results.map { pair ->
                    val f = byKey[pair.first.key + "|" + pair.second.id]
                    if (f != null && pair.second.pic.isBlank() && f.second.pic.isNotBlank())
                        pair.first to pair.second.copy(pic = f.second.pic,
                            picReferer = pair.second.picReferer.ifBlank { f.second.picReferer },
                            year = pair.second.year.ifBlank { f.second.year },
                            area = pair.second.area.ifBlank { f.second.area },
                            typeName = pair.second.typeName.ifBlank { f.second.typeName },
                            score = pair.second.score.ifBlank { f.second.score })
                    else pair
                }
                if (merged.count { it.second.pic.isNotBlank() } >
                    results.count { it.second.pic.isNotBlank() }) results = merged
            }
        }
        coroutineScope {
            sitesToSearch.map { site ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val t0 = System.currentTimeMillis()
                        var failed = false
                        val found = withTimeoutOrNull(12000) {
                            runCatching {
                                CmsApi.search(site, keyword, config?.spider.orEmpty(),
                                    enrich = false, timeoutMs = 10000)
                            }.getOrElse { failed = true; emptyList() }
                        }
                        if (found == null) failed = true
                        withContext(Dispatchers.Main) {
                            if (failed) failedSites++
                            if (!found.isNullOrEmpty()) {
                                val ms = System.currentTimeMillis() - t0
                                synchronized(triplesLock) {
                                    searchTriples = searchTriples +
                                        found.map { Triple(site, it, ms) }
                                }
                                // 保留已补好的海报不被新一轮去重冲掉
                                val oldPics = results.associate {
                                    (it.first.key + "|" + it.second.id) to it.second }
                                results = Fusion.dedupe(searchTriples).map { pair ->
                                    val old = oldPics[pair.first.key + "|" + pair.second.id]
                                    if (pair.second.pic.isBlank() && old != null &&
                                        old.pic.isNotBlank())
                                        pair.first to pair.second.copy(pic = old.pic,
                                            picReferer = pair.second.picReferer
                                                .ifBlank { old.picReferer })
                                    else pair
                                }
                                scheduleEnrich()
                            }
                            doneSites++
                        }
                    }
                }
            }.awaitAll()
        }
        loading = false
        scheduleEnrich()
        // 只缓存非空结果；空结果不落缓存，下次进/点重试重新拉
        if (results.isNotEmpty()) {
            ScreenCache.search[cacheKey] = ScreenCache.SearchState(results, failedSites,
                searchGridState.firstVisibleItemIndex,
                searchGridState.firstVisibleItemScrollOffset)
        } else ScreenCache.search.remove(cacheKey)
    }
    LaunchedEffect(searchGridState) {
        snapshotFlow { searchGridState.firstVisibleItemIndex to searchGridState.firstVisibleItemScrollOffset }
            .collect { (i, o) -> ScreenCache.search[cacheKey]?.let {
                ScreenCache.search[cacheKey] = it.copy(scrollIndex = i, scrollOffset = o) } }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Text("搜索：$keyword", fontSize = 18.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(10.dp))
            if (loading) Text("已搜 $doneSites/$totalSites 站点 · 已出 ${results.size} 条…",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            else Text("共 ${results.size} 条" +
                if (failedSites > 0) "（$failedSites 个站点超时/失败已跳过）" else "",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            if (!loading) {
                Spacer(Modifier.width(6.dp))
                Chip("重新搜索") { retryTick++ }
            }
        }
        if (loading) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("正在全站搜索「$keyword」，哪站先回来先显示…", fontSize = 14.sp)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { if (totalSites > 0) doneSites.toFloat() / totalSites else 0f },
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(10.dp))
        if (config == null) {
            Text("先导入配置才能搜索：去设置导入多仓/单仓，成功后回首页搜片。")
        } else if (totalSites == 0) {
            Text("当前配置没有可搜索的站点。去设置换一个可用源，或恢复已删站点再搜。")
        } else if (results.isEmpty() && !loading) {
            Column {
                Text("没有搜到「$keyword」（已全站搜 $totalSites 站" +
                    if (failedSites > 0) "，$failedSites 站超时/失败" else "" +
                    "）。换个关键词，或点重新搜索再拉一次。")
                Spacer(Modifier.height(10.dp))
                Button(onClick = { retryTick++ }) { Text("重新搜索") }
            }
        } else {
            LazyVerticalGrid(
                state = searchGridState,
                columns = GridCells.Adaptive(posterMinDp(isTv)),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(results, key = { it.first.key + "|" + it.second.id + "|" + it.second.name }) { (site, vod) ->
                    Column {
                        // 点结果进详情（详情再拉线路集数播放）；TV 焦点
                        // 高对比在 VodCard 内（放大+粗白边），增量追加
                        // 不重排已有项，焦点不回弹
                        VodCard(vod, isTv, siteReferer(site)) { onVod(site, vod) }
                        val lineCount = searchTriples.count {
                            Fusion.dedupeKey(it.second) == Fusion.dedupeKey(vod) }
                        Text(site.name + if (lineCount > 1) " · $lineCount 条线路" else "",
                            fontSize = 11.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
                    }
                }
            }
        }
    }
}

/** 解析地址与详情缓存：返回详情再进同一集不重新解析（30 分钟内） */
object PlayCache {
    private val resolved = mutableMapOf<String, Triple<String, Map<String, String>, Long>>()
    private val details = mutableMapOf<String, Pair<Vod, Long>>()
    fun getResolved(key: String): Pair<String, Map<String, String>>? {
        val v = resolved[key] ?: return null
        if (System.currentTimeMillis() - v.third > 30 * 60_000) { resolved.remove(key); return null }
        return v.first to v.second
    }
    fun putResolved(key: String, url: String, headers: Map<String, String>) {
        resolved[key] = Triple(url, headers, System.currentTimeMillis())
    }
    fun getDetail(key: String): Vod? {
        val v = details[key] ?: return null
        // 无线路的详情不缓存、过期作废：否则一次失败永久卡死无集可选
        if (v.first.episodeLines().isEmpty() ||
            System.currentTimeMillis() - v.second > 30 * 60_000) {
            details.remove(key); return null
        }
        return v.first
    }
    fun putDetail(key: String, vod: Vod) {
        if (vod.episodeLines().isNotEmpty())
            details[key] = vod to System.currentTimeMillis()
    }
    fun clearDetail(key: String) { details.remove(key) }
}

@Composable
fun DetailScreen(
    isTv: Boolean, site: Site, initial: Vod, store: Store, spider: String,
    parses: List<Pair<String, String>> = emptyList(),
    allSites: List<Site> = emptyList(),
    onPlay: (PlayRequest) -> Unit, onBack: () -> Unit
) {
    var vod by remember { mutableStateOf(initial) }
    var curSite by remember { mutableStateOf(site) }
    var loading by remember { mutableStateOf(initial.playUrl.isBlank()) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var lineIndex by remember { mutableIntStateOf(ScreenCache.detailLine[site.key + "|" + initial.id] ?: 0) }
    var favorite by remember { mutableStateOf(store.isFavorite(site.key, initial.id)) }
    val context = LocalContext.current

    // 详情加载：本站失败/无线路 -> 自动换站搜同名兜底；全失败显原因
    // 给重试按钮，海报/简介照常显示，不白屏、不卡死在转圈。
    LaunchedEffect(initial.id, reloadTick) {
        if (reloadTick == 0) {
            val cachedDetail = PlayCache.getDetail(site.key + "|" + initial.id)
            if (cachedDetail != null) { vod = cachedDetail; loading = false; return@LaunchedEffect }
            if (initial.playUrl.isNotBlank() && initial.episodeLines().isNotEmpty()) {
                loading = false; return@LaunchedEffect
            }
        }
        loading = true; error = null
        var reason = ""
        val got = withContext(Dispatchers.IO) {
            runCatching { CmsApi.detail(site, initial.id, spider) }
                .onFailure { reason = it.message ?: "详情加载失败" }
                .getOrNull()
        }
        if (got != null && got.episodeLines().isNotEmpty()) {
            vod = got.copy(pic = got.pic.ifBlank { initial.pic },
                name = got.name.ifBlank { initial.name })
            curSite = site
            PlayCache.putDetail(site.key + "|" + initial.id, vod)
            loading = false; return@LaunchedEffect
        }
        if (got != null) reason = "本站没返回播放线路"
        notice = "本站详情没拿到，正在换站找同名片…"
        val alt = withContext(Dispatchers.IO) {
            CmsApi.detailFromOtherSites(allSites, site.key, initial.name, spider)
        }
        notice = null
        if (alt != null) {
            curSite = alt.first
            vod = alt.second.copy(pic = alt.second.pic.ifBlank { initial.pic })
            lineIndex = 0
            notice = "本站没线路，已自动换到「${alt.first.name}」的同名片"
            PlayCache.putDetail(site.key + "|" + initial.id, vod)
        } else {
            if (got != null) vod = got.copy(pic = got.pic.ifBlank { initial.pic })
            error = "详情加载失败：$reason。已自动换站找同名片也没找到，" +
                "点「换线路重试」再试，或返回换个站点。"
        }
        loading = false
    }
    val lines = vod.episodeLines()
    val scope = rememberCoroutineScope()
    var resolving by remember { mutableStateOf(false) }
    fun playEpisode(eps: List<Pair<String, String>>, idx: Int, startMs: Long, flag: String) {
        val ep = eps.getOrNull(idx) ?: return
        val cacheKey = curSite.key + "|" + flag + "|" + ep.second
        // 自动连播下一集：同线路解析（带缓存），电视剧/短剧都走这里
        val resolver: suspend (Int) -> Pair<String, Map<String, String>> = { nextIdx ->
            val nextEp = eps[nextIdx]
            val key = curSite.key + "|" + flag + "|" + nextEp.second
            PlayCache.getResolved(key) ?: withContext(Dispatchers.IO) {
                CmsApi.playUrl(curSite, spider, flag, nextEp.second, parses)
            }.also { PlayCache.putResolved(key, it.first, it.second) }
        }
        PlayCache.getResolved(cacheKey)?.let { (url, headers) ->
            val resolved = eps.mapIndexed { i, e -> if (i == idx) e.first to url else e }
            onPlay(playRequest(curSite, vod, resolved, idx, startMs, store)
                .copy(headers = headers, resolveEpisode = resolver))
            return
        }
        resolving = true; error = null
        scope.launch {
            try {
                // 自动选快线路：多线路并行解析同一集，先出直链的先播
                val raced = if (lines.size > 1) {
                    val deferreds = lines.mapIndexed { li, line ->
                        val alt = line.second.getOrNull(idx) ?: line.second.firstOrNull()
                        async(Dispatchers.IO) {
                            if (alt == null) null else runCatching {
                                val r = withTimeoutOrNull(15000) {
                                    CmsApi.playUrl(curSite, spider, line.first, alt.second, parses)
                                } ?: throw IllegalStateException("timeout")
                                Triple(li, alt, r)
                            }.getOrNull()
                        }
                    }
                    var winner: Triple<Int, Pair<String, String>, Pair<String, Map<String, String>>>? = null
                    for (d in deferreds) {
                        val r = d.await()
                        if (r != null && (r.third.first.contains(".m3u8") || r.third.first.contains(".mp4"))) {
                            winner = r; break
                        }
                        if (winner == null && r != null) winner = r
                    }
                    deferreds.forEach { it.cancel() }
                    winner
                } else null
                if (raced != null) {
                    val (li, alt, r) = raced
                    PlayCache.putResolved(curSite.key + "|" + lines[li].first + "|" + alt.second, r.first, r.second)
                    val lineEps = lines[li].second
                    val resolved = lineEps.map { e2 -> if (e2 == alt) e2.first to r.first else e2 }
                    lineIndex = li
                    onPlay(playRequest(curSite, vod, resolved,
                        resolved.indexOfFirst { it.second == r.first }.coerceAtLeast(0),
                        startMs, store).copy(headers = r.second, resolveEpisode = resolver))
                    resolving = false
                    return@launch
                }
                val (url, headers) = withContext(Dispatchers.IO) {
                    CmsApi.playUrl(curSite, spider, flag, ep.second, parses)
                }
                PlayCache.putResolved(cacheKey, url, headers)
                val resolved = eps.mapIndexed { i, e -> if (i == idx) e.first to url else e }
                onPlay(playRequest(curSite, vod, resolved, idx, startMs, store)
                    .copy(headers = headers, resolveEpisode = resolver))
            } catch (e: Exception) {
                // 本线路解析失败：自动试其他线路的同一集
                var played = false
                for ((li, line) in lines.withIndex()) {
                    if (line.first == flag) continue
                    val alt = line.second.getOrNull(idx) ?: line.second.firstOrNull()
                        ?: continue
                    val r = runCatching {
                        withContext(Dispatchers.IO) {
                            CmsApi.playUrl(curSite, spider, line.first, alt.second, parses)
                        }
                    }.getOrNull() ?: continue
                    PlayCache.putResolved(curSite.key + "|" + line.first + "|" + alt.second, r.first, r.second)
                    val resolved = line.second.mapIndexed { i, e2 ->
                        if (e2 == alt) e2.first to r.first else e2
                    }
                    lineIndex = li
                    onPlay(playRequest(curSite, vod, resolved,
                        resolved.indexOfFirst { it.second == r.first }.coerceAtLeast(0),
                        startMs, store).copy(headers = r.second))
                    played = true; break
                }
                if (!played) {
                    // 本站全线路失败：换站搜同名片自动续播同一集
                    val alt = withContext(Dispatchers.IO) {
                        CmsApi.detailFromOtherSites(allSites, curSite.key, vod.name, spider)
                    }
                    if (alt != null) {
                        val altLines = alt.second.episodeLines()
                        val altEps = altLines.firstOrNull()?.second.orEmpty()
                        val altEp = altEps.getOrNull(idx) ?: altEps.firstOrNull()
                        if (altEp != null) {
                            val r = runCatching {
                                withContext(Dispatchers.IO) {
                                    CmsApi.playUrl(alt.first, spider,
                                        altLines.first().first, altEp.second, parses)
                                }
                            }.getOrNull()
                            if (r != null) {
                                curSite = alt.first; vod = alt.second; lineIndex = 0
                                notice = "本站播放失败，已自动换到「${alt.first.name}」"
                                val resolved = altEps.map { e2 ->
                                    if (e2 == altEp) e2.first to r.first else e2
                                }
                                onPlay(playRequest(alt.first, alt.second, resolved,
                                    resolved.indexOfFirst { it.second == r.first }
                                        .coerceAtLeast(0),
                                    startMs, store).copy(headers = r.second))
                                played = true
                            }
                        }
                    }
                }
                if (!played) error = "播放失败：${e.message ?: "未知错误"}。" +
                    "已自动试过其他线路和换站同名片，点「换线路重试」再试"
            } finally { resolving = false }
        }
    }
    val historyItem = remember(vod.id) {
        store.history().firstOrNull { it.siteKey == site.key && it.vodId == vod.id }
    }

    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 返回") }
                Text(curSite.name, fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            }
        }
        item {
            Row {
                Poster(vod.pic, Modifier.width(if (isTv) 200.dp else 130.dp).aspectRatio(0.72f)
                    .clip(RoundedCornerShape(10.dp)), vod.name,
                    vod.picReferer.ifBlank { siteReferer(curSite) })
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(vod.name, fontSize = if (isTv) 30.sp else 22.sp, fontWeight = FontWeight.Bold)
                    val meta = listOf(vod.year, vod.area, vod.typeName, vod.remarks)
                        .filter { it.isNotBlank() }.joinToString(" · ")
                    if (meta.isNotBlank()) Text(meta, fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
                    if (vod.director.isNotBlank()) Text("导演：${vod.director}", fontSize = 13.sp)
                    if (vod.actor.isNotBlank()) Text("主演：${vod.actor}", fontSize = 13.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Chip(if (favorite) "★ 已收藏" else "☆ 收藏", selected = favorite) {
                            favorite = store.toggleFavorite(
                                HistoryItem(curSite.key, curSite.name, vod.id, vod.name, vod.pic,
                                    "", "", 0, System.currentTimeMillis())
                            )
                            Toast.makeText(context, if (favorite) "已收藏" else "已取消收藏",
                                Toast.LENGTH_SHORT).show()
                        }
                        if (historyItem != null && lines.isNotEmpty()) {
                            Chip("继续看 ${historyItem.episodeName} ${fmtTime(historyItem.positionMs)}") {
                                val eps = lines[lineIndex.coerceIn(0, lines.size - 1)].second
                                val idx = eps.indexOfFirst { it.second == historyItem.episodeUrl }
                                    .takeIf { it >= 0 } ?: 0
                                playEpisode(eps, idx, historyItem.positionMs, lines[lineIndex.coerceIn(0, lines.size - 1)].first)
                            }
                        }
                    }
                }
            }
        }
        if (vod.content.isNotBlank()) {
            item {
                Text(vod.content, fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f))
            }
        }
        if (resolving) item { Text("正在解析播放地址…", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }
        if (notice != null) item {
            Text("$notice", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        }
        if (error != null) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$error", color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("换线路重试") {
                        error = null
                        if (lines.isNotEmpty()) {
                            val next = (lineIndex + 1) % lines.size
                            lineIndex = next
                            playEpisode(lines[next].second, 0, 0, lines[next].first)
                        } else {
                            PlayCache.clearDetail(site.key + "|" + initial.id)
                            reloadTick++
                        }
                    }
                    Chip("重新加载详情") {
                        error = null
                        PlayCache.clearDetail(site.key + "|" + initial.id)
                        reloadTick++
                    }
                }
            }
        }
        when {
            loading && lines.isEmpty() -> item {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator()
                    Text("正在加载详情…", fontSize = 13.sp)
                }
            }
            lines.isEmpty() && error == null -> item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("这个站点没有返回可播放地址，已自动换站也没找到同名片。")
                    Chip("换线路重试") {
                        PlayCache.clearDetail(site.key + "|" + initial.id)
                        reloadTick++
                    }
                }
            }
            lines.isEmpty() -> item { }
            else -> {
                if (lines.size > 1) {
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(lines.indices.toList()) { i ->
                                Chip(lines[i].first, selected = lineIndex == i) { lineIndex = i; ScreenCache.detailLine[site.key + "|" + initial.id] = i }
                            }
                        }
                    }
                }
                item { Text("选集（${lines[lineIndex.coerceIn(0, lines.size - 1)].second.size}）", fontSize = 16.sp,
                    fontWeight = FontWeight.Bold) }
                item {
                    val eps = lines[lineIndex.coerceIn(0, lines.size - 1)].second
                    var segment by remember(lineIndex, eps.size) { mutableIntStateOf(0) }
                    val segSize = 30
                    val segCount = (eps.size + segSize - 1) / segSize
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (eps.size > 50) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(segCount) { seg ->
                                    Chip("${seg * segSize + 1}-${minOf((seg + 1) * segSize, eps.size)}",
                                        selected = segment == seg) { segment = seg }
                                }
                            }
                        }
                        val shownIdx = eps.indices.filter {
                            eps.size <= 50 || it / segSize == segment }
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(if (isTv) 130.dp else 96.dp),
                            modifier = Modifier.height(
                                ((shownIdx.size / 4 + 1) * 52).coerceAtMost(360).dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(shownIdx) { i ->
                                Chip(eps[i].first) {
                                    playEpisode(eps, i, 0, lines[lineIndex.coerceIn(0, lines.size - 1)].first)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

fun playRequest(
    site: Site, vod: Vod, episodes: List<Pair<String, String>>,
    index: Int, startMs: Long, store: Store
): PlayRequest = PlayRequest(
    title = vod.name,
    episodes = episodes,
    index = index,
    startPositionMs = startMs,
    isLive = false,
    onProgress = { epIndex, pos ->
        val ep = episodes.getOrNull(epIndex)
        if (ep != null && pos > 0) {
            store.saveHistory(
                HistoryItem(site.key, site.name, vod.id, vod.name, vod.pic,
                    ep.first, ep.second, pos, System.currentTimeMillis())
            )
        }
    }
)

@Composable
fun LiveScreen(isTv: Boolean, config: BoxConfig?, store: Store,
               onManage: () -> Unit, onPlay: (PlayRequest) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var liveEntries by remember { mutableStateOf(store.liveEntries) }
    var activeUrl by remember { mutableStateOf(store.activeLiveUrl) }
    val cacheKey = (config?.url ?: "") + "|" + store.activeLiveUrl
    val cachedLive = remember { ScreenCache.live?.takeIf { it.configUrl == cacheKey } }
    // 持久化缓存：冷启动先秒显上次频道/分组，后台刷新（旧版只靠内存缓存，
    // 冷启动/切源都要等拉取+解析完才出频道，TV 上像卡住）
    val persistedLive = remember {
        if (cachedLive != null) null else {
            val entry = store.liveEntries.firstOrNull { it.url == store.activeLiveUrl }
                ?: store.liveEntries.firstOrNull()
            entry?.let { store.loadLiveChannelCache(it.url) }
        }
    }
    var channels by remember {
        mutableStateOf(cachedLive?.channels ?: persistedLive?.channels ?: emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sourceName by remember {
        mutableStateOf(cachedLive?.sourceName ?: persistedLive?.sourceName ?: "") }
    var group by remember { mutableStateOf(cachedLive?.group ?: persistedLive?.group) }
    var programmes by remember { mutableStateOf(cachedLive?.programmes ?: emptyList()) }
    var channelKeyword by remember { mutableStateOf("") }
    var favorites by remember { mutableStateOf(store.liveFavorites) }
    var speeds by remember { mutableStateOf(store.channelSpeeds(store.activeLiveUrl)) }
    var sortBySpeed by remember { mutableStateOf(false) }
    var liveMsg by remember { mutableStateOf<String?>(null) }
    var liveBusy by remember { mutableStateOf(false) }
    var switchingTo by remember { mutableStateOf<String?>(null) }
    val autoCleanedFor = remember { mutableSetOf<String>() }
    val liveGridState = rememberLazyGridState(
        cachedLive?.scrollIndex ?: 0, cachedLive?.scrollOffset ?: 0)
    fun saveLiveCache() {
        ScreenCache.live = ScreenCache.LiveState(
            (config?.url ?: "") + "|" + store.activeLiveUrl, channels, group,
            sourceName, programmes, liveGridState.firstVisibleItemIndex,
            liveGridState.firstVisibleItemScrollOffset)
        // 同步落盘，下次冷启动秒显（后台写，不卡界面）
        val url = store.activeLiveUrl; val name = sourceName
        val g = group; val chs = channels
        if (url.isNotBlank() && chs.isNotEmpty())
            scope.launch(Dispatchers.IO) { store.saveLiveChannelCache(url, name, g, chs) }
    }
    LaunchedEffect(liveGridState) {
        snapshotFlow { liveGridState.firstVisibleItemIndex to liveGridState.firstVisibleItemScrollOffset }
            .collect { (i, o) -> ScreenCache.live = ScreenCache.live?.copy(scrollIndex = i, scrollOffset = o) }
    }

    fun loadEpg(epgUrl: String) {
        if (epgUrl.isBlank() || epgUrl.contains("{name}")) { programmes = emptyList(); return }
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
            .format(java.util.Date())
        val url = epgUrl.replace("{date}", today)
        scope.launch {
            programmes = withContext(Dispatchers.IO) {
                runCatching { EpgParser.parse(Http.get(url)) }.getOrDefault(emptyList())
            }
            saveLiveCache()
        }
    }

    fun withContextCache(entry: LiveEntry): LiveChannelCache? =
        store.loadLiveChannelCache(entry.url)

    fun loadLive(entry: LiveEntry, silent: Boolean = false) {
        val prevUrl = activeUrl; val prevName = sourceName
        val prevChannels = channels; val prevGroup = group
        val isSwitch = !silent && prevUrl.isNotBlank() && prevUrl != entry.url
        // 切源不白屏：旧频道先留着看，新源解析成功才整表换上；
        // 该源有上次缓存时先秒显缓存频道，再后台刷新。
        if (channels.isEmpty() || activeUrl != entry.url) {
            val persisted = withContextCache(entry)
            if (persisted != null) {
                channels = persisted.channels
                if (!silent) group = persisted.group
                speeds = store.channelSpeeds(entry.url)
            }
        }
        if (!silent && channels.isEmpty()) loading = true
        if (isSwitch) switchingTo = entry.name
        error = null; sourceName = entry.name; activeUrl = entry.url
        scope.launch {
            val start = System.currentTimeMillis()
            try {
                val raw = withContext(Dispatchers.IO) { LiveProbe.fetchRaw(context, entry) }
                val parsed = LiveCheck.filterRemoved(store, entry,
                    withContext(Dispatchers.Default) {
                        LiveParser.parse(raw, entry.name, entry.url)
                    })
                if (parsed.isEmpty()) {
                    store.saveLiveHealth(entry.url, -1L)
                    if (isSwitch && prevChannels.isNotEmpty()) {
                        // 切换失败不丢当前源：恢复旧频道与当前源标记
                        channels = prevChannels; group = prevGroup
                        activeUrl = prevUrl; sourceName = prevName
                        speeds = store.channelSpeeds(prevUrl)
                    }
                    if (!silent) error = "「${entry.name}」没解析到频道，已保留当前源，换一条试试"
                } else {
                    // 后台刷新与当前列表完全一致时不替换，避免整屏重组/焦点跳动
                    val unchanged = parsed == channels
                    if (!unchanged) channels = parsed
                    if (!silent && !unchanged) group = null
                    store.activeLiveUrl = entry.url
                    store.saveLiveHealth(entry.url, System.currentTimeMillis() - start)
                    if (store.liveEntries.any { it.url == entry.url }) {
                        store.liveEntries = store.liveEntries.map {
                            if (it.url == entry.url) it.copy(channels = parsed.size) else it
                        }
                        liveEntries = store.liveEntries
                    }
                    if (!entry.isLocal)
                        store.liveUrls = (listOf(entry.url) + store.liveUrls).distinct()
                    speeds = store.channelSpeeds(entry.url)
                    if (isSwitch) {
                        group = null; channelKeyword = ""
                        runCatching { liveGridState.scrollToItem(0) }
                    }
                    saveLiveCache(); loadEpg(entry.epg)
                    // 无效直播自动清理：后台检测不阻塞看直播，6 小时内不重复
                    if (store.liveAutoClean && entry.url !in autoCleanedFor &&
                        System.currentTimeMillis() - store.lastLiveCleanAt(entry.url) > 6 * 3600_000L
                    ) {
                        autoCleanedFor.add(entry.url)
                        scope.launch {
                            // 延后启动：先让用户选台起播，清理低并发后台跑、播放时让路
                            delay(20000)
                            liveBusy = true
                            val result = runCatching {
                                LiveCheck.clean(context, store, listOf(entry)) { liveMsg = it }
                            }.getOrNull()
                            liveBusy = false
                            if (result != null) {
                                liveMsg = result.message
                                val kept = result.keptBySource[entry.url]
                                if (kept != null && store.activeLiveUrl == entry.url) {
                                    channels = kept
                                    speeds = store.channelSpeeds(entry.url)
                                    saveLiveCache()
                                }
                                liveEntries = store.liveEntries
                                if (store.activeLiveUrl != entry.url &&
                                    store.liveEntries.isNotEmpty()) {
                                    val next = store.liveEntries.firstOrNull {
                                        it.url == store.activeLiveUrl
                                    } ?: store.liveEntries.first()
                                    loadLive(next)
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                store.saveLiveHealth(entry.url, -1L)
                if (isSwitch && prevChannels.isNotEmpty()) {
                    channels = prevChannels; group = prevGroup
                    activeUrl = prevUrl; sourceName = prevName
                    speeds = store.channelSpeeds(prevUrl)
                }
                if (!silent || channels.isEmpty())
                    error = "直播源「${entry.name}」加载失败：${e.message ?: ""}。已保留当前源，可再换一条"
            } finally { loading = false; if (switchingTo == entry.name) switchingTo = null }
        }
    }

    LaunchedEffect(config?.url) {
        liveEntries = store.liveEntries
        val picked = liveEntries.firstOrNull { it.url == store.activeLiveUrl }
            ?: liveEntries.firstOrNull()
            ?: config?.lives?.firstOrNull()?.let { LiveEntry(it.name, it.url, it.epg) }
            ?: store.liveUrls.firstOrNull()?.let { LiveEntry("我的直播源", it) }
        when {
            picked == null -> Unit
            // 返回/冷启动秒显缓存频道，后台静默刷新同一条源
            channels.isNotEmpty() -> loadLive(picked, silent = true)
            else -> loadLive(picked)
        }
    }

    // 记忆化过滤：切分组只算一次，不随每次重组（测速进度/焦点变化）全表重过滤重排序
    val groups = remember(channels) { channels.map { it.group }.distinct() }
    val shown = remember(channels, group, channelKeyword, favorites, sortBySpeed, speeds) {
        channels.filter { ch ->
            (group == null || ch.group == group || (group == "★ 收藏" && ch.url in favorites)) &&
            (channelKeyword.isBlank() || channelKeyword in ch.name)
        }.let { list ->
            if (sortBySpeed) list.sortedWith(
                compareBy({ (speeds[it.name] ?: Long.MAX_VALUE) < 0 },
                    { speeds[it.name] ?: Long.MAX_VALUE }))
            else list
        }
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    @Composable
    fun ChannelCard(ch: Channel, shownIndex: Int) {
        var focused by remember { mutableStateOf(false) }
        val epgText = remember(programmes, ch.name) { EpgParser.nowNext(programmes, ch.name) }
        val focusReq = remember { FocusRequester() }
        // 焦点记忆：从播放返回恢复到上次停留/观看的频道
        LaunchedEffect(Unit) {
            if (isTv && ScreenCache.liveFocusArea != "source" &&
                (ScreenCache.liveFocusUrl == ch.url ||
                    (ScreenCache.liveFocusUrl.isBlank() && store.lastLive == ch.url)))
                runCatching { focusReq.requestFocus() }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (focused) Color(0xFFF5B544) else MaterialTheme.colorScheme.surface)
                .border(if (store.lastLive == ch.url) 2.dp else 0.dp,
                    if (store.lastLive == ch.url) Color(0xFFF5B544) else Color.Transparent,
                    RoundedCornerShape(12.dp))
                .focusRequester(focusReq)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) {
                        ScreenCache.liveFocusUrl = ch.url
                        ScreenCache.liveFocusArea = "channel"
                    }
                }
                .clickable {
                    store.lastLive = ch.url; ScreenCache.liveFocusUrl = ch.url
                    saveLiveCache()
                    onPlay(PlayRequest(
                        title = sourceName.ifBlank { "直播" },
                        episodes = shown.map { it.name to it.url },
                        index = shownIndex.coerceAtLeast(0),
                        isLive = true,
                        altUrls = shown.map { it.urls }))
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (ch.logo.isNotBlank()) {
                Poster(ch.logo, Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)), ch.name.take(2))
                Spacer(Modifier.width(10.dp))
            } else {
                Box(Modifier.size(42.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF2B3A5E), Color(0xFFF5B544)))),
                    contentAlignment = Alignment.Center) {
                    Text(ch.name.take(1), fontWeight = FontWeight.Bold, color = Color.White)
                }
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ch.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (focused) Color(0xFF1A1405) else MaterialTheme.colorScheme.onSurface)
                    Text("● 直播", fontSize = 10.sp, color = Color(0xFFE5484D),
                        fontWeight = FontWeight.Bold)
                    speeds[ch.name]?.let { ms ->
                        Text(if (ms >= 0) "${ms}ms" else "不可用", fontSize = 10.sp,
                            color = if (ms >= 0) Color(0xFF1E9E4A) else Color(0xFFE5484D),
                            fontWeight = FontWeight.Bold)
                    }
                    if (ch.urls.size > 1) Text("备用线路${ch.urls.size - 1}条",
                        fontSize = 10.sp, color = Color(0xFFF5B544))
                    if (store.lastLive == ch.url) Text("上次看", fontSize = 10.sp,
                        color = Color(0xFFF5B544), fontWeight = FontWeight.Bold)
                }
                Text(epgText.ifBlank { ch.group }, fontSize = 11.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (focused) Color(0xFF1A1405)
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
            Text(if (ch.url in favorites) "★" else "☆", fontSize = 18.sp,
                color = Color(0xFFF5B544),
                modifier = Modifier.clickable {
                    favorites = if (ch.url in favorites) favorites - ch.url else favorites + ch.url
                    store.liveFavorites = favorites
                }.padding(6.dp))
            Text("▶", fontSize = 16.sp,
                color = if (focused) Color(0xFF1A1405) else MaterialTheme.colorScheme.primary)
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("电视直播", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            if (channels.isNotEmpty()) Text("${channels.size} 个频道",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            Spacer(Modifier.weight(1f))
            Chip(if (liveBusy) "检测中…" else "测速") {
                if (!liveBusy && channels.isNotEmpty()) {
                    liveBusy = true; liveMsg = "正在测速 ${channels.size} 个频道…"
                    scope.launch {
                        val result = LiveCheck.testChannels(channels) { d, t ->
                            liveMsg = "测速中 $d/$t 个频道…"
                        }
                        // 失败重试一次再判定不可用
                        val failed = channels.filter { (result[it.name] ?: -1L) < 0 }
                        val merged = if (failed.isEmpty()) result else
                            result + LiveCheck.testChannels(failed) { d, t ->
                                liveMsg = "重试未通过频道 $d/$t…"
                            }
                        speeds = merged
                        store.activeLiveUrl.takeIf { it.isNotBlank() }?.let {
                            store.saveChannelSpeeds(it, merged)
                        }
                        liveBusy = false
                        val ok = merged.values.count { it >= 0 }
                        liveMsg = "测速完成：可用 $ok 个，不可用 ${merged.size - ok} 个" +
                            "（点「按速度排序」快的在前；清理无效在直播源管理）"
                    }
                }
            }
            Chip("按速度排序", selected = sortBySpeed) { sortBySpeed = !sortBySpeed }
            Chip("直播源管理") { onManage() }
        }
        liveMsg?.let {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (liveBusy) {
                    CircularProgressIndicator(Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
        // 切源条：保存的源 + 配置自带源。TV 遥控左右移动、OK 切换，
        // 焦点白底深字放大粗边、当前源绿点+「当前」醒目标记，不回弹；
        // 手机点选同一条。返回直播页恢复到离开时停的源。
        val configOnly = config?.lives.orEmpty()
            .filter { live -> liveEntries.none { it.url == live.url } }
            .map { LiveEntry(it.name, it.url, it.epg) }
        val allSources = liveEntries + configOnly
        if (allSources.isNotEmpty()) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("直播源", fontSize = if (isTv) 16.sp else 14.sp,
                    fontWeight = FontWeight.Bold)
                if (sourceName.isNotBlank())
                    Text("当前：$sourceName", fontSize = 12.sp,
                        color = Color(0xFF1E9E4A), fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                if (isTv) Text("遥控左右选源 · OK 切换", fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
                switchingTo?.let {
                    CircularProgressIndicator(Modifier.size(14.dp))
                    Text("正在切换到「$it」…", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
            val sourceRowState = rememberLazyListState()
            LaunchedEffect(activeUrl, allSources.size) {
                val idx = allSources.indexOfFirst { it.url == activeUrl }
                if (idx > 0) runCatching { sourceRowState.scrollToItem(idx) }
            }
            LazyRow(state = sourceRowState,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(if (isTv) 10.dp else 6.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 4.dp, vertical = 4.dp)) {
                items(allSources, key = { it.url }) { entry ->
                    val isCurrent = activeUrl == entry.url
                    var srcFocused by remember(entry.url) { mutableStateOf(false) }
                    val srcScale by animateFloatAsState(
                        if (srcFocused) 1.12f else 1f, label = "srcFocus")
                    val srcFocusReq = remember(entry.url) { FocusRequester() }
                    LaunchedEffect(entry.url) {
                        if (isTv && ScreenCache.liveFocusArea == "source" &&
                            ScreenCache.liveSourceFocusUrl == entry.url)
                            runCatching { srcFocusReq.requestFocus() }
                    }
                    Box(
                        Modifier.scale(srcScale).clip(RoundedCornerShape(14.dp))
                            .background(when {
                                srcFocused -> Color.White
                                isCurrent -> Color(0xFF1E9E4A)
                                else -> MaterialTheme.colorScheme.surface
                            })
                            .border(when {
                                srcFocused -> 4.dp
                                isCurrent -> 3.dp
                                else -> 1.dp
                            }, when {
                                srcFocused -> Color(0xFFF5B544)
                                isCurrent -> Color(0xFF1E9E4A)
                                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
                            }, RoundedCornerShape(14.dp))
                            .focusRequester(srcFocusReq)
                            .onFocusChanged {
                                srcFocused = it.isFocused
                                if (it.isFocused) {
                                    ScreenCache.liveSourceFocusUrl = entry.url
                                    ScreenCache.liveFocusArea = "source"
                                }
                            }
                            .clickable { if (!isCurrent) loadLive(entry) }
                            .padding(horizontal = if (isTv) 16.dp else 12.dp,
                                vertical = if (isTv) 10.dp else 7.dp)
                    ) {
                        Text(
                            (if (isCurrent) "● 当前 · " else "") + entry.name +
                                if (entry.channels > 0) "（${entry.channels}）" else "",
                            fontSize = if (isTv) 16.sp else 13.sp, maxLines = 1,
                            fontWeight = if (srcFocused || isCurrent)
                                FontWeight.Bold else FontWeight.Normal,
                            color = when {
                                srcFocused -> Color(0xFF1A1405)
                                isCurrent -> Color.White
                                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                            })
                    }
                }
            }
        }
        if (loading && channels.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp)); Text("正在加载频道…")
            }
        }
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
        }
        if (channels.isNotEmpty()) {
            OutlinedTextField(
                value = channelKeyword, onValueChange = { channelKeyword = it },
                placeholder = { Text("搜频道", fontSize = 13.sp) },
                singleLine = true, shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp)
            )
            if (isTv || landscape) {
                Row(Modifier.weight(1f).padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LazyColumn(Modifier.width(if (isTv) 170.dp else 130.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { Chip("全部频道", selected = group == null) { group = null; saveLiveCache(); scope.launch { liveGridState.scrollToItem(0) } } }
                        item { Chip("★ 收藏", selected = group == "★ 收藏") { group = "★ 收藏"; saveLiveCache() } }
                        items(groups) { g ->
                            Chip(g, selected = group == g) { group = g; saveLiveCache(); scope.launch { liveGridState.scrollToItem(0) } }
                        }
                    }
                    LazyVerticalGrid(
                        state = liveGridState,
                        columns = GridCells.Adaptive(if (isTv) 300.dp else 260.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        itemsIndexed(shown, key = { _, it -> it.group + it.name + it.url }) { idx, ch -> ChannelCard(ch, idx) }
                    }
                }
            } else {
                LazyRow(Modifier.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { Chip("全部", selected = group == null) { group = null; saveLiveCache() } }
                    item { Chip("★ 收藏", selected = group == "★ 收藏") { group = "★ 收藏"; saveLiveCache() } }
                    items(groups) { g -> Chip(g, selected = group == g) { group = g; saveLiveCache(); scope.launch { liveGridState.scrollToItem(0) } } }
                }
                LazyVerticalGrid(
                    state = liveGridState,
                    columns = GridCells.Fixed(1),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    itemsIndexed(shown, key = { _, it -> it.group + it.name + it.url }) { idx, ch -> ChannelCard(ch, idx) }
                }
            }
            if (shown.isEmpty()) Text("没有符合的频道，换个分组或清空搜索。",
                fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
        } else if (!loading) {
            Spacer(Modifier.height(12.dp))
            Text("还没有直播源。点右上「直播源管理」添加、扫码或批量导入（清单/播放列表都行）；配置自带直播源也会自动出现在这里。",
                fontSize = 14.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
        }
    }
}

@Composable
fun MineScreen(
    isTv: Boolean, store: Store, config: BoxConfig?,
    onOpen: (Site, Vod) -> Unit, onPlayHistory: (HistoryItem) -> Unit
) {
    var favorites by remember { mutableStateOf(store.favorites()) }
    var history by remember { mutableStateOf(store.history()) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("我的收藏（${favorites.size}）", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        if (favorites.isEmpty()) {
            item { Text("还没有收藏。详情页点「收藏」就会出现在这里。", fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)) }
        } else {
            item {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(posterMinDp(isTv)),
                    modifier = Modifier.height(320.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(favorites, key = { it.siteKey + it.vodId }) { item ->
                        Column {
                            VodCard(
                                Vod(item.vodId, item.vodName, item.pic), isTv
                            ) {
                                val site = config?.sites?.firstOrNull { it.key == item.siteKey }
                                if (site != null) onOpen(site, Vod(item.vodId, item.vodName, item.pic))
                            }
                            TextButton(onClick = {
                                store.removeFavorite(item.siteKey, item.vodId)
                                favorites = store.favorites()
                            }) { Text("移除", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("播放历史（${history.size}）", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                if (history.isNotEmpty()) Chip("清空历史") { confirmClearHistory = true }
            }
        }
        if (history.isEmpty()) {
            item { Text("还没有播放记录。", fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)) }
        } else {
            items(history, key = { it.siteKey + it.vodId }) { item ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { onPlayHistory(item) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Poster(item.pic, Modifier.width(54.dp).aspectRatio(0.72f)
                        .clip(RoundedCornerShape(6.dp)), item.vodName) { onPlayHistory(item) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.vodName, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${item.siteName} · ${item.episodeName} · 看到 ${fmtTime(item.positionMs)}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                    Text("▶ 继续", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                }
            }
        }
    }
    if (confirmClearHistory) ConfirmDialog("清空播放历史？", "确定清空全部播放历史吗？收藏不受影响。",
        confirm = "清空",
        onConfirm = { store.clearHistory(); history = emptyList(); confirmClearHistory = false },
        onDismiss = { confirmClearHistory = false })
}

@Composable
fun SettingsScreen(
    isTv: Boolean, store: Store, dark: Boolean, onTheme: (Boolean) -> Unit,
    bigText: Boolean, onBigText: (Boolean) -> Unit,
    onDisplayMode: (String) -> Unit = {},
    onImport: () -> Unit, onLoadConfig: (String) -> Unit,
    onClearConfig: () -> Unit, onPushReceive: () -> Unit,
    onLiveManage: () -> Unit, config: BoxConfig?
) {
    val appContext = LocalContext.current
    var entries by remember { mutableStateOf(store.sourceEntries) }
    // 已删站点只保留成功过可恢复的，不成功的自动清理不占屏
    var hidden by remember {
        store.pruneHiddenSites { h -> h.wasOk ||
            (store.siteHealth(h.configUrl)[h.siteKey] ?: -1L) >= 0 }
        mutableStateOf(store.hiddenSites())
    }
    var showEntries by remember { mutableStateOf(true) }
    var showSiteGrid by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var pendingSource by remember { mutableStateOf<SourceEntry?>(null) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var historyCount by remember { mutableIntStateOf(store.history().size) }
    var favoriteCount by remember { mutableIntStateOf(store.favorites().size) }
    var siteHealth by remember(config?.url) {
        mutableStateOf(config?.let { store.siteHealth(it.url) } ?: emptyMap())
    }
    var pendingSite by remember { mutableStateOf<Site?>(null) }
    var checkingSites by remember { mutableStateOf(false) }
    var sourceHealth by remember { mutableStateOf(store.sourceHealth()) }
    var checkingSources by remember { mutableStateOf(false) }
    var selectedSources by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchSources by remember { mutableStateOf(false) }
    var selectedSites by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchSites by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val settingsContext = LocalContext.current
    var speed by remember { mutableStateOf(store.defaultSpeed) }
    var buffer by remember { mutableIntStateOf(store.bufferSeconds) }
    var softDecode by remember { mutableStateOf(store.softDecode) }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("设置", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("配置管理", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (config != null) "当前：${config.name} · ${config.sites.size} 个站点"
                    else "未导入配置",
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onImport) { Text("导入/切换配置") }
                    Button(onClick = onPushReceive) {
                        Text(if (isTv) "显示推送二维码" else "本机接收推送")
                    }
                }
                Text("配置全在这里配：导入、多仓切换、源删除、站点管理、推送二维码。成功才保存，失败不保存、不覆盖上次成功的。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("直播源管理", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text("已保存 ${store.liveEntries.size} 条直播源：多源切换、可用绿标、手动改名改地址、" +
                    "扫码/批量粘贴/文件导入整份清单，导入先检测可用才保留。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                Spacer(Modifier.height(10.dp))
                Button(onClick = onLiveManage) { Text("管理直播源") }
            }
        }
        notice?.let { item { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) } }
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已保存配置（${entries.size} 条）",
                        Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Chip(if (showEntries) "收起 ▴" else "展开 ▾") { showEntries = !showEntries }
                }
                Text("自动提示可用性：可用保留，不可用不导入。当前源不可用会自动切换到可用源。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 8.dp)) {
                    Chip(if (checkingSources) "检测中…" else "重新检测可用性") {
                        if (!checkingSources && entries.isNotEmpty()) {
                            checkingSources = true
                            scope.launch {
                                val results = coroutineScope {
                                    entries.map { entry -> async(Dispatchers.IO) {
                                        val start = System.currentTimeMillis()
                                        val ok = runCatching {
                                            val raw = if (entry.url.startsWith("local:"))
                                                ConfigSeed.readLocal(settingsContext, entry.url)
                                            else Http.get(entry.url, 8000)
                                            runCatching { ConfigParser.parse(entry.url, raw) }
                                                .recoverCatching {
                                                    if (it is MultiWarehouseException) null
                                                    else throw it
                                                }.getOrThrow()
                                        }.isSuccess
                                        entry to if (ok)
                                            System.currentTimeMillis() - start else -1L
                                    } }.awaitAll()
                                }
                                results.forEach { (e, ms) -> store.saveSourceHealth(e.url, ms) }
                                sourceHealth = store.sourceHealth()
                                checkingSources = false
                                val okCount = results.count { it.second >= 0 }
                                val activeBad = results.any {
                                    it.first.url == store.activeConfigUrl && it.second < 0 }
                                val firstOk = results.firstOrNull { it.second >= 0 }?.first
                                notice = "检测完成：可用 $okCount 条，不可用 ${results.size - okCount} 条" +
                                    if (activeBad && firstOk != null)
                                        "。当前源不可用，正在自动切换到「${firstOk.name}」" else ""
                                if (activeBad && firstOk != null) onLoadConfig(firstOk.url)
                            }
                        }
                    }
                    Chip("全选不可用") {
                        selectedSources = entries
                            .filter { (sourceHealth[it.url] ?: -1L) < 0 }
                            .map { it.url }.toSet()
                        notice = "已勾选不可用/未检测源，可用源默认不勾，防误删"
                    }
                    Chip("反选") {
                        selectedSources = entries.map { it.url }.toSet() - selectedSources
                    }
                    Chip("批量删除（${selectedSources.size}）") {
                        if (selectedSources.isNotEmpty()) confirmBatchSources = true
                    }
                }
            }
        }
        if (!showEntries) {
            // 折叠时不占屏
        } else if (entries.isEmpty()) {
            item { Text("还没有源配置。导入多仓或整份源清单后会出现在这里。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)) }
        } else {
            items(entries, key = { it.url }) { entry ->
                val ms = sourceHealth[entry.url]
                SourceRow(entry.name, entry.url, entry.multi,
                    active = store.activeConfigUrl == entry.url,
                    status = when { ms == null -> "未检测"; ms < 0 -> "不可用"; else -> "可用" },
                    checked = if (selectedSources.isEmpty()) null
                        else entry.url in selectedSources,
                    onClick = {
                        if (selectedSources.isNotEmpty())
                            selectedSources = if (entry.url in selectedSources)
                                selectedSources - entry.url else selectedSources + entry.url
                        else onLoadConfig(entry.url)
                    },
                    onToggleCheck = {
                        selectedSources = if (entry.url in selectedSources)
                            selectedSources - entry.url else selectedSources + entry.url
                    },
                    onDelete = { pendingSource = entry })
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("站点管理（${config?.sites?.size ?: 0} 个 · 成功在前）",
                    Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Chip(if (checkingSites) "检测中…" else "健康检测") {
                    if (!checkingSites && config != null) {
                        checkingSites = true
                        scope.launch {
                            val sites = config.sites.filter {
                                it.key !in store.hiddenSiteKeys(config.url)
                            }.take(40)
                            val results = coroutineScope {
                                sites.map { site -> async(Dispatchers.IO) {
                                    val start = System.currentTimeMillis()
                                    val ok = runCatching {
                                        CmsApi.home(site, config.spider)
                                    }.isSuccess
                                    site.key to if (ok)
                                        System.currentTimeMillis() - start else -1L
                                } }.awaitAll()
                            }
                            results.forEach { (k, ms) -> store.saveSiteHealth(config.url, k, ms) }
                            siteHealth = store.siteHealth(config.url)
                            checkingSites = false
                            notice = "检测完成：可用 ${results.count { it.second >= 0 }} 个，不可用 ${results.count { it.second < 0 }} 个"
                        }
                    }
                }
            }
        }
        if (config == null) {
            item { Text("先导入配置，这里会出现站点，可删除、重试、看成功失败。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)) }
        } else {
            val visible = config.sites.filter { it.key !in store.hiddenSiteKeys(config.url) }
                .sortedBy { val ms = siteHealth[it.key]
                    when { ms == null -> Long.MAX_VALUE / 2; ms < 0 -> Long.MAX_VALUE; else -> ms } }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("全选不可用站点") {
                        selectedSites = visible
                            .filter { (siteHealth[it.key] ?: -1L) < 0 }
                            .map { it.key }.toSet()
                        notice = "已勾选不可用/未检测站点，可用站点默认不勾，防误删"
                    }
                    Chip("反选") {
                        selectedSites = visible.map { it.key }.toSet() - selectedSites
                    }
                    Chip("批量删除站点（${selectedSites.size}）") {
                        if (selectedSites.isNotEmpty()) confirmBatchSites = true
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("站点列表", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Chip(if (showSiteGrid) "收起 ▴" else "展开 ▾") { showSiteGrid = !showSiteGrid }
                }
            }
            if (showSiteGrid) item {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (isTv) 220.dp else 150.dp),
                    modifier = Modifier.height(if (isTv) 360.dp else 300.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visible, key = { it.key }) { site ->
                        val ms = siteHealth[site.key]
                        val status = when {
                            ms == null -> "未检测"
                            ms < 0 -> "不可用"
                            else -> "可用"
                        }
                        Column(Modifier.clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surface).padding(10.dp)) {
                            Text(site.name, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusBadge(status)
                                Text(SiteEngine.kindLabel(site), fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                            }
                            Row {
                                TextButton(onClick = {
                                    selectedSites = if (site.key in selectedSites)
                                        selectedSites - site.key else selectedSites + site.key
                                }) { Text(if (site.key in selectedSites) "☑ 已勾选" else "☐ 勾选",
                                    fontSize = 12.sp) }
                                TextButton(onClick = {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching { CmsApi.home(site, config.spider, enrich = false) }.isSuccess
                                        }
                                        store.saveSiteHealth(config.url, site.key,
                                            if (ok) 1L else -1L)
                                        siteHealth = store.siteHealth(config.url)
                                        notice = if (ok) "「${site.name}」重试成功"
                                            else "「${site.name}」还是失败，可删除或换源"
                                    }
                                }) { Text("重试", fontSize = 12.sp) }
                                TextButton(onClick = { pendingSite = site }) {
                                    Text("删除", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已删站点（${hidden.size} 个 · 只留成功过的）",
                        Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (hidden.isNotEmpty())
                        Chip(if (showHidden) "收起 ▴" else "展开 ▾") { showHidden = !showHidden }
                }
                Spacer(Modifier.height(6.dp))
                if (hidden.isEmpty()) {
                    Text("没有可恢复的已删站点。不成功的已删站点已自动清理，不占屏。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                } else if (showHidden) {
                    hidden.forEach { h ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(h.siteName, Modifier.weight(1f), fontSize = 14.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = {
                                store.restoreSite(h.configUrl, h.siteKey)
                                hidden = store.hiddenSites()
                                notice = "已恢复站点「${h.siteName}」，回首页就能看到"
                            }) { Text("恢复") }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = {
                        store.restoreAllSites(); hidden = emptyList()
                        notice = "已恢复全部成功站点"
                    }) { Text("全部恢复") }
                }
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("数据删除", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip("清空历史（$historyCount）") { confirmAction = "history" }
                    Chip("清空收藏（$favoriteCount）") { confirmAction = "favorites" }
                }
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("播放器", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Text("默认倍速", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                        Chip("${s}x", selected = speed == s) {
                            speed = s; store.defaultSpeed = s
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("缓冲时长（秒，越大越抗卡、起播越慢）", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    listOf(15, 30, 60, 120).forEach { b ->
                        Chip("${b}秒", selected = buffer == b) {
                            buffer = b; store.bufferSeconds = b
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("硬件加速（硬解）：默认开，流畅省电；老盒子花屏/黑屏切软解兜底。硬解失败会自动降软解重试。", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    Chip("硬件加速", selected = !softDecode) {
                        softDecode = false; store.softDecode = false
                    }
                    Chip("软解兜底", selected = softDecode) {
                        softDecode = true; store.softDecode = true
                    }
                }
                Spacer(Modifier.height(8.dp))
                var autoNext by remember { mutableStateOf(store.autoNext) }
                Text("自动连播下一集（电视剧/短剧播完自动下一集，片尾倒计时可取消）", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    Chip("自动连播开", selected = autoNext) { autoNext = true; store.autoNext = true }
                    Chip("自动连播关", selected = !autoNext) { autoNext = false; store.autoNext = false }
                }
                Spacer(Modifier.height(8.dp))
                var adultFilter by remember { mutableStateOf(store.adultFilterEnabled) }
                Text("成人内容过滤（默认开：导入配置/直播时自动剔除成人站点、直播源与频道）", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    Chip("成人过滤开", selected = adultFilter) {
                        adultFilter = true; store.adultFilterEnabled = true
                    }
                    Chip("成人过滤关", selected = !adultFilter) {
                        adultFilter = false; store.adultFilterEnabled = false
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("屏幕自适应：画面按屏幕尺寸/比例自动适配，刘海挖孔安全区避让，海报墙列数随屏宽变化。投屏在播放页点「投屏」。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                Text("解码：Media3/ExoPlayer，HLS 自适应码率。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("直播清理与 TV 智能", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                var autoClean by remember { mutableStateOf(store.liveAutoClean) }
                var cleanBusy by remember { mutableStateOf(false) }
                var cleanMsg by remember { mutableStateOf(store.lastCleanMsg) }
                Text("无效直播自动删除：在本机当前网络检测频道，不成功重试一次后直接删除、" +
                    "只留可用；整源无可用频道自动删源并切换。检测在后台进行，不阻塞看直播。",
                    fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("自动清理开", selected = autoClean) {
                        autoClean = true; store.liveAutoClean = true
                    }
                    Chip("自动清理关", selected = !autoClean) {
                        autoClean = false; store.liveAutoClean = false
                    }
                    Chip(if (cleanBusy) "清理中…" else "一键清理无效直播") {
                        if (!cleanBusy && store.liveEntries.isNotEmpty()) {
                            cleanBusy = true
                            scope.launch {
                                val result = runCatching {
                                    LiveCheck.clean(settingsContext, store,
                                        store.liveEntries) { cleanMsg = it }
                                }.getOrElse {
                                    cleanMsg = "清理失败：${it.message ?: "网络问题"}，未删除"
                                    null
                                }
                                if (result != null) {
                                    cleanMsg = result.message
                                    ScreenCache.live = null
                                }
                                cleanBusy = false
                            }
                        } else if (store.liveEntries.isEmpty()) {
                            cleanMsg = "还没有保存的直播源，先在直播源管理里添加"
                        }
                    }
                }
                if (cleanMsg.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(cleanMsg, fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(14.dp))
                var boot by remember { mutableStateOf(store.bootAutoStart) }
                Text("开机自启（电视开机自动打开影视盒子）", fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("开机自启开", selected = boot) {
                        boot = true; store.bootAutoStart = true
                    }
                    Chip("开机自启关", selected = !boot) {
                        boot = false; store.bootAutoStart = false
                    }
                }
                Spacer(Modifier.height(14.dp))
                var startLive by remember { mutableStateOf(store.startScreen == "live") }
                Text("打开应用默认进入", fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("默认首页", selected = !startLive) {
                        startLive = false; store.startScreen = "home"
                    }
                    Chip("默认直播", selected = startLive) {
                        startLive = true; store.startScreen = "live"
                    }
                }
                Spacer(Modifier.height(14.dp))
                var dispMode by remember { mutableStateOf(store.displayMode) }
                Text("显示模式（自动识别电视大屏布局）", fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("自动识别", selected = dispMode == "auto") {
                        dispMode = "auto"; onDisplayMode("auto")
                    }
                    Chip("电视大屏", selected = dispMode == "tv") {
                        dispMode = "tv"; onDisplayMode("tv")
                    }
                    Chip("手机模式", selected = dispMode == "phone") {
                        dispMode = "phone"; onDisplayMode("phone")
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("遥控器：方向键移动、确定打开、返回逐级后退（播放→列表→首页→退出确认），" +
                    "直播上下换台、左右快进退、数字键选台、菜单键控制条；返回页面恢复上次焦点位置。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("外观", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("深色（影院）", selected = dark) { onTheme(true) }
                    Chip("浅色", selected = !dark) { onTheme(false) }
                }
                Spacer(Modifier.height(12.dp))
                Text("长辈大字模式（大字体大按钮，方便长辈）", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    Chip("大字开", selected = bigText) { onBigText(true) }
                    Chip("大字关", selected = !bigText) { onBigText(false) }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (isTv) "当前为 TV 模式：侧边导航 + 遥控器焦点框，方向键移动、确定键打开、返回键后退。"
                    else "当前为手机模式：竖屏底部导航、横屏侧边导航，播放自动横屏。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("应用更新", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text("当前版本 v${AppUpdate.currentVersion(appContext)}。新版在 GitHub Releases 发布，点检查更新有新版会弹窗下载安装。",
                    fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                var checkingUpdate by remember { mutableStateOf(false) }
                var updateMsg by remember { mutableStateOf<String?>(null) }
                var foundUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
                var autoUpd by remember { mutableStateOf(store.autoUpdate) }
                val updScope = rememberCoroutineScope()
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(if (checkingUpdate) "检查中…" else "检查更新") {
                        if (!checkingUpdate) {
                            checkingUpdate = true; updateMsg = null
                            updScope.launch {
                                try {
                                    val info = withContext(Dispatchers.IO) { AppUpdate.check(appContext) }
                                    store.lastUpdateCheckAt = System.currentTimeMillis()
                                    if (info == null) {
                                        updateMsg = "已是最新版 v${AppUpdate.currentVersion(appContext)}"
                                        store.lastUpdateCheckMsg = updateMsg!!
                                    } else {
                                        store.lastUpdateCheckMsg = "发现新版 v${info.version}"
                                        foundUpdate = info
                                    }
                                } catch (e: Exception) {
                                    store.lastUpdateCheckAt = System.currentTimeMillis()
                                    updateMsg = "检查更新失败：${e.message ?: "网络问题"}，稍后再试，不影响使用。"
                                    store.lastUpdateCheckMsg = updateMsg!!
                                } finally { checkingUpdate = false }
                            }
                        }
                    }
                    Chip("启动自动检查", selected = autoUpd) {
                        autoUpd = !autoUpd; store.autoUpdate = autoUpd
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("私人版更新：电视打开下面页面显示二维码，手机扫码选私人安装包推送过来安装；" +
                    "应用内检查到的公开更新覆盖安装同样保留已保存的源和配置。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                Spacer(Modifier.height(6.dp))
                Chip("手机推送安装包到本机") { onPushReceive() }
                updateMsg?.let {
                    Spacer(Modifier.height(8.dp)); Text(it, fontSize = 13.sp)
                }
                if (updateMsg == null && store.lastUpdateCheckAt > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text("上次检查：" + java.text.SimpleDateFormat("MM-dd HH:mm",
                        java.util.Locale.CHINA).format(java.util.Date(store.lastUpdateCheckAt)) +
                        " · " + store.lastUpdateCheckMsg, fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                }
                foundUpdate?.let { info -> UpdateDialog(info, autoDownload = true, isTv = isTv) { foundUpdate = null } }
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("规划中（未实现，不冒充）", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(8.dp))
                listOf(
                    "弹幕开关与弹幕源",
                    "网盘播放（阿里/夸克等）与解析接口",
                ).forEach {
                    Text("· $it —— 规划中", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                }
            }
        }
        item {
            Column(Modifier.clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
                Text("安全说明", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text("导入配置后，配置里的 JS/爬虫站点会运行第三方代码，这是这类配置的工作方式。" +
                    "只导入你信任的源；影视盒子不预置任何片源，配置只保存在本机。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
            }
        }
        item {
            Text("影视盒子 v" + AppUpdate.currentVersion(LocalContext.current) + " · 安卓+TV 单 APK · 空壳播放器，不预置片源，用户自行导入配置。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f))
        }
    }
    pendingSource?.let { entry ->
        ConfirmDialog("删除源配置？",
            "确定删除「${entry.name}」吗？" +
                if (store.activeConfigUrl == entry.url)
                    "这是当前使用的源，删后会自动切换到剩余第一条，没有剩余就回到未导入状态。" else "",
            onConfirm = {
                val remaining = entries.filterNot { it.url == entry.url }
                entries = remaining; store.sourceEntries = remaining
                store.configUrls = store.configUrls.filterNot { it == entry.url }
                val wasActive = store.activeConfigUrl == entry.url
                pendingSource = null
                if (wasActive) {
                    if (remaining.isNotEmpty()) {
                        notice = "已删除「${entry.name}」，正在切换到「${remaining.first().name}」"
                        onLoadConfig(remaining.first().url)
                    } else { store.activeConfigUrl = ""; onClearConfig() }
                } else notice = "已删除源配置「${entry.name}」"
            }, onDismiss = { pendingSource = null })
    }
    pendingSite?.let { site ->
        ConfirmDialog("删除站点？",
            "确定删除站点「${site.name}」吗？删后首页不出现，下面可恢复。",
            onConfirm = {
                config?.let { store.hideSite(it.url, site.key, site.name,
                    wasOk = (siteHealth[site.key] ?: -1L) >= 0) }
                hidden = store.hiddenSites().filter { it.wasOk }; pendingSite = null
                notice = "已删除站点「${site.name}」"
            }, onDismiss = { pendingSite = null })
    }
    if (confirmBatchSources) {
        val targets = entries.filter { it.url in selectedSources }
        val usableTargets = targets.filter { (sourceHealth[it.url] ?: -1L) >= 0 }
        ConfirmDialog(
            if (usableTargets.isNotEmpty()) "⚠ 含可用源，防误删确认" else "批量删除源配置？",
            (if (usableTargets.isNotEmpty())
                "里面有 ${usableTargets.size} 条可用源（绿色标记）：\n" +
                    usableTargets.joinToString("、") { "✓ " + it.name } +
                    "\n删了就不能用了，确定还要删吗？\n" else "") +
                "确定删除 ${targets.size} 条源配置吗？\n" +
                targets.take(5).joinToString("、") { it.name } +
                if (targets.size > 5) " 等 ${targets.size} 条" else "",
            confirm = if (usableTargets.isNotEmpty()) "仍要删除可用源" else "批量删除",
            onConfirm = {
                val remaining = entries.filterNot { it.url in selectedSources }
                val wasActive = store.activeConfigUrl in selectedSources
                entries = remaining; store.sourceEntries = remaining
                store.configUrls = store.configUrls.filterNot { it in selectedSources }
                store.removeSourceHealth(selectedSources)
                sourceHealth = store.sourceHealth()
                selectedSources = emptySet(); confirmBatchSources = false
                if (wasActive) {
                    if (remaining.isNotEmpty()) {
                        notice = "已批量删除，正在切换到「${remaining.first().name}」"
                        onLoadConfig(remaining.first().url)
                    } else { store.activeConfigUrl = ""; onClearConfig() }
                } else notice = "已批量删除 ${targets.size} 条源配置"
            }, onDismiss = { confirmBatchSources = false })
    }
    if (confirmBatchSites && config != null) {
        val targets = config.sites.filter { it.key in selectedSites }
        val usableTargets = targets.filter { (siteHealth[it.key] ?: -1L) >= 0 }
        ConfirmDialog(
            if (usableTargets.isNotEmpty()) "⚠ 含可用站点，防误删确认" else "批量删除站点？",
            (if (usableTargets.isNotEmpty())
                "里面有 ${usableTargets.size} 个可用站点（绿色标记）：\n" +
                    usableTargets.joinToString("、") { "✓ " + it.name } +
                    "\n确定还要删吗？\n" else "") +
                "确定删除 ${targets.size} 个站点吗？删后首页不出现，下面可恢复。\n" +
                targets.take(5).joinToString("、") { it.name } +
                if (targets.size > 5) " 等 ${targets.size} 个" else "",
            confirm = if (usableTargets.isNotEmpty()) "仍要删除可用站点" else "批量删除",
            onConfirm = {
                store.hideSites(config.url, targets.map { Triple(it.key, it.name, (siteHealth[it.key] ?: -1L) >= 0) })
                hidden = store.hiddenSites().filter { it.wasOk }
                selectedSites = emptySet(); confirmBatchSites = false
                notice = "已批量删除 ${targets.size} 个站点"
            }, onDismiss = { confirmBatchSites = false })
    }
    confirmAction?.let { action ->
        ConfirmDialog(
            if (action == "history") "清空播放历史？" else "清空收藏？",
            if (action == "history") "确定清空全部播放历史吗？" else "确定清空全部收藏吗？",
            confirm = "清空",
            onConfirm = {
                if (action == "history") { store.clearHistory(); historyCount = 0; notice = "播放历史已清空" }
                else { store.clearFavorites(); favoriteCount = 0; notice = "收藏已清空" }
                confirmAction = null
            }, onDismiss = { confirmAction = null })
    }
}

@Composable
fun ImportScreen(
    isTv: Boolean, store: Store, warehouses: List<Pair<String, String>>,
    onImport: (String, List<SourceEntry>) -> Unit, onScan: () -> Unit,
    onPushReceive: () -> Unit, onBack: () -> Unit
) {
    var url by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(store.sourceEntries) }
    var notice by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<SourceEntry?>(null) }
    val context = LocalContext.current
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            }.getOrNull().orEmpty()
            val parsed = SourceListParser.parse(text)
            if (parsed.isNotEmpty()) {
                notice = "收到 ${parsed.size} 条源，正在导入第一条「${parsed.first().name}」，成功后才保存整份清单"
                onImport(parsed.first().url, parsed)
            } else notice = "文件里没找到源地址，确认是名称+地址的清单"
        }
    }
    fun importPasted() {
        val text = url.trim()
        if (text.isBlank()) return
        val parsed = SourceListParser.parse(text)
        val single = text.lines().count { it.isNotBlank() } == 1 &&
            text.startsWith("http") && !text.contains(" ")
        if (single) { onImport(text, emptyList()); return }
        if (parsed.isEmpty()) { notice = "没识别到源地址，粘贴单条配置地址或整份源清单"; return }
        notice = "收到 ${parsed.size} 条源，正在导入第一条「${parsed.first().name}」，成功后才保存整份清单"
        onImport(parsed.first().url, parsed)
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 返回") }
                Text("导入配置", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        item {
            Text(
                "粘贴单条配置地址直接导入；也可以整份粘贴源清单（名称+地址，一行一条），" +
                    "批量存成源列表，多仓排最前，自由切换、记住上次用的。源只保存在本机。",
                fontSize = 14.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
            )
        }
        item {
            OutlinedTextField(
                value = url, onValueChange = { url = it },
                placeholder = { Text("配置地址，或整份源清单") },
                modifier = Modifier.fillMaxWidth(), minLines = 3
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { importPasted() }) { Text("导入") }
                if (!isTv) Button(onClick = onScan) { Text("扫码导入") }
                Button(onClick = { fileLauncher.launch(arrayOf("text/*", "*/*")) }) {
                    Text("选清单文件")
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
                Text("手机推送配置 / 安装包", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (isTv) "点下面按钮，电视显示二维码，手机扫码就能把配置或安装包（含私人版更新）推过来，不用遥控器打字、不用 U 盘。"
                    else "电视上点「手机推送配置 / 安装包」显示二维码，用这里的扫码导入扫一下，就能把源列表一键推到电视，或选安装包推送更新；也可以用手机浏览器扫码粘贴/选包推送。",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = onPushReceive) {
                    Text(if (isTv) "显示推送二维码" else "本机接收推送")
                }
            }
        }
        notice?.let { item { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) } }
        if (warehouses.isNotEmpty()) {
            item { Text("这是多仓配置，选一个仓库导入：", fontWeight = FontWeight.Bold) }
            items(warehouses) { (name, u) ->
                SourceRow(name, u, multi = true, active = store.activeConfigUrl == u,
                    onClick = { onImport(u, warehouses.map { (n, w) -> SourceEntry(n, w, true) }) }, onDelete = null)
            }
        }
        if (entries.isNotEmpty()) {
            item {
                Text("我的源列表（${entries.size} 条 · 多仓优先 · 点选自由切换）",
                    fontWeight = FontWeight.Bold)
            }
            items(entries, key = { it.url }) { entry ->
                SourceRow(entry.name, entry.url, entry.multi,
                    active = store.activeConfigUrl == entry.url,
                    onClick = { onImport(entry.url, emptyList()) },
                    onDelete = { pendingDelete = entry })
            }
        }
        if (store.configUrls.isNotEmpty()) {
            item { Text("历史配置", fontWeight = FontWeight.Bold) }
            items(store.configUrls) { saved ->
                TextButton(onClick = { onImport(saved, emptyList()) }) {
                    Text(saved, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    pendingDelete?.let { entry ->
        ConfirmDialog("删除源配置？", "确定删除「${entry.name}」吗？",
            onConfirm = {
                entries = entries.filterNot { it.url == entry.url }
                store.sourceEntries = entries; pendingDelete = null
            }, onDismiss = { pendingDelete = null })
    }
}

@Composable
fun StatusBadge(status: String?, active: Boolean = false) {
    val (label, bg, fg) = when {
        active -> Triple("● 当前使用", Color(0xFFF5B544), Color(0xFF1A1405))
        status?.startsWith("可用") == true -> Triple("✓ $status", Color(0xFF1E9E4A), Color.White)
        status == "不可用" -> Triple("✕ 不可用", Color(0xFF555B68), Color.White)
        else -> Triple("未检测", Color(0xFF3A3F4A), Color(0xFFCCCCCC))
    }
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(bg)
        .padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
fun SourceRow(
    name: String, url: String, multi: Boolean, active: Boolean,
    onClick: () -> Unit, onDelete: (() -> Unit)?,
    status: String? = null, checked: Boolean? = null,
    onToggleCheck: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (focused) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surface)
            .border(when { active -> 2.dp; status == "可用" -> 1.dp; else -> 0.dp },
                when {
                    active -> MaterialTheme.colorScheme.primary
                    status == "可用" -> Color(0xFF1E9E4A)
                    else -> Color.Transparent
                },
                RoundedCornerShape(10.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }.padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onToggleCheck != null) {
            TextButton(onClick = onToggleCheck) {
                Text(if (checked == true) "☑" else "☐", fontSize = 18.sp,
                    color = if (focused) Color(0xFF1A1405)
                        else MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    (if (multi) "多仓 · " else "单源 · ") + name,
                    fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (focused) Color(0xFF1A1405) else MaterialTheme.colorScheme.onSurface
                )
                if (active) StatusBadge(status, active = true)
                if (status != null) StatusBadge(status)
            }
            Text(runCatching { java.net.URL(url).host }.getOrDefault(url),
                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (focused) Color(0xFF1A1405)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f))
        }
        if (onDelete != null) {
            TextButton(onClick = onDelete) {
                Text("删除", fontSize = 12.sp,
                    color = if (focused) Color(0xFF1A1405)
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
        }
    }
}

@Composable
fun ScanQrScreen(onResult: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Text("扫码导入配置", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text("把配置地址的二维码放进画面，识别后自动导入。", fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
        Spacer(Modifier.height(12.dp))
        if (!hasPermission) {
            Text("需要相机权限才能扫码。也可以返回粘贴地址导入。")
            Spacer(Modifier.height(10.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("授权相机") }
        } else {
            var done by remember { mutableStateOf(false) }
            AndroidView(
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener({
                        val provider = providerFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val scanner = BarcodeScanning.getClient()
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                        analysis.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                            val mediaImage = proxy.image
                            if (mediaImage != null && !done) {
                                val image = InputImage.fromMediaImage(
                                    mediaImage, proxy.imageInfo.rotationDegrees
                                )
                                scanner.process(image)
                                    .addOnSuccessListener { barcodes ->
                                        val value = barcodes.firstOrNull {
                                            it.format == Barcode.FORMAT_QR_CODE
                                        }?.rawValue?.trim()
                                        if (!value.isNullOrBlank() && !done) {
                                            done = true
                                            onResult(value)
                                        }
                                    }
                                    .addOnCompleteListener { proxy.close() }
                            } else {
                                proxy.close()
                            }
                        }
                        runCatching {
                            provider.unbindAll()
                            provider.bindToLifecycle(
                                lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA,
                                preview, analysis
                            )
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                },
                modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(14.dp))
            )
        }
    }
}

@Composable
fun PushReceiveScreen(onPush: (String) -> String, onBack: () -> Unit) {
    val context = LocalContext.current
    var address by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("等待手机推送…（30 分钟后自动关闭）") }
    var pendingText by remember { mutableStateOf<String?>(null) }
    var apkReceived by remember { mutableStateOf(0L) }
    var apkTotal by remember { mutableStateOf(0L) }
    var pendingApk by remember { mutableStateOf<java.io.File?>(null) }
    var pendingApkLabel by remember { mutableStateOf("") }
    var candidates by remember { mutableStateOf<List<String>>(emptyList()) }
    val installFocus = remember { FocusRequester() }
    fun startServer(): String = PushServer.start(
                onPush = { text ->
                    pendingText = text
                    status = "已收到手机推送，请在电视上确认导入"
                    "已发送到电视，请在电视上点「确认导入」"
                },
                apkDir = java.io.File(context.cacheDir, "pushed-update"),
                onApk = { file, name ->
                    val reject = AppUpdate.inspectPushedApk(context, file)
                    if (reject != null) {
                        file.delete()
                        pendingApk = null
                        status = "收到安装包但校验未通过：$reject"
                        "电视校验未通过：$reject"
                    } else {
                        val ver = AppUpdate.pushedApkVersion(context, file)
                        pendingApk = file
                        pendingApkLabel = "$name · v$ver · ${file.length() / 1024 / 1024} MB"
                        status = "安装包已接收并校验通过，请在电视上确认安装（覆盖升级保留已保存的源和配置）"
                        "已送达电视并校验通过，请在电视上点「确认安装」"
                    }
                },
                onApkProgress = { received, total ->
                    apkReceived = received; apkTotal = total
                    if (received < total)
                        status = "正在接收手机推送的安装包…"
                },
                preferredIp = PushServer.wifiIp(context)
            )
    DisposableEffect(Unit) {
        // 保活：前台服务 + 唤醒/Wi-Fi 锁 + 屏幕常亮，防系统杀服务导致扫码打不开
        startPushKeepAlive(context)
        val activity = context as? android.app.Activity
        activity?.window?.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        address = runCatching { startServer() }
            .getOrElse { "启动失败：${it.message ?: it.javaClass.simpleName}" }
        candidates = PushServer.addressCandidates
        if (address.contains("127.0.0.1"))
            status = "电视没连上局域网（没拿到局域网地址），请先把电视连上家里 Wi-Fi 或网线，再打开本页。"
        onDispose {
            PushServer.stop()
            stopPushKeepAlive(context)
            activity?.window?.clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    // 看门狗：服务意外停止自动重启并刷新二维码地址
    LaunchedEffect(Unit) {
        while (true) {
            delay(5000)
            if (address.startsWith("http") && !PushServer.isRunning) {
                address = runCatching { startServer() }.getOrDefault(address)
                candidates = PushServer.addressCandidates
                status = "推送服务已自动恢复，请重新扫码（地址可能已变化）"
            }
        }
    }
    LaunchedEffect(pendingApk) {
        if (pendingApk != null) {
            delay(300)
            runCatching { installFocus.requestFocus() }
        }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 返回") }
                Text("手机推送配置 / 安装包", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        item {
            Text("手机和电视连同一个 Wi-Fi。用手机影视盒子「扫码导入」扫下面的码，" +
                "可一键推送配置，或选安装包（含私人版）推送更新到电视安装；" +
                "也可以用手机浏览器扫码打开页面粘贴配置 / 选包推送。只走局域网，不上传云端。",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f))
        }
        if (address.startsWith("http")) {
            item {
                val bmp = remember(address) { runCatching { qrBitmap(address) }.getOrNull() }
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), contentDescription = "推送二维码",
                        modifier = Modifier.size(280.dp).clip(RoundedCornerShape(12.dp))
                            .background(Color.White).padding(8.dp))
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("扫不开时在手机浏览器手动输入：", fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f))
                    Text(address, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        color = Color(0xFFF5B544))
                    candidates.drop(1).forEach { alt ->
                        Text("备用地址：$alt", fontSize = 14.sp)
                    }
                }
            }
        } else if (address.isNotBlank()) {
            item { Text(address, color = MaterialTheme.colorScheme.error) }
        }
        item { Text(status, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary) }
        if (apkTotal > 0 && apkReceived < apkTotal) {
            item {
                val pct = (apkReceived * 100 / apkTotal).toInt()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("接收安装包 $pct% · ${apkReceived / 1024 / 1024} / ${apkTotal / 1024 / 1024} MB",
                        fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        color = Color(0xFFF5B544))
                    LinearProgressIndicator(
                        progress = { apkReceived.toFloat() / apkTotal },
                        Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(9.dp)))
                }
            }
        }
        if (pendingApk != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("待安装：$pendingApkLabel", fontSize = 16.sp,
                        fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            modifier = Modifier.heightIn(min = 52.dp)
                                .focusRequester(installFocus),
                            onClick = {
                                val hint = runCatching { AppUpdate.install(context, pendingApk!!) }
                                    .getOrElse { "安装失败：${it.message ?: it.javaClass.simpleName}，安装包还在，可再点一次" }
                                status = hint
                                    ?: "已调起系统安装，请在系统弹窗里确认安装；装好后源和配置都在。"
                                if (hint == null) pendingApk = null
                            }) { Text("确认安装", fontSize = 17.sp) }
                        Button(
                            modifier = Modifier.heightIn(min = 52.dp),
                            onClick = {
                                pendingApk?.delete(); pendingApk = null
                                apkReceived = 0; apkTotal = 0
                                status = "已拒绝这次安装包推送，未安装"
                            }) { Text("拒绝", fontSize = 17.sp) }
                    }
                }
            }
        }
        if (pendingText != null) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        status = onPush(pendingText!!); pendingText = null
                    }) { Text("确认导入") }
                    Button(onClick = {
                        pendingText = null; status = "已拒绝这次推送，未保存"
                    }) { Text("拒绝") }
                }
            }
        }
        item {
            Text("扫码打不开时逐项检查：①手机和电视连同一个 Wi-Fi（手机别用流量、别连访客网络）；" +
                "②路由器开了 AP 隔离/访客隔离或防火墙会挡局域网互访，关掉隔离或换主 Wi-Fi；" +
                "③扫码软件打不开/选不了文件，换手机自带浏览器扫码或手动输入上面地址，" +
                "或用手机影视盒子「扫码导入」扫；④电视推送页要保持打开，关掉后地址失效。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f))
        }
        item { Button(onClick = onBack) { Text("关闭推送") } }
    }
}

@Composable
fun PushToTvScreen(pushUrl: String, store: Store, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var apkSending by remember { mutableStateOf(false) }
    var apkSent by remember { mutableStateOf(0L) }
    var apkSize by remember { mutableStateOf(0L) }
    var apkName by remember { mutableStateOf("") }
    val apkLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && !apkSending) {
            var name = "影视盒子安装包.apk"; var size = -1L
            runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (ni >= 0) c.getString(ni)?.let { name = it }
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                    }
                }
            }
            apkName = name; apkSize = size.coerceAtLeast(0); apkSent = 0
            apkSending = true; status = "正在推送安装包「$name」到电视…"
            scope.launch {
                status = try {
                    withContext(Dispatchers.IO) {
                        pushApkToTv(pushUrl, name, size,
                            openStream = { context.contentResolver.openInputStream(uri) }
                        ) { sent, total -> apkSent = sent; if (total > 0) apkSize = total }
                    }
                } catch (e: Exception) {
                    "推送安装包失败：${e.message ?: e.javaClass.simpleName}。" +
                        "确认手机和电视在同一个 Wi-Fi，电视推送页还开着，再重试。"
                } finally { apkSending = false }
            }
        }
    }
    val entries = store.sourceEntries
    fun payload(): String {
        if (entries.isEmpty()) return store.activeConfigUrl
        val multi = entries.filter { it.multi }
        val single = entries.filter { !it.multi }
        return buildString {
            if (multi.isNotEmpty()) {
                appendLine("一、多仓源")
                multi.forEach { appendLine("${it.name} ${it.url}") }
            }
            if (single.isNotEmpty()) {
                appendLine("二、单源")
                single.forEach { appendLine("${it.name} ${it.url}") }
            }
        }.trim()
    }
    Column(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Text("推送配置 / 安装包到 TV", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            if (entries.isNotEmpty())
                "已连上电视。点下面按钮，把你的 ${entries.size} 条源（多仓在前）一键推过去，电视自动导入第一条多仓。"
            else if (store.activeConfigUrl.isNotBlank())
                "已连上电视。点下面按钮，把当前配置推过去，电视自动导入。"
            else "手机上还没有源，先在导入页导入源清单，再扫电视二维码推送。",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
        )
        if (entries.isNotEmpty() || store.activeConfigUrl.isNotBlank()) {
            Button(enabled = !sending, onClick = {
                sending = true; status = "正在推送…"
                scope.launch {
                    status = try {
                        withContext(Dispatchers.IO) { pushToTv(pushUrl, payload()) }
                    } catch (e: Exception) {
                        "推送失败：${e.message ?: e.javaClass.simpleName}。确认手机和电视在同一个 Wi-Fi，电视推送页还开着。"
                    } finally { sending = false }
                }
            }) { Text(if (sending) "推送中…" else "一键推送到电视") }
        }
        Spacer(Modifier.height(8.dp))
        Text("推送安装包更新到 TV（含私人版）", fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text("选手机里的影视盒子安装包推送到电视，电视校验包名/版本/签名后在电视上确认安装，" +
            "覆盖升级保留电视上已保存的源和配置。安装包只走局域网，不上传云端。",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f))
        Button(enabled = !apkSending, onClick = {
            apkLauncher.launch(arrayOf("*/*"))
        }) { Text(if (apkSending) "推送安装包中…" else "选安装包推送到电视") }
        if (apkSending || (apkSize > 0 && apkSent in 1 until apkSize)) {
            val pct = if (apkSize > 0) (apkSent * 100 / apkSize).toInt() else 0
            Text("推送「$apkName」$pct% · ${apkSent / 1024 / 1024} / ${apkSize / 1024 / 1024} MB",
                fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF5B544))
            LinearProgressIndicator(
                progress = { if (apkSize > 0) apkSent.toFloat() / apkSize else 0f },
                Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)))
        }
        status?.let { Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary) }
    }
}
