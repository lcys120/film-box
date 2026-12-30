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

/**
* 首页聚合（增量）：候选池取按健康速度排的前 48 站、并发 16、最快的先跑，
* 哪站先回来先通过 onPartial 出内容，不等全站；单站 6 秒没回来就跳过，
* 失败站记健康 -1 下次排最后、不拖整页；凑够 10 站或 20 秒到点就收尾，
* 其余后台取消。阻塞式 HTTP 取消不掉，所以聚合跑在独立作用域里，
* 到点直接返回已到内容，不 join 卡住的线程（旧版 awaitAll 等最慢站，
* 121 站时整页超时没内容就是这么来的）。
* keyword 为空拉推荐，否则找各站匹配分类拉列表。
* 返回 去重后列表 to 成功站数。
*/
suspend fun aggregateHome(
config: BoxConfig,
sites: List<Site>,
keyword: String,
maxSites: Int = 48,
onPartial: suspend (List<Pair<Site, Vod>>, Int) -> Unit = { _, _ -> },
onSite: (Site, Long, Boolean) -> Unit = { _, _, _ -> }
): Pair<List<Pair<Site, Vod>>, Int> {
val targets = sites.take(maxSites)
if (targets.isEmpty()) return emptyList<Pair<Site, Vod>>() to 0
val gate = kotlinx.coroutines.sync.Semaphore(16)
val mutex = kotlinx.coroutines.sync.Mutex()
val allItems = mutableListOf<Triple<Site, Vod, Long>>()
var okSites = 0
var finished = 0
val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
val scope = kotlinx.coroutines.CoroutineScope(
kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
val startedAt = System.currentTimeMillis()
targets.forEach { site ->
scope.launch {
gate.withPermit {
if (stopped.get()) return@withPermit
val start = System.currentTimeMillis()
val vods = runCatching {
if (keyword.isBlank()) {
val (cats, list) = CmsApi.home(site, config.spider, enrich = false)
if (list.isNotEmpty()) list
else cats.firstOrNull()?.let {
CmsApi.category(site, it.id, 1, config.spider)
} ?: emptyList()
} else {
val (cats, _) = CmsApi.home(site, config.spider, enrich = false)
val cat = cats.firstOrNull { keyword in it.name }
?: site.categories.firstOrNull { keyword in it }
?.let { name -> cats.firstOrNull { it.name == name } }
if (cat == null) emptyList()
else CmsApi.category(site, cat.id, 1, config.spider)
}
}.getOrDefault(emptyList())
val ms = System.currentTimeMillis() - start
if (stopped.get()) return@withPermit
// 单站超 6 秒才回来算超时跳过，不让慢站拖整页（内容下次靠健康排序靠后）
val usable = if (ms > 6000) emptyList() else vods.filter { it.name.isNotBlank() }
onSite(site, ms, usable.isNotEmpty())
mutex.withLock {
finished++
if (usable.isNotEmpty()) {
okSites++
allItems += usable.map { Triple(site, it, ms) }
if (!stopped.get()) onPartial(dedupe(allItems), okSites)
}
}
}
}
}
// 等待收尾条件：全部完成 / 凑够 10 站 / 已有 6 站且等满 8 秒 / 总时限 20 秒
while (true) {
val elapsed = System.currentTimeMillis() - startedAt
val (fin, ok) = mutex.withLock { finished to okSites }
if (fin >= targets.size || ok >= 10 || (ok >= 6 && elapsed > 8000) ||
elapsed > 20000) break
kotlinx.coroutines.delay(150)
}
stopped.set(true)
scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
return mutex.withLock { dedupe(allItems) to okSites }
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
