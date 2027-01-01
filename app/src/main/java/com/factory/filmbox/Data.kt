package com.factory.filmbox

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream

// ---------------------------------------------------------------------------
// 影视盒子 data layer (original clean-room implementation).
// The app ships as an empty shell: no content sources are bundled. The user
// imports their own TVBox/CatVod-style config URL, exactly like the ecosystem
// this app is compatible with. Supported site types in v1:
//   type 1 = CMS JSON API (api.php/provide/vod style)
//   type 0 = CMS XML API  (basic parsing)
//   type 3 = spider/JS    (JS engine + jar spider, see Engine.kt)
// ---------------------------------------------------------------------------


/** 成人内容过滤（默认开，设置可关）：导入配置/源清单/直播时自动剔除
 *  名称、key 或地址命中成人关键词与成人分区标记的站点、直播源、解析与频道。 */
object AdultFilter {
    @Volatile var enabled: Boolean = true
    private val keywords = listOf(
        "1024核工厂",
        "18+",
        "18禁",
        "91av",
        "91porn",
        "91rb",
        "91制片",
        "91麻豆",
        "98资源",
        "adult",
        "avgle",
        "avstar",
        "av女",
        "av片",
        "a片",
        "beeg",
        "bongacams",
        "boyfriend",
        "brazzers",
        "cam4",
        "camgirl",
        "chaturbate",
        "cosplay福利",
        "dsys",
        "eporner",
        "erotic",
        "evilangel",
        "fansly",
        "fc2",
        "fullhd",
        "gay porn",
        "haijiao",
        "hentai",
        "hustler",
        "jable",
        "jav",
        "jav36",
        "javbus",
        "javdb",
        "lesbian porn",
        "lsb资源",
        "missav",
        "momo",
        "netflav",
        "njav",
        "ntr",
        "nude",
        "onlyfans",
        "patreon福利",
        "playboy",
        "porn",
        "pornhub",
        "r18",
        "redtube",
        "sex",
        "shemale",
        "sis001",
        "sm调教",
        "spankbang",
        "stripchat",
        "striptease",
        "supjav",
        "swag",
        "t66y",
        "thisav",
        "trans porn",
        "tube8",
        "twojav",
        "webcam girl",
        "xnxx",
        "xvideos",
        "xxx",
        "youporn",
        "一夜情",
        "三级片",
        "丝袜",
        "主播直播",
        "乐播资源",
        "人妻",
        "优质资源",
        "会所嫩模",
        "伦理",
        "做爱",
        "偷拍",
        "催眠",
        "写真",
        "制服诱惑",
        "午夜剧场",
        "嘿嘿资源",
        "国产资源",
        "夜总会",
        "大地资源",
        "天美传媒",
        "套图",
        "女仆",
        "女优",
        "嫖娼",
        "嫩模",
        "学生妹",
        "少妇",
        "幸福资源",
        "幼女",
        "快车资源",
        "性吧",
        "性爱",
        "情色",
        "成人",
        "护士",
        "捆绑",
        "无码",
        "星空传媒",
        "春宫",
        "有码",
        "杏吧",
        "极品资源",
        "果冻传媒",
        "桃色",
        "桃花族",
        "桃花资源",
        "森林资源",
        "榴社区",
        "泥视频",
        "海角社区",
        "淫",
        "淫妻",
        "激情片",
        "火速资源",
        "熟女",
        "爱城",
        "玩偶",
        "玩具社区",
        "电车",
        "男优",
        "痴汉",
        "白嫖资源",
        "百花资源",
        "皇家华人",
        "直播秀",
        "看资源",
        "禁果",
        "禁片",
        "福利",
        "福利姬",
        "秀场",
        "私人资源",
        "私房",
        "空姐",
        "第一会所",
        "精品资源",
        "约炮",
        "绿帽",
        "网红主播",
        "美女直播",
        "美少女资源",
        "老司机",
        "肉番",
        "自慰",
        "色情",
        "色花堂",
        "艳情",
        "草榴",
        "萝莉",
        "蜜桃",
        "蜜桃传媒",
        "裸",
        "调教",
        "里番",
        "限制级",
        "风月",
        "飘零资源",
        "香奶",
        "香蕉资源",
        "骚",
        "麻豆",
        "麻豆传媒",
        "黄片",
        "黄色",
        "👭",
        "💞",
        "🔞"
    )
    fun isAdult(vararg texts: String?): Boolean {
        if (!enabled) return false
        val s = texts.filterNotNull().joinToString(" ").lowercase()
        if (s.isBlank()) return false
        for (kw in keywords) {
            val k = kw.lowercase()
            if (k.length <= 3 && k.all { it.code < 128 }) {
                if (Regex("(?<![a-z])" + Regex.escape(k) + "(?![a-z])").containsMatchIn(s))
                    return true
            } else if (k in s) return true
        }
        return false
    }
}

data class Site(
    val key: String,
    val name: String,
    val type: Int,
    val api: String,
    val searchable: Boolean = true,
    val categories: List<String> = emptyList(),
    val ext: String = "",
    val jar: String = ""
)

data class LiveSource(val name: String, val url: String, val epg: String = "")

/** 用户自己保存的直播源。url 以 local: 开头表示整份播放列表存在本机文件里。 */
data class LiveEntry(
    val name: String, val url: String, val epg: String = "", val channels: Int = -1
) {
    val isLocal: Boolean get() = url.startsWith("local:")
}

data class BoxConfig(
    val url: String,
    val name: String,
    val sites: List<Site>,
    val lives: List<LiveSource>,
    val wallpaper: String = "",
    val spider: String = "",
    val parses: List<Pair<String, String>> = emptyList()
)

data class Category(val id: String, val name: String)

data class Vod(
    val id: String,
    val name: String,
    val pic: String = "",
    val remarks: String = "",
    val year: String = "",
    val area: String = "",
    val typeName: String = "",
    val actor: String = "",
    val director: String = "",
    val content: String = "",
    val playFrom: String = "",
    val playUrl: String = "",
    val score: String = "",
    /** 海报防盗链 Referer（站点或字段里 @Referer= 指定的），取图时优先带 */
    val picReferer: String = ""
) {
    /** Episodes grouped by playback line: line name -> [(episode name, url)].
     *  分隔符健壮解析：线路间 $$$（个别站 $$ 或换行）、集间 #（个别站
     *  用 | 或换行）、集名与地址间 $。地址本身可能带 $/# 查询串，所以
     *  以 http 地址起点定位、只切地址前的最后一个 $ 当集名分隔，
     *  不再一刀切把带参地址切碎；空组不占线路名序号。 */
    fun episodeLines(): List<Pair<String, List<Pair<String, String>>>> {
        if (playUrl.isBlank()) return emptyList()
        val groupSep = Regex("\\$\\$\\$|\\$\\$")
        val lines = playFrom.split(groupSep)
        var groups = playUrl.split(groupSep)
        if (groups.size == 1 && playUrl.contains("\n") && lines.size > 1)
            groups = playUrl.split("\n")
        val urlRe = Regex("https?://[^\\s#|]+")
        var lineIdx = 0
        return groups.mapNotNull { group ->
            val tokens = group.split("#", "|", "\n").map { it.trim() }
                .filter { it.isNotBlank() }
            val eps = tokens.mapNotNull { ep ->
                val m = urlRe.find(ep)
                when {
                    m != null -> {
                        val before = ep.substring(0, m.range.first)
                        val name = before.substringBeforeLast('$').trim()
                            .ifBlank { "播放" }
                        // 地址后可能黏着下一集名（无分隔符的脏数据）时截断
                        name to m.value.trim().trimEnd('$')
                    }
                    ep.contains('$') -> {
                        val name = ep.substringBeforeLast('$').trim()
                        val addr = ep.substringAfterLast('$').trim()
                        if (addr.isBlank()) null
                        else name.ifBlank { "播放" } to addr
                    }
                    else -> null
                }
            }.distinctBy { it.second }
            if (eps.isEmpty()) null
            else {
                val lineName = lines.getOrNull(lineIdx)?.trim().orEmpty()
                    .ifBlank { "线路${lineIdx + 1}" }
                lineIdx++
                lineName to eps
            }
        }
    }
}

/** 直播频道：同名多地址合并为一个频道，urls 是全部线路（第一条为主线路，其余备用） */
data class Channel(
    val group: String, val name: String, val url: String, val logo: String = "",
    val urls: List<String> = listOf(url)
)

data class HistoryItem(
    val siteKey: String,
    val siteName: String,
    val vodId: String,
    val vodName: String,
    val pic: String,
    val episodeName: String,
    val episodeUrl: String,
    val positionMs: Long,
    val updatedAt: Long
)

object Http {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    fun get(url: String, timeoutMs: Int = 15000): String {
        var current = url.trim()
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "gzip")
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("重定向无地址 HTTP $code")
                current = URL(URL(current), loc).toString()
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            val stream = if (conn.contentEncoding?.contains("gzip", true) == true)
                GZIPInputStream(conn.inputStream) else conn.inputStream
            val charset = conn.contentType
                ?.substringAfter("charset=", "")?.trim()?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            val text = BufferedReader(InputStreamReader(stream, charset)).use { it.readText() }
            conn.disconnect()
            return text
        }
        throw IllegalStateException("重定向次数过多")
    }

    /** Synchronous request for the JS req() bridge. Returns code to body. */
    fun request(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String> {
        var current = url.trim()
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 20000
                instanceFollowRedirects = false
                requestMethod = method.uppercase()
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "gzip")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (body != null) {
                    doOutput = true
                    if (headers.keys.none { it.equals("Content-Type", true) })
                        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                }
            }
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) return code to ""
                current = URL(URL(current), loc).toString()
                return@repeat
            }
            val rawStream = if (code in 200..299) conn.inputStream else conn.errorStream
            if (rawStream == null) { conn.disconnect(); return code to "" }
            val stream = if (conn.contentEncoding?.contains("gzip", true) == true)
                GZIPInputStream(rawStream) else rawStream
            val charset = conn.contentType
                ?.substringAfter("charset=", "")?.trim()?.takeIf { it.isNotBlank() }
                ?.let { runCatching { Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            val text = BufferedReader(InputStreamReader(stream, charset)).use { it.readText() }
            conn.disconnect()
            return code to text
        }
        throw IllegalStateException("重定向次数过多")
    }

    fun bytes(url: String): ByteArray {
        var current = url.trim()
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000; readTimeout = 30000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
            }
            val code = conn.responseCode
            if (code in 301..308) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("重定向无地址 HTTP $code")
                current = URL(URL(current), loc).toString()
                return@repeat
            }
            if (code !in 200..299) { conn.disconnect(); throw IllegalStateException("HTTP $code") }
            val data = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            return data
        }
        throw IllegalStateException("重定向次数过多")
    }
}

object ConfigParser {
    /** Strip // and /* */ comments that many hand-written configs contain. */
    fun stripComments(raw: String): String {
        val sb = StringBuilder()
        var i = 0
        var inStr = false
        var esc = false
        while (i < raw.length) {
            val c = raw[i]
            if (inStr) {
                sb.append(c)
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                i++
            } else if (c == '"') {
                inStr = true; sb.append(c); i++
            } else if (c == '/' && i + 1 < raw.length && raw[i + 1] == '/') {
                while (i < raw.length && raw[i] != '\n') i++
            } else if (c == '/' && i + 1 < raw.length && raw[i + 1] == '*') {
                i += 2
                while (i + 1 < raw.length && !(raw[i] == '*' && raw[i + 1] == '/')) i++
                i += 2
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }

    /** 配置里的相对地址（./lib/drpy2.min.js 等）按配置地址补全，否则站点全挂 */
    fun resolve(base: String, value: String): String {
        val v = value.trim()
        if (v.isBlank() || v.startsWith("http") || v.startsWith("csp_") ||
            v.startsWith("local:") || v.startsWith("asset:")) return v
        if (!base.startsWith("http")) return v
        return runCatching { URL(URL(base), v).toString() }.getOrDefault(v)
    }

    fun parse(url: String, raw: String): BoxConfig {
        val json = JSONObject(stripComments(raw).trim().trimStart('﻿'))
        // Multi-warehouse (多仓) wrapper: {"urls":[{"name":..,"url":..},...]}
        if (json.has("urls") && !json.has("sites")) {
            throw MultiWarehouseException(
                buildList {
                    val arr = json.optJSONArray("urls") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val u = o.optString("url").trim()
                        val n = o.optString("name").ifBlank { u }
                        if (u.isNotBlank() && !AdultFilter.isAdult(n, u)) add(n to u)
                    }
                }
            )
        }
        val sites = buildList {
            val arr = json.optJSONArray("sites") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val api = resolve(url, o.optString("api").trim())
                if (api.isBlank()) continue
                if (AdultFilter.isAdult(o.optString("name"), o.optString("key"), api)) continue
                add(
                    Site(
                        key = o.optString("key").ifBlank { "site$i" },
                        name = o.optString("name").ifBlank { "站点${i + 1}" },
                        type = o.optInt("type", 1),
                        api = api,
                        searchable = o.optInt("searchable", 1) != 0,
                        categories = buildList {
                            val cats = o.optJSONArray("categories")
                            if (cats != null) for (j in 0 until cats.length()) {
                                cats.optString(j).takeIf { it.isNotBlank() }?.let { add(it) }
                            }
                        },
                        ext = when (val e = o.opt("ext")) {
                            null -> ""
                            is String -> resolve(url, e)
                            else -> e.toString()
                        },
                        jar = resolve(url, o.optString("jar").trim())
                    )
                )
            }
        }
        val lives = buildList {
            val arr = json.optJSONArray("lives") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = resolve(url, o.optString("url").trim())
                if (u.isBlank()) continue
                if (AdultFilter.isAdult(o.optString("name"), u)) continue
                add(
                    LiveSource(
                        name = o.optString("name").ifBlank { "直播${i + 1}" },
                        url = u,
                        epg = o.optString("epg").trim()
                    )
                )
            }
        }
        val host = runCatching { URL(url).host }.getOrDefault(url)
        return BoxConfig(
            url = url,
            name = json.optString("name").ifBlank { host },
            sites = sites,
            lives = lives,
            wallpaper = json.optString("wallpaper").trim(),
            spider = json.optString("spider").trim().let { sp ->
                val parts = sp.split(";md5;")
                resolve(url, parts[0].trim()) +
                    if (parts.size > 1) ";md5;" + parts[1].trim() else ""
            },
            parses = buildList {
                val arr = json.optJSONArray("parses") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val u = o.optString("url").trim()
                    if (u.startsWith("http") &&
                        !AdultFilter.isAdult(o.optString("name"), u))
                        add(o.optString("name").ifBlank { "解析${i + 1}" } to u)
                }
            }
        )
    }
}

class MultiWarehouseException(val warehouses: List<Pair<String, String>>) :
    Exception("这是多仓配置，共 ${warehouses.size} 个仓库，请选一个导入")

object CmsApi {
    private fun buildUrl(site: Site, params: Map<String, String>): String {
        val base = site.api.trim()
        val sep = if (base.contains("?")) {
            if (base.endsWith("?") || base.endsWith("&")) "" else "&"
        } else "?"
        val qs = params.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        return base + sep + qs
    }

    private fun fetchJson(site: Site, params: Map<String, String>,
                          timeoutMs: Int = 15000): JSONObject {
        val raw = Http.get(buildUrl(site, params), timeoutMs)
        return JSONObject(ConfigParser.stripComments(raw).trim().trimStart('﻿'))
    }

    /** 站点源地址（协议+域名+端口），海报防盗链 Referer 与相对路径拼接都用它 */
    fun originOf(u: String): String = runCatching {
        val x = URL(u.trim())
        x.protocol + "://" + x.host + if (x.port > 0) ":${x.port}" else ""
    }.getOrDefault("")

    /** 海报字段可能带 @Referer=xxx 后缀，拆出地址与 Referer */
    fun splitPicReferer(raw: String): Pair<String, String> {
        val m = Regex("""(?i)@referer=([^\s|#]+)""").find(raw) ?: return raw to ""
        return raw.removeRange(m.range).trim() to m.groupValues[1].trim()
    }

    fun normalizeUrl(u: String, base: String = ""): String {
        var s = splitPicReferer(u.trim()).first
            .replace("\\/", "/").replace("&amp;", "&").trim('"', '\'')
        // 有的站点海报字段塞多个地址（#或|分隔），只取第一个
        if (s.contains("#http")) s = s.substringBefore("#http")
        if (s.contains("|http")) s = s.substringBefore("|http")
        s = s.trim()
        if (s.isBlank() || s.startsWith("data:") ||
            s.lowercase() in setOf("null", "none", "0", "-")) return ""
        // 地址里的空格/中文不编码请求会直接失败，逐字百分号编码
        s = buildString { for (ch in s) {
            if (ch.code > 127 || ch == ' ') append(ch.toString().toByteArray(Charsets.UTF_8)
                .joinToString("") { "%%%02X".format(it.toInt() and 0xFF) }) else append(ch) } }
        if (s.startsWith("//")) s = "https:$s"
        if (s.startsWith("http")) return s
        if (base.startsWith("http")) {
            // CMS 相对海报（/upload/... 或 upload/...）挂在站点根目录下，
            // 不能按 api.php/provide/vod/ 的路径拼，否则必然 404
            val origin = originOf(base)
            if (origin.isNotBlank()) return origin + "/" + s.trimStart('/')
            return runCatching { URL(URL(base), s).toString() }.getOrDefault(s)
        }
        return s
    }

    private fun fieldText(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is JSONObject -> listOf("url", "src", "pic", "href")
            .firstNotNullOfOrNull { fieldText(v.opt(it)).takeIf { s -> s.isNotBlank() } } ?: ""
        is JSONArray -> (0 until v.length())
            .firstNotNullOfOrNull { fieldText(v.opt(it)).takeIf { s -> s.isNotBlank() } } ?: ""
        else -> v.toString().trim()
            .takeIf { it.isNotBlank() && it.lowercase() !in setOf("null", "none") } ?: ""
    }

    private fun firstField(o: JSONObject, vararg keys: String): String =
        keys.firstNotNullOfOrNull { fieldText(o.opt(it)).takeIf { v -> v.isNotBlank() } }
            ?: ""

    /** 各 CMS/爬虫海报字段名全兼容：列表接口常不给图，详情接口字段名还各不相同 */
    private val PIC_KEYS = arrayOf(
        "vod_pic", "pic", "cover", "vod_pic_slide", "img", "image", "poster",
        "vod_poster", "thumb", "thumbnail", "pic_url", "vod_pic_thumb",
        "vod_thumb", "vod_img", "vod_cover", "slide_pic", "pic_slide",
        "logo", "icon", "vod_pic_url", "picture")

    private fun parseVod(o: JSONObject, base: String = ""): Vod {
        val (picRaw, picRef) = splitPicReferer(firstField(o, *PIC_KEYS))
        return Vod(
        id = firstField(o, "vod_id", "id"),
        name = firstField(o, "vod_name", "name", "title"),
        pic = normalizeUrl(picRaw, base),
        picReferer = picRef.ifBlank { originOf(base).let { if (it.isBlank()) "" else "$it/" } },
        remarks = o.optString("vod_remarks").trim(),
        year = o.optString("vod_year").trim(),
        area = o.optString("vod_area").trim(),
        typeName = o.optString("type_name").trim(),
        actor = o.optString("vod_actor").trim(),
        director = o.optString("vod_director").trim(),
        content = o.optString("vod_content").replace(Regex("<[^>]+>"), "").trim(),
        playFrom = firstField(o, "vod_play_from", "play_from"),
        playUrl = firstField(o, "vod_play_url", "play_url"),
        score = firstField(o, "vod_score", "score", "vod_douban_score")
        )
    }

    fun parseList(json: JSONObject, base: String = ""): Pair<List<Category>, List<Vod>> {
        val cats = buildList {
            val arr = json.optJSONArray("class") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("type_id")
                val name = o.optString("type_name").trim()
                if (id.isNotBlank() && name.isNotBlank()) add(Category(id, name))
            }
        }
        val vods = buildList {
            val arr = json.optJSONArray("list") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parseVod(o, base).takeIf {
                    it.name.isNotBlank() && !AdultFilter.isAdult(it.name, it.typeName)
                }?.let { add(it) }
            }
        }
        return cats to vods
    }

    /**
     * 列表补图（海报修复核心）：CMS 的 ac=list 列表接口通常只给
     * vod_id/vod_name/remarks，根本不给 vod_pic，只有 ac=detail/videolist
     * 才给海报——所以旧版首页全空白、点进详情却有图。
     * 这里对无图条目按 id 批量查详情（每批 20 个 id 一次请求）把海报
     * 回填进列表，并持久缓存，下次进首页直接命中、不用再查。
     * 补图失败不拖垮列表：原样返回，详情页仍可看图。
     */
    fun enrichPics(site: Site, vods: List<Vod>, spider: String = ""): List<Vod> {
        if (vods.isEmpty() || vods.all { it.pic.isNotBlank() }) return vods
        return runCatching {
            var result = vods.map { v ->
                if (v.pic.isNotBlank() || v.id.isBlank()) v
                else PicCache.get(site, v.id)?.let { v.copy(pic = it) } ?: v
            }
            val missing = result.filter { it.pic.isBlank() && it.id.isNotBlank() }
            if (missing.isEmpty()) return@runCatching result
            val details = mutableMapOf<String, Vod>()
            when (site.type) {
                1 -> for (chunk in missing.chunked(20)) {
                    val ids = chunk.joinToString(",") { it.id }
                    var got = runCatching {
                        parseList(fetchJson(site, mapOf("ac" to "detail", "ids" to ids)), site.api).second
                    }.getOrDefault(emptyList())
                    if (got.none { it.pic.isNotBlank() }) got = runCatching {
                        parseList(fetchJson(site, mapOf("ac" to "videolist", "ids" to ids)), site.api).second
                    }.getOrDefault(emptyList())
                    got.forEach { details[it.id] = it }
                }
                0 -> for (chunk in missing.chunked(20)) {
                    XmlCms.videolist(site, chunk.joinToString(",") { it.id })
                        .forEach { details[it.id] = it }
                }
                3 -> {
                    val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
                    try {
                        missing.take(12).map { v ->
                            pool.submit<Vod?> {
                                runCatching { SiteEngine.detail(site, spider, v.id) }.getOrNull()
                            }
                        }.forEach { f ->
                            runCatching { f.get(8, java.util.concurrent.TimeUnit.SECONDS) }
                                .getOrNull()?.let { details[it.id] = it }
                        }
                    } finally { pool.shutdownNow() }
                }
            }
            // 批量查仍无图的，逐条查详情补 vod_pic（限 6 条防拖慢列表）
            val stillMissing = result.filter {
                it.pic.isBlank() && details[it.id]?.pic.isNullOrBlank() && it.id.isNotBlank()
            }.take(6)
            for (v in stillMissing) {
                runCatching { detail(site, v.id, spider) }.getOrNull()
                    ?.takeIf { it.pic.isNotBlank() }?.let { details[v.id] = it }
            }
            result = result.map { v ->
                val d = details[v.id] ?: return@map v
                if (d.pic.isNotBlank()) PicCache.put(site, v.id, d.pic)
                v.copy(
                    pic = v.pic.ifBlank { d.pic },
                    picReferer = v.picReferer.ifBlank { d.picReferer },
                    year = v.year.ifBlank { d.year },
                    area = v.area.ifBlank { d.area },
                    typeName = v.typeName.ifBlank { d.typeName },
                    score = v.score.ifBlank { d.score })
            }
            result
        }.getOrDefault(vods)
    }

    /** Home: categories + latest list (列表无图时自动批量补详情图回填). */
    fun home(site: Site, spider: String = "", enrich: Boolean = true,
             timeoutMs: Int = 15000): Pair<List<Category>, List<Vod>> {
        val (cats, vods) = when (site.type) {
            1 -> parseList(fetchJson(site, mapOf("ac" to "list", "pg" to "1"), timeoutMs), site.api)
            0 -> XmlCms.home(site)
            3 -> SiteEngine.home(site, spider)
            else -> throw UnsupportedOperationException("不支持的站点类型 type=${site.type}")
        }
        return cats to if (enrich) enrichPics(site, vods, spider) else vods
    }

    fun category(site: Site, typeId: String, page: Int, spider: String = "",
                 enrich: Boolean = true, timeoutMs: Int = 15000): List<Vod> {
        val vods = when (site.type) {
            1 -> parseList(
                fetchJson(site, mapOf("ac" to "list", "t" to typeId, "pg" to page.toString()),
                    timeoutMs),
                site.api
            ).second
            0 -> XmlCms.category(site, typeId, page)
            3 -> SiteEngine.category(site, spider, typeId, page)
            else -> throw UnsupportedOperationException("不支持的站点类型 type=${site.type}")
        }
        // 融合聚合传 enrich=false 先出内容，海报后台批量补图回填，
        // 不让补图请求把整站拖过时限被丢弃（分类白屏根因之一）
        return if (enrich) enrichPics(site, vods, spider) else vods
    }

    fun detail(site: Site, vodId: String, spider: String = ""): Vod {
        var vod = when (site.type) {
            1 -> {
                // detail 空/无播放线路时换 videolist 再查一次，不直接报废
                var v = runCatching {
                    parseList(fetchJson(site, mapOf("ac" to "detail", "ids" to vodId)),
                        site.api).second.firstOrNull()
                }.getOrNull()
                if (v == null || v.playUrl.isBlank()) {
                    val alt = runCatching {
                        parseList(fetchJson(site, mapOf("ac" to "videolist", "ids" to vodId)),
                            site.api).second.firstOrNull()
                    }.getOrNull()
                    if (alt != null && (v == null || alt.playUrl.isNotBlank()))
                        v = if (v == null) alt else v.copy(
                            playFrom = alt.playFrom, playUrl = alt.playUrl,
                            pic = v.pic.ifBlank { alt.pic })
                }
                v ?: throw IllegalStateException("站点详情为空（detail/videolist 都没返回）")
            }
            0 -> XmlCms.detail(site, vodId)
            3 -> SiteEngine.detail(site, spider, vodId)
            else -> throw UnsupportedOperationException("不支持的站点类型 type=${site.type}")
        }
        if (vod.pic.isBlank()) PicCache.get(site, vodId)?.let { vod = vod.copy(pic = it) }
        // 详情图与首页共用同一地址并缓存：详情能显的图，首页回填同一张
        if (vod.pic.isNotBlank()) PicCache.put(site, vodId, vod.pic)
        return vod
    }

    /** 同名换站兜底：当前站详情/播放全失败时，在其他站搜同名片，
     *  逐站查详情，第一个有播放线路的胜出。并行限流、单站短超时，
     *  全部失败返回 null 并把原因汇总给上层显示，不白屏卡死。 */
    fun detailFromOtherSites(sites: List<Site>, excludeKey: String, name: String,
                             spider: String = ""): Pair<Site, Vod>? {
        val keyword = name.trim()
        if (keyword.isBlank()) return null
        val pool = sites.filter { it.key != excludeKey && it.type in listOf(0, 1, 3) }
            .take(24)
        if (pool.isEmpty()) return null
        val exec = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            val futures = pool.map { site ->
                exec.submit<Pair<Site, Vod>?> {
                    runCatching {
                        val hits = search(site, keyword, spider, timeoutMs = 8000)
                        val hit = hits.firstOrNull {
                            it.name.trim().equals(keyword, ignoreCase = true)
                        } ?: hits.firstOrNull { keyword in it.name || it.name in keyword }
                            ?: return@runCatching null
                        val d = if (hit.playUrl.isNotBlank()) hit
                            else detail(site, hit.id, spider)
                        if (d.episodeLines().isEmpty()) null else site to d
                    }.getOrNull()
                }
            }
            val deadline = System.currentTimeMillis() + 25_000
            for (f in futures) {
                val remain = deadline - System.currentTimeMillis()
                if (remain <= 0) break
                val r = runCatching {
                    f.get(remain, java.util.concurrent.TimeUnit.MILLISECONDS)
                }.getOrNull()
                if (r != null) return r
            }
            return null
        } finally { exec.shutdownNow() }
    }

    // 搜索先出结果不补海报（enrich=false）：补图是额外批量详情请求，
    // 堵在单站超时里会把慢站整站丢弃、结果迟迟不上屏；海报由搜索页
    // 后台 enrichMissing 回填（带 Referer/持久缓存，见 Fusion）。
    // type1 先 ac=list 快搜（只回 id/名），空了再 ac=detail 兜底，
    // 不再每站先打慢的 detail 接口。单请求短超时，慢站不拖整页。
    fun search(site: Site, keyword: String, spider: String = "",
               enrich: Boolean = false, timeoutMs: Int = 10000): List<Vod> {
        val vods = when (site.type) {
            1 -> {
                val byList = runCatching {
                    parseList(fetchJson(site, mapOf("ac" to "list", "wd" to keyword),
                        timeoutMs), site.api).second
                }.getOrDefault(emptyList())
                if (byList.isNotEmpty()) byList
                else runCatching {
                    parseList(fetchJson(site, mapOf("ac" to "detail", "wd" to keyword),
                        timeoutMs), site.api).second
                }.getOrDefault(emptyList())
            }
            0 -> XmlCms.search(site, keyword)
            3 -> SiteEngine.search(site, spider, keyword)
            else -> emptyList()
        }
        // 先用持久海报缓存垫图（不发请求），缺图后台再补
        val cached = vods.map { v ->
            if (v.pic.isBlank() && v.id.isNotBlank())
                PicCache.get(site, v.id)?.let { v.copy(pic = it) } ?: v else v }
        return if (enrich) enrichPics(site, cached, spider) else cached
    }

    fun defaultHeaders(site: Site): Map<String, String> {
        val origin = runCatching {
            val u = URL(site.api); "${u.protocol}://${u.host}/"
        }.getOrDefault("")
        return buildMap {
            if (origin.isNotBlank()) put("Referer", origin)
            put("User-Agent",
                "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 Chrome/120.0 Safari/537.36")
        }
    }

    fun isDirectMedia(u: String): Boolean {
        val l = u.lowercase()
        return l.contains(".m3u8") || l.contains(".mp4") || l.contains(".mkv") ||
            l.contains(".mov") || l.contains(".webm") || l.contains(".flv") ||
            l.contains("/hls/") || l.contains("type=m3u8") ||
            Regex("\\.ts(\\?|$)").containsMatchIn(l)
    }

    /** 从任意文本（解析接口 JSON/HTML 播放页）里嗅探直链：处理 \\/ 转义、
     *  &amp;、相对地址按页面根拼接。m3u8 优先，其次 mp4。 */
    fun sniffDirect(raw: String, base: String = ""): String? {
        val text = raw.replace("\\/", "/").replace("&amp;", "&")
            .replace("\\u0026", "&")
        val patterns = listOf(
            Regex("""https?://[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*"""),
            Regex("""https?://[^\s"'<>\\]+\.mp4[^\s"'<>\\]*"""),
            Regex("""["']([^"'<>]+\.m3u8[^"'<>]*)["']"""),
            Regex("""["']([^"'<>]+\.mp4[^"'<>]*)["']"""))
        for (re in patterns) {
            val m = re.find(text) ?: continue
            val cand = normalizeUrl(m.groupValues.last(), base)
            if (cand.startsWith("http") && isDirectMedia(cand)) return cand
        }
        return null
    }

    private fun jsonUrlField(o: JSONObject, depth: Int = 0): String {
        if (depth > 3) return ""
        for (k in listOf("url", "playUrl", "play_url", "link", "src", "data")) {
            val v = o.opt(k)
            when (v) {
                is String -> if (v.trim().startsWith("http")) return v.trim()
                is JSONObject -> jsonUrlField(v, depth + 1)
                    .takeIf { it.isNotBlank() }?.let { return it }
                is JSONArray -> for (i in 0 until v.length()) {
                    val item = v.optJSONObject(i) ?: continue
                    jsonUrlField(item, depth + 1)
                        .takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        }
        return ""
    }

    /** 解析接口逐个试：地址形态各异（?url= 结尾、{url} 占位、无参、
     *  已带参数），逐形态拼；返回 JSON 嵌套 url 或 HTML 嗅探直链都收，
     *  单个解析超时/报错只跳过、不拖死整条链。 */
    private fun tryParses(parses: List<Pair<String, String>>, id: String): String? {
        for ((_, parseUrl) in parses) {
            val enc = URLEncoder.encode(id, "UTF-8")
            val targets = when {
                "{url}" in parseUrl -> listOf(parseUrl.replace("{url}", enc))
                parseUrl.endsWith("=") -> listOf(parseUrl + enc, parseUrl + id)
                "?" in parseUrl -> listOf("$parseUrl&url=$enc")
                else -> listOf("$parseUrl?url=$enc")
            }.distinct()
            for (target in targets) {
                val raw = runCatching { Http.get(target, 8000) }.getOrNull() ?: continue
                val json = runCatching {
                    JSONObject(ConfigParser.stripComments(raw).trim().trimStart('\uFEFF'))
                }.getOrNull()
                val u = json?.let { jsonUrlField(it) }?.trim().orEmpty()
                if (u.startsWith("http")) {
                    val n = normalizeUrl(u, target)
                    if (isDirectMedia(n)) return n
                    sniffDirect(raw, target)?.let { return it }
                } else sniffDirect(raw, target)?.let { return it }
            }
        }
        return null
    }

    fun playUrl(site: Site, spider: String, flag: String, id: String,
                parses: List<Pair<String, String>> = emptyList()
    ): Pair<String, Map<String, String>> {
        val clean = normalizeUrl(id, site.api)
        if (site.type == 3) {
            val (u, h) = SiteEngine.play(site, spider, flag, id)
            val url = normalizeUrl(u, site.api)
            if (isDirectMedia(url)) return url to (defaultHeaders(site) + h)
            tryParses(parses, url)?.let { return it to (defaultHeaders(site) + h) }
            if (url.startsWith("http")) {
                // 爬虫返回的是播放页而非直链：嗅探页面里的 m3u8/mp4
                runCatching { Http.get(url, 8000) }.getOrNull()
                    ?.let { sniffDirect(it, url) }
                    ?.let { return it to (defaultHeaders(site) + h) }
                return url to (defaultHeaders(site) + h)
            }
            throw IllegalStateException("爬虫没返回可播放地址，换线路重试")
        }
        if (isDirectMedia(clean)) return clean to defaultHeaders(site)
        tryParses(parses, clean)?.let { return it to defaultHeaders(site) }
        if (clean.startsWith("http")) {
            // 非直链播放页：先嗅探，嗅不到才把原地址交播放器兜底
            runCatching { Http.get(clean, 8000) }.getOrNull()
                ?.let { sniffDirect(it, clean) }
                ?.let { return it to defaultHeaders(site) }
            return clean to defaultHeaders(site)
        }
        throw IllegalStateException("播放地址不是直链且解析接口无结果，换线路重试")
    }
}

/** Minimal CMS XML (type 0) support: regex extraction, defensive, never crashes a list. */
object XmlCms {
    private fun tag(block: String, name: String): String {
        val m = Regex(
            "<$name[^>]*>(?:<!\\[CDATA\\[)?(.*?)(?:]]>)?</$name>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(block) ?: return ""
        return m.groupValues[1].trim()
    }

    private fun attr(block: String, name: String): String =
        Regex("""$name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
            .find(block)?.groupValues?.get(1)?.trim() ?: ""

    private fun parse(raw: String, base: String = ""): Pair<List<Category>, List<Vod>> {
        val cats = Regex("<ty\\s+([^>]*)>([^<]*)</ty>", RegexOption.IGNORE_CASE)
            .findAll(raw).map {
                Category(attr(it.groupValues[1], "id"), it.groupValues[2].trim())
            }.filter { it.id.isNotBlank() && it.name.isNotBlank() }.toList()
        val vods = Regex("<video>(.*?)</video>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .findAll(raw).map { m ->
                val b = m.groupValues[1]
                val dd = Regex(
                    "<dd[^>]*flag=\"([^\"]*)\"[^>]*>(?:<!\\[CDATA\\[)?(.*?)(?:]]>)?</dd>",
                    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
                ).findAll(b).toList()
                Vod(
                    id = tag(b, "id"),
                    name = tag(b, "name"),
                    pic = CmsApi.normalizeUrl(
                        listOf("pic", "cover", "img", "poster", "thumb", "pic_url")
                            .firstNotNullOfOrNull { tag(b, it).takeIf { s -> s.isNotBlank() } } ?: "",
                        base),
                    picReferer = CmsApi.originOf(base).let { if (it.isBlank()) "" else "$it/" },
                    remarks = tag(b, "note"),
                    year = tag(b, "year"),
                    area = tag(b, "area"),
                    typeName = tag(b, "type"),
                    actor = tag(b, "actor"),
                    director = tag(b, "director"),
                    content = tag(b, "des").replace(Regex("<[^>]+>"), ""),
                    playFrom = dd.joinToString("$$$") { it.groupValues[1] },
                    playUrl = dd.joinToString("$$$") { it.groupValues[2].trim() },
                    score = tag(b, "score")
                )
            }.filter { it.name.isNotBlank() &&
                !AdultFilter.isAdult(it.name, it.typeName) }.toList()
        return cats to vods
    }

    private fun fetch(site: Site, params: Map<String, String>): Pair<List<Category>, List<Vod>> {
        val base = site.api.trim()
        val sep = if (base.contains("?")) "&" else "?"
        val qs = params.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        return parse(Http.get(base + sep + qs), site.api)
    }

    fun home(site: Site) = fetch(site, mapOf("ac" to "list", "pg" to "1"))
    fun category(site: Site, typeId: String, page: Int) =
        fetch(site, mapOf("ac" to "list", "t" to typeId, "pg" to page.toString())).second

    fun detail(site: Site, vodId: String): Vod =
        fetch(site, mapOf("ac" to "videolist", "ids" to vodId)).second.firstOrNull()
            ?: throw IllegalStateException("详情为空")

    fun search(site: Site, keyword: String): List<Vod> =
        fetch(site, mapOf("ac" to "list", "wd" to keyword)).second

    /** 批量详情（补图用）：XML 的 videolist 带 pic 字段 */
    fun videolist(site: Site, ids: String): List<Vod> = runCatching {
        fetch(site, mapOf("ac" to "videolist", "ids" to ids)).second
    }.getOrDefault(emptyList())
}

/** 海报地址持久缓存：站点+片 id -> 海报地址，补过一次图以后首页直接出图 */
object PicCache {
    private fun prefs() = SiteEngine.appContext
        ?.getSharedPreferences("filmbox_pics", Context.MODE_PRIVATE)
    private fun key(site: Site, vodId: String): String {
        val h = java.security.MessageDigest.getInstance("MD5")
            .digest(site.api.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        return "$h|$vodId"
    }
    fun get(site: Site, vodId: String): String? =
        runCatching { prefs()?.getString(key(site, vodId), null) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
    fun put(site: Site, vodId: String, pic: String) {
        runCatching {
            val p = prefs() ?: return
            if (p.all.size > 4000) p.edit().clear().apply()
            p.edit().putString(key(site, vodId), pic).apply()
        }
    }
}

object LiveParser {
    fun parse(raw: String, fallbackName: String = "", fallbackUrl: String = ""): List<Channel> {
        val text = raw.trim().trimStart('﻿')
        val parsed = if (text.startsWith("#EXTM3U") || text.contains("#EXTINF")) parseM3u(text)
            else parseTxt(text)
        val clean = parsed.filter { !AdultFilter.isAdult(it.group, it.name) }
        if (clean.isNotEmpty()) return mergeBackups(clean)
        if (parsed.isNotEmpty()) return emptyList()
        // 单条直播流地址（.m3u8 / RTSP 本身就是一个频道）
        if (fallbackUrl.startsWith("rtsp://", true))
            return listOf(Channel("直播", fallbackName.ifBlank { "直播频道" }, fallbackUrl))
        if (fallbackUrl.startsWith("http") &&
            (text.contains("#EXT-X-") || fallbackUrl.contains(".m3u8")))
            return listOf(Channel("直播", fallbackName.ifBlank { "直播频道" }, fallbackUrl))
        return parsed
    }

    /** 整份文本本身就是播放列表（M3U/TXT 频道表），不是源地址清单 */
    fun isPlaylist(text: String): Boolean {
        val t = text.trim().trimStart('﻿')
        return t.startsWith("#EXTM3U") || t.contains("#EXTINF") || t.contains("#genre#")
    }

    /** 同分组同名多地址合并：保留为备用线路，播放失败自动换，清理时全失败才删频道 */
    private fun mergeBackups(channels: List<Channel>): List<Channel> =
        channels.groupBy { it.group to it.name }.values.map { same ->
            val urls = same.map { it.url }.distinct()
            same.first().copy(url = urls.first(), urls = urls,
                logo = same.firstOrNull { it.logo.isNotBlank() }?.logo ?: "")
        }

    private fun parseM3u(text: String): List<Channel> {
        val out = mutableListOf<Channel>()
        var group = "默认分组"
        var name = ""
        var logo = ""
        for (line in text.lineSequence()) {
            val l = line.trim()
            when {
                l.startsWith("#EXTINF") -> {
                    group = Regex("""group-title="([^"]*)"""").find(l)?.groupValues?.get(1)
                        ?.ifBlank { "默认分组" } ?: "默认分组"
                    logo = Regex("""tvg-logo="([^"]*)"""").find(l)?.groupValues?.get(1) ?: ""
                    name = l.substringAfterLast(",").trim()
                }
                (l.startsWith("http") || l.startsWith("rtsp://", true) ||
                    l.startsWith("rtmp://", true)) && name.isNotBlank() -> {
                    out.add(Channel(group, name, l, logo)); name = ""; logo = ""
                }
            }
        }
        return out
    }

    private fun parseTxt(text: String): List<Channel> {
        val out = mutableListOf<Channel>()
        var group = "默认分组"
        for (line in text.lineSequence()) {
            val l = line.trim()
            if (l.isBlank()) continue
            if (l.endsWith(",#genre#") || l.endsWith("，#genre#")) {
                group = l.substringBefore(",").substringBefore("，").trim().ifBlank { "默认分组" }
                continue
            }
            val m = Regex("""[,，]((?:https?|rtsp|rtmp)://\S+)""").find(l)
            if (m != null && m.range.first > 0) {
                out.add(Channel(group, l.substring(0, m.range.first).trim(), m.groupValues[1].trim()))
            }
        }
        return out
    }
}

/** All persistence is local SharedPreferences JSON. No account, no cloud. */
data class LiveChannelCache(
    val sourceName: String, val group: String?, val channels: List<Channel>, val at: Long
)

/** 融合结果持久缓存：站点 key + 影片（含海报地址）+ 源清单哈希 + 时间 */
data class FusionCache(
    val hash: String, val at: Long, val okSites: Int,
    val items: List<Pair<String, Vod>>
)

class Store(context: Context) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        context.getSharedPreferences("filmbox", Context.MODE_PRIVATE)

    init { AdultFilter.enabled = adultFilterEnabled }

    /** 成人内容过滤（默认开）：导入时自动剔除成人站点/直播/频道 */
    var adultFilterEnabled: Boolean
        get() = prefs.getBoolean("adult_filter", true)
        set(v) { prefs.edit().putBoolean("adult_filter", v).apply()
            AdultFilter.enabled = v }

    var configSeedVersion: Int
        get() = prefs.getInt("config_seed_version", 0)
        set(v) = prefs.edit().putInt("config_seed_version", v).apply()

    /** 上次种子预置的直播/源地址（升级瘦身时只清旧种子，用户自加的不动） */
    var seededLiveUrls: Set<String>
        get() = prefs.getString("seeded_live_urls", "")!!.split("\n").filter { it.isNotBlank() }.toSet()
        set(v) = prefs.edit().putString("seeded_live_urls", v.joinToString("\n")).apply()
    var seededSourceUrls: Set<String>
        get() = prefs.getString("seeded_source_urls", "")!!.split("\n").filter { it.isNotBlank() }.toSet()
        set(v) = prefs.edit().putString("seeded_source_urls", v.joinToString("\n")).apply()

    /** 上次配置种子带入的直播地址（配置种子升级时只清这类旧条目） */
    var seededConfigLiveUrls: Set<String>
        get() = prefs.getString("seeded_config_live_urls", "")!!.split("\n").filter { it.isNotBlank() }.toSet()
        set(v) = prefs.edit().putString("seeded_config_live_urls", v.joinToString("\n")).apply()

    var sourceSeedVersion: Int
        get() = prefs.getInt("source_seed_version", 0)
        set(v) = prefs.edit().putInt("source_seed_version", v).apply()

    var configUrls: List<String>
        get() = prefs.getString("config_urls", "")!!.split("\n").filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("config_urls", v.distinct().joinToString("\n")).apply()

    var lastSiteKey: String
        get() = prefs.getString("last_site", "") ?: ""
        set(v) = prefs.edit().putString("last_site", v).apply()

    var activeConfigUrl: String
        get() = prefs.getString("active_config", "") ?: ""
        set(v) = prefs.edit().putString("active_config", v).apply()

    var sourceEntries: List<SourceEntry>
        get() = prefs.getString("source_entries", "")!!.split("\n")
            .filter { it.isNotBlank() }.mapNotNull { line ->
                val parts = line.split("\t")
                if (parts.size >= 2) SourceEntry(parts[0], parts[1], parts.getOrNull(2) == "1")
                else null
            }
        set(v) = prefs.edit().putString(
            "source_entries",
            v.distinctBy { it.url }.joinToString("\n") {
                "${it.name}\t${it.url}\t${if (it.multi) 1 else 0}"
            }
        ).apply()

    var liveFavorites: Set<String>
        get() = prefs.getString("live_favorites", "")!!.split("\n").filter { it.isNotBlank() }.toSet()
        set(v) = prefs.edit().putString("live_favorites", v.joinToString("\n")).apply()
    var lastLive: String
        get() = prefs.getString("last_live", "") ?: ""
        set(v) = prefs.edit().putString("last_live", v).apply()

    var liveUrls: List<String>
        get() = prefs.getString("live_urls", "")!!.split("\n").filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("live_urls", v.distinct().joinToString("\n")).apply()

    // ---- 直播源管理（用户自备源，本机保存，覆盖升级不丢） ----
    var liveEntries: List<LiveEntry>
        get() {
            val arr = readArray("live_entries")
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val u = o.optString("url").trim()
                    if (u.isNotBlank()) add(LiveEntry(
                        o.optString("name").ifBlank { "直播源${i + 1}" }, u,
                        o.optString("epg").trim(), o.optInt("channels", -1)))
                }
            }
        }
        set(v) = writeArray("live_entries", JSONArray().apply {
            v.distinctBy { it.url }.forEach { e -> put(JSONObject().apply {
                put("name", e.name); put("url", e.url)
                put("epg", e.epg); put("channels", e.channels)
            }) }
        })

    var activeLiveUrl: String
        get() = prefs.getString("active_live", "") ?: ""
        set(v) = prefs.edit().putString("active_live", v).apply()

    /** 可选种子是否已预置过。预置后用户删改不再重复覆盖。 */
    var liveSeedDone: Boolean
        get() = prefs.getBoolean("live_seed_done", false)
        set(v) = prefs.edit().putBoolean("live_seed_done", v).apply()

    /** 种子版本标记：新版种子只补缺失的源，已删源/已删无效频道不复活 */
    var liveSeedVersion: Int
        get() = prefs.getInt("live_seed_version", 0)
        set(v) = prefs.edit().putInt("live_seed_version", v).apply()

    /** 无效直播自动清理开关（默认开，设置可关） */
    var liveAutoClean: Boolean
        get() = prefs.getBoolean("live_auto_clean", true)
        set(v) = prefs.edit().putBoolean("live_auto_clean", v).apply()

    /** TV 智能：开机自启（默认关）/ 默认进直播或首页 / 显示模式 auto|tv|phone */
    var bootAutoStart: Boolean
        get() = prefs.getBoolean("boot_auto_start", false)
        set(v) = prefs.edit().putBoolean("boot_auto_start", v).apply()
    var startScreen: String
        get() = prefs.getString("start_screen", "home") ?: "home"
        set(v) = prefs.edit().putString("start_screen", v).apply()
    var displayMode: String
        get() = prefs.getString("display_mode", "auto") ?: "auto"
        set(v) = prefs.edit().putString("display_mode", v).apply()

    var lastCleanMsg: String
        get() = prefs.getString("live_clean_msg", "") ?: ""
        set(v) = prefs.edit().putString("live_clean_msg", v).apply()

    // 已清理删除的频道（源地址 -> 频道名+线路地址），持久化不复活
    fun removedChannelKeys(sourceUrl: String): Set<String> =
        prefs.getString("live_removed_channels", "")!!.split("\n")
            .filter { it.isNotBlank() }.mapNotNull { line ->
                val p = line.split("\t")
                if (p.size >= 3 && p[0] == sourceUrl) "${p[1]}\t${p[2]}" else null
            }.toSet()
    fun addRemovedChannels(sourceUrl: String, channels: List<Channel>) {
        val old = prefs.getString("live_removed_channels", "")!!
            .split("\n").filter { it.isNotBlank() }
        val add = channels.flatMap { ch -> ch.urls.map { u -> "$sourceUrl\t${ch.name}\t$u" } }
        prefs.edit().putString("live_removed_channels",
            (old + add).distinct().joinToString("\n")).apply()
    }
    fun clearRemovedChannels(sourceUrl: String) {
        val keep = prefs.getString("live_removed_channels", "")!!.split("\n")
            .filter { it.isNotBlank() && it.substringBefore("\t") != sourceUrl }
        prefs.edit().putString("live_removed_channels", keep.joinToString("\n")).apply()
    }

    // 整源无可用频道被自动删除的源，种子补源时不复活；手动重新导入时清除
    fun removedLiveSources(): Set<String> =
        prefs.getString("live_removed_sources", "")!!.split("\n")
            .filter { it.isNotBlank() }.toSet()
    fun addRemovedLiveSource(url: String) = prefs.edit().putString(
        "live_removed_sources", (removedLiveSources() + url).joinToString("\n")).apply()
    fun clearRemovedLiveSource(url: String) = prefs.edit().putString(
        "live_removed_sources", (removedLiveSources() - url).joinToString("\n")).apply()

    // 频道测速结果（源地址 -> 频道名 -> 延迟ms），直播页显示与按速度排序
    fun channelSpeeds(sourceUrl: String): Map<String, Long> =
        prefs.getString("live_channel_speeds", "")!!.split("\n")
            .filter { it.isNotBlank() }.mapNotNull { line ->
                val p = line.split("\t")
                if (p.size >= 3 && p[0] == sourceUrl)
                    p[1] to (p[2].toLongOrNull() ?: -1L) else null
            }.toMap()
    fun saveChannelSpeeds(sourceUrl: String, speeds: Map<String, Long>) {
        val keep = prefs.getString("live_channel_speeds", "")!!.split("\n")
            .filter { it.isNotBlank() && it.substringBefore("\t") != sourceUrl }
        val add = speeds.map { (name, ms) -> "$sourceUrl\t$name\t$ms" }
        prefs.edit().putString("live_channel_speeds",
            (keep + add).joinToString("\n")).apply()
    }

    fun lastLiveCleanAt(sourceUrl: String): Long =
        prefs.getString("live_clean_at", "")!!.split("\n")
            .firstOrNull { it.startsWith("$sourceUrl\t") }
            ?.substringAfter("\t")?.toLongOrNull() ?: 0L
    fun setLastLiveCleanAt(sourceUrl: String, at: Long) {
        val keep = prefs.getString("live_clean_at", "")!!.split("\n")
            .filter { it.isNotBlank() && it.substringBefore("\t") != sourceUrl }
        prefs.edit().putString("live_clean_at",
            (keep + "$sourceUrl\t$at").joinToString("\n")).apply()
    }

    fun liveHealth(): Map<String, Long> =
        prefs.getString("live_health", "")!!.split("\n").filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split("\t")
                if (p.size >= 2) p[0] to (p[1].toLongOrNull() ?: -1L) else null
            }.toMap()
    fun saveLiveHealth(url: String, ms: Long) {
        val others = prefs.getString("live_health", "")!!.split("\n")
            .filter { it.isNotBlank() && !it.startsWith("$url\t") }
        prefs.edit().putString("live_health",
            (others + "$url\t$ms").joinToString("\n")).apply()
    }
    fun removeLiveHealth(urls: Set<String>) {
        val keep = prefs.getString("live_health", "")!!.split("\n")
            .filter { it.isNotBlank() && it.substringBefore("\t") !in urls }
        prefs.edit().putString("live_health", keep.joinToString("\n")).apply()
    }

    // ---- 直播频道持久化缓存：冷启动/返回直播页先秒显上次频道与分组，后台再刷新 ----
    private fun liveCacheFile(sourceUrl: String): File {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(sourceUrl.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(File(appContext.filesDir, "live-cache").apply { mkdirs() }, "$hash.json")
    }

    fun saveLiveChannelCache(sourceUrl: String, sourceName: String,
                             group: String?, channels: List<Channel>) {
        if (sourceUrl.isBlank() || channels.isEmpty()) return
        runCatching {
            val json = JSONObject().apply {
                put("name", sourceName); put("group", group ?: "")
                put("at", System.currentTimeMillis())
                put("channels", JSONArray().apply {
                    channels.take(6000).forEach { ch -> put(JSONObject().apply {
                        put("g", ch.group); put("n", ch.name); put("u", ch.url)
                        put("logo", ch.logo)
                        put("urls", JSONArray(ch.urls))
                    }) }
                })
            }
            val file = liveCacheFile(sourceUrl)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
        }
    }

    fun loadLiveChannelCache(sourceUrl: String): LiveChannelCache? {
        if (sourceUrl.isBlank()) return null
        return runCatching {
            val file = liveCacheFile(sourceUrl)
            if (!file.exists()) return null
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val arr = json.optJSONArray("channels") ?: return null
            val channels = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val u = o.optString("u").trim()
                    if (u.isBlank()) continue
                    val urlsArr = o.optJSONArray("urls")
                    val urls = buildList {
                        if (urlsArr != null) for (j in 0 until urlsArr.length()) {
                            val x = urlsArr.optString(j).trim()
                            if (x.isNotBlank()) add(x)
                        }
                    }.ifEmpty { listOf(u) }
                    add(Channel(o.optString("g").ifBlank { "直播" },
                        o.optString("n").ifBlank { "频道" }, u,
                        o.optString("logo"), urls))
                }
            }
            if (channels.isEmpty()) null else LiveChannelCache(
                json.optString("name"), json.optString("group").ifBlank { null },
                channels, json.optLong("at"))
        }.getOrNull()
    }

    fun deleteLiveChannelCache(sourceUrl: String) {
        if (sourceUrl.isNotBlank()) runCatching { liveCacheFile(sourceUrl).delete() }
    }

    // ---- 配置原文 + 融合结果持久缓存：冷启动秒显，不再每次打开重新融合 ----
    private fun sha256(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun cacheFile(dir: String, key: String): File =
        File(File(appContext.filesDir, dir).apply { mkdirs() }, sha256(key) + ".json")

    private fun writeCacheFile(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
    }

    /** 源清单哈希：站点/解析/直播/蜘蛛任一变化都变，融合只在它变时重做 */
    fun sourceListHash(config: BoxConfig, hiddenKeys: Set<String> = emptySet()): String {
        val sb = StringBuilder()
        config.sites.forEach { s ->
            sb.append(s.key).append('|').append(s.type).append('|').append(s.api)
                .append('|').append(s.ext).append('|').append(s.jar).append('\n')
        }
        config.parses.forEach { sb.append("parse|").append(it.first).append('|').append(it.second).append('\n') }
        config.lives.forEach { sb.append("live|").append(it.name).append('|').append(it.url).append('\n') }
        sb.append("spider|").append(config.spider).append('\n')
        hiddenKeys.sorted().forEach { sb.append("hidden|").append(it).append('\n') }
        return sha256(sb.toString())
    }

    /** 配置原文落盘：下次打开先用它秒显首页，后台再拉新版比哈希 */
    fun saveConfigCache(url: String, raw: String) {
        if (url.isBlank() || raw.isBlank()) return
        runCatching { writeCacheFile(cacheFile("config-cache", url), raw) }
    }

    fun loadConfigCache(url: String): String? {
        if (url.isBlank()) return null
        val file = cacheFile("config-cache", url)
        if (!file.exists()) return null
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        // 损坏/截断的缓存直接删掉，走正常网络拉取重建
        if (raw.isNullOrBlank() || runCatching { JSONObject(raw) }.isFailure) {
            runCatching { file.delete() }; return null
        }
        return raw
    }

    fun saveFusionCache(configUrl: String, cat: String, hash: String,
                        okSites: Int, items: List<Pair<Site, Vod>>) {
        if (configUrl.isBlank() || items.isEmpty()) return
        runCatching {
            val json = JSONObject().apply {
                put("hash", hash); put("at", System.currentTimeMillis())
                put("ok", okSites)
                put("items", JSONArray().apply {
                    items.take(400).forEach { (site, v) -> put(JSONObject().apply {
                        put("site", site.key); put("id", v.id); put("name", v.name)
                        put("pic", v.pic); put("picRef", v.picReferer)
                        put("remarks", v.remarks); put("year", v.year)
                        put("area", v.area); put("type", v.typeName)
                        put("score", v.score)
                    }) }
                })
            }
            writeCacheFile(cacheFile("fusion-cache", configUrl + "|" + cat), json.toString())
        }
    }

    fun loadFusionCache(configUrl: String, cat: String): FusionCache? {
        if (configUrl.isBlank()) return null
        val file = cacheFile("fusion-cache", configUrl + "|" + cat)
        if (!file.exists()) return null
        val cache = runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val arr = json.optJSONArray("items") ?: return@runCatching null
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    val site = o.optString("site").trim()
                    if (name.isBlank() || site.isBlank()) continue
                    add(site to Vod(
                        id = o.optString("id"), name = name,
                        pic = o.optString("pic"), picReferer = o.optString("picRef"),
                        remarks = o.optString("remarks"), year = o.optString("year"),
                        area = o.optString("area"), typeName = o.optString("type"),
                        score = o.optString("score")))
                }
            }
            if (items.isEmpty()) null else FusionCache(
                json.optString("hash"), json.optLong("at"), json.optInt("ok"), items)
        }.getOrNull()
        if (cache == null) runCatching { file.delete() } // 损坏自动清，下次融合重建
        return cache
    }

    /** 旧版只存了地址列表，迁移成带名字的直播源条目 */
    fun migrateLiveUrls() {
        if (liveEntries.isEmpty() && liveUrls.isNotEmpty()) {
            liveEntries = liveUrls.mapIndexed { i, u ->
                LiveEntry(if (i == 0) "我的直播源" else "我的直播源${i + 1}", u)
            }
            if (activeLiveUrl.isBlank()) activeLiveUrl = liveUrls.first()
        }
    }

    var themeDark: Boolean
        get() = prefs.getBoolean("theme_dark", true)
        set(v) = prefs.edit().putBoolean("theme_dark", v).apply()

    var defaultSpeed: Float
        get() = prefs.getFloat("speed", 1f)
        set(v) = prefs.edit().putFloat("speed", v).apply()

    var bigText: Boolean
        get() = prefs.getBoolean("big_text", false)
        set(v) = prefs.edit().putBoolean("big_text", v).apply()

    var softDecode: Boolean
        get() = prefs.getBoolean("soft_decode", false)
        set(v) = prefs.edit().putBoolean("soft_decode", v).apply()

    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto_update", true)
        set(v) = prefs.edit().putBoolean("auto_update", v).apply()

    /** 上次检查更新时间/结果，设置页可见，失败不静默 */
    var lastUpdateCheckAt: Long
        get() = prefs.getLong("update_check_at", 0L)
        set(v) = prefs.edit().putLong("update_check_at", v).apply()

    var lastUpdateCheckMsg: String
        get() = prefs.getString("update_check_msg", "") ?: ""
        set(v) = prefs.edit().putString("update_check_msg", v).apply()

    var dismissedUpdateVer: String
        get() = prefs.getString("dismissed_update_ver", "") ?: ""
        set(v) = prefs.edit().putString("dismissed_update_ver", v).apply()

    var dismissedUpdateUntil: Long
        get() = prefs.getLong("dismissed_update_until", 0L)
        set(v) = prefs.edit().putLong("dismissed_update_until", v).apply()

    var autoNext: Boolean
        get() = prefs.getBoolean("auto_next", true)
        set(v) = prefs.edit().putBoolean("auto_next", v).apply()

    var bufferSeconds: Int
        get() = prefs.getInt("buffer_s", 30)
        set(v) = prefs.edit().putInt("buffer_s", v).apply()

    private fun readArray(key: String): JSONArray =
        runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray())

    private fun writeArray(key: String, arr: JSONArray) =
        prefs.edit().putString(key, arr.toString()).apply()

    fun favorites(): List<HistoryItem> = readItems("favorites")
    fun history(): List<HistoryItem> = readItems("history")

    private fun readItems(key: String): List<HistoryItem> {
        val arr = readArray(key)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    HistoryItem(
                        o.optString("siteKey"), o.optString("siteName"),
                        o.optString("vodId"), o.optString("vodName"), o.optString("pic"),
                        o.optString("epName"), o.optString("epUrl"),
                        o.optLong("pos"), o.optLong("at")
                    )
                )
            }
        }.sortedByDescending { it.updatedAt }
    }

    private fun itemJson(it: HistoryItem) = JSONObject().apply {
        put("siteKey", it.siteKey); put("siteName", it.siteName)
        put("vodId", it.vodId); put("vodName", it.vodName); put("pic", it.pic)
        put("epName", it.episodeName); put("epUrl", it.episodeUrl)
        put("pos", it.positionMs); put("at", it.updatedAt)
    }

    fun isFavorite(siteKey: String, vodId: String): Boolean =
        favorites().any { it.siteKey == siteKey && it.vodId == vodId }

    fun toggleFavorite(item: HistoryItem): Boolean {
        val list = favorites().toMutableList()
        val exists = list.removeAll { it.siteKey == item.siteKey && it.vodId == item.vodId }
        if (!exists) list.add(0, item)
        writeArray("favorites", JSONArray().apply { list.forEach { put(itemJson(it)) } })
        return !exists
    }

    fun saveHistory(item: HistoryItem) {
        val list = history().filterNot {
            it.siteKey == item.siteKey && it.vodId == item.vodId
        }.toMutableList()
        list.add(0, item)
        writeArray(
            "history",
            JSONArray().apply { list.take(100).forEach { put(itemJson(it)) } }
        )
    }

    fun clearHistory() = writeArray("history", JSONArray())
    fun clearFavorites() = writeArray("favorites", JSONArray())

    // 已删站点（按配置区分，持久保存，设置里可恢复）
    fun hiddenSites(): List<HiddenSite> =
        prefs.getString("hidden_sites", "")!!.split("\n").filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split("\t")
                if (p.size >= 3) HiddenSite(p[0], p[1], p[2], p.getOrNull(3) == "1") else null
            }
    fun hiddenSiteKeys(configUrl: String): Set<String> =
        hiddenSites().filter { it.configUrl == configUrl }.map { it.siteKey }.toSet()
    private fun saveHidden(list: List<HiddenSite>) = prefs.edit().putString(
        "hidden_sites",
        list.distinctBy { it.configUrl + "|" + it.siteKey }
            .joinToString("\n") { "${it.configUrl}\t${it.siteKey}\t${it.siteName}\t${if (it.wasOk) 1 else 0}" }
    ).apply()
    fun hideSite(configUrl: String, siteKey: String, siteName: String, wasOk: Boolean = false) =
        saveHidden(hiddenSites() + HiddenSite(configUrl, siteKey, siteName, wasOk))
    fun hideSites(configUrl: String, sites: List<Triple<String, String, Boolean>>) =
        saveHidden(hiddenSites() + sites.map { HiddenSite(configUrl, it.first, it.second, it.third) })
    /** 只保留成功过可恢复的已删站点，不成功的直接清理不占屏 */
    fun pruneHiddenSites(keep: (HiddenSite) -> Boolean) = saveHidden(hiddenSites().filter(keep))
    fun restoreSite(configUrl: String, siteKey: String) =
        saveHidden(hiddenSites().filterNot { it.configUrl == configUrl && it.siteKey == siteKey })
    fun restoreAllSites() = saveHidden(emptyList())

    // 站点健康状态（成功保留在前，失败不占首页，设置里标状态）
    fun siteHealth(configUrl: String): Map<String, Long> =
        prefs.getString("site_health", "")!!.split("\n").filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split("\t")
                if (p.size >= 3 && p[0] == configUrl) p[1] to (p[2].toLongOrNull() ?: -1L)
                else null
            }.toMap()
    fun saveSiteHealth(configUrl: String, key: String, ms: Long) {
        val others = prefs.getString("site_health", "")!!.split("\n")
            .filter { it.isNotBlank() && !it.startsWith("$configUrl\t$key\t") }
        prefs.edit().putString("site_health",
            (others + "$configUrl\t$key\t$ms").joinToString("\n")).apply()
    }
    // 源可用性（可用保留、不可用不导入；列表自动提示）
    fun sourceHealth(): Map<String, Long> =
        prefs.getString("source_health", "")!!.split("\n").filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split("\t")
                if (p.size >= 2) p[0] to (p[1].toLongOrNull() ?: -1L) else null
            }.toMap()
    fun saveSourceHealth(url: String, ms: Long) {
        val others = prefs.getString("source_health", "")!!.split("\n")
            .filter { it.isNotBlank() && !it.startsWith("$url\t") }
        prefs.edit().putString("source_health",
            (others + "$url\t$ms").joinToString("\n")).apply()
    }
    fun removeSourceHealth(urls: Set<String>) {
        val keep = prefs.getString("source_health", "")!!.split("\n")
            .filter { it.isNotBlank() && it.substringBefore("\t") !in urls }
        prefs.edit().putString("source_health", keep.joinToString("\n")).apply()
    }
    fun removeFavorite(siteKey: String, vodId: String) {
        val list = favorites().filterNot { it.siteKey == siteKey && it.vodId == vodId }
        writeArray("favorites", JSONArray().apply { list.forEach { put(itemJson(it)) } })
    }
}

// ------------------------- source list (多仓为主) -------------------------

data class SourceEntry(val name: String, val url: String, val multi: Boolean)

data class HiddenSite(val configUrl: String, val siteKey: String, val siteName: String, val wasOk: Boolean = false)

/** Parse a pasted/file source list: "名称 URL" per line, section headers
 *  containing 多仓 mark following entries as multi-warehouse. */
object SourceListParser {
    fun parse(text: String): List<SourceEntry> {
        var multiSection = false
        val out = mutableListOf<SourceEntry>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim().trimStart('﻿')
            if (line.isBlank()) continue
            val m = Regex("""https?://\S+""").find(line)
            if (m == null) {
                if (line.contains("多仓")) multiSection = true
                else if (line.contains("单源") || line.contains("单仓")) multiSection = false
                continue
            }
            val url = m.value.trimEnd(',', '，', ';', '；')
            var name = line.substring(0, m.range.first).trim()
                .replace(Regex("""^\d+[、.．)]\s*"""), "").trim()
            if (name.isBlank()) name = runCatching { URL(url).host }.getOrDefault(url)
            val multi = multiSection || name.contains("多仓")
            if (!AdultFilter.isAdult(name, url)) out.add(SourceEntry(name, url, multi))
        }
        return out.distinctBy { it.url }
            .sortedWith(compareByDescending<SourceEntry> { it.multi })
    }
}

// --------------------------------- EPG -------------------------------------

data class Programme(val channel: String, val title: String, val startMs: Long, val stopMs: Long)

object EpgParser {
    private fun parseTime(raw: String): Long {
        val digits = raw.trim().take(14)
        if (digits.length < 14) return 0
        return runCatching {
            val fmt = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US)
            fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
            fmt.parse(digits)?.time ?: 0
        }.getOrDefault(0)
    }

    /** XMLTV: <programme start=".." stop=".." channel=".."><title>..</title> */
    fun parse(raw: String): List<Programme> {
        val out = mutableListOf<Programme>()
        val re = Regex(
            """<programme[^>]*start="([^"]*)"[^>]*stop="([^"]*)"[^>]*channel="([^"]*)"[^>]*>(.*?)</programme>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        for (m in re.findAll(raw)) {
            val title = Regex("""<title[^>]*>(?:<!\[CDATA\[)?(.*?)(?:]]>)?</title>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                .find(m.groupValues[4])?.groupValues?.get(1)?.trim().orEmpty()
            if (title.isNotBlank()) out.add(
                Programme(m.groupValues[3].trim(), title,
                    parseTime(m.groupValues[1]), parseTime(m.groupValues[2]))
            )
        }
        return out
    }

    fun nowNext(programmes: List<Programme>, channelName: String): String {
        val now = System.currentTimeMillis()
        val mine = programmes.filter {
            it.channel.equals(channelName, true) ||
                it.channel.contains(channelName) || channelName.contains(it.channel)
        }.sortedBy { it.startMs }
        if (mine.isEmpty()) return ""
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
        val current = mine.firstOrNull { now in it.startMs until it.stopMs }
        val next = mine.firstOrNull { it.startMs > now }
        return when {
            current != null && next != null ->
                "正在播 ${current.title} · ${fmt.format(java.util.Date(next.startMs))} ${next.title}"
            current != null -> "正在播 ${current.title}"
            next != null -> "${fmt.format(java.util.Date(next.startMs))} ${next.title}"
            else -> ""
        }
    }
}

// ------------------------- 直播源清单 / 探测 / 种子 -------------------------

/** 解析整份直播源清单：名称+地址一行一条（空格/逗号分隔均可）、纯地址行、
 *  或带 lives 数组的 JSON 配置。整份播放列表不在这里处理，见 LiveParser.isPlaylist。 */
object LiveListParser {
    fun parse(text: String): List<LiveEntry> {
        val t = text.trim().trimStart('﻿')
        if (t.startsWith("{")) {
            val fromJson = runCatching {
                val json = JSONObject(ConfigParser.stripComments(t))
                val arr = json.optJSONArray("lives") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val u = o.optString("url").trim()
                        if (u.startsWith("http") &&
                            !AdultFilter.isAdult(o.optString("name"), u)) add(LiveEntry(
                            o.optString("name").ifBlank { "直播源${i + 1}" }, u,
                            o.optString("epg").trim()))
                    }
                }
            }.getOrDefault(emptyList())
            if (fromJson.isNotEmpty()) return fromJson.distinctBy { it.url }
        }
        val out = mutableListOf<LiveEntry>()
        for (rawLine in t.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank() || line.startsWith("#")) continue
            val m = Regex("""https?://\S+""").find(line) ?: continue
            val url = m.value.trimEnd(',', '，', ';', '；', '"', '\'')
            var name = line.substring(0, m.range.first).trim()
                .trimEnd(',', '，', ':', '：', '|', '-').trim()
                .replace(Regex("""^\d+[、.．)]\s*"""), "").trim()
            if (name.isBlank())
                name = runCatching { URL(url).host }.getOrDefault("直播源")
            if (!AdultFilter.isAdult(name, url)) out.add(LiveEntry(name, url))
        }
        return out.distinctBy { it.url }
    }
}

object LiveProbe {
    /** 读取一个直播源的原始文本：网络地址走 HTTP，local: 读本机文件 */
    fun fetchRaw(context: Context, entry: LiveEntry, timeoutMs: Int = 10000): String =
        if (entry.isLocal) {
            val f = java.io.File(context.filesDir, entry.url.removePrefix("local:"))
            if (!f.exists()) throw IllegalStateException("本机播放列表文件不存在")
            f.readText(Charsets.UTF_8)
        } else Http.get(entry.url, timeoutMs)

    /** 探测可用性：能拉取并解析出频道才算可用。返回 频道数 to 耗时ms，失败抛异常 */
    fun probe(context: Context, entry: LiveEntry, timeoutMs: Int = 8000): Pair<Int, Long> {
        val start = System.currentTimeMillis()
        val raw = fetchRaw(context, entry, timeoutMs)
        val channels = LiveParser.parse(raw, entry.name, entry.url)
        if (channels.isEmpty()) throw IllegalStateException("没解析到频道")
        return channels.size to (System.currentTimeMillis() - start)
    }
}

/** 可选种子：构建时若 assets 里放了 live_seed.txt，自动预置到本机直播源。
 *  公开构建不带种子文件，什么都不预置。种子带版本号
 *  （assets/live_seed_version.txt）：覆盖升级时只补缺失的源，
 *  用户已删的源、自动清理删掉的无效频道都不复活，
 *  已保存的源和当前使用源不被覆盖。
 *  种子清单一行一条「名称<TAB>地址」，地址可以是网络地址，
 *  也可以是 asset:文件名（整份播放列表随包预置到本机）。 */
object LiveSeed {
    fun ensure(context: Context, store: Store) {
        store.migrateLiveUrls()
        val text = runCatching {
            context.assets.open("live_seed.txt").bufferedReader(Charsets.UTF_8).readText()
        }.getOrNull() ?: return // 无种子：不标记，带种子的包覆盖进来时再预置
        val version = runCatching {
            context.assets.open("live_seed_version.txt").bufferedReader(Charsets.UTF_8)
                .readText().trim().toInt()
        }.getOrDefault(1)
        val stored = if (store.liveSeedDone && store.liveSeedVersion == 0) 1
            else store.liveSeedVersion
        if (version <= stored) return
        runCatching {
            val seeded = mutableListOf<LiveEntry>()
            if (LiveParser.isPlaylist(text)) {
                val count = LiveParser.parse(text).size
                if (count > 0) {
                    val fileName = "live_seed_playlist.txt"
                    val f = java.io.File(context.filesDir, fileName)
                    if (!f.exists()) f.writeText(text, Charsets.UTF_8)
                    seeded.add(LiveEntry("我的直播源", "local:$fileName", channels = count))
                }
            } else {
                for (line in text.lineSequence()) {
                    val l = line.trim()
                    if (l.isBlank() || l.startsWith("#")) continue
                    val parts = l.split("\t", limit = 2)
                    val name: String
                    val addr: String
                    if (parts.size == 2) { name = parts[0].trim(); addr = parts[1].trim() }
                    else {
                        val m = Regex("""(https?://\S+|asset:\S+)""").find(l) ?: continue
                        addr = m.value
                        name = l.substring(0, m.range.first).trim().ifBlank { "直播源" }
                    }
                    when {
                        addr.startsWith("asset:") -> {
                            val assetName = addr.removePrefix("asset:")
                            val content = runCatching {
                                context.assets.open(assetName)
                                    .bufferedReader(Charsets.UTF_8).readText()
                            }.getOrNull() ?: continue
                            val count = LiveParser.parse(content).size
                            if (count == 0) continue
                            val fileName = "live_seed_$assetName"
                            val f = java.io.File(context.filesDir, fileName)
                            if (!f.exists()) f.writeText(content, Charsets.UTF_8)
                            seeded.add(LiveEntry(name, "local:$fileName", channels = count))
                        }
                        addr.startsWith("http") -> seeded.add(LiveEntry(name, addr))
                    }
                }
                if (seeded.isEmpty()) seeded.addAll(LiveListParser.parse(text))
            }
            // 升级瘦身：旧种子里已剔除的源清掉（用户自加的不动；
            // 老版本没记种子清单时，健康标记为种子预置值 1 的视为旧种子）
            val newUrls = seeded.map { it.url }.toSet()
            val oldSeeded = store.seededLiveUrls
            val health = store.liveHealth()
            val pruned = store.liveEntries.filter { e ->
                e.url in newUrls || (e.url !in oldSeeded &&
                    !(oldSeeded.isEmpty() && health[e.url] == 1L))
            }
            val retired = store.liveEntries.map { it.url }.toSet() - pruned.map { it.url }.toSet()
            if (retired.isNotEmpty()) {
                store.liveEntries = pruned
                // 退役的旧种子记墓碑：配置自带同地址、后续补源都不能把它复活；
                // 用户手动重新导入同一地址时会清除墓碑（见直播源管理导入）。
                retired.forEach { store.addRemovedLiveSource(it); store.deleteLiveChannelCache(it) }
                store.removeLiveHealth(retired)
                if (store.activeLiveUrl in retired)
                    store.activeLiveUrl = pruned.firstOrNull()?.url ?: ""
            }
            store.seededLiveUrls = newUrls
            // 只补缺失的源；被自动清理删掉的整源不复活
            val removed = store.removedLiveSources()
            val missing = seeded.filter { s ->
                s.url !in removed && store.liveEntries.none { it.url == s.url }
            }
            if (missing.isNotEmpty()) {
                store.liveEntries = (missing + store.liveEntries).distinctBy { it.url }
                missing.forEach { store.saveLiveHealth(it.url, 1L) }
            }
            if (store.activeLiveUrl.isBlank() ||
                store.liveEntries.none { it.url == store.activeLiveUrl }) {
                store.activeLiveUrl = store.liveEntries.firstOrNull()?.url ?: ""
            }
            store.liveSeedVersion = version
            store.liveSeedDone = true
        }
    }
}

/** 可选配置种子：构建时若 assets 里放了 config_seed.json，自动预置为本机配置
 *  （local:config_seed.json），并可在设置里切换/删除。公开构建不带种子文件，
 *  什么都不预置。种子带版本号（assets/config_seed_version.txt）：覆盖升级时
 *  更新本机配置内容，只补缺失的源条目，已保存配置与当前使用源不被覆盖，
 *  用户删掉的条目在同版本内不复活。 */
object ConfigSeed {
    const val LOCAL_URL = "local:config_seed.json"
    fun ensure(context: Context, store: Store) {
        val text = runCatching {
            context.assets.open("config_seed.json").bufferedReader(Charsets.UTF_8).readText()
        }.getOrNull() ?: return
        val version = runCatching {
            context.assets.open("config_seed_version.txt").bufferedReader(Charsets.UTF_8)
                .readText().trim().toInt()
        }.getOrDefault(1)
        if (version <= store.configSeedVersion) return
        runCatching {
            val parsed = ConfigParser.parse(LOCAL_URL, text)
            if (parsed.sites.isEmpty() && parsed.lives.isEmpty()) return
            java.io.File(context.filesDir, "config_seed.json")
                .writeText(text, Charsets.UTF_8)
            val name = runCatching {
                context.assets.open("config_seed_name.txt").bufferedReader(Charsets.UTF_8)
                    .readText().trim()
            }.getOrDefault("").ifBlank { parsed.name.ifBlank { "内置配置" } }
            if (store.sourceEntries.none { it.url == LOCAL_URL }) {
                store.sourceEntries = (store.sourceEntries +
                    SourceEntry(name, LOCAL_URL, false))
                    .sortedWith(compareByDescending<SourceEntry> { it.multi })
            }
            // 升级瘦身：种子配置更新后切到新版融合配置，清旧站点的隐藏/健康记录
            store.pruneHiddenSites { it.configUrl != LOCAL_URL }
            if (store.activeConfigUrl.isBlank() || store.activeConfigUrl == LOCAL_URL) {
                store.activeConfigUrl = LOCAL_URL
                store.configUrls = (listOf(LOCAL_URL) + store.configUrls).distinct()
            }
            // 配置里的直播源同步进直播源列表：先清上版配置种子带入、这版已
            // 剔除的旧条目（用户自加的、直播种子仍在用的不动），再只补缺失。
            val newLiveUrls = parsed.lives.map { it.url }.toSet()
            val oldConfigSeeded = store.seededConfigLiveUrls
            if (oldConfigSeeded.isNotEmpty()) {
                val retired = store.liveEntries.map { it.url }
                    .filter { it in oldConfigSeeded && it !in newLiveUrls &&
                        it !in store.seededLiveUrls }.toSet()
                if (retired.isNotEmpty()) {
                    store.liveEntries = store.liveEntries.filterNot { it.url in retired }
                    retired.forEach {
                        store.addRemovedLiveSource(it); store.deleteLiveChannelCache(it)
                    }
                    store.removeLiveHealth(retired)
                    if (store.activeLiveUrl in retired)
                        store.activeLiveUrl = store.liveEntries.firstOrNull()?.url ?: ""
                }
            }
            store.seededConfigLiveUrls = newLiveUrls
            val removed = store.removedLiveSources()
            val missing = parsed.lives
                .filter { it.url !in removed &&
                    store.liveEntries.none { e -> e.url == it.url } }
                .map { LiveEntry(it.name, it.url, it.epg) }
            if (missing.isNotEmpty())
                store.liveEntries = (store.liveEntries + missing).distinctBy { it.url }
            store.configSeedVersion = version
        }
    }

    /** 读取本机配置种子原文（local: 地址），供导入/检测共用 */
    fun readLocal(context: Context, url: String): String {
        val f = java.io.File(context.filesDir, url.removePrefix("local:"))
        if (!f.exists()) throw IllegalStateException("本机配置不存在")
        return f.readText(Charsets.UTF_8)
    }
}

/** 可选源清单种子：assets/source_seed.txt 一行一条「名称<TAB>地址<TAB>多仓1/0」，
 *  自动补进已保存源列表。公开构建不带种子文件，什么都不预置。
 *  版本号 assets/source_seed_version.txt，同版本删掉不复活。 */
object SourceSeed {
    fun ensure(context: Context, store: Store) {
        val text = runCatching {
            context.assets.open("source_seed.txt").bufferedReader(Charsets.UTF_8).readText()
        }.getOrNull() ?: return
        val version = runCatching {
            context.assets.open("source_seed_version.txt").bufferedReader(Charsets.UTF_8)
                .readText().trim().toInt()
        }.getOrDefault(1)
        if (version <= store.sourceSeedVersion) return
        runCatching {
            val seeded = text.lineSequence().mapNotNull { line ->
                val p = line.trim().split("\t")
                if (p.size < 2 || !p[1].trim().startsWith("http")) null
                else if (AdultFilter.isAdult(p[0], p[1])) null
                else SourceEntry(p[0].trim(), p[1].trim(), p.getOrNull(2)?.trim() == "1")
            }.toList()
            val newUrls = seeded.map { it.url }.toSet()
            val oldSeeded = store.seededSourceUrls
            val health = store.sourceHealth()
            val pruned = store.sourceEntries.filter { e ->
                e.url in newUrls || e.url == ConfigSeed.LOCAL_URL ||
                    (e.url !in oldSeeded && !(oldSeeded.isEmpty() && health[e.url] == 1L))
            }
            if (pruned.size != store.sourceEntries.size) store.sourceEntries = pruned
            store.seededSourceUrls = newUrls
            val missing = seeded.filter { s ->
                store.sourceEntries.none { it.url == s.url } }
            if (missing.isNotEmpty()) {
                store.sourceEntries = (missing + store.sourceEntries)
                    .distinctBy { it.url }
                    .sortedWith(compareByDescending<SourceEntry> { it.multi })
                missing.forEach { store.saveSourceHealth(it.url, 1L) }
            }
            store.sourceSeedVersion = version
        }
    }
}
