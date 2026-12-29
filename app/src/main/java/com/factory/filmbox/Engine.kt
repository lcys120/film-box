package com.factory.filmbox

import android.content.Context
import dalvik.system.DexClassLoader
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

// ---------------------------------------------------------------------------
// type=3 site engine (original implementation).
//  - JS sites: api is a .js URL. Two common shapes are supported:
//    a) exported functions init/home/homeVod/category/detail/search/play
//       (module.exports / export default / plain functions), with a
//       synchronous req() bridge and a cheerio subset backed by jsoup.
//    b) drpy-style `var rule = {...}` with host/url/searchUrl and
//       一级/二级/搜索 selector strings, plus pdfa/pdfh/pd helpers.
//  - Jar spider sites: api = csp_XXX, spider jar from config `spider`
//    (optional ;md5;<hash>), loaded with DexClassLoader, CatVod Spider
//    interface called reflectively.
// Importing a config therefore runs third-party JS/jar code, which is how
// this ecosystem works; the settings page says so plainly.
// ---------------------------------------------------------------------------

object SiteEngine {
    @Volatile var appContext: Context? = null
    fun init(context: Context) { appContext = context.applicationContext }

    fun isJar(site: Site) = site.api.trim().startsWith("csp_")
    fun kindLabel(site: Site): String = when {
        site.type == 3 && isJar(site) -> "爬虫"
        site.type == 3 -> "JS"
        site.type == 0 -> "XML"
        else -> "CMS"
    }

    fun home(site: Site, spider: String): Pair<List<Category>, List<Vod>> =
        call(site, spider, "home") { JsEngine.home(site) to JarEngine.home(site, spider) }

    fun category(site: Site, spider: String, typeId: String, page: Int): List<Vod> =
        if (isJar(site)) JarEngine.category(site, spider, typeId, page)
        else JsEngine.category(site, typeId, page)

    fun detail(site: Site, spider: String, vodId: String): Vod =
        if (isJar(site)) JarEngine.detail(site, spider, vodId)
        else JsEngine.detail(site, vodId)

    fun search(site: Site, spider: String, keyword: String): List<Vod> =
        if (isJar(site)) JarEngine.search(site, spider, keyword)
        else JsEngine.search(site, keyword)

    /** Resolve an episode id to a direct play URL. Returns url to headers. */
    fun play(site: Site, spider: String, flag: String, id: String): Pair<String, Map<String, String>> =
        if (isJar(site)) JarEngine.play(site, spider, flag, id)
        else JsEngine.play(site, flag, id)

    private fun <T> call(site: Site, spider: String, what: String, f: () -> Pair<T, T>): T =
        if (isJar(site)) f().second else f().first

    fun parseResult(raw: String, base: String = ""): Pair<List<Category>, List<Vod>> {
        val text = raw.trim()
        if (text.isBlank()) return emptyList<Category>() to emptyList()
        val json = JSONObject(ConfigParser.stripComments(text).trimStart('﻿'))
        return CmsApi.parseList(json, base)
    }

    fun parseDetail(raw: String, base: String = ""): Vod {
        val (_, vods) = parseResult(raw, base)
        return vods.firstOrNull() ?: throw IllegalStateException("详情为空")
    }
}

// ------------------------------- HTTP bridge -------------------------------

class ReqResult(val content: String, val code: Int = 200) {
    override fun toString(): String = content
}

object JsoupBridge {
    private fun els(html: String, selector: String): List<Element> = runCatching {
        val doc = Jsoup.parse(html)
        if (selector.isBlank()) listOf(doc.body()) else doc.select(selector).toList()
    }.getOrDefault(emptyList())

    /** JSON array of {text, html, attrs} for the JS cheerio subset. */
    fun selectJson(html: String, selector: String): String {
        val arr = JSONArray()
        els(html, selector).forEach { e ->
            val o = JSONObject()
            o.put("text", e.text()); o.put("html", e.html()); o.put("outer", e.outerHtml())
            val attrs = JSONObject()
            e.attributes().forEach { attrs.put(it.key, it.value) }
            o.put("attrs", attrs)
            arr.put(o)
        }
        return arr.toString()
    }

    fun pdfa(html: String, selector: String): String =
        JSONArray(els(html, selector).map { it.outerHtml() }).toString()

    fun pdfh(html: String, selector: String): String {
        val (sel, attr) = splitAttr(selector)
        val e = els(html, sel).firstOrNull() ?: return ""
        return if (attr.isBlank()) e.text().trim() else e.attr(attr).trim()
    }

    fun pd(html: String, selector: String, base: String): String {
        val v = pdfh(html, selector)
        return if (v.isBlank() || v.startsWith("http")) v
        else runCatching { URL(URL(base), v).toString() }.getOrDefault(v)
    }

    fun splitAttr(selector: String): Pair<String, String> {
        val parts = selector.split("&&")
        return if (parts.size >= 2) parts[0].trim() to parts[1].trim()
        else selector.trim() to ""
    }

    fun select(html: String, selector: String): List<Element> = els(html, selector)
}

// -------------------------------- JS engine --------------------------------

object JsEngine {
    private val scriptCache = ConcurrentHashMap<String, String>()
    private val localStore = ConcurrentHashMap<String, String>()

    private fun fetchScript(site: Site): String {
        val url = site.api.trim()
        return scriptCache.getOrPut(url) { Http.get(url) }
    }

    private class Session(val cx: RhinoContext, val scope: Scriptable) {
        fun eval(code: String, name: String = "site.js"): Any? =
            cx.evaluateString(scope, code, name, 1, null)
        fun str(code: String): String =
            RhinoContext.toString(eval("(function(){var r=($code);return typeof r==='string'?r:JSON.stringify(r||{});})()"))
    }

    private fun <T> withSession(site: Site, block: (Session) -> T): T {
        val cx = RhinoContext.enter()
        try {
            cx.optimizationLevel = -1
            cx.languageVersion = RhinoContext.VERSION_ES6
            val scope = cx.initStandardObjects()
            installBridges(cx, scope, site)
            var code = fetchScript(site)
            // Rhino has no async/await; req() is synchronous, so strip the
            // keywords and the same code runs sequentially.
            code = code
                .replace(Regex("""export\s+default\s*"""), "var __exports = ")
                .replace(Regex("""export\s*\{[^}]*\}\s*;?"""), "")
                .replace(Regex("""\basync\s+function\b"""), "function")
                .replace(Regex("""\basync\s*\("""), "(")
                .replace(Regex("""\bawait\s+"""), "")
            val s = Session(cx, scope)
            s.eval(code)
            // Normalize exported functions into __api
            s.eval(
                """
                var __api = (typeof __exports !== 'undefined' && __exports) ||
                    (typeof module !== 'undefined' && module.exports) || {};
                ['init','home','homeVod','category','detail','search','play'].forEach(function(k){
                    if (!__api[k] && typeof this[k] === 'function') __api[k] = this[k];
                });
                """.trimIndent()
            )
            runCatching {
                s.eval("if (__api.init) __api.init(${JSONObject.quote(site.ext)});")
            }
            return block(s)
        } finally {
            RhinoContext.exit()
        }
    }

    private fun installBridges(cx: RhinoContext, scope: Scriptable, site: Site) {
        fun put(name: String, value: Any) =
            ScriptableObject.putProperty(scope, name, RhinoContext.javaToJS(value, scope))

        val req = object : Function {
            override fun call(c: RhinoContext, s: Scriptable, thisObj: Scriptable, args: Array<out Any?>): Any {
                val url = args.getOrNull(0)?.toString()?.trim().orEmpty()
                var method = "GET"; var body: String? = null
                val headers = mutableMapOf<String, String>()
                (args.getOrNull(1) as? NativeObject)?.let { opt ->
                    (opt.get("method", opt) as? String)?.let { method = it }
                    (opt.get("data", opt) ?: opt.get("body", opt))?.takeIf {
                        it != Scriptable.NOT_FOUND
                    }?.let { body = it.toString() }
                    (opt.get("headers", opt) as? NativeObject)?.let { h ->
                        h.ids.forEach { id ->
                            val k = id.toString()
                            headers[k] = h.get(k, h)?.toString().orEmpty()
                        }
                    }
                }
                val (code, text) = Http.request(method, url, headers, body)
                return RhinoContext.javaToJS(ReqResult(text, code), s)
            }
            override fun construct(c: RhinoContext, s: Scriptable, args: Array<out Any?>): Scriptable =
                throw UnsupportedOperationException()
            override fun getClassName() = "Function"
            override fun get(name: String, start: Scriptable): Any = Scriptable.NOT_FOUND
            override fun get(index: Int, start: Scriptable): Any = Scriptable.NOT_FOUND
            override fun has(name: String, start: Scriptable) = false
            override fun has(index: Int, start: Scriptable) = false
            override fun put(name: String, start: Scriptable, value: Any?) {}
            override fun put(index: Int, start: Scriptable, value: Any?) {}
            override fun delete(name: String) {}
            override fun delete(index: Int) {}
            override fun getPrototype(): Scriptable? = null
            override fun setPrototype(p: Scriptable?) {}
            override fun getParentScope(): Scriptable? = scope
            override fun setParentScope(p: Scriptable?) {}
            override fun getIds(): Array<Any> = emptyArray()
            override fun getDefaultValue(hint: Class<*>?): Any = "function req() {}"
            override fun hasInstance(instance: Scriptable) = false
        }
        put("req", req)
        put("__jsoup", JsoupBridge)
        put("__siteExt", site.ext)
        put("__siteApi", site.api)

        val helpers = """
            var module = {exports:{}}; var exports = module.exports;
            var console = {log:function(){}, warn:function(){}, error:function(){}};
            function log(){}
            function print(){}
            var local = {
              get:function(k){ return __localGet(String(k)); },
              set:function(k,v){ __localSet(String(k), String(v)); },
              delete:function(k){ __localDel(String(k)); }
            };
            function base64Encode(s){ return __b64e(String(s)); }
            function base64Decode(s){ return __b64d(String(s)); }
            function md5(s){ return __md5(String(s)); }
            function pdfa(html, sel){ return JSON.parse(__jsoup.pdfa(String(html), String(sel))); }
            function pdfh(html, sel){ return __jsoup.pdfh(String(html), String(sel)); }
            function pd(html, sel, base){ return __jsoup.pd(String(html), String(sel), String(base||'')); }
            var cheerio = { load: function(html){
              html = String(html);
              function wrap(els){
                var arr = els.slice();
                arr.text = function(){ return arr.length ? arr[0].text : ''; };
                arr.html = function(){ return arr.length ? arr[0].html : ''; };
                arr.attr = function(n){ return arr.length ? (arr[0].attrs[n] || '') : ''; };
                arr.each = function(fn){ arr.forEach(function(e,i){ fn(i, e); }); return arr; };
                arr.find = function(sel){
                  var out = [];
                  arr.forEach(function(e){ out = out.concat(JSON.parse(__jsoup.selectJson(e.outer, sel))); });
                  return wrap(out);
                };
                arr.first = function(){ return wrap(arr.slice(0,1)); };
                arr.eq = function(i){ return wrap(arr.slice(i,i+1)); };
                return arr;
              }
              return function(sel){
                if (sel && typeof sel === 'object' && sel.outer) return wrap([sel]);
                sel = String(sel);
                if (sel.trim().charAt(0) === '<')
                  return wrap(JSON.parse(__jsoup.selectJson(sel, 'body > *')));
                return wrap(JSON.parse(__jsoup.selectJson(html, sel)));
              };
            }};
        """.trimIndent()
        cx.evaluateString(scope, helpers, "helpers.js", 1, null)

        fun javaFn(name: String, f: (Array<out Any?>) -> Any) {
            val fn = object : Function {
                override fun call(c: RhinoContext, s: Scriptable, t: Scriptable, args: Array<out Any?>): Any = f(args)
                override fun construct(c: RhinoContext, s: Scriptable, args: Array<out Any?>): Scriptable =
                    throw UnsupportedOperationException()
                override fun getClassName() = "Function"
                override fun get(name: String, start: Scriptable): Any = Scriptable.NOT_FOUND
                override fun get(index: Int, start: Scriptable): Any = Scriptable.NOT_FOUND
                override fun has(name: String, start: Scriptable) = false
                override fun has(index: Int, start: Scriptable) = false
                override fun put(name: String, start: Scriptable, value: Any?) {}
                override fun put(index: Int, start: Scriptable, value: Any?) {}
                override fun delete(name: String) {}
                override fun delete(index: Int) {}
                override fun getPrototype(): Scriptable? = null
                override fun setPrototype(p: Scriptable?) {}
                override fun getParentScope(): Scriptable? = scope
                override fun setParentScope(p: Scriptable?) {}
                override fun getIds(): Array<Any> = emptyArray()
                override fun getDefaultValue(hint: Class<*>?): Any = "function"
                override fun hasInstance(instance: Scriptable) = false
            }
            put(name, fn)
        }
        javaFn("__localGet") { localStore[it.getOrNull(0)?.toString().orEmpty()] ?: "" }
        javaFn("__localSet") {
            localStore[it.getOrNull(0)?.toString().orEmpty()] = it.getOrNull(1)?.toString().orEmpty(); ""
        }
        javaFn("__localDel") { localStore.remove(it.getOrNull(0)?.toString().orEmpty()); "" }
        javaFn("__b64e") {
            Base64.getEncoder().encodeToString(it.getOrNull(0)?.toString().orEmpty().toByteArray())
        }
        javaFn("__b64d") {
            runCatching { String(Base64.getDecoder().decode(it.getOrNull(0)?.toString().orEmpty())) }
                .getOrDefault("")
        }
        javaFn("__md5") {
            MessageDigest.getInstance("MD5")
                .digest(it.getOrNull(0)?.toString().orEmpty().toByteArray())
                .joinToString("") { b -> "%02x".format(b) }
        }
    }

    private fun hasApi(s: Session, name: String): Boolean =
        RhinoContext.toBoolean(s.eval("typeof __api.$name === 'function'"))

    private fun ruleJson(s: Session): JSONObject? = runCatching {
        val t = s.str("typeof rule !== 'undefined' ? rule : {}")
        JSONObject(t).takeIf { it.length() > 0 }
    }.getOrNull()

    fun home(site: Site): Pair<List<Category>, List<Vod>> = withSession(site) { s ->
        when {
            hasApi(s, "home") -> {
                val home = SiteEngine.parseResult(s.str("__api.home(false)"), site.api)
                val vods = if (home.second.isEmpty() && hasApi(s, "homeVod"))
                    SiteEngine.parseResult(s.str("__api.homeVod()"), site.api).second else home.second
                home.first to vods
            }
            else -> DrpyRule.home(site, ruleJson(s) ?: throw IllegalStateException("JS 站点没有可调用的 home/rule"))
        }
    }

    fun category(site: Site, typeId: String, page: Int): List<Vod> = withSession(site) { s ->
        if (hasApi(s, "category"))
            SiteEngine.parseResult(
                s.str("__api.category(${JSONObject.quote(typeId)}, $page, false, {})"), site.api
            ).second
        else DrpyRule.category(site, ruleJson(s) ?: throw IllegalStateException("JS 站点不支持分类"), typeId, page)
    }

    fun detail(site: Site, vodId: String): Vod = withSession(site) { s ->
        if (hasApi(s, "detail"))
            SiteEngine.parseDetail(s.str("__api.detail(${JSONObject.quote(vodId)})"), site.api)
        else DrpyRule.detail(site, ruleJson(s) ?: throw IllegalStateException("JS 站点不支持详情"), vodId)
    }

    fun search(site: Site, keyword: String): List<Vod> = withSession(site) { s ->
        if (hasApi(s, "search"))
            SiteEngine.parseResult(s.str("__api.search(${JSONObject.quote(keyword)}, false)"), site.api).second
        else DrpyRule.search(site, ruleJson(s) ?: return@withSession emptyList(), keyword)
    }

    fun play(site: Site, flag: String, id: String): Pair<String, Map<String, String>> =
        withSession(site) { s ->
            if (!hasApi(s, "play")) {
                if (id.startsWith("http")) return@withSession id to emptyMap()
                throw IllegalStateException("该 JS 站点没有 play 解析，无法播放此集")
            }
            val raw = s.str(
                "__api.play(${JSONObject.quote(flag)}, ${JSONObject.quote(id)}, [])"
            )
            parsePlayResult(raw, id)
        }

    fun parsePlayResult(raw: String, fallbackId: String): Pair<String, Map<String, String>> {
        val text = raw.trim()
        if (text.startsWith("http")) return text to emptyMap()
        val json = runCatching { JSONObject(text) }.getOrNull()
            ?: return fallbackId to emptyMap()
        var url = json.optString("url").trim()
            .ifBlank { json.optJSONObject("data")?.optString("url").orEmpty().trim() }
            .ifBlank { json.optString("playUrl").trim() }
            .ifBlank { json.optJSONArray("url")?.optString(0).orEmpty().trim() }
        if (url.isBlank()) {
            if (json.optInt("parse", 0) == 1 && fallbackId.startsWith("http"))
                url = fallbackId
            else throw IllegalStateException("解析结果为空")
        }
        val headers = mutableMapOf<String, String>()
        (json.optJSONObject("header") ?: json.optJSONObject("headers"))?.let { h ->
            h.keys().forEach { headers[it] = h.optString(it) }
        }
        return url.replace("\\/", "/") to headers
    }
}

// ------------------------- drpy rule subset --------------------------------

object DrpyRule {
    private fun host(rule: JSONObject): String = rule.optString("host").trim().trimEnd('/')
    private fun abs(rule: JSONObject, u: String): String {
        val t = u.trim().replace("&amp;", "&")
        if (t.startsWith("//")) return "https:$t"
        if (t.startsWith("http")) return t
        val h = host(rule)
        return runCatching { URL(URL("$h/"), t).toString() }.getOrDefault(h + t)
    }

    private fun categories(rule: JSONObject): List<Category> {
        val names = rule.optString("class_name").split("&").map { it.trim() }.filter { it.isNotEmpty() }
        val urls = rule.optString("class_url").split("&").map { it.trim() }
        return names.mapIndexed { i, n -> Category(urls.getOrNull(i).orEmpty().ifBlank { n }, n) }
    }

    /** Selector string: list;title;pic;remarks;link  (each may end &&attr) */
    private fun parseList(rule: JSONObject, html: String, selector: String): List<Vod> {
        val parts = selector.split(";").map { it.trim() }
        if (parts.isEmpty() || parts[0].isBlank()) return emptyList()
        fun field(e: Element, spec: String): String {
            if (spec.isBlank()) return ""
            val (sel, attr) = JsoupBridge.splitAttr(spec)
            val target = if (sel.isBlank()) e else e.select(sel).firstOrNull() ?: return ""
            if (attr.isBlank()) return target.text().trim()
            val v = target.attr(attr).trim()
            if (v.isNotBlank()) return v
            for (a in listOf("data-src", "data-original", "data-lazy-src", "srcset")) {
                val d = target.attr(a).trim().substringBefore(" ")
                if (d.isNotBlank()) return d
            }
            return target.select("img").firstOrNull()?.let { img ->
                listOf("data-src", "data-original", "src")
                    .firstNotNullOfOrNull { img.attr(it).trim().takeIf { s -> s.isNotBlank() } }
            } ?: ""
        }
        return JsoupBridge.select(html, parts[0]).mapNotNull { e ->
            val name = field(e, parts.getOrNull(1).orEmpty())
            if (name.isBlank() || AdultFilter.isAdult(name)) return@mapNotNull null
            val link = field(e, parts.getOrNull(4).orEmpty())
                .ifBlank { e.select("a").firstOrNull()?.attr("href").orEmpty() }
            Vod(
                id = link, name = name,
                pic = CmsApi.normalizeUrl(abs(rule, field(e, parts.getOrNull(2).orEmpty())), host(rule)),
                picReferer = CmsApi.originOf(host(rule)).let { if (it.isBlank()) "" else "$it/" },
                remarks = field(e, parts.getOrNull(3).orEmpty())
            )
        }
    }

    fun home(site: Site, rule: JSONObject): Pair<List<Category>, List<Vod>> {
        val url = rule.optString("homeUrl").trim().ifBlank { host(rule) }
        val html = Http.get(abs(rule, url))
        val sel = rule.optString("推荐").ifBlank { rule.optString("一级") }
        return categories(rule) to parseList(rule, html, sel)
    }

    fun category(site: Site, rule: JSONObject, typeId: String, page: Int): List<Vod> {
        var url = rule.optString("url").trim()
        if (url.isBlank()) throw IllegalStateException("rule 缺少 url")
        url = url.replace("fyclass", typeId).replace("fypage", page.toString())
            .replace("{{page}}", page.toString())
        val html = Http.get(abs(rule, url))
        return parseList(rule, html, rule.optString("一级"))
    }

    fun search(site: Site, rule: JSONObject, keyword: String): List<Vod> {
        var url = rule.optString("searchUrl").trim()
        if (url.isBlank()) return emptyList()
        url = url.replace("**", java.net.URLEncoder.encode(keyword, "UTF-8"))
            .replace("fypage", "1")
        val html = Http.get(abs(rule, url))
        val sel = rule.optString("搜索").ifBlank { rule.optString("一级") }
        // 搜索 selector may have an extra leading segment in some rules; try as-is first.
        val list = parseList(rule, html, sel)
        return list
    }

    fun detail(site: Site, rule: JSONObject, vodId: String): Vod {
        val url = abs(rule, vodId)
        val html = Http.get(url)
        val second = rule.optJSONObject("二级")
        fun selField(spec: String): String =
            if (spec.isBlank()) "" else JsoupBridge.pdfh(html, spec)
        var name = ""; var pic = ""; var content = ""
        var playFrom = ""; var playUrl = ""
        if (second != null) {
            name = selField(second.optString("title")).substringBefore(" ")
            pic = abs(rule, JsoupBridge.pd(html, second.optString("img"), url))
            content = selField(second.optString("content"))
            val tabsSel = second.optString("tabs")
            val listsSel = second.optString("lists")
            val tabs = if (tabsSel.isBlank()) listOf("播放")
            else JsoupBridge.select(html, tabsSel).map { it.text().trim() }.filter { it.isNotBlank() }
                .ifEmpty { listOf("播放") }
            val lists = if (listsSel.isBlank()) emptyList()
            else JsoupBridge.select(html, listsSel)
            val groups = lists.map { list ->
                list.select("a").map { a ->
                    val epName = a.text().trim().ifBlank { "播放" }
                    val href = a.attr("href").trim()
                    "$epName\$${abs(rule, href)}"
                }.filter { it.substringAfter("$").isNotBlank() }.joinToString("#")
            }.filter { it.isNotBlank() }
            if (groups.isNotEmpty()) {
                playFrom = tabs.take(groups.size).joinToString("$$$")
                    .ifBlank { groups.indices.joinToString("$$$") { "线路${it + 1}" } }
                playUrl = groups.joinToString("$$$")
            }
        }
        if (playUrl.isBlank()) {
            // Fallback: every anchor that looks like an episode/play link.
            val eps = JsoupBridge.select(html, "a").mapNotNull { a ->
                val href = a.attr("href").trim()
                val text = a.text().trim()
                if (href.isBlank() || text.isBlank()) null
                else if (href.contains("play") || href.endsWith(".m3u8") || href.endsWith(".mp4"))
                    "$text\$${abs(rule, href)}" else null
            }.distinct()
            if (eps.isNotEmpty()) { playFrom = "播放"; playUrl = eps.joinToString("#") }
        }
        if (name.isBlank()) name = JsoupBridge.pdfh(html, "title").substringBefore("-").trim()
        return Vod(id = vodId, name = name.ifBlank { "详情" }, pic = pic,
            content = content, playFrom = playFrom, playUrl = playUrl)
    }
}

// ------------------------------- Jar engine --------------------------------

object JarEngine {
    private val classLoaders = ConcurrentHashMap<String, ClassLoader>()
    private val spiders = ConcurrentHashMap<String, Any>()

    private fun jarFile(spider: String): File {
        val ctx = SiteEngine.appContext
            ?: throw IllegalStateException("引擎未初始化")
        val parts = spider.split(";md5;")
        val url = parts[0].trim()
        val md5 = parts.getOrNull(1)?.trim()?.lowercase().orEmpty()
        val dir = File(ctx.filesDir, "spiders").apply { mkdirs() }
        val name = MessageDigest.getInstance("MD5").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) } + ".jar"
        val file = File(dir, name)
        if (!file.exists() || file.length() == 0L) {
            val bytes = Http.bytes(url)
            if (md5.isNotBlank()) {
                val actual = MessageDigest.getInstance("MD5").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                if (actual != md5) throw IllegalStateException("spider jar 校验失败（md5 不符）")
            }
            file.writeBytes(bytes)
        }
        return file
    }

    private fun spider(site: Site, spiderUrl: String): Any {
        val jar = site.jar.ifBlank { spiderUrl }
        if (jar.isBlank()) throw IllegalStateException("配置没有 spider jar，爬虫站点无法运行")
        val className = "com.github.catvod.spider." +
            site.api.trim().removePrefix("csp_")
        val cacheKey = jar + "|" + className + "|" + site.ext
        return spiders.getOrPut(cacheKey) {
            val ctx = SiteEngine.appContext ?: throw IllegalStateException("引擎未初始化")
            val file = jarFile(jar)
            val loader = classLoaders.getOrPut(file.absolutePath) {
                val optDir = File(ctx.cacheDir, "spider-dex").apply { mkdirs() }
                DexClassLoader(file.absolutePath, optDir.absolutePath, null, javaClass.classLoader)
            }
            val cls = loader.loadClass(className)
            val instance = cls.getDeclaredConstructor().newInstance()
            // init(Context, String) preferred, fallbacks tolerated.
            val inited = runCatching {
                cls.getMethod("init", Context::class.java, String::class.java)
                    .invoke(instance, ctx, site.ext); true
            }.getOrElse {
                runCatching {
                    cls.getMethod("init", Context::class.java).invoke(instance, ctx); true
                }.getOrDefault(false)
            }
            if (!inited) runCatching { cls.getMethod("init").invoke(instance) }
            instance
        }
    }

    private fun call(site: Site, spiderUrl: String, method: String, vararg args: Any?): String {
        val instance = spider(site, spiderUrl)
        val cls = instance.javaClass
        val m = cls.methods.firstOrNull { it.name == method && it.parameterCount == args.size }
            ?: throw IllegalStateException("爬虫缺少 $method 方法")
        val result = try {
            m.invoke(instance, *args)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw IllegalStateException(e.targetException?.message ?: "$method 执行失败")
        }
        return result?.toString().orEmpty()
    }

    fun home(site: Site, spiderUrl: String): Pair<List<Category>, List<Vod>> {
        val home = SiteEngine.parseResult(call(site, spiderUrl, "homeContent", false), site.api)
        val vods = if (home.second.isEmpty()) runCatching {
            SiteEngine.parseResult(call(site, spiderUrl, "homeVideoContent"), site.api).second
        }.getOrDefault(emptyList()) else home.second
        return home.first to vods
    }

    fun category(site: Site, spiderUrl: String, typeId: String, page: Int): List<Vod> =
        SiteEngine.parseResult(
            call(site, spiderUrl, "categoryContent", typeId, page.toString(), false, HashMap<String, String>()), site.api
        ).second

    fun detail(site: Site, spiderUrl: String, vodId: String): Vod =
        SiteEngine.parseDetail(call(site, spiderUrl, "detailContent", listOf(vodId)), site.api)

    fun search(site: Site, spiderUrl: String, keyword: String): List<Vod> =
        SiteEngine.parseResult(call(site, spiderUrl, "searchContent", keyword, false), site.api).second

    fun play(site: Site, spiderUrl: String, flag: String, id: String): Pair<String, Map<String, String>> {
        val raw = call(site, spiderUrl, "playerContent", flag, id, emptyList<String>())
        return JsEngine.parsePlayResult(raw, id)
    }
}
