package com.factory.filmbox

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.graphics.Color as AndroidColor
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.util.Collections
import kotlin.concurrent.thread

/**
 * 手机推送配置/安装包到 TV：TV 端在局域网起一个临时 HTTP 服务，显示二维码；
 * 手机扫码后可用影视盒子一键推送配置或选安装包推送更新（含私人版，
 * 安装包只走局域网、不进公开仓库），或用浏览器打开地址粘贴/选包提交。
 * 只在局域网、带随机口令、10 分钟自动关闭，不上传云端；TV 收到安装包后
 * 校验包名/版本/签名并由用户在电视上确认才调起系统安装。
 */
object PushServer {
    private var server: ServerSocket? = null
    @Volatile private var running = false
    private var token = ""
    /** 本次服务的全部候选地址（二维码用第一个，其余供手机手动输入） */
    @Volatile var addressCandidates: List<String> = emptyList()
        private set
    val isRunning: Boolean get() = running && server?.isClosed == false

    /**
     * 选对局域网 IP：多网卡（Wi-Fi/有线/VPN/移动网）时优先 wlan/eth 的
     * 私有地址，排除 VPN/隧道/移动数据网卡——旧版随便拿第一个地址，
     * 二维码里可能是手机根本连不上的 IP，扫码打不开网页。
     */
    fun localIps(preferredIp: String? = null): List<String> {
        fun addrScore(ip: String): Int = when {
            ip.startsWith("192.168.") -> 40
            ip.startsWith("10.") -> 30
            ip.matches(Regex("172\\.(1[6-9]|2\\d|3[01])\\..*")) -> 20
            ip.startsWith("169.254.") -> -50
            else -> 0
        }
        fun ifaceScore(name: String): Int {
            val n = name.lowercase()
            return when {
                n.startsWith("wlan") || n.startsWith("eth") || n.startsWith("en") -> 40
                n.startsWith("ap") || n.contains("wifi") -> 30
                n.startsWith("tun") || n.startsWith("ppp") || n.contains("vpn") ||
                    n.startsWith("rmnet") || n.startsWith("ccmni") ||
                    n.startsWith("dummy") || n.startsWith("lo") -> -100
                else -> 0
            }
        }
        val scored = mutableListOf<Pair<String, Int>>()
        runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces())
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .forEach { iface ->
                    Collections.list(iface.inetAddresses)
                        .filterIsInstance<Inet4Address>()
                        .filter { it.isSiteLocalAddress && !it.isLoopbackAddress }
                        .forEach { addr ->
                            val ip = addr.hostAddress ?: return@forEach
                            var score = addrScore(ip) + ifaceScore(iface.name)
                            if (ip == preferredIp) score += 100
                            scored += ip to score
                        }
                }
        }
        if (preferredIp != null && scored.none { it.first == preferredIp } &&
            addrScore(preferredIp) > 0) scored += preferredIp to 100
        return scored.filter { it.second > -50 }
            .sortedByDescending { it.second }
            .map { it.first }.distinct()
    }

    fun localIp(preferredIp: String? = null): String? = localIps(preferredIp).firstOrNull()

    /** Wi-Fi 当前 IP（电视连 Wi-Fi 时最准，优先于网卡枚举猜测） */
    fun wifiIp(context: Context): String? = runCatching {
        val wm = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION") val raw = wm.connectionInfo?.ipAddress ?: 0
        if (raw == 0) null else listOf(
            raw and 0xFF, raw shr 8 and 0xFF, raw shr 16 and 0xFF, raw shr 24 and 0xFF
        ).joinToString(".")
    }.getOrNull()

    /**
     * 启动服务，返回手机要打开的地址；onPush 收到文本后返回给手机看的结果说明。
     * onApk 收到完整安装包文件后返回结果说明（校验/等待电视确认安装）；
     * onApkProgress 汇报接收进度（已收字节, 总字节）。
     */
    fun start(
        onPush: (String) -> String,
        apkDir: File? = null,
        onApk: ((File, String) -> String)? = null,
        onApkProgress: (Long, Long) -> Unit = { _, _ -> },
        preferredIp: String? = null
    ): String {
        stop()
        token = (100000..999999).random().toString()
        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress("0.0.0.0", 9978), 50)
            }
        } catch (e: Exception) {
            ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress("0.0.0.0", 0), 50)
            }
        }
        server = socket
        running = true
        val ips = localIps(preferredIp).ifEmpty { listOf("127.0.0.1") }
        addressCandidates = ips.map { "http://$it:${socket.localPort}/?t=$token" }
        val url = addressCandidates.first()
        thread(isDaemon = false, name = "push-server") {
            val deadline = System.currentTimeMillis() + 30 * 60 * 1000L
            socket.soTimeout = 1000
            while (running && System.currentTimeMillis() < deadline) {
                val client = try { socket.accept() } catch (e: Exception) {
                    if (socket.isClosed) break else continue
                }
                thread(isDaemon = true) {
                    runCatching { handle(client, onPush, apkDir, onApk, onApkProgress) }
                }
            }
            if (running) stop()
        }
        return url
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
    }

    private fun handle(
        client: Socket, onPush: (String) -> String,
        apkDir: File?, onApk: ((File, String) -> String)?,
        onApkProgress: (Long, Long) -> Unit
    ) {
        client.use { sock ->
            sock.soTimeout = 60000
            val input = sock.getInputStream()
            // 按字节读请求头，避免中文正文的字节数/字符数不一致把读取卡住
            val headerBytes = mutableListOf<Byte>()
            var matched = 0
            while (headerBytes.size < 65536) {
                val b = input.read()
                if (b < 0) break
                headerBytes.add(b.toByte())
                matched = when {
                    matched == 0 && b == '\r'.code -> 1
                    matched == 1 && b == '\n'.code -> 2
                    matched == 2 && b == '\r'.code -> 3
                    matched == 3 && b == '\n'.code -> 4
                    // 兼容只发 \n\n 的浏览器/工具
                    matched == 0 && b == '\n'.code -> 5
                    matched == 5 && b == '\n'.code -> 4
                    b == '\r'.code -> 1
                    b == '\n'.code -> 5
                    else -> 0
                }
                if (matched == 4) break
            }
            val header = String(headerBytes.toByteArray(), Charsets.UTF_8)
            val lines = header.lines()
            val parts = lines.firstOrNull()?.split(" ") ?: return
                        val method = parts.getOrNull(0) ?: "GET"
            var path = parts.getOrNull(1) ?: "/"
            // 兼容代理式绝对地址请求行 http://ip:port/?t=...
            if (path.startsWith("http://") || path.startsWith("https://")) {
                path = runCatching {
                    val u = URL(path)
                    u.path.ifBlank { "/" } + (u.query?.let { "?$it" } ?: "")
                }.getOrDefault("/")
            }
            if (path.startsWith("/favicon.ico")) {
                sock.getOutputStream().write(
                    "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        .toByteArray(Charsets.UTF_8))
                return
            }
            // 部分手机浏览器上传前等 100-continue，不回应就一直卡着打不开/传不动
            if (lines.any { it.lowercase().startsWith("expect:") &&
                    it.contains("100-continue", true) }) {
                sock.getOutputStream().apply {
                    write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.UTF_8))
                    flush()
                }
            }
            val chunked = lines.any {
                it.lowercase().startsWith("transfer-encoding:") &&
                    it.contains("chunked", true)
            }
            val bodyInput: InputStream = if (chunked) ChunkedInputStream(input) else input
            val contentLength = lines.firstOrNull {
                it.lowercase().startsWith("content-length:")
            }?.substringAfter(":")?.trim()?.toLongOrNull() ?: 0L
            // 安装包推送：流式落盘 + 进度汇报，不整包进内存
            if (method == "POST" && path.startsWith("/apk")) {
                val html = receiveApk(path, bodyInput, if (chunked) -1L else contentLength, apkDir, onApk, onApkProgress)
                val bytes = html.toByteArray(Charsets.UTF_8)
                val out = sock.getOutputStream()
                out.write(
                    ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
                        .toByteArray(Charsets.UTF_8)
                )
                out.write(bytes); out.flush()
                return
            }
            val bodyBytes = if (chunked) {
                val buf = java.io.ByteArrayOutputStream()
                val tmp = ByteArray(8192)
                while (buf.size() < 2_000_000) {
                    val n = bodyInput.read(tmp)
                    if (n < 0) break
                    buf.write(tmp, 0, n)
                }
                buf.toByteArray()
            } else {
                val arr = ByteArray(contentLength.coerceAtMost(2_000_000L).toInt())
                var read = 0
                while (read < arr.size) {
                    val n = bodyInput.read(arr, read, arr.size - read)
                    if (n < 0) break
                    read += n
                }
                arr.copyOf(read)
            }
            val read = bodyBytes.size
            val body = String(bodyBytes, 0, read, Charsets.UTF_8)
            val ok = path.contains("t=$token")
            val html = when {
                !ok -> page("口令不对", "请重新扫描电视上的二维码。")
                method == "POST" && path.startsWith("/push") -> {
                    val content = extractContent(body)
                    if (content.isBlank()) page("没收到内容", "粘贴配置地址或整份源清单后再推送。")
                    else page("推送完成", escape(onPush(content)))
                }
                else -> formPage()
            }
            val bytes = html.toByteArray(Charsets.UTF_8)
            val out = sock.getOutputStream()
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
                    .toByteArray(Charsets.UTF_8)
            )
            out.write(bytes)
            out.flush()
        }
    }

    private fun receiveApk(
        path: String, input: InputStream, contentLength: Long,
        apkDir: File?, onApk: ((File, String) -> String)?,
        onApkProgress: (Long, Long) -> Unit
    ): String {
        if (!path.contains("t=$token")) return page("口令不对", "请重新扫描电视上的二维码。")
        if (apkDir == null || onApk == null)
            return page("电视未开启接收", "请在电视上打开「手机推送」页面后再推送安装包。")
        if (contentLength in 0 until 1_000_000L || contentLength > 400_000_000L)
            return page("安装包大小不对", "文件大小异常（${contentLength / 1024} KB），确认选的是影视盒子安装包后重试。")
        val rawName = path.substringAfter("name=", "").substringBefore("&")
        val name = runCatching { URLDecoder.decode(rawName, "UTF-8") }
            .getOrDefault("").ifBlank { "影视盒子安装包.apk" }
        apkDir.mkdirs()
        val part = File(apkDir, "pushed-update.apk.part")
        val dest = File(apkDir, "pushed-update.apk")
        var received = 0L
        var lastReport = 0L
        try {
            part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (contentLength < 0 || received < contentLength) {
                    val want = if (contentLength < 0) buf.size
                        else minOf(buf.size.toLong(), contentLength - received).toInt()
                    val n = input.read(buf, 0, want)
                    if (n < 0) break
                    out.write(buf, 0, n); received += n
                    if (received > 400_000_000L) throw IllegalStateException("文件过大")
                    val now = System.currentTimeMillis()
                    if (now - lastReport >= 300 || received == contentLength) {
                        lastReport = now
                        onApkProgress(received, contentLength)
                    }
                }
            }
        } catch (e: Exception) {
            part.delete()
            return page("推送中断", "接收安装包时中断：${e.message ?: "网络问题"}。确认手机和电视同一 Wi-Fi 后重试。")
        }
        if (received < 1_000_000L || (contentLength > 0 && received < contentLength)) {
            part.delete()
            return page("推送不完整", "只收到 $received 字节，请确认选的是安装包后重试。")
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) { part.copyTo(dest, overwrite = true); part.delete() }
        return page("安装包已送达电视", escape(onApk(dest, name)))
    }

    private fun extractContent(body: String): String {
        val trimmed = body.trim()
        if (!trimmed.contains("content=")) return trimmed
        return trimmed.split("&").firstOrNull { it.startsWith("content=") }
            ?.substringAfter("content=")
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            ?.trim().orEmpty()
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\n", "<br>")

    private fun page(title: String, body: String) = """
        <!DOCTYPE html><html lang="zh"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>影视盒子 · 推送配置</title><style>
        body{font-family:sans-serif;background:#0E1220;color:#F2F4FA;margin:0;padding:24px}
        .card{max-width:560px;margin:40px auto;background:#1A2136;border-radius:16px;padding:24px}
        h1{color:#F5B544;font-size:22px} p{line-height:1.7;color:#C9D2E8}
        </style></head><body><div class="card"><h1>$title</h1><p>$body</p>
        <p>回到电视上看看，配置已经在导入了。</p></div></body></html>
    """.trimIndent()

    private fun formPage() = """
        <!DOCTYPE html><html lang="zh"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>影视盒子 · 推送配置到 TV</title><style>
        body{font-family:sans-serif;background:#0E1220;color:#F2F4FA;margin:0;padding:24px}
        .card{max-width:560px;margin:24px auto;background:#1A2136;border-radius:16px;padding:24px}
        h1{color:#F5B544;font-size:22px} p{line-height:1.7;color:#C9D2E8;font-size:14px}
        textarea{width:100%;box-sizing:border-box;min-height:180px;border-radius:10px;
        border:1px solid #39466B;background:#0E1220;color:#F2F4FA;padding:12px;font-size:15px}
        button{width:100%;margin-top:14px;padding:14px;border:0;border-radius:10px;
        background:#F5B544;color:#1A1405;font-size:17px;font-weight:bold}
        </style></head><body><div class="card">
        <h1>推送配置到 TV</h1>
        <p>粘贴单条配置地址，或整份源清单（名称+地址，一行一条，多仓在前），点推送就到电视上。只走局域网，不上传云端。打不开或选不了文件时，换手机自带浏览器打开本页，或用影视盒子扫码推送；确认手机和电视连同一个 Wi-Fi（不要用流量/访客网络）。</p>
        <form method="post" action="/push?t=$token">
        <textarea name="content" placeholder="配置地址，或整份源清单"></textarea>
        <button type="submit">推送配置到电视</button></form>
        <h1 style="margin-top:28px">推送安装包更新到 TV</h1>
        <p>选影视盒子安装包（含私人版）推送到电视，电视校验后点确认安装，覆盖升级保留已保存的源和配置。只走局域网，不上传云端。</p>
        <input type="file" id="apk" accept=".apk,application/vnd.android.package-archive"
          style="width:100%;box-sizing:border-box;color:#F2F4FA">
        <button id="send" type="button">推送安装包到电视</button>
        <p id="prog"></p>
        <script>
        document.getElementById('send').onclick=function(){
          var f=document.getElementById('apk').files[0];
          var prog=document.getElementById('prog');
          if(!f){prog.textContent='先选安装包文件';return;}
          var xhr=new XMLHttpRequest();
          xhr.open('POST','/apk?t=$token&name='+encodeURIComponent(f.name));
          xhr.setRequestHeader('Content-Type','application/vnd.android.package-archive');
          xhr.upload.onprogress=function(e){
            if(e.lengthComputable) prog.textContent='推送中 '+Math.round(e.loaded*100/e.total)+'%';
          };
          xhr.onload=function(){document.open();document.write(xhr.responseText);document.close();};
          xhr.onerror=function(){prog.textContent='推送失败，确认手机和电视同一 Wi-Fi、电视推送页还开着';};
          xhr.send(f);
        };
        </script>
        </div></body></html>
    """.trimIndent()
}

/** 手机端：把文本推送到电视的推送地址，返回电视回的结果说明。 */
fun pushToTv(pushUrl: String, text: String): String {
    val base = pushUrl.substringBefore("?")
    val token = pushUrl.substringAfter("t=", "")
    val conn = (URL("$base/push?t=$token".replace("//push", "/push"))
        .openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 8000
        readTimeout = 15000
        doOutput = true
        setRequestProperty("Content-Type", "text/plain; charset=utf-8")
    }
    conn.outputStream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    val code = conn.responseCode
    val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
        ?.bufferedReader()?.readText().orEmpty()
    conn.disconnect()
    if (code !in 200..299) throw IllegalStateException("电视返回 HTTP $code")
    return resp.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
}

/** 手机端：把选好的安装包推送到电视，带进度；返回电视回的结果说明。 */
fun pushApkToTv(
    pushUrl: String, name: String, size: Long,
    openStream: () -> InputStream?,
    onProgress: (Long, Long) -> Unit = { _, _ -> }
): String {
    val base = pushUrl.substringBefore("?")
    val token = pushUrl.substringAfter("t=", "")
    val encodedName = java.net.URLEncoder.encode(name, "UTF-8")
    val conn = (URL("$base/apk?t=$token&name=$encodedName".replace("//apk", "/apk"))
        .openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 8000
        readTimeout = 120000
        doOutput = true
        setRequestProperty("Content-Type", "application/vnd.android.package-archive")
        if (size > 0) setFixedLengthStreamingMode(size)
        else setChunkedStreamingMode(64 * 1024)
    }
    val input = openStream() ?: throw IllegalStateException("安装包文件读不到，重新选一次")
    input.use { ins ->
        conn.outputStream.use { out ->
            val buf = ByteArray(64 * 1024)
            var sent = 0L
            var lastReport = 0L
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                out.write(buf, 0, n); sent += n
                val now = System.currentTimeMillis()
                if (now - lastReport >= 300 || sent == size) {
                    lastReport = now
                    onProgress(sent, size)
                }
            }
            out.flush()
        }
    }
    val code = conn.responseCode
    val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
        ?.bufferedReader()?.readText().orEmpty()
    conn.disconnect()
    if (code !in 200..299) throw IllegalStateException("电视返回 HTTP $code")
    return resp.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
}

fun qrBitmap(text: String, size: Int = 640): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size)
        bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
    return bmp
}

/** HTTP chunked 请求体解码（部分手机浏览器上传走 chunked） */
class ChunkedInputStream(private val input: InputStream) : InputStream() {
    private var remainingInChunk = 0L
    private var finished = false

    private fun readLine(): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun nextChunk(): Boolean {
        if (finished) return false
        val size = readLine().substringBefore(";").trim()
            .toLongOrNull(16) ?: 0L
        if (size <= 0L) {
            // 读完尾部头
            while (true) { if (readLine().isEmpty()) break }
            finished = true
            return false
        }
        remainingInChunk = size
        return true
    }

    override fun read(): Int {
        val buf = ByteArray(1)
        val n = read(buf, 0, 1)
        return if (n < 0) -1 else buf[0].toInt() and 0xFF
    }

    override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (remainingInChunk == 0L && !nextChunk()) return -1
        val want = minOf(len.toLong(), remainingInChunk).toInt()
        val n = input.read(buf, off, want)
        if (n < 0) { finished = true; return -1 }
        remainingInChunk -= n
        if (remainingInChunk == 0L) readLine() // 块尾 CRLF
        return n
    }
}

/** 推送接收保活前台服务：接收页打开期间防系统杀进程导致二维码网页打不开 */
class PushKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channelId = "push_receive"
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(channelId, "推送接收",
                    NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, channelId) else Notification.Builder(this)
        val notification = builder
            .setContentTitle("影视盒子推送接收中")
            .setContentText("手机扫码推送配置/安装包，接收页关闭后自动停止")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(9978, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(9978, notification)
            }
        }
        return START_STICKY
    }
}

private var pushWakeLock: PowerManager.WakeLock? = null
private var pushWifiLock: WifiManager.WifiLock? = null

/** 开保活：前台服务 + CPU/Wi-Fi 锁（失败不影响推送本身） */
fun startPushKeepAlive(context: Context) {
    runCatching {
        val intent = Intent(context, PushKeepAliveService::class.java)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
        else context.startService(intent)
    }
    runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pushWakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "filmbox:push").apply {
            setReferenceCounted(false); acquire(35 * 60 * 1000L)
        }
    }
    runCatching {
        val wm = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        pushWifiLock = wm.createWifiLock(
            WifiManager.WIFI_MODE_FULL_HIGH_PERF, "filmbox:push").apply {
            setReferenceCounted(false); acquire()
        }
    }
}

fun stopPushKeepAlive(context: Context) {
    runCatching { context.stopService(Intent(context, PushKeepAliveService::class.java)) }
    runCatching { if (pushWakeLock?.isHeld == true) pushWakeLock?.release() }
    runCatching { if (pushWifiLock?.isHeld == true) pushWifiLock?.release() }
    pushWakeLock = null; pushWifiLock = null
}
