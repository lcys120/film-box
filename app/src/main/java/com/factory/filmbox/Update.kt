package com.factory.filmbox

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val apkName: String)

/** 应用内更新：查 GitHub Releases 最新版，下载 APK 调起系统安装 */
object AppUpdate {
    const val CURRENT = "1.5"
    private const val API = "https://api.github.com/repos/lcys120/film-box/releases/latest"

    fun isNewer(remote: String, current: String = CURRENT): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split(".")
            .map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val r = parts(remote); val c = parts(current)
        for (i in 0 until maxOf(r.size, c.size)) {
            val a = r.getOrElse(i) { 0 }; val b = c.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** 返回最新版信息；已是最新返回 null；失败抛异常由调用方人话提示 */
    fun check(): UpdateInfo? {
        val conn = URL(API).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000; conn.readTimeout = 15000
        conn.setRequestProperty("User-Agent", "FilmBox/$CURRENT")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        if (conn.responseCode !in 200..299) throw Exception("检查更新失败（${conn.responseCode}）")
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val tag = json.optString("tag_name").trim()
        if (tag.isBlank() || !isNewer(tag)) return null
        val assets = json.optJSONArray("assets")
        var apkUrl = ""; var apkName = "影视盒子$tag.apk"
        if (assets != null) for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            if (name.endsWith(".apk", true)) {
                apkUrl = a.optString("browser_download_url"); apkName = name; break
            }
        }
        if (apkUrl.isBlank()) throw Exception("新版 $tag 还没附 APK，稍后再试")
        val notes = json.optString("body").lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .take(12).joinToString("\n").take(800)
        return UpdateInfo(tag.removePrefix("v"), notes, apkUrl, apkName)
    }

    fun download(context: Context, info: UpdateInfo, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        val file = File(dir, "filmbox-${info.version}.apk")
        var current = info.apkUrl
        repeat(6) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000; conn.readTimeout = 60000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "FilmBox/$CURRENT")
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: throw Exception("下载跳转失败")
                conn.disconnect(); current = URL(URL(current), loc).toString(); return@repeat
            }
            if (code !in 200..299) throw Exception("下载失败（$code）")
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var done = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
            conn.disconnect()
            if (file.length() < 1_000_000) throw Exception("下载文件不完整，请重试")
            return file
        }
        throw Exception("下载跳转太多，请重试")
    }

    /** 调起系统安装；没开「安装未知应用」先引导去设置开 */
    fun install(context: Context, file: File): String? {
        if (Build.VERSION.SDK_INT >= 26 &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return "请先允许影视盒子「安装未知应用」，开好后回来再点一次下载安装。"
        }
        val uri = FileProvider.getUriForFile(
            context, context.packageName + ".fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return null
    }
}
