package com.factory.filmbox

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
* 源融合（单入口）：多站点并行聚合，首页不用切源。
* - 首页聚合：按健康速度取前 N 站并行拉分类/推荐，合并去重（同名同年留最快站），
* 每部片记住来源站，点开直达详情。
* - 聚合搜索：全源并行搜，同名去重留最快，标注可用线路数。
* - 自动选快线路：详情播放时多线路并行解析，先出直链的先播（见 DetailScreen）。
* 只含融合逻辑，不含任何预置片源。
*/
object Fusion {
/** 首页固定融合分类：显示名 -> 站点分类名关键词 */
val categories = listOf(
"推荐" to "",
"电影" to "电影",
"电视剧" to "电视剧",
"综艺" to "综艺",
"动漫" to "动漫",
"短剧" to "短剧"
)

fun normalizeTitle(name: String): String = name.lowercase()
.replace(Regex("""[\s\-_·:：,，.。!！?？'"“”‘’()（）\[\]]"""), "")
.replace(Regex("""(第[0-9一二三四五六七八九十]+[季部]|season\s*\d+|s\d+)$"""), "")

fun dedupeKey(vod: Vod): String =
normalizeTitle(vod.name) + "|" + vod.year.take(4)

/** 去重：同名同年只留最快站的一条；有海报/评分的优先保留信息更全的。 */
fun dedupe(items: List<Triple<Site, Vod, Long>>): List<Pair<Site, Vod>> {
val best = LinkedHashMap<String, Triple<Site, Vod, Long>>()
for (item in items) {
val key = dedupeKey(item.second)
val cur = best[key]
if (cur == null || score(item) > score(cur)) best[key] = item
}
return best.values
.sortedWith(compareByDescending<Triple<Site, Vod, Long>> {
it.second.score.toDoubleOrNull()?: 0.0
}.thenBy { it.third})
.map { it.first to it.second}
}

private fun score(item: Triple<Site, Vod, Long>): Double {
var s = 10000.0 - item.third.coerceAtMost(10000)
if (item.second.pic.isNotBlank()) s += 2000
s += (item.second.score.toDoubleOrNull()?: 0.0) * 100
if (item.second.year.isNotBlank()) s += 200
return s
}

/** 按健康速度排序站点：成功快的在前，未测中间，失败最后。 */
fun rankSites(sites: List<Site>, health: Map<String, Long>): List<Site> =
sites.sortedBy {
val ms = health[it.key]
when {
ms == null -> Long.MAX_VALUE / 2
ms < 0 -> Long.MAX_VALUE
else -> ms
}
}

/** 聚合结果：items 去重列表，okSites 出内容的站数，diag 失败诊断（本地显示），
* fallbackOnly=true 表示只有推荐兜底内容、没有该分类专属内容（不落该分类缓存）。 */
data class AggResult(
val items: List<Pair<Site, Vod>>,
val okSites: Int,
val diag: String,
val fallbackOnly: Boolean
)

/** 分类名同义词：各站叫法不一，只认「电影」两个字会漏掉大半站 */
private fun synonyms(keyword: String): List<String> = when (keyword) {
"电影" -> listOf("电影", "影片", "院线", "电影片")
"电视剧" -> listOf("电视剧", "连续剧", "剧集", "电视")
"综艺" -> listOf("综艺", "真人秀")
"动漫" -> listOf("动漫", "动画", "番剧")
"短剧" -> listOf("短剧", "微短剧")
else -> listOf(keyword)
}

/**
* 单站取内容，永不轻易放弃：
* - 推荐：首页列表，空了再逐个试前几个分类；
* - 分类：同义词匹配分类逐个试（最多 3 个），全空/无匹配就回退该站
*   首页推荐列表（优先留类型对得上的），保证有内容先上屏；
* - 分类请求不补海报（enrich=false）、短超时，先出内容后台补图。
* 返回 列表 to (失败/兜底原因 to 是否兜底内容)。
*/
private fun fetchSite(
config: BoxConfig, site: Site, keyword: String, timeoutMs: Int = 8000
): Pair<List<Vod>, Pair<String, Boolean>> {
val (cats, homeList) = CmsApi.home(site, config.spider, enrich = false,
timeoutMs = timeoutMs)
fun catList(cat: Category): List<Vod> = runCatching {
CmsApi.category(site, cat.id, 1, config.spider, enrich = false,
timeoutMs = timeoutMs)
}.getOrDefault(emptyList())
if (keyword.isBlank()) {
if (homeList.isNotEmpty()) return homeList to ("" to false)
for (cat in cats.take(3)) {
val v = catList(cat)
if (v.isNotEmpty()) return v to ("" to false)
}
return emptyList<Vod>() to ("首页和分类都为空" to false)
}
val syn = synonyms(keyword)
val matched = cats.filter { c -> syn.any { it in c.name } }
.sortedWith(compareBy<Category> { if (it.name == keyword) 0 else 1 }
.thenBy { it.name.length })
for (cat in matched.take(3)) {
val v = catList(cat)
if (v.isNotEmpty()) return v to ("" to false)
}
if (homeList.isNotEmpty()) {
val typed = homeList.filter { v -> syn.any { it in v.typeName } }
return (typed.ifEmpty { homeList }) to
((if (matched.isEmpty()) "无匹配分类" else "分类为空") + "，已用推荐兜底" to true)
}
return emptyList<Vod>() to
((if (matched.isEmpty()) "无匹配分类且首页为空" else "分类和首页都为空") to false)
}

/**
* 首页聚合（增量+兜底）：按健康速度排序分波试站（每波 48 站、并发 16），
* 哪站先回来先通过 onPartial 出内容；一波没凑够专属内容就继续试剩下的站，
* 直到出内容或全部试完——不再只试前 48 站就报没内容（121 站只试 48 站、
* 又把超 6 秒回来的整站丢弃，是电视上分类白屏的根因）。
* 慢站内容照收（健康记录耗时，下次自动靠后），单波时限 25 秒、
* 总时限 75 秒，内容已上屏时后台继续补；全波都空再逐站单试首页长超时。
* keyword 为空拉推荐，否则拉分类、空了回退推荐兜底（见 fetchSite）。
*/
suspend fun aggregateHome(
config: BoxConfig,
sites: List<Site>,
keyword: String,
onPartial: suspend (List<Pair<Site, Vod>>, Int) -> Unit = { _, _ -> },
onSite: (Site, Long, Boolean) -> Unit = { _, _, _ -> }
): AggResult {
if (sites.isEmpty()) return AggResult(emptyList(), 0, "没有可用站点", false)
val mutex = kotlinx.coroutines.sync.Mutex()
val allItems = mutableListOf<Triple<Site, Vod, Long>>()
var realOk = 0
var fallbackOk = 0
var tried = 0
val failReasons = mutableMapOf<String, Int>()
var firstError = ""
val overallStart = System.currentTimeMillis()
fun diag(): String {
val fails = failReasons.entries.sortedByDescending { it.value }
.joinToString("、") { "${it.key} ${it.value} 站" }
return "试了 $tried/${sites.size} 站：分类内容 $realOk 站" +
(if (fallbackOk > 0) "、推荐兜底 $fallbackOk 站" else "") +
(if (fails.isNotBlank()) "；没出内容：$fails" else "") +
(if (firstError.isNotBlank()) "（例：$firstError）" else "")
}
var offset = 0
while (offset < sites.size) {
val chunk = sites.subList(offset, minOf(offset + 48, sites.size))
offset += chunk.size
val gate = kotlinx.coroutines.sync.Semaphore(16)
var finished = 0
val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
val scope = kotlinx.coroutines.CoroutineScope(
kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
val waveStart = System.currentTimeMillis()
try {
chunk.forEach { site ->
scope.launch {
gate.withPermit {
if (stopped.get()) return@withPermit
val start = System.currentTimeMillis()
var reason = ""
var fallback = false
val vods = try {
val (v, rf) = fetchSite(config, site, keyword)
reason = rf.first; fallback = rf.second; v
} catch (e: Exception) {
reason = when {
e is java.net.SocketTimeoutException ||
e.message?.contains("timed out", true) == true -> "超时"
e.message?.startsWith("HTTP") == true -> e.message!!
e is java.net.UnknownHostException -> "域名解析失败"
e is java.net.ConnectException -> "连不上"
else -> (e.message ?: e.javaClass.simpleName).take(40)
}
emptyList()
}
val ms = System.currentTimeMillis() - start
if (stopped.get()) return@withPermit
val usable = vods.filter { it.name.isNotBlank() }
onSite(site, ms, usable.isNotEmpty())
mutex.withLock {
finished++; tried++
if (usable.isNotEmpty()) {
if (fallback) fallbackOk++ else realOk++
allItems += usable.map { Triple(site, it, ms) }
if (!stopped.get()) onPartial(dedupe(allItems), realOk + fallbackOk)
} else {
val key = when {
reason.startsWith("超时") -> "超时"
reason.startsWith("HTTP") -> reason
reason.contains("无匹配分类") -> "无匹配分类"
reason.contains("为空") -> "返回为空"
else -> reason.take(24)
}
failReasons[key] = (failReasons[key] ?: 0) + 1
if (firstError.isBlank() && reason.isNotBlank())
firstError = "${site.name}：$reason"
}
}
}
}
}
while (true) {
val waveElapsed = System.currentTimeMillis() - waveStart
val (fin, rok, fok) = mutex.withLock {
Triple(finished, realOk, fallbackOk) }
if (fin >= chunk.size || rok >= 10 ||
(rok >= 6 && waveElapsed > 8000) ||
(rok >= 3 && waveElapsed > 15000) ||
waveElapsed > 25000) break
kotlinx.coroutines.delay(150)
}
} finally {
stopped.set(true)
scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
}
val rok = mutex.withLock { realOk }
if (rok >= 4) break
if (System.currentTimeMillis() - overallStart > 75000) break
// 专属内容不够：继续下一波试剩下的站，兜底内容已先上屏不白等
}
// 全波都空：按速度顺序逐站单试首页（长超时），出一站内容就停
if (mutex.withLock { allItems.isEmpty() }) {
for (site in sites.take(24)) {
if (System.currentTimeMillis() - overallStart > 110000) break
val start = System.currentTimeMillis()
val vods = runCatching {
fetchSite(config, site, "", timeoutMs = 12000).first
}.getOrDefault(emptyList()).filter { it.name.isNotBlank() }
mutex.withLock { tried++ }
onSite(site, System.currentTimeMillis() - start, vods.isNotEmpty())
if (vods.isNotEmpty()) {
mutex.withLock {
fallbackOk++
allItems += vods.map {
Triple(site, it, System.currentTimeMillis() - start) }
}
onPartial(dedupe(allItems), 1)
break
}
}
}
return mutex.withLock {
AggResult(dedupe(allItems), realOk + fallbackOk, diag(),
fallbackOnly = realOk == 0 && fallbackOk > 0)
}
}

/**
* 融合海报补图回填：聚合时为快传了 enrich=false，CMS 列表接口又不给
* vod_pic，融合首页因此没海报。这里对去重后仍无图的条目按站分组，
* 并行批量查详情（ac=detail/videolist，每批 20 个 id）回填海报/评分等，
* 结果含海报地址一起落融合缓存，下次打开直接显示。单站失败不拖垮整页。
*/
suspend fun enrichMissing(
config: BoxConfig,
items: List<Pair<Site, Vod>>
): List<Pair<Site, Vod>> = coroutineScope {
if (items.none { it.second.pic.isBlank() && it.second.id.isNotBlank() }) return@coroutineScope items
val bySite = items.withIndex()
.filter { it.value.second.pic.isBlank() && it.value.second.id.isNotBlank() }
.groupBy { it.value.first.key }
val enriched = bySite.values.map { group ->
async(Dispatchers.IO) {
val site = group.first().value.first
val vods = group.map { it.value.second }
val filled = withTimeoutOrNull(20000) {
runCatching { CmsApi.enrichPics(site, vods, config.spider) }
.getOrDefault(vods)
} ?: vods
group.map { it.index } zip filled
}
}.awaitAll().flatten().toMap()
items.mapIndexed { i, pair ->
val v = enriched[i]
if (v != null && v.pic.isNotBlank()) pair.first to v else pair
}
}
}
