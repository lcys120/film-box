package com.factory.filmbox

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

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
* 首页聚合：并行拉前 maxSites 站。keyword 为空拉推荐（home），
* 否则找各站匹配分类拉列表；单站超时跳过，不卡整页。
* 返回 去重后列表 to 成功站数。
*/
suspend fun aggregateHome(
config: BoxConfig,
sites: List<Site>,
keyword: String,
maxSites: Int = 14
): Pair<List<Pair<Site, Vod>>, Int> = coroutineScope {
val targets = sites.take(maxSites)
val results = targets.map { site ->
async(Dispatchers.IO) {
val start = System.currentTimeMillis()
val vods = withTimeoutOrNull(12000) {
runCatching {
if (keyword.isBlank()) {
val (cats, list) = CmsApi.home(site, config.spider, enrich = false)
if (list.isNotEmpty()) list
else cats.firstOrNull()?.let {
CmsApi.category(site, it.id, 1, config.spider)
}?: emptyList()
} else {
val (cats, _) = CmsApi.home(site, config.spider, enrich = false)
val cat = cats.firstOrNull { keyword in it.name}
?: site.categories.firstOrNull { keyword in it}
?.let { name -> cats.firstOrNull { it.name == name}}
if (cat == null) emptyList()
else CmsApi.category(site, cat.id, 1, config.spider)
}
}.getOrDefault(emptyList())
}?: emptyList()
Triple(site, vods, System.currentTimeMillis() - start)
}
}.awaitAll()
val okSites = results.count { it.second.isNotEmpty()}
val items = results.flatMap { (site, vods, ms) ->
vods.filter { it.name.isNotBlank()}.map { Triple(site, it, ms)}
}
dedupe(items) to okSites
}
}
