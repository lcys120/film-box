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
fun UpdateDialog(info: UpdateInfo, autoDownload: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Int?>(null) }
    var speedKBps by remember { mutableStateOf(0L) }
    var channel by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var downloaded by remember { mutableStateOf<java.io.File?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var cancelled by remember { mutableStateOf(false) }
    val laterFocus = remember { FocusRequester() }
    fun startDownload() {
        if (progress != null || downloaded != null) return
        cancelled = false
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
            } catch (e: Exception) {
                progress = null
                if (!cancelled)
                    msg = "自动下载失败：${e.message ?: "网络问题"}。可点重试，不影响继续看。"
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
        runCatching { laterFocus.requestFocus() }
    }
    AlertDialog(
        onDismissRequest = { later() },
        title = { Text("发现新版 v${info.version}") },
        text = {
            Column {
                Text(info.notes.ifBlank { "有新版本可用，建议更新。" }, fontSize = 13.sp)
                progress?.let {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { it / 100f }, Modifier.fillMaxWidth())
                    Text("下载中 $it%" +
                        (if (speedKBps > 0) " · ${speedKBps} KB/s" else "") +
                        (if (channel.isNotBlank()) " · $channel" else ""),
                        fontSize = 12.sp)
                }
                msg?.let { Spacer(Modifier.height(8.dp)); Text(it, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = progress == null,
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    val file = downloaded
                    if (file != null) {
                        val hint = AppUpdate.install(context, file)
                        if (hint != null) msg = hint else onDismiss()
                    } else startDownload()
                }
            ) { Text(if (downloaded != null) "立即安装" else "下载并安装") }
        },
        dismissButton = {
            // 下载中也能点：旧版这里被禁用，点了没反应
            TextButton(
                modifier = Modifier.heightIn(min = 48.dp).focusRequester(laterFocus),
                onClick = { later() }
            ) { Text("以后再说") }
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
            delay(2500)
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
                    if (attempt < 2) delay(if (attempt == 0) 15000 else 45000)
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
            withContext(Dispatchers.Default) { ConfigParser.parse(url, raw) } to emptyList()
        } catch (e: MultiWarehouseException) {
            null to e.warehouses
        }
    }

    fun loadConfig(url: String, save: Boolean = true, pendingEntries: List<SourceEntry> = emptyList()) {
        if (url.isBlank()) return
        loading = true; message = null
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
                    config = parsed; warehouses = emptyList()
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
                    message = "配置可用，已导入：${parsed.sites.size} 个站点 · ${parsed.lives.size} 个直播源"
                    screen = Screen.Home
                } catch (e: Exception) {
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

    // 重开自动加载上次用的配置，不用每次重新导入；没选过就用源列表第一条（多仓优先）
    LaunchedEffect(Unit) {
        val active = store.activeConfigUrl.ifBlank {
            store.configUrls.firstOrNull() ?: store.sourceEntries.firstOrNull()?.url ?: ""
        }
        if (active.isNotBlank()) loadConfig(active, save = false)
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
        AlertDialog(
            onDismissRequest = { showExit = false },
            title = { Text("退出影视盒子？") },
            text = { Text("确定要退出吗？") },
            confirmButton = {
                Button(onClick = {
                    showExit = false
                    (appContext as? android.app.Activity)?.finish()
                }) { Text("退出") }
            },
            dismissButton = {
                TextButton(onClick = { showExit = false }) { Text("继续看") }
            }
        )
    }

    if (screen !is Screen.Play) updateInfo?.let { info ->
        UpdateDialog(info, autoDownload = true) {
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
                LaunchedEffect(Unit) {
                    if (isTv) {
                        val idx = tabs.indexOfFirst {
                            it.first == ScreenCache.navFocusLabel || it.second == screen
                        }.coerceAtLeast(0)
                        runCatching { navFocus[idx].requestFocus() }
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
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    focused -> Color(0xFFF5B544)
                    selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                    else -> Color.Transparent
                }
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = if (big) 14.dp else 10.dp)
    ) {
        Text(label, fontSize = if (big) 20.sp else 16.sp,
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Normal,
            color = if (focused) Color(0xFF1A1405) else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun Chip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(
                when {
                    focused -> Color(0xFFF5B544)
                    selected -> Color(0xFFF5B544).copy(alpha = 0.8f)
                    else -> MaterialTheme.colorScheme.surface
                }
            )
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(20.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text, fontSize = 13.sp, maxLines = 1,
            color = if (focused || selected) Color(0xFF1A1405) else MaterialTheme.colorScheme.onSurface)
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

    fun init(context: Context) {
        if (cacheDir == null) cacheDir = File(context.cacheDir, "posters").apply { mkdirs() }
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
    private fun fetchOnce(startUrl: String, referer: String?): Pair<ByteArray?, String> {
        var current = startUrl
        repeat(6) {
            try {
                val conn = URL(current).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 6000; conn.readTimeout = 8000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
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

    /** 多策略依次试，成功率优先：站点 Referer 最先（图床防盗链认站点域名） */
    private fun fetch(url: String, siteReferer: String): Pair<ByteArray?, String> {
        val hostReferer = CmsApi.originOf(url).let { if (it.isBlank()) null else "$it/" }
        val swapped = if (url.startsWith("https://")) "http://" + url.removePrefix("https://")
            else "https://" + url.removePrefix("http://")
        val strategies = listOf(
            url to siteReferer.takeIf { it.isNotBlank() },
            url to hostReferer,
            url to null,
            swapped to siteReferer.takeIf { it.isNotBlank() },
            swapped to null
        ).distinct()
        var reason = ""
        for ((u, ref) in strategies) {
            val (bytes, err) = fetchOnce(u, ref)
            if (bytes != null) return bytes to ""
            reason = err
        }
        return null to reason
    }

    suspend fun load(context: Context, rawUrl: String, force: Boolean = false,
                     referer: String = ""): android.graphics.Bitmap? {
        init(context)
        val (clean, embeddedRef) = CmsApi.splitPicReferer(rawUrl)
        val url = CmsApi.normalizeUrl(clean)
        if (!url.startsWith("http")) {
            lastError[rawUrl] = if (url.isBlank()) "站点没给海报地址" else "海报地址不完整：$url"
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
                        val cached = runCatching { decodeSampled(file.readBytes()) }.getOrNull()
                        if (cached != null) { mem.put(url, cached); return@withPermit cached }
                        runCatching { file.delete() } // 毒缓存（旧版存的拦截页）删掉重下
                    }
                    if (force) runCatching { file?.delete() }
                    val (bytes, err) = fetch(url, siteRef)
                    val decoded = bytes?.let { decodeSampled(it) }
                    if (decoded == null) lastError[url] =
                        if (bytes != null) "下载到了但解码失败（格式不支持）" else err
                    else lastError.remove(url)
                    if (decoded != null && bytes != null) {
                        mem.put(url, decoded)
                        runCatching { file?.writeBytes(bytes) }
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
        val scrollIndex: Int, val scrollOffset: Int, val at: Long)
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
    // 焦点记忆：返回首页恢复到上次停留的海报
    LaunchedEffect(Unit) {
        if (isTv && ScreenCache.homeFocusId == vod.id && vod.id.isNotBlank())
            runCatching { focusReq.requestFocus() }
    }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "posterFocus")
    Column(
        Modifier.scale(scale)
            .shadow(if (focused) 18.dp else 6.dp, RoundedCornerShape(12.dp),
                ambientColor = Color(0xFFF5B544), spotColor = Color(0xFFF5B544))
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                if (focused) 3.dp else 0.dp,
                if (focused) Color(0xFFF5B544) else Color.Transparent,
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
    var entries by remember { mutableStateOf(store.sourceEntries) }
    var hiddenKeys by remember(config?.url) {
        mutableStateOf(config?.let { store.hiddenSiteKeys(it.url) } ?: emptySet())
    }
    var pendingSource by remember { mutableStateOf<SourceEntry?>(null) }
    var pendingSite by remember { mutableStateOf<Site?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var showSources by remember { mutableStateOf(false) }
    var showSites by remember { mutableStateOf(false) }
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
    var health by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var checking by remember { mutableStateOf(false) }
    fun checkHealth() {
        val sites = config?.sites?.filter { it.key !in hiddenKeys }?.take(40) ?: return
        checking = true
        scope.launch {
            val results = coroutineScope {
                sites.map { site ->
                    async(Dispatchers.IO) {
                        val start = System.currentTimeMillis()
                        val ok = runCatching { CmsApi.home(site, config?.spider.orEmpty(), enrich = false) }.isSuccess
                        site.key to if (ok) System.currentTimeMillis() - start else -1L
                    }
                }.awaitAll()
            }
            health = results.toMap()
            config?.let { cfg -> results.forEach { (k, ms) -> store.saveSiteHealth(cfg.url, k, ms) } }
            checking = false
        }
    }
    val sortedSites = remember(config, health, hiddenKeys) {
        val sites = config?.sites?.filter { it.key !in hiddenKeys } ?: emptyList()
        val saved = config?.let { store.siteHealth(it.url) } ?: emptyMap()
        val merged = saved + health
        sites.sortedBy { val ms = merged[it.key]
            when { ms == null -> Long.MAX_VALUE / 2; ms < 0 -> Long.MAX_VALUE; else -> ms } }
    }
    // 首页直接出内容：当前站点（上次用的优先）的分类 + 海报墙
    var currentSite by remember(config?.url, hiddenKeys) {
        mutableStateOf(
            sortedSites.firstOrNull { it.key == cachedHome?.siteKey }
                ?: sortedSites.firstOrNull { it.key == store.lastSiteKey }
                ?: sortedSites.firstOrNull()
        )
    }
    var homeCats by remember { mutableStateOf(cachedHome?.cats ?: emptyList()) }
    var homeVods by remember { mutableStateOf(cachedHome?.vods ?: emptyList()) }
    var homeCat by remember { mutableStateOf(cachedHome?.cat) }
    var homeLoading by remember { mutableStateOf(false) }
    var filterType by remember { mutableStateOf(cachedHome?.filterType) }
    var filterYear by remember { mutableStateOf(cachedHome?.filterYear) }
    var filterRegion by remember { mutableStateOf(cachedHome?.filterRegion) }
    fun saveHomeCache() {
        val site = currentSite ?: return
        ScreenCache.home = ScreenCache.HomeState(config?.url ?: "", site.key, homeCats,
            homeVods, homeCat, keyword, filterType, filterYear, filterRegion,
            homeListState.firstVisibleItemIndex, homeListState.firstVisibleItemScrollOffset,
            System.currentTimeMillis())
    }
    var homeError by remember { mutableStateOf<String?>(null) }
    fun loadHomeContent(site: Site, autoTry: Int = 0, silent: Boolean = false) {
        currentSite = site
        if (!silent) { homeLoading = true; homeCat = null }
        homeError = null
        scope.launch {
            try {
                val (cats, list) = withContext(Dispatchers.IO) {
                    CmsApi.home(site, config?.spider.orEmpty())
                }
                val visibleCats = (if (site.categories.isNotEmpty())
                    cats.filter { it.name in site.categories }.ifEmpty { cats } else cats)
                    .sortedByDescending { isShortDramaCat(it.name) }
                homeCats = visibleCats
                var vods = list
                if (vods.isEmpty() && visibleCats.isNotEmpty()) {
                    val cat = visibleCats.firstOrNull { "电影" in it.name }
                        ?: visibleCats.firstOrNull { "电视剧" in it.name }
                        ?: visibleCats.first()
                    homeCat = cat.id
                    vods = withContext(Dispatchers.IO) {
                        CmsApi.category(site, cat.id, 1, config?.spider.orEmpty())
                    }
                }
                if (vods.isEmpty() && autoTry < 5) {
                    val next = sortedSites.dropWhile { it.key != site.key }.drop(1)
                        .firstOrNull()
                    if (next != null) {
                        notice = "「${site.name}」暂时没内容，已自动换到「${next.name}」"
                        loadHomeContent(next, autoTry + 1); return@launch
                    }
                }
                if (vods.isNotEmpty() || !silent) homeVods = vods
                homeLoading = false; saveHomeCache()
                if (vods.isNotEmpty()) {
                    store.lastSiteKey = site.key
                    config?.let { store.saveSiteHealth(it.url, site.key, 1L) }
                }
            } catch (e: Exception) {
                if (autoTry < 5) {
                    val next = sortedSites.dropWhile { it.key != site.key }.drop(1)
                        .firstOrNull()
                    if (next != null) {
                        notice = "「${site.name}」打不开，已自动换到「${next.name}」"
                        loadHomeContent(next, autoTry + 1); return@launch
                    }
                }
                config?.let { store.saveSiteHealth(it.url, site.key, -1L) }
                // 后台静默刷新失败：保留缓存内容，不报错不清屏
                if (!silent || homeVods.isEmpty()) {
                    homeError = e.message ?: "加载失败"
                    if (!silent) homeVods = emptyList()
                }
                homeLoading = false
            }
        }
    }
    fun loadHomeCategory(cat: Category) {
        val site = currentSite ?: return
        homeCat = cat.id; homeLoading = true; homeError = null
        scope.launch {
            try {
                homeVods = withContext(Dispatchers.IO) {
                    CmsApi.category(site, cat.id, 1, config?.spider.orEmpty())
                }
            } catch (e: Exception) { homeError = e.message ?: "加载失败" }
            finally { homeLoading = false; saveHomeCache() }
        }
    }
    val homeContext = LocalContext.current
    LaunchedEffect(homeVods) { PosterCache.preload(homeContext, homeVods.map { it.pic }, siteReferer(currentSite)) }
    LaunchedEffect(config?.url, hiddenKeys) {
        val site = sortedSites.firstOrNull { it.key == cachedHome?.siteKey }
            ?: sortedSites.firstOrNull { it.key == store.lastSiteKey }
            ?: sortedSites.firstOrNull()
        when {
            site == null -> Unit
            // 有缓存：秒显上次内容，后台静默刷新，不转圈不清屏
            cachedHome != null && homeVods.isNotEmpty() && site.key == cachedHome.siteKey -> {
                if (homeCat == null && System.currentTimeMillis() - cachedHome.at > 5 * 60_000)
                    loadHomeContent(site, silent = true)
            }
            else -> loadHomeContent(site)
        }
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
                    placeholder = { Text("搜电影/电视剧/短剧", fontSize = 13.sp, maxLines = 1, softWrap = false) },
                    singleLine = true,
                    modifier = Modifier.weight(1f).height(48.dp),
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
                }, modifier = Modifier.height(48.dp),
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
                            "站点、分类、搜索、直播都会自动加载。多仓配置也能导入，会让你选仓库。",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = onImport) { Text("导入配置") }
                }
            }
        }
        if (config != null && currentSite != null) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(currentSite!!.name, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Chip("站点页") { onSite(currentSite!!) }
                    Chip("刷新") { loadHomeContent(currentSite!!) }
                    Chip("删站点") { pendingSite = currentSite }
                    Chip("设置配") { onImport() }
                }
            }
            if (homeCats.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Chip("推荐", selected = homeCat == null) {
                            loadHomeContent(currentSite!!) } }
                        items(homeCats, key = { it.id + it.name }) { cat ->
                            Chip(cat.name, selected = homeCat == cat.id) { loadHomeCategory(cat) }
                        }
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
            if (homeVods.isNotEmpty()) {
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
                                    // 源站有对应分类就走源分类，没有就本地过滤
                                    val cat = homeCats.firstOrNull { t in it.name }
                                    if (cat != null && filterType != null) loadHomeCategory(cat)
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
                homeLoading -> item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(20.dp).height(20.dp))
                        Spacer(Modifier.width(10.dp)); Text("正在加载电影电视剧…")
                    }
                }
                homeError != null -> item {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface).padding(18.dp)) {
                        Text("这个站点内容没加载出来", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("$homeError\n站点可能失效，换个站点通常就能看。",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { loadHomeContent(currentSite!!) }) { Text("重试") }
                            val next = sortedSites.firstOrNull { it.key != currentSite!!.key }
                            if (next != null) Button(onClick = { loadHomeContent(next) }) {
                                Text("换个站点")
                            }
                        }
                    }
                }
                homeVods.isEmpty() -> item {
                    Text("这个分类暂时没有内容，换个分类或站点试试。", fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f))
                }
                else -> {
                    val shownVods = homeVods.filter { v ->
                        (filterType == null || filterType!! in v.typeName || filterType!! in v.name) &&
                        (filterYear == null || if (filterYear == "更早")
                            (v.year.toIntOrNull() ?: 9999) < 2019 else v.year == filterYear) &&
                        (filterRegion == null || filterRegion!! in v.area)
                    }
                    val hero = homeVods.firstOrNull { it.pic.isNotBlank() }
                    if (hero != null && homeCat == null && filterType == null &&
                        filterYear == null && filterRegion == null) {
                        item {
                            Box(
                                Modifier.fillMaxWidth()
                                    .height(if (isTv) 260.dp else 150.dp)
                                    .shadow(14.dp, RoundedCornerShape(18.dp))
                                    .clip(RoundedCornerShape(18.dp))
                                    .clickable { onVod(currentSite!!, hero) }
                            ) {
                                Poster(hero.pic, Modifier.fillMaxSize(), hero.name, hero.picReferer.ifBlank { siteReferer(currentSite) }) { onVod(currentSite!!, hero) }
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
                                        .clickable { onVod(currentSite!!, hero) }
                                        .padding(horizontal = 18.dp, vertical = 9.dp)) {
                                        Text("▶ 立即播放", fontWeight = FontWeight.Bold,
                                            color = Color(0xFF1A1405))
                                    }
                                }
                            }
                        }
                    }
                    item {
                        SectionTitle(
                            homeCats.firstOrNull { it.id == homeCat }?.name ?: "热门推荐",
                            currentSite!!.name + " · " + shownVods.size + " 部")
                    }
                    if (shownVods.isEmpty()) {
                        item {
                            Text("当前已加载内容里没有符合筛选的片，换个分类加载更多，或清除筛选。",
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
                            items(shownVods, key = { it.id + it.name }) { vod ->
                                VodCard(vod, isTv, siteReferer(currentSite)) { onVod(currentSite!!, vod) }
                            }
                        }
                    }
                }
            }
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
                        onSwitchSource(remaining.first().url)
                    } else { store.activeConfigUrl = ""; onClearConfig() }
                } else notice = "已删除源配置「${entry.name}」"
            }, onDismiss = { pendingSource = null })
    }
    pendingSite?.let { site ->
        ConfirmDialog("删除站点？",
            "确定删除站点「${site.name}」吗？删后首页、搜索和健康检测都不再出现，设置里可以恢复。",
            onConfirm = {
                config?.let { store.hideSite(it.url, site.key, site.name, wasOk = (health[site.key] ?: store.siteHealth(it.url)[site.key] ?: 1L) >= 0) }
                hiddenKeys = hiddenKeys + site.key
                notice = "已删除站点「${site.name}」，设置里可恢复"
                pendingSite = null
            }, onDismiss = { pendingSite = null })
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
    val cachedSearch = remember { ScreenCache.search[cacheKey] }
    var results by remember { mutableStateOf(cachedSearch?.results ?: emptyList()) }
    var loading by remember { mutableStateOf(cachedSearch == null) }
    var doneSites by remember { mutableIntStateOf(0) }
    var failedSites by remember { mutableIntStateOf(cachedSearch?.failed ?: 0) }
    val searchGridState = rememberLazyGridState(
        cachedSearch?.scrollIndex ?: 0, cachedSearch?.scrollOffset ?: 0)
    val hidden = config?.let { store.hiddenSiteKeys(it.url) } ?: emptySet()
    val searchableSites = config?.sites?.filter { it.searchable && it.key !in hidden } ?: emptyList()
    // 配置把 searchable 全标 0 时兜底搜全部站点，避免点了没反应
    val sitesToSearch = searchableSites.ifEmpty {
        config?.sites?.filter { it.key !in hidden } ?: emptyList()
    }
    val totalSites = sitesToSearch.size

    LaunchedEffect(keyword, config?.url) {
        if (cachedSearch != null) return@LaunchedEffect // 返回秒显上次结果，不重搜
        loading = true; results = emptyList(); doneSites = 0; failedSites = 0
        if (sitesToSearch.isEmpty()) { loading = false; return@LaunchedEffect }
        // 并行逐站搜索（限 8 并发），单站 8 秒超时跳过，不卡死整页
        val sem = Semaphore(8)
        coroutineScope {
            sitesToSearch.map { site ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        val found = withTimeoutOrNull(8000) {
                            runCatching {
                                CmsApi.search(site, keyword, config?.spider.orEmpty())
                            }.getOrElse { failedSites++; emptyList() }
                        }
                        if (found == null) failedSites++
                        else if (found.isNotEmpty()) {
                            val mapped = found.map { site to it }
                            withContext(Dispatchers.Main) {
                                results = (results + mapped)
                                    .distinctBy { it.first.key + "|" + it.second.id + "|" + it.second.name }
                            }
                        }
                        withContext(Dispatchers.Main) { doneSites++ }
                    }
                }
            }.awaitAll()
        }
        loading = false
        ScreenCache.search[cacheKey] = ScreenCache.SearchState(results, failedSites,
            searchGridState.firstVisibleItemIndex, searchGridState.firstVisibleItemScrollOffset)
    }
    LaunchedEffect(searchGridState) {
        snapshotFlow { searchGridState.firstVisibleItemIndex to searchGridState.firstVisibleItemScrollOffset }
            .collect { (i, o) -> ScreenCache.search[cacheKey]?.let {
                ScreenCache.search[cacheKey] = it.copy(scrollIndex = i, scrollOffset = o) } }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 返回") }
            Text("搜索：$keyword", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            if (loading) Text("已搜 $doneSites/$totalSites 站点…", fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            else Text("共 ${results.size} 条" +
                if (failedSites > 0) "（$failedSites 个站点超时/失败已跳过）" else "",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
        }
        if (loading) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("正在跨站点搜索「$keyword」，结果会陆续出现…", fontSize = 14.sp)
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
            Text("没有搜到「$keyword」。换个关键词试试，或去设置换可用源再搜" +
                if (failedSites > 0) "（本次 $failedSites 个站点超时/失败）" else "" + "。")
        } else {
            LazyVerticalGrid(
                state = searchGridState,
                columns = GridCells.Adaptive(posterMinDp(isTv)),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(results, key = { it.first.key + it.second.id + it.second.name }) { (site, vod) ->
                    Column {
                        VodCard(vod, isTv, siteReferer(site)) { onVod(site, vod) }
                        Text(site.name, fontSize = 11.sp,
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
    private val details = mutableMapOf<String, Vod>()
    fun getResolved(key: String): Pair<String, Map<String, String>>? {
        val v = resolved[key] ?: return null
        if (System.currentTimeMillis() - v.third > 30 * 60_000) { resolved.remove(key); return null }
        return v.first to v.second
    }
    fun putResolved(key: String, url: String, headers: Map<String, String>) {
        resolved[key] = Triple(url, headers, System.currentTimeMillis())
    }
    fun getDetail(key: String): Vod? = details[key]
    fun putDetail(key: String, vod: Vod) { details[key] = vod }
}

@Composable
fun DetailScreen(
    isTv: Boolean, site: Site, initial: Vod, store: Store, spider: String,
    parses: List<Pair<String, String>> = emptyList(),
    onPlay: (PlayRequest) -> Unit, onBack: () -> Unit
) {
    var vod by remember { mutableStateOf(initial) }
    var loading by remember { mutableStateOf(initial.playUrl.isBlank()) }
    var error by remember { mutableStateOf<String?>(null) }
    var lineIndex by remember { mutableIntStateOf(ScreenCache.detailLine[site.key + "|" + initial.id] ?: 0) }
    var favorite by remember { mutableStateOf(store.isFavorite(site.key, initial.id)) }
    val context = LocalContext.current

    LaunchedEffect(initial.id) {
        val cachedDetail = PlayCache.getDetail(site.key + "|" + initial.id)
        if (cachedDetail != null) { vod = cachedDetail; loading = false }
        else if (initial.playUrl.isBlank()) {
            loading = true
            try {
                vod = withContext(Dispatchers.IO) { CmsApi.detail(site, initial.id, spider) }
                PlayCache.putDetail(site.key + "|" + initial.id, vod)
            } catch (e: Exception) {
                error = e.message ?: "详情加载失败"
            } finally { loading = false }
        }
    }

    val lines = vod.episodeLines()
    val scope = rememberCoroutineScope()
    var resolving by remember { mutableStateOf(false) }
    fun playEpisode(eps: List<Pair<String, String>>, idx: Int, startMs: Long, flag: String) {
        val ep = eps.getOrNull(idx) ?: return
        val cacheKey = site.key + "|" + flag + "|" + ep.second
        // 自动连播下一集：同线路解析（带缓存），电视剧/短剧都走这里
        val resolver: suspend (Int) -> Pair<String, Map<String, String>> = { nextIdx ->
            val nextEp = eps[nextIdx]
            val key = site.key + "|" + flag + "|" + nextEp.second
            PlayCache.getResolved(key) ?: withContext(Dispatchers.IO) {
                CmsApi.playUrl(site, spider, flag, nextEp.second, parses)
            }.also { PlayCache.putResolved(key, it.first, it.second) }
        }
        PlayCache.getResolved(cacheKey)?.let { (url, headers) ->
            val resolved = eps.mapIndexed { i, e -> if (i == idx) e.first to url else e }
            onPlay(playRequest(site, vod, resolved, idx, startMs, store)
                .copy(headers = headers, resolveEpisode = resolver))
            return
        }
        resolving = true; error = null
        scope.launch {
            try {
                val (url, headers) = withContext(Dispatchers.IO) {
                    CmsApi.playUrl(site, spider, flag, ep.second, parses)
                }
                PlayCache.putResolved(cacheKey, url, headers)
                val resolved = eps.mapIndexed { i, e -> if (i == idx) e.first to url else e }
                onPlay(playRequest(site, vod, resolved, idx, startMs, store)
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
                            CmsApi.playUrl(site, spider, line.first, alt.second, parses)
                        }
                    }.getOrNull() ?: continue
                    PlayCache.putResolved(site.key + "|" + line.first + "|" + alt.second, r.first, r.second)
                    val resolved = line.second.mapIndexed { i, e2 ->
                        if (e2 == alt) e2.first to r.first else e2
                    }
                    lineIndex = li
                    onPlay(playRequest(site, vod, resolved,
                        resolved.indexOfFirst { it.second == r.first }.coerceAtLeast(0),
                        startMs, store).copy(headers = r.second))
                    played = true; break
                }
                if (!played) error = "播放失败：${e.message ?: "未知错误"}。" +
                    "已自动试过其他线路，换个站点或换条源试试"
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
                Text(site.name, fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f))
            }
        }
        item {
            Row {
                Poster(vod.pic, Modifier.width(if (isTv) 200.dp else 130.dp).aspectRatio(0.72f)
                    .clip(RoundedCornerShape(10.dp)), vod.name,
                    vod.picReferer.ifBlank { siteReferer(site) })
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
                                HistoryItem(site.key, site.name, vod.id, vod.name, vod.pic,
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
        when {
            loading -> item { CircularProgressIndicator() }
            error != null -> item { Text("$error", color = MaterialTheme.colorScheme.error) }
            lines.isEmpty() -> item { Text("这个站点没有返回可播放地址，换个站点或换条源试试。") }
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
                item { Text("选集（${lines[lineIndex].second.size}）", fontSize = 16.sp,
                    fontWeight = FontWeight.Bold) }
                item {
                    val eps = lines[lineIndex].second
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
                                    playEpisode(eps, i, 0, lines[lineIndex].first)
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
    var channels by remember { mutableStateOf(cachedLive?.channels ?: emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sourceName by remember { mutableStateOf(cachedLive?.sourceName ?: "") }
    var group by remember { mutableStateOf(cachedLive?.group) }
    var programmes by remember { mutableStateOf(cachedLive?.programmes ?: emptyList()) }
    var channelKeyword by remember { mutableStateOf("") }
    var favorites by remember { mutableStateOf(store.liveFavorites) }
    var speeds by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var sortBySpeed by remember { mutableStateOf(false) }
    var liveMsg by remember { mutableStateOf<String?>(null) }
    var liveBusy by remember { mutableStateOf(false) }
    val autoCleanedFor = remember { mutableSetOf<String>() }
    val liveGridState = rememberLazyGridState(
        cachedLive?.scrollIndex ?: 0, cachedLive?.scrollOffset ?: 0)
    fun saveLiveCache() {
        ScreenCache.live = ScreenCache.LiveState(
            (config?.url ?: "") + "|" + store.activeLiveUrl, channels, group,
            sourceName, programmes, liveGridState.firstVisibleItemIndex,
            liveGridState.firstVisibleItemScrollOffset)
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

    fun loadLive(entry: LiveEntry, silent: Boolean = false) {
        if (!silent) loading = true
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
                    if (!silent) error = "「${entry.name}」没解析到频道，换一条直播源试试（右上管理里可切换/检测）"
                } else {
                    channels = parsed
                    if (!silent) group = null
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
                    saveLiveCache(); loadEpg(entry.epg)
                    // 无效直播自动清理：后台检测不阻塞看直播，6 小时内不重复
                    if (store.liveAutoClean && entry.url !in autoCleanedFor &&
                        System.currentTimeMillis() - store.lastLiveCleanAt(entry.url) > 6 * 3600_000L
                    ) {
                        autoCleanedFor.add(entry.url)
                        scope.launch {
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
                if (!silent || channels.isEmpty())
                    error = "直播源「${entry.name}」加载失败：${e.message ?: ""}。点右上「直播源管理」换一条可用源"
            } finally { loading = false }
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
            // 返回直播页秒显缓存频道，后台静默刷新同一条源
            cachedLive != null && channels.isNotEmpty() -> loadLive(picked, silent = true)
            else -> loadLive(picked)
        }
    }

    val groups = channels.map { it.group }.distinct()
    val shown = channels.filter { ch ->
        (group == null || ch.group == group || (group == "★ 收藏" && ch.url in favorites)) &&
        (channelKeyword.isBlank() || channelKeyword in ch.name)
    }.let { list ->
        if (sortBySpeed) list.sortedWith(
            compareBy({ (speeds[it.name] ?: Long.MAX_VALUE) < 0 },
                { speeds[it.name] ?: Long.MAX_VALUE }))
        else list
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    @Composable
    fun ChannelCard(ch: Channel) {
        var focused by remember { mutableStateOf(false) }
        val epgText = EpgParser.nowNext(programmes, ch.name)
        val focusReq = remember { FocusRequester() }
        // 焦点记忆：从播放返回恢复到上次停留/观看的频道
        LaunchedEffect(Unit) {
            if (isTv && (ScreenCache.liveFocusUrl == ch.url ||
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
                    if (it.isFocused) ScreenCache.liveFocusUrl = ch.url
                }
                .clickable {
                    store.lastLive = ch.url; ScreenCache.liveFocusUrl = ch.url
                    saveLiveCache()
                    onPlay(PlayRequest(
                        title = sourceName.ifBlank { "直播" },
                        episodes = shown.map { it.name to it.url },
                        index = shown.indexOf(ch).coerceAtLeast(0),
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
        // 紧凑选源：保存的源 + 配置自带源，一行横滑点选切换
        val configOnly = config?.lives.orEmpty()
            .filter { live -> liveEntries.none { it.url == live.url } }
            .map { LiveEntry(it.name, it.url, it.epg) }
        val allSources = liveEntries + configOnly
        if (allSources.isNotEmpty()) {
            LazyRow(Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(allSources, key = { it.url }) { entry ->
                    Chip(entry.name, selected = activeUrl == entry.url) { loadLive(entry) }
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
                        item { Chip("全部频道", selected = group == null) { group = null; saveLiveCache() } }
                        item { Chip("★ 收藏", selected = group == "★ 收藏") { group = "★ 收藏"; saveLiveCache() } }
                        items(groups) { g ->
                            Chip(g, selected = group == g) { group = g; saveLiveCache() }
                        }
                    }
                    LazyVerticalGrid(
                        state = liveGridState,
                        columns = GridCells.Adaptive(if (isTv) 300.dp else 260.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(shown, key = { it.group + it.name + it.url }) { ch -> ChannelCard(ch) }
                    }
                }
            } else {
                LazyRow(Modifier.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { Chip("全部", selected = group == null) { group = null; saveLiveCache() } }
                    item { Chip("★ 收藏", selected = group == "★ 收藏") { group = "★ 收藏"; saveLiveCache() } }
                    items(groups) { g -> Chip(g, selected = group == g) { group = g; saveLiveCache() } }
                }
                LazyVerticalGrid(
                    state = liveGridState,
                    columns = GridCells.Fixed(1),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(shown, key = { it.group + it.name + it.url }) { ch -> ChannelCard(ch) }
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
                foundUpdate?.let { info -> UpdateDialog(info, autoDownload = true) { foundUpdate = null } }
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
                Text("手机推送配置", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (isTv) "点下面按钮，电视显示二维码，手机扫码就能把配置推过来，不用遥控器打字。"
                    else "电视上点「手机推送配置」显示二维码，用这里的扫码导入扫一下，就能把你的源列表一键推到电视；也可以用手机浏览器扫码粘贴推送。",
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
    var address by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("等待手机推送…（10 分钟后自动关闭）") }
    var pendingText by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        address = runCatching {
            PushServer.start { text ->
                pendingText = text
                status = "已收到手机推送，请在电视上确认导入"
                "已发送到电视，请在电视上点「确认导入」"
            }
        }.getOrElse { "启动失败：${it.message ?: it.javaClass.simpleName}" }
        onDispose { PushServer.stop() }
    }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 返回") }
                Text("手机推送配置", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        item {
            Text("手机和电视连同一个 Wi-Fi。用手机影视盒子「扫码导入」扫下面的码一键推送，" +
                "或用手机浏览器扫码打开页面粘贴推送。只走局域网，不上传云端。",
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
            item { Text(address, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        } else if (address.isNotBlank()) {
            item { Text(address, color = MaterialTheme.colorScheme.error) }
        }
        item { Text(status, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary) }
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
        item { Button(onClick = onBack) { Text("关闭推送") } }
    }
}

@Composable
fun PushToTvScreen(pushUrl: String, store: Store, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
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
            Text("推送配置到 TV", fontSize = 20.sp, fontWeight = FontWeight.Bold)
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
        status?.let { Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary) }
    }
}
