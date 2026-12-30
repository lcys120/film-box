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
    /** 真实版本号读系统 versionName，绝不写死（旧版写死 1.8 导致装了新版仍显示旧版、反复弹窗） */
    @Volatile private var cachedCurrent: String? = null
    fun currentVersion(context: Context): String =
        cachedCurrent ?: runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() }?.also { cachedCurrent = it } ?: "0"
    private const val API = "https://api.github.com/repos/lcys120/film-box/releases/latest"
    private const val LATEST_PAGE = "https://github.com/lcys120/film-box/releases/latest"

    fun isNewer(remote: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split(".")
            .map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val r = parts(remote); val c = parts(current)
        for (i in 0 until maxOf(r.size, c.size)) {
            val a = r.getOrElse(i) { 0 }; val b = c.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** 从 releases/latest 重定向地址里取 tag，如 .../releases/tag/v1.6 -> v1.6 */
    fun tagFromLocation(location: String?): String? =
        location?.substringAfter("/releases/tag/", "")?.substringBefore("?")
            ?.substringBefore("/")?.trim()?.takeIf { it.isNotBlank() }

    private fun open(url: String, follow: Boolean = true): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000; conn.readTimeout = 7000
        conn.instanceFollowRedirects = follow
        conn.setRequestProperty("User-Agent", "FilmBox")
        return conn
    }

    /**
     * 返回最新版信息；已是最新返回 null；两条通道都失败才抛异常（带原因）。
     * API 与发布页重定向两通道并行竞速，先成功者胜（旧版串行等 API 超时
     * 最长 20 秒才走备用，弹窗来得慢）。
     */
    fun check(context: Context): UpdateInfo? {
        val current = currentVersion(context)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val futures = listOf(
                pool.submit<UpdateInfo?> { checkViaApi(current) },
                pool.submit<UpdateInfo?> { checkViaRedirect(current) }
            )
            val errors = mutableListOf<String>()
            val deadline = System.currentTimeMillis() + 10000
            var pending = futures.toMutableList()
            while (pending.isNotEmpty() && System.currentTimeMillis() < deadline) {
                val done = pending.filter { it.isDone }
                if (done.isEmpty()) { Thread.sleep(60); continue }
                for (f in done) {
                    pending.remove(f)
                    try {
                        // 任一通道成功即采用（null=已是最新）
                        return f.get()
                    } catch (e: Exception) {
                        errors += (e.cause?.message ?: e.message ?: "通道失败")
                    }
                }
            }
            if (errors.size < 2 && pending.isNotEmpty())
                errors += "检查超时"
            throw Exception("连不上更新服务器（${errors.joinToString("；")}），" +
                "检查网络后点「检查更新」重试")
        } finally {
            pool.shutdownNow()
        }
    }

    private fun checkViaApi(current: String): UpdateInfo? {
        val conn = open(API)
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        if (conn.responseCode !in 200..299)
            throw Exception("API 检查失败（${conn.responseCode}）")
        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val tag = json.optString("tag_name").trim()
        if (tag.isBlank()) throw Exception("没拿到最新版本号")
        if (!isNewer(tag, current)) return null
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

    private fun checkViaRedirect(current: String): UpdateInfo? {
        val conn = open(LATEST_PAGE, follow = false)
        val tag = tagFromLocation(conn.getHeaderField("Location"))
            ?: throw Exception("备用通道没拿到版本号（${conn.responseCode}）")
        conn.disconnect()
        if (!isNewer(tag, current)) return null
        val ver = tag.removePrefix("v")
        return UpdateInfo(
            ver,
            "发现新版 v$ver，点「下载并安装」自动下载升级，配置和记录不丢。",
            "https://github.com/lcys120/film-box/releases/download/$tag/v$ver.apk",
            "v$ver.apk"
        )
    }

    /** 下载通道：直链 + GitHub 镜像，测速选快、失败换通道、断点续传 */
    private fun channels(url: String): List<Pair<String, String>> {
        val list = mutableListOf("直链" to url)
        if (url.contains("github.com")) {
            list += "镜像1" to "https://gh-proxy.com/$url"
            list += "镜像2" to "https://ghfast.top/$url"
            list += "镜像3" to "https://mirror.ghproxy.com/$url"
            list += "镜像4" to "https://gh-proxy.org/$url"
        }
        return list
    }

    private fun probe(url: String): Long {
        val t0 = System.currentTimeMillis()
        var current = url
        repeat(6) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 3000; conn.readTimeout = 4000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "FilmBox")
            conn.setRequestProperty("Range", "bytes=0-8191")
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: return Long.MAX_VALUE
                conn.disconnect(); current = URL(URL(current), loc).toString(); return@repeat
            }
            if (code !in 200..299) { conn.disconnect(); return Long.MAX_VALUE }
            conn.inputStream.use { it.read(ByteArray(8192)) }
            conn.disconnect()
            return System.currentTimeMillis() - t0
        }
        return Long.MAX_VALUE
    }

    fun download(
        context: Context, info: UpdateInfo,
        isCancelled: () -> Boolean = { false },
        onProgress: (percent: Int, speedKBps: Long, channel: String) -> Unit
    ): File {
        val dir = File(context.cacheDir, "update").apply { mkdirs() }
        val file = File(dir, "filmbox-${info.version}.apk")
        val part = File(dir, "filmbox-${info.version}.part")
        // 已下好且版本校验通过直接用
        if (file.length() > 1_000_000 && verifyApk(context, file, info.version)) return file
        onProgress(0, 0, "选最快通道")
        // 多通道并行测速选快（旧版串行逐个探，慢通道拖住整轮下载）
        val chans = channels(info.apkUrl)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(chans.size)
        val ranked = try {
            chans.map { ch -> pool.submit<Pair<Pair<String, String>, Long>> {
                ch to probe(ch.second) } }
                .map { runCatching { it.get(8, java.util.concurrent.TimeUnit.SECONDS) }
                    .getOrElse { chans[0] to Long.MAX_VALUE } }
                .distinctBy { it.first.first }
                .sortedBy { it.second }
        } finally { pool.shutdownNow() }
        val channelErrors = mutableListOf<String>()
        var lastError: Exception? = null
        for ((channel, _) in ranked) {
            if (isCancelled()) throw Exception("已取消下载")
            try {
                downloadFrom(channel.second, part, isCancelled) { pct, speed ->
                    onProgress(pct, speed, channel.first)
                }
                if (part.length() < 1_000_000) throw Exception("下载文件不完整")
                if (!verifyApk(context, part, info.version)) {
                    part.delete()
                    throw Exception("下载的不是 v${info.version}，换通道重下")
                }
                if (file.exists()) file.delete()
                if (!part.renameTo(file)) { part.copyTo(file, overwrite = true); part.delete() }
                onProgress(100, 0, channel.first)
                return file
            } catch (e: Exception) {
                if (isCancelled()) throw e
                lastError = e
                channelErrors += "${channel.first}：${e.message ?: "失败"}"
            }
        }
        throw Exception("全部通道下载失败（${channelErrors.joinToString("；").take(220)}），" +
            "检查网络后点「重试下载」")
    }

    private fun downloadFrom(
        startUrl: String, part: File, isCancelled: () -> Boolean,
        onProgress: (Int, Long) -> Unit
    ) {
        var current = startUrl
        repeat(6) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000; conn.readTimeout = 30000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "FilmBox")
            val existing = if (part.exists()) part.length() else 0L
            if (existing > 0) conn.setRequestProperty("Range", "bytes=$existing-")
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location") ?: throw Exception("下载跳转失败")
                conn.disconnect(); current = URL(URL(current), loc).toString(); return@repeat
            }
            if (code == 416) { conn.disconnect(); return }
            if (code !in 200..299) { conn.disconnect(); throw Exception("下载失败（$code）") }
            val resumed = code == 206 && existing > 0
            var done = if (resumed) existing else 0L
            val total = if (conn.contentLengthLong > 0) done + conn.contentLengthLong else -1L
            var lastReport = 0L; var lastBytes = done; var lastAt = System.currentTimeMillis()
            conn.inputStream.use { input ->
                java.io.FileOutputStream(part, resumed).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw Exception("已取消下载")
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 250) {
                            lastReport = now
                            // 窗口速度（近 250ms 实际速度），不是全程平均，TV 上看得真实
                            val speed = (done - lastBytes) * 1000 /
                                maxOf(1L, now - lastAt) / 1024
                            lastBytes = done; lastAt = now
                            onProgress(if (total > 0) (done * 100 / total).toInt() else 0, speed)
                        }
                    }
                }
            }
            conn.disconnect()
            if (total > 0 && done < total) throw Exception("下载中断，可断点续传")
            return
        }
        throw Exception("下载跳转太多")
    }

    /** 校验下载包包名与版本号，防止装到旧包/错包 */
    fun verifyApk(context: Context, file: File, expectVersion: String): Boolean =
        runCatching {
            val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                ?: return false
            info.packageName == context.packageName &&
                info.versionName?.removePrefix("v") == expectVersion.removePrefix("v")
        }.getOrDefault(false)

    /**
     * 校验手机推送过来的安装包：必须是影视盒子本包、同签名、版本不低于当前。
     * 返回 null 表示可安装；否则返回拒绝原因（电视上显示，不调起安装）。
     */
    fun inspectPushedApk(context: Context, file: File): String? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28)
            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") android.content.pm.PackageManager.GET_SIGNATURES
        val info = runCatching { pm.getPackageArchiveInfo(file.absolutePath, flags) }
            .getOrNull() ?: return "不是有效的安装包，确认选的是影视盒子 APK 后重试"
        if (info.packageName != context.packageName)
            return "这不是影视盒子的安装包（${info.packageName}），已拒绝"
        val ver = info.versionName?.removePrefix("v").orEmpty()
        val current = currentVersion(context)
        if (ver.isBlank()) return "安装包版本号读不到，已拒绝"
        if (isNewer(current, ver))
            return "推送的是旧版 v$ver，电视上已是 v$current，已拒绝降级"
        fun certs(pi: android.content.pm.PackageInfo): Set<String> =
            if (Build.VERSION.SDK_INT >= 28) {
                pi.signingInfo?.apkContentsSigners
                    ?.map { it.toByteArray().contentHashCode().toString() }?.toSet()
                    ?: emptySet()
            } else {
                @Suppress("DEPRECATION")
                pi.signatures?.map { it.toByteArray().contentHashCode().toString() }
                    ?.toSet() ?: emptySet()
            }
        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }
            .getOrNull()
        if (installed != null) {
            val a = certs(info); val b = certs(installed)
            if (a.isNotEmpty() && b.isNotEmpty() && a != b)
                return "安装包签名与电视上现装版不一致，覆盖安装会被系统拒绝，已拦截"
        }
        return null
    }

    fun pushedApkVersion(context: Context, file: File): String =
        runCatching {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                ?.versionName?.removePrefix("v").orEmpty()
        }.getOrDefault("")

    /**
     * 调起系统安装；任何失败都返回原因字符串由界面显示，绝不抛异常闪退。
     * 返回 null 表示已调起系统安装弹窗。
     * v2.7 修 TV 推送点安装闪退：推送包目录未进 FileProvider 白名单时
     * getUriForFile 抛 IllegalArgumentException 且无人接住。
     */
    fun install(context: Context, file: File): String? {
        // 1) 包文件本身先验：不存在/空文件/读不到包信息就说明原因，不调安装
        if (!file.exists() || file.length() <= 0L)
            return "安装包文件不在了或已损坏（${file.name}），请重新推送/下载后再点安装。"
        val archive = runCatching {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
        }.getOrNull()
            ?: return "这个文件读不出安装包信息，可能没传完整，请重新推送/下载后再点安装。"
        if (archive.packageName != context.packageName)
            return "这不是影视盒子的安装包（${archive.packageName}），已取消安装。"

        // 2) 未知来源权限：没开先引导；TV 上该设置页可能不存在，逐级兜底不闪退
        if (Build.VERSION.SDK_INT >= 26 &&
            runCatching { !context.packageManager.canRequestPackageInstalls() }
                .getOrDefault(false)
        ) {
            val opened = listOf(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.packageName)),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.packageName)),
                Intent(Settings.ACTION_SETTINGS)
            ).any { intent ->
                runCatching {
                    context.startActivity(
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
            }
            return if (opened)
                "请先允许影视盒子「安装未知应用」，开好后回来再点一次安装（安装包还在，不用重新推送）。"
            else
                "电视没允许「安装未知应用」，且打不开对应设置页。请在电视设置里找到影视盒子，允许安装未知应用后再点安装。"
        }

        // 3) FileProvider 授权 + 调系统安装器；失败换备用 Intent，再失败报原因
        val uri = runCatching {
            FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", file)
        }.getOrElse {
            return "安装包路径授权失败：${it.message ?: it.javaClass.simpleName}。请重新推送后再点安装。"
        }
        val mime = "application/vnd.android.package-archive"
        val attempts = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime),
            @Suppress("DEPRECATION")
            Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, mime)
        )
        var lastError: String? = null
        for (intent in attempts) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.clipData = android.content.ClipData.newRawUri("", uri)
            // 显式给系统安装器读权限，部分 TV 固件不认 FLAG_GRANT
            runCatching {
                context.packageManager.queryIntentActivities(intent, 0)
                    .forEach { ri ->
                        context.grantUriPermission(ri.activityInfo.packageName, uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
            }
            val r = runCatching { context.startActivity(intent) }
            if (r.isSuccess) return null
            lastError = r.exceptionOrNull()?.let {
                it.message ?: it.javaClass.simpleName
            }
        }
        return "调不起系统安装器：${lastError ?: "未知原因"}。" +
            "请确认电视允许安装未知应用，或用 U 盘/文件管理器手动打开安装包安装。"
    }
}
