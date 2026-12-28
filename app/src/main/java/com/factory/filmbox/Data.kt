package com.factory.filmbox

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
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

data class BoxConfig(
    val url: String,
    val name: String,
    val sites: List<Site>,
    val lives: List<LiveSource>,
    val wallpaper: String = "",
    val spider: String = ""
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
    val playUrl: String = ""
) {
    /** Episodes grouped by playback line: line name -> [(episode name, url)] */
    fun episodeLines(): List<Pair<String, List<Pair<String, String>>>> {
        if (playUrl.isBlank()) return emptyList()
        val lines = playFrom.split("$$$")
        val groups = playUrl.split("$$$")
        return groups.mapIndexed { i, group ->
            val lineName = lines.getOrNull(i)?.trim().orEmpty().ifBlank { "线路${i + 1}" }
            val eps = group.split("#").mapNotNull { ep ->
                val parts = ep.split("$", limit = 2)
                when {
                    parts.size == 2 && parts[1].isNotBlank() ->
                        parts[0].trim().ifBlank { "播放" } to parts[1].trim()
                    ep.trim().startsWith("http") -> "播放" to ep.trim()
                    else -> null
                }
            }
            lineName to eps
        }.filter { it.second.isNotEmpty() }
    }
}

data class Channel(val group: String, val name: String, val url: String, val logo: String = "")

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
                        if (u.isNotBlank()) add(o.optString("name").ifBlank { u } to u)
                    }
                }
            )
        }
        val sites = buildList {
            val arr = json.optJSONArray("sites") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val api = o.optString("api").trim()
                if (api.isBlank()) continue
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
                            is String -> e
                            else -> e.toString()
                        },
                        jar = o.optString("jar").trim()
                    )
                )
            }
        }
        val lives = buildList {
            val arr = json.optJSONArray("lives") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url").trim()
                if (u.isBlank()) continue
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
            spider = json.optString("spider").trim()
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

    private fun fetchJson(site: Site, params: Map<String, String>): JSONObject {
        val raw = Http.get(buildUrl(site, params))
        return JSONObject(ConfigParser.stripComments(raw).trim().trimStart('﻿'))
    }

    private fun parseVod(o: JSONObject): Vod = Vod(
        id = o.optString("vod_id"),
        name = o.optString("vod_name").trim(),
        pic = o.optString("vod_pic").trim(),
        remarks = o.optString("vod_remarks").trim(),
        year = o.optString("vod_year").trim(),
        area = o.optString("vod_area").trim(),
        typeName = o.optString("type_name").trim(),
        actor = o.optString("vod_actor").trim(),
        director = o.optString("vod_director").trim(),
        content = o.optString("vod_content").replace(Regex("<[^>]+>"), "").trim(),
        playFrom = o.optString("vod_play_from").trim(),
        playUrl = o.optString("vod_play_url").trim()
    )

    fun parseList(json: JSONObject): Pair<List<Category>, List<Vod>> {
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
                parseVod(o).takeIf { it.name.isNotBlank() }?.let { add(it) }
            }
        }
        return cats to vods
    }

    /** Home: categories + latest list. */
    fun home(site: Site, spider: String = ""): Pair<List<Category>, List<Vod>> = when (site.type) {
        1 -> parseList(fetchJson(site, mapOf("ac" to "list", "pg" to "1")))
        0 -> XmlCms.home(site)
        3 -> SiteEngine.home(site, spider)
        else -> throw UnsupportedOperationException("不支持的站点类型 type=${site.type}")
    }

    fun category(site: Site, typeId: String, page: Int, spider: String = ""): List<Vod> = when (site.type) {
        1 -> parseList(
            fetchJson(site, mapOf("ac" to "list", "t" to typeId, "pg" to page.toString()))
        ).second
        0 -> XmlCms.category(site, typeId, page)
        3 -> SiteEngine.category(site, spider, typeId, page)
        else -> throw UnsupportedOperationException("不支持的站点类型 type=${site.type}")
    }

    fun detail(site: Site, vodId: String, spider: String = ""): Vod = when (site.type) {
        1 -> parseList(fetchJson(site, mapOf("ac" to "detail", "ids" to vodId))).second
            .firstOrNull() ?: throw IllegalStateException("详情为空")
        0 -> XmlCms.detail(site, vodId)
        3 -> SiteEngine.detail(site, spider, vodId)
        else -> throw UnsupportedOperationException("不支持的站点类型 type=${site.type}")
    }

    fun search(site: Site, keyword: String, spider: String = ""): List<Vod> = when (site.type) {
        1 -> {
            val byDetail = runCatching {
                parseList(fetchJson(site, mapOf("ac" to "detail", "wd" to keyword))).second
            }.getOrDefault(emptyList())
            if (byDetail.isNotEmpty()) byDetail
            else parseList(fetchJson(site, mapOf("ac" to "list", "wd" to keyword))).second
        }
        0 -> XmlCms.search(site, keyword)
        3 -> SiteEngine.search(site, spider, keyword)
        else -> emptyList()
    }

    /** Resolve episode id to direct URL (type 3 may need engine play). */
    fun playUrl(site: Site, spider: String, flag: String, id: String): Pair<String, Map<String, String>> =
        if (id.startsWith("http") && site.type != 3) id to emptyMap()
        else if (site.type == 3) SiteEngine.play(site, spider, flag, id)
        else id to emptyMap()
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

    private fun parse(raw: String): Pair<List<Category>, List<Vod>> {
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
                    pic = tag(b, "pic"),
                    remarks = tag(b, "note"),
                    year = tag(b, "year"),
                    area = tag(b, "area"),
                    typeName = tag(b, "type"),
                    actor = tag(b, "actor"),
                    director = tag(b, "director"),
                    content = tag(b, "des").replace(Regex("<[^>]+>"), ""),
                    playFrom = dd.joinToString("$$$") { it.groupValues[1] },
                    playUrl = dd.joinToString("$$$") { it.groupValues[2].trim() }
                )
            }.filter { it.name.isNotBlank() }.toList()
        return cats to vods
    }

    private fun fetch(site: Site, params: Map<String, String>): Pair<List<Category>, List<Vod>> {
        val base = site.api.trim()
        val sep = if (base.contains("?")) "&" else "?"
        val qs = params.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        return parse(Http.get(base + sep + qs))
    }

    fun home(site: Site) = fetch(site, mapOf("ac" to "list", "pg" to "1"))
    fun category(site: Site, typeId: String, page: Int) =
        fetch(site, mapOf("ac" to "list", "t" to typeId, "pg" to page.toString())).second

    fun detail(site: Site, vodId: String): Vod =
        fetch(site, mapOf("ac" to "videolist", "ids" to vodId)).second.firstOrNull()
            ?: throw IllegalStateException("详情为空")

    fun search(site: Site, keyword: String): List<Vod> =
        fetch(site, mapOf("ac" to "list", "wd" to keyword)).second
}

object LiveParser {
    fun parse(raw: String): List<Channel> {
        val text = raw.trim().trimStart('﻿')
        return if (text.startsWith("#EXTM3U") || text.contains("#EXTINF")) parseM3u(text)
        else parseTxt(text)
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
                l.startsWith("http") && name.isNotBlank() -> {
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
            val idx = l.indexOf(",http").takeIf { it > 0 } ?: l.indexOf("，http").takeIf { it > 0 }
            if (idx != null) {
                out.add(Channel(group, l.substring(0, idx).trim(), l.substring(idx + 1).trim()))
            }
        }
        return out
    }
}

/** All persistence is local SharedPreferences JSON. No account, no cloud. */
class Store(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("filmbox", Context.MODE_PRIVATE)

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

    var liveUrls: List<String>
        get() = prefs.getString("live_urls", "")!!.split("\n").filter { it.isNotBlank() }
        set(v) = prefs.edit().putString("live_urls", v.distinct().joinToString("\n")).apply()

    var themeDark: Boolean
        get() = prefs.getBoolean("theme_dark", true)
        set(v) = prefs.edit().putBoolean("theme_dark", v).apply()

    var defaultSpeed: Float
        get() = prefs.getFloat("speed", 1f)
        set(v) = prefs.edit().putFloat("speed", v).apply()

    var bigText: Boolean
        get() = prefs.getBoolean("big_text", false)
        set(v) = prefs.edit().putBoolean("big_text", v).apply()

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
                if (p.size >= 3) HiddenSite(p[0], p[1], p[2]) else null
            }
    fun hiddenSiteKeys(configUrl: String): Set<String> =
        hiddenSites().filter { it.configUrl == configUrl }.map { it.siteKey }.toSet()
    private fun saveHidden(list: List<HiddenSite>) = prefs.edit().putString(
        "hidden_sites",
        list.distinctBy { it.configUrl + "|" + it.siteKey }
            .joinToString("\n") { "${it.configUrl}\t${it.siteKey}\t${it.siteName}" }
    ).apply()
    fun hideSite(configUrl: String, siteKey: String, siteName: String) =
        saveHidden(hiddenSites() + HiddenSite(configUrl, siteKey, siteName))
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
    fun removeFavorite(siteKey: String, vodId: String) {
        val list = favorites().filterNot { it.siteKey == siteKey && it.vodId == vodId }
        writeArray("favorites", JSONArray().apply { list.forEach { put(itemJson(it)) } })
    }
}

// ------------------------- source list (多仓为主) -------------------------

data class SourceEntry(val name: String, val url: String, val multi: Boolean)

data class HiddenSite(val configUrl: String, val siteKey: String, val siteName: String)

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
            out.add(SourceEntry(name, url, multi))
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
