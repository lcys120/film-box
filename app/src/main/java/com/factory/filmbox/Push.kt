package com.factory.filmbox

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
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
 * 手机推送配置到 TV：TV 端在局域网起一个临时 HTTP 服务，显示二维码；
 * 手机扫码后可用影视盒子一键推送，或用浏览器打开地址粘贴提交。
 * 只在局域网、带随机口令、10 分钟自动关闭，不上传云端。
 */
object PushServer {
    private var server: ServerSocket? = null
    @Volatile private var running = false
    private var token = ""

    fun localIp(): String? {
        val ifaces = Collections.list(NetworkInterface.getNetworkInterfaces())
        val addrs = ifaces.filter { it.isUp && !it.isLoopback }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
        return (addrs.firstOrNull { it.hostAddress?.startsWith("192.168.") == true }
            ?: addrs.firstOrNull())?.hostAddress
    }

    /** 启动服务，返回手机要打开的地址；onPush 收到文本后返回给手机看的结果说明。 */
    fun start(onPush: (String) -> String): String {
        stop()
        token = (100000..999999).random().toString()
        val socket = try { ServerSocket(9978) } catch (e: Exception) { ServerSocket(0) }
        server = socket
        running = true
        val ip = localIp() ?: "127.0.0.1"
        val url = "http://$ip:${socket.localPort}/?t=$token"
        thread(isDaemon = true, name = "push-server") {
            val deadline = System.currentTimeMillis() + 10 * 60 * 1000L
            socket.soTimeout = 1000
            while (running && System.currentTimeMillis() < deadline) {
                val client = try { socket.accept() } catch (e: Exception) { continue }
                thread(isDaemon = true) { runCatching { handle(client, onPush) } }
            }
            stop()
        }
        return url
    }

    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
    }

    private fun handle(client: Socket, onPush: (String) -> String) {
        client.use { sock ->
            sock.soTimeout = 15000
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
                    else -> 0
                }
                if (matched == 4) break
            }
            val header = String(headerBytes.toByteArray(), Charsets.UTF_8)
            val lines = header.lines()
            val parts = lines.firstOrNull()?.split(" ") ?: return
            val method = parts.getOrNull(0) ?: "GET"
            val path = parts.getOrNull(1) ?: "/"
            val contentLength = lines.firstOrNull {
                it.lowercase().startsWith("content-length:")
            }?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
            val bodyBytes = ByteArray(contentLength.coerceAtMost(2_000_000))
            var read = 0
            while (read < bodyBytes.size) {
                val n = input.read(bodyBytes, read, bodyBytes.size - read)
                if (n < 0) break
                read += n
            }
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
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                    .toByteArray(Charsets.UTF_8)
            )
            out.write(bytes)
            out.flush()
        }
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
        <p>粘贴单条配置地址，或整份源清单（名称+地址，一行一条，多仓在前），点推送就到电视上。只走局域网，不上传云端。</p>
        <form method="post" action="/push?t=$token">
        <textarea name="content" placeholder="配置地址，或整份源清单"></textarea>
        <button type="submit">推送到电视</button></form>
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

fun qrBitmap(text: String, size: Int = 640): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size)
        bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
    return bmp
}
