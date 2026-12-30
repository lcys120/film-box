package com.factory.filmbox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

/** 开机自启（设置里可选，默认关）：电视开机自动打开影视盒子 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != "android.intent.action.QUICKBOOT_POWERON") return
        if (!Store(context).bootAutoStart) return
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/**
 * 直播可用性检测 / 测速 / 无效自动删除。
 * 全部在应用内、用户当前网络下进行：内网源只在对应网络里才测得通，
 * 不用任何外部服务器代测，避免误删。删除前失败频道统一重试一次，
 * 防临时波动。整源无成功频道自动删源；多源同时全军覆没视为网络
 * 异常，整轮不删，防断网误删。
 */
object LiveCheck {
    /** 正在播放时自动清理/测速暂停让路，不抢带宽与 CPU 拖慢换台起播 */
    @Volatile var playbackActive: Boolean = false

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    data class CleanResult(
        val deletedChannels: Int = 0,
        val deletedSources: Int = 0,
        val keptChannels: Int = 0,
        val aborted: Boolean = false,
        val message: String = "",
        val keptBySource: Map<String, List<Channel>> = emptyMap()
    )

    fun hasNetwork(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION") cm.activeNetworkInfo?.isConnected == true
    }.getOrDefault(true)

    /** 已被清理删除的频道不再出现（远程源靠记录过滤，本机列表已重写） */
    fun filterRemoved(store: Store, entry: LiveEntry, channels: List<Channel>): List<Channel> {
        val removed = store.removedChannelKeys(entry.url)
        if (removed.isEmpty()) return channels
        return channels.filterNot { ch -> ch.urls.all { u -> "${ch.name}\t$u" in removed } }
    }

    private fun probeHttp(url: String, timeoutMs: Int, depth: Int = 0): Long {
        val start = System.currentTimeMillis()
        var current = url.trim()
        repeat(4) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "gzip")
                runCatching {
                    val u = URL(current)
                    setRequestProperty("Referer", "${u.protocol}://${u.host}/")
                }
            }
            try {
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location")
                    if (loc.isNullOrBlank()) throw IllegalStateException("HTTP $code")
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                val stream = if (conn.contentEncoding?.contains("gzip", true) == true)
                    GZIPInputStream(conn.inputStream) else conn.inputStream
                val buf = ByteArray(16384)
                var total = 0
                while (total < buf.size) {
                    val n = stream.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                    // 读到一点数据就够判断可用，不把整条流拉完
                    if (total >= 2048 && depth > 0) break
                }
                if (total == 0) throw IllegalStateException("无数据")
                val head = String(buf, 0, total, Charsets.UTF_8)
                if (depth == 0 && (head.contains("#EXTM3U") || head.contains("#EXT-X-"))) {
                    // HLS 播放列表：再验第一条变体/分片，列表活着分片死了也算无效
                    val seg = head.lineSequence().map { it.trim() }
                        .firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                    if (seg != null) {
                        val segUrl = URL(URL(current), seg).toString()
                        probeHttp(segUrl, timeoutMs, depth = 1)
                    }
                }
                return System.currentTimeMillis() - start
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("重定向过多")
    }

    private fun probeRtsp(url: String, timeoutMs: Int): Long {
        val start = System.currentTimeMillis()
        val uri = URI(url.trim())
        val host = uri.host ?: throw IllegalStateException("RTSP 地址无效")
        val port = if (uri.port > 0) uri.port else 554
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val req = "OPTIONS $url RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: $UA\r\n\r\n"
            socket.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
            socket.getOutputStream().flush()
            val line = socket.getInputStream().bufferedReader().readLine()
                ?: throw IllegalStateException("RTSP 无响应")
            if (!line.contains("RTSP")) throw IllegalStateException("RTSP 响应无效")
        }
        return System.currentTimeMillis() - start
    }

    /** 测一条流地址延迟 ms，失败返回 -1 */
    suspend fun probeUrl(url: String, timeoutMs: Int = 4000): Long =
        withContext(Dispatchers.IO) {
            runCatching {
                when {
                    url.startsWith("rtsp://", true) -> probeRtsp(url, timeoutMs)
                    url.startsWith("http", true) -> probeHttp(url, timeoutMs)
                    else -> throw IllegalStateException("不支持的协议")
                }
            }.getOrDefault(-1L)
        }

    /** 测一个频道：同名备用线路逐条试，任一成功算可用，返回该线路延迟 */
    suspend fun probeChannel(channel: Channel, timeoutMs: Int = 4000): Long {
        for (u in channel.urls) {
            val ms = probeUrl(u, timeoutMs)
            if (ms >= 0) return ms
        }
        return -1L
    }

    /**
     * 并发测一批频道，返回 频道名 -> 延迟ms（-1 不可用），带进度。
     * 并发压低（旧版 16 路在盒子上抢带宽/CPU，换台起播被拖慢）；
     * 进度节流（旧版每测完一个频道就刷一次 UI，整屏重组）；
     * yieldToPlayback 时播放期间暂停让路。
     */
    suspend fun testChannels(
        channels: List<Channel>,
        concurrency: Int = 6,
        yieldToPlayback: Boolean = false,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Map<String, Long> {
        if (channels.isEmpty()) return emptyMap()
        val done = AtomicInteger(0)
        val semaphore = Semaphore(concurrency.coerceIn(1, 8))
        val lastReport = java.util.concurrent.atomic.AtomicLong(0L)
        val pairs = coroutineScope {
            channels.map { ch ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        if (yieldToPlayback) {
                            while (playbackActive) delay(600)
                        }
                        val ms = probeChannel(ch)
                        val d = done.incrementAndGet()
                        val now = System.currentTimeMillis()
                        val last = lastReport.get()
                        if (d == channels.size || d % 10 == 0 ||
                            (now - last >= 600 && lastReport.compareAndSet(last, now))
                        ) onProgress(d, channels.size)
                        ch.name to ms
                    }
                }
            }.awaitAll()
        }
        return pairs.toMap()
    }

    private fun cleanedM3u(channels: List<Channel>): String = buildString {
        append("#EXTM3U\n")
        channels.forEach { ch ->
            ch.urls.forEach { u ->
                append("#EXTINF:-1 group-title=\"${ch.group}\"")
                if (ch.logo.isNotBlank()) append(" tvg-logo=\"${ch.logo}\"")
                append(",${ch.name}\n$u\n")
            }
        }
    }

    /**
     * 清理无效直播：检测不成功频道直接删除、只留成功；失败重试一次；
     * 整源无成功自动删源。结果持久化，已删频道不复活。
     * 不阻塞看直播：调用方后台跑，进度经 onProgress 汇报。
     */
    suspend fun clean(
        context: Context, store: Store, entries: List<LiveEntry>,
        onProgress: (String) -> Unit = {}
    ): CleanResult {
        if (entries.isEmpty()) return CleanResult(message = "没有可清理的直播源")
        if (!hasNetwork(context))
            return CleanResult(aborted = true, message = "当前没连上网络，未删除任何频道，连网后再清理")

        // 第一阶段：拉取并解析每个源（拉取失败重试一次）
        data class Src(val entry: LiveEntry, val channels: List<Channel>, val fetchOk: Boolean)
        val sources = mutableListOf<Src>()
        for (entry in entries) {
            var channels: List<Channel>? = null
            repeat(2) {
                if (channels == null) {
                    channels = runCatching {
                        val raw = withContext(Dispatchers.IO) { LiveProbe.fetchRaw(context, entry) }
                        filterRemoved(store, entry,
                            withContext(Dispatchers.Default) {
                                LiveParser.parse(raw, entry.name, entry.url)
                            })
                    }.getOrNull()
                }
            }
            sources.add(Src(entry, channels.orEmpty(), channels != null))
        }

        // 第二阶段：逐源测频道，失败的统一重试一次
        val results = mutableMapOf<String, Map<String, Long>>()
        var totalChannels = 0
        var totalOk = 0
        for (src in sources) {
            if (!src.fetchOk || src.channels.isEmpty()) {
                results[src.entry.url] = emptyMap(); continue
            }
            onProgress("正在检测「${src.entry.name}」${src.channels.size} 个频道…")
            var speeds = testChannels(src.channels, concurrency = 5,
                yieldToPlayback = true) { d, t ->
                onProgress("检测「${src.entry.name}」$d/$t 个频道…")
            }
            val failed = src.channels.filter { (speeds[it.name] ?: -1L) < 0 }
            if (failed.isNotEmpty()) {
                onProgress("「${src.entry.name}」${failed.size} 个频道未通过，正在重试一次…")
                val retry = testChannels(failed, concurrency = 5,
                    yieldToPlayback = true) { d, t ->
                    onProgress("重试「${src.entry.name}」$d/$t…")
                }
                speeds = speeds + retry
            }
            results[src.entry.url] = speeds
            totalChannels += src.channels.size
            totalOk += src.channels.count { (speeds[it.name] ?: -1L) >= 0 }
        }

        // 多源同时全军覆没多半是网络问题，整轮不删防误删
        if (entries.size >= 2 && totalOk == 0) {
            return CleanResult(aborted = true,
                message = "全部直播源都检测不成功，疑似当前网络问题，未删除任何频道。换网络或稍后再清理")
        }

        // 第三阶段：应用删除并持久化
        var deletedChannels = 0
        var deletedSources = 0
        var keptChannels = 0
        val keptBySource = mutableMapOf<String, List<Channel>>()
        var remaining = store.liveEntries
        for (src in sources) {
            val entry = src.entry
            val speeds = results[entry.url].orEmpty()
            val kept = src.channels.filter { (speeds[it.name] ?: -1L) >= 0 }
            val removed = src.channels.filter { (speeds[it.name] ?: -1L) < 0 }
            store.saveChannelSpeeds(entry.url,
                kept.associate { it.name to (speeds[it.name] ?: -1L) })
            store.setLastLiveCleanAt(entry.url, System.currentTimeMillis())
            if (kept.isEmpty()) {
                // 整源无成功频道（或整源拉取不到）：自动删源
                deletedSources++
                deletedChannels += removed.size
                store.addRemovedLiveSource(entry.url)
                if (entry.isLocal) runCatching {
                    File(context.filesDir, entry.url.removePrefix("local:")).delete()
                }
                remaining = remaining.filterNot { it.url == entry.url }
                store.removeLiveHealth(setOf(entry.url))
                keptBySource[entry.url] = emptyList()
            } else {
                keptChannels += kept.size
                deletedChannels += removed.size
                if (removed.isNotEmpty()) store.addRemovedChannels(entry.url, removed)
                if (entry.isLocal) withContext(Dispatchers.IO) {
                    runCatching {
                        File(context.filesDir, entry.url.removePrefix("local:"))
                            .writeText(cleanedM3u(kept), Charsets.UTF_8)
                    }
                }
                val okMs = kept.mapNotNull { speeds[it.name] }.filter { it >= 0 }.sorted()
                if (okMs.isNotEmpty()) store.saveLiveHealth(entry.url, okMs[okMs.size / 2])
                remaining = remaining.map {
                    if (it.url == entry.url) it.copy(channels = kept.size) else it
                }
                keptBySource[entry.url] = kept
            }
        }
        store.liveEntries = remaining
        if (store.activeLiveUrl !in remaining.map { it.url })
            store.activeLiveUrl = remaining.firstOrNull()?.url ?: ""
        val msg = "清理完成：删除无效频道 $deletedChannels 个" +
            (if (deletedSources > 0) "、删除无可用频道的源 $deletedSources 条" else "") +
            "，保留可用频道 $keptChannels 个"
        store.lastCleanMsg = msg
        return CleanResult(deletedChannels, deletedSources, keptChannels,
            message = msg, keptBySource = keptBySource)
    }

    /** 源列表一键测速：拉取延迟 + 抽测频道平均延迟，返回按速度排序的结果 */
    suspend fun speedTestSources(
        context: Context, store: Store, entries: List<LiveEntry>,
        onProgress: (String) -> Unit = {}
    ): List<Pair<LiveEntry, Long>> {
        val semaphore = Semaphore(2)
        val results = coroutineScope {
            entries.map { entry ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        onProgress("测速「${entry.name}」…")
                        val ms = runCatching {
                            val start = System.currentTimeMillis()
                            val raw = LiveProbe.fetchRaw(context, entry, 8000)
                            val fetchMs = System.currentTimeMillis() - start
                            val channels = filterRemoved(store, entry,
                                LiveParser.parse(raw, entry.name, entry.url))
                            if (channels.isEmpty()) throw IllegalStateException("无频道")
                            val sample = channels.shuffled().take(5)
                            val speeds = sample.map { probeChannel(it) }.filter { it >= 0 }
                            if (speeds.isEmpty()) throw IllegalStateException("频道全不可用")
                            fetchMs + speeds.average().toLong()
                        }.getOrDefault(-1L)
                        store.saveLiveHealth(entry.url, ms)
                        entry to ms
                    }
                }
            }.awaitAll()
        }
        return results.sortedWith(compareBy({ it.second < 0 }, { it.second }))
    }
}
