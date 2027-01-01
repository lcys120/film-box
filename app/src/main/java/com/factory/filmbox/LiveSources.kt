package com.factory.filmbox

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** 批量导入直播源文本：整份播放列表存本机；源清单逐条检测，可用保留、不可用不保存。
 *  返回给用户看的结果说明。 */
suspend fun importLiveText(context: Context, store: Store, text: String): String {
    val t = text.trim()
    if (t.isBlank()) return "没识别到直播源，粘贴源地址、整份清单或播放列表再试"
    if (LiveParser.isPlaylist(t)) {
        val count = withContext(Dispatchers.Default) { LiveParser.parse(t).size }
        if (count == 0) return "播放列表里没解析到频道，未保存"
        val fileName = "live_playlist_${System.currentTimeMillis()}.txt"
        withContext(Dispatchers.IO) {
            File(context.filesDir, fileName).writeText(t, Charsets.UTF_8)
        }
        val entry = LiveEntry("我的直播源", "local:$fileName", channels = count)
        store.liveEntries = (listOf(entry) + store.liveEntries).distinctBy { it.url }
        store.clearRemovedLiveSource(entry.url); store.clearRemovedChannels(entry.url)
        store.saveLiveHealth(entry.url, 1L)
        store.activeLiveUrl = entry.url
        return "导入成功：播放列表 $count 个频道，已保存到本机并切换使用"
    }
    val parsed = LiveListParser.parse(t)
    if (parsed.isEmpty()) return "没识别到直播源地址，粘贴名称+地址一行一条的清单再试"
    val semaphore = Semaphore(6)
    val results = coroutineScope {
        parsed.map { entry ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    runCatching { LiveProbe.probe(context, entry) }
                        .fold({ Triple(entry.copy(channels = it.first), true, it.second) },
                            { Triple(entry, false, -1L) })
                }
            }
        }.awaitAll()
    }
    results.forEach { (e, _, ms) -> store.saveLiveHealth(e.url, ms) }
    val usable = results.filter { it.second }.map { it.first }
    val skipped = results.size - usable.size
    if (usable.isEmpty())
        return "导入失败：${results.size} 条直播源全部不可用，未导入未保存。已保存的源还在，换一份清单重试"
    usable.forEach { store.clearRemovedLiveSource(it.url); store.clearRemovedChannels(it.url) }
    store.liveEntries = (usable + store.liveEntries).distinctBy { it.url }
    store.activeLiveUrl = usable.first().url
    return "导入成功：可用 ${usable.size} 条已保留并切换到「${usable.first().name}」" +
        (if (skipped > 0) "，跳过不可用 $skipped 条（未保存）" else "")
}

@Composable
fun LiveManageScreen(
    isTv: Boolean, store: Store, config: BoxConfig?,
    onBack: () -> Unit, onScan: () -> Unit, onUse: (LiveEntry) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(store.liveEntries) }
    var health by remember { mutableStateOf(store.liveHealth()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var editing by remember { mutableStateOf<LiveEntry?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var showPaste by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<LiveEntry?>(null) }
    var confirmBatch by remember { mutableStateOf(false) }

    fun refresh() { entries = store.liveEntries; health = store.liveHealth() }

    fun doImport(text: String) {
        if (busy) return
        busy = true; notice = "正在检测直播源可用性，可用才保留…"
        scope.launch {
            notice = runCatching { importLiveText(context, store, text) }
                .getOrElse { "导入失败：${it.message ?: "网络问题"}，未保存" }
            busy = false; refresh()
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            }.getOrNull().orEmpty()
            if (text.isBlank()) notice = "文件读不到内容，换个文件试试" else doImport(text)
        }
    }

    fun deleteEntries(urls: Set<String>) {
        entries.filter { it.url in urls && it.isLocal }.forEach { e ->
            runCatching { File(context.filesDir, e.url.removePrefix("local:")).delete() }
        }
        store.liveEntries = entries.filterNot { it.url in urls }
        store.removeLiveHealth(urls)
        // 手动删掉记墓碑：同版本不复活，种子升级补源也不会把已删的带回来；
        // 用户手动重新导入同一地址时清除墓碑。
        urls.forEach { store.addRemovedLiveSource(it); store.deleteLiveChannelCache(it) }
        if (store.activeLiveUrl in urls)
            store.activeLiveUrl = store.liveEntries.firstOrNull()?.url ?: ""
        selected = emptySet(); refresh()
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← 返回") }
                Text("直播源管理", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (busy) CircularProgressIndicator(Modifier.width(20.dp).height(20.dp))
            }
            Text(
                "直播源只保存在本机，覆盖升级不丢。导入先检测：可用保留（绿色标记），" +
                    "不可用不保存。点一条切换使用，可手动改名称和地址。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("＋ 添加") { showAdd = true }
                Chip("批量粘贴导入") { showPaste = true }
                if (!isTv) Chip("扫码导入") { onScan() }
                Chip("文件导入") { fileLauncher.launch(arrayOf("text/*", "*/*")) }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Chip(if (busy) "检测中…" else "重新检测") {
                    if (!busy && entries.isNotEmpty()) {
                        busy = true
                        scope.launch {
                            val semaphore = Semaphore(6)
                            val results = coroutineScope {
                                entries.map { e ->
                                    async(Dispatchers.IO) {
                                        semaphore.withPermit {
                                            runCatching { LiveProbe.probe(context, e) }
                                                .fold({ Triple(e.url, it.first, it.second) },
                                                    { Triple(e.url, -1, -1L) })
                                        }
                                    }
                                }.awaitAll()
                            }
                            results.forEach { (u, _, ms) -> store.saveLiveHealth(u, ms) }
                            store.liveEntries = store.liveEntries.map { e ->
                                val r = results.firstOrNull { it.first == e.url }
                                if (r != null && r.second > 0) e.copy(channels = r.second) else e
                            }
                            busy = false; refresh()
                            val ok = results.count { it.third >= 0 }
                            notice = "检测完成：可用 $ok 条，不可用 ${results.size - ok} 条"
                        }
                    }
                }
                Chip("全选不可用") {
                    selected = entries.filter { (health[it.url] ?: -1L) < 0 }
                        .map { it.url }.toSet()
                    notice = "已勾选不可用/未检测的源，可用源默认不勾，防误删"
                }
                Chip("批量删除（${selected.size}）") {
                    if (selected.isNotEmpty()) confirmBatch = true
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Chip(if (busy) "测速中…" else "一键测速并按速度排序") {
                    if (!busy && entries.isNotEmpty()) {
                        busy = true; notice = "正在测速全部直播源…"
                        scope.launch {
                            val ranked = LiveCheck.speedTestSources(context, store, entries) {
                                notice = it
                            }
                            // 按速度排序保存：快的在前，不可用在最后
                            val order = ranked.map { it.first.url }
                            store.liveEntries = store.liveEntries
                                .sortedBy { order.indexOf(it.url).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }
                            busy = false; refresh()
                            val ok = ranked.count { it.second >= 0 }
                            notice = "测速完成：可用 $ok 条已按速度排序" +
                                (ranked.firstOrNull { it.second >= 0 }?.let {
                                    "，最快「${it.first.name}」${it.second}ms"
                                } ?: "") +
                                (if (ok < ranked.size) "，不可用 ${ranked.size - ok} 条排在最后" else "")
                        }
                    }
                }
                Chip(if (busy) "清理中…" else "清理无效直播") {
                    if (!busy && entries.isNotEmpty()) {
                        busy = true; notice = "正在检测全部频道，无效的重试一次后删除…"
                        scope.launch {
                            val result = runCatching {
                                LiveCheck.clean(context, store, entries) { notice = it }
                            }.getOrNull()
                            busy = false; refresh()
                            ScreenCache.live = null
                            notice = result?.message ?: "清理失败，未删除，稍后再试"
                        }
                    }
                }
                var autoClean by remember { mutableStateOf(store.liveAutoClean) }
                Chip(if (autoClean) "自动清理：开" else "自动清理：关", selected = autoClean) {
                    autoClean = !autoClean; store.liveAutoClean = autoClean
                    notice = if (autoClean)
                        "已开启：打开直播页时后台检测，无效频道重试一次后自动删除"
                    else "已关闭自动清理，可点「清理无效直播」手动清理"
                }
            }
        }
        notice?.let {
            item { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) }
        }
        if (entries.isEmpty()) {
            item {
                Text(
                    "还没有保存的直播源。点「添加」手动填，或批量粘贴/扫码/选文件导入整份清单；" +
                        "也可以直接粘贴整份 M3U/TXT 播放列表存到本机。",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
                )
            }
        } else {
            item { Text("我的直播源（${entries.size} 条）", fontWeight = FontWeight.Bold) }
            items(entries, key = { it.url }) { entry ->
                val ms = health[entry.url]
                LiveEntryRow(
                    entry = entry,
                    status = when {
                        ms == null -> "未检测"; ms < 0 -> "不可用"
                        ms > 1 -> "可用 · ${ms}ms"; else -> "可用"
                    },
                    active = store.activeLiveUrl == entry.url,
                    checked = if (selected.isEmpty()) null else entry.url in selected,
                    onClick = {
                        if (selected.isNotEmpty())
                            selected = if (entry.url in selected) selected - entry.url
                                else selected + entry.url
                        else onUse(entry)
                    },
                    onToggleCheck = {
                        selected = if (entry.url in selected) selected - entry.url
                            else selected + entry.url
                    },
                    onEdit = { editing = entry },
                    onDelete = { pendingDelete = entry }
                )
            }
        }
        val configLives = config?.lives.orEmpty()
        if (configLives.isNotEmpty()) {
            item {
                Text("当前配置自带的直播源（${configLives.size} 条 · 点选切换并保存）",
                    fontWeight = FontWeight.Bold)
            }
            items(configLives, key = { "cfg:" + it.url }) { live ->
                val entry = LiveEntry(live.name, live.url, live.epg)
                LiveEntryRow(
                    entry = entry, status = null,
                    active = store.activeLiveUrl == live.url,
                    checked = null,
                    onClick = { onUse(entry) },
                    onToggleCheck = null, onEdit = null, onDelete = null
                )
            }
        }
    }

    if (showAdd || editing != null) {
        val base = editing
        var name by remember(base) { mutableStateOf(base?.name ?: "") }
        var url by remember(base) {
            mutableStateOf(if (base?.isLocal == true) "" else base?.url ?: "")
        }
        var epg by remember(base) { mutableStateOf(base?.epg ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editing = null },
            title = { Text(if (base == null) "添加直播源" else "修改直播源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("名称") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (base?.isLocal == true) {
                        Text("这是存在本机的播放列表，只能改名称；要换内容请重新导入。",
                            fontSize = 13.sp)
                    } else {
                        OutlinedTextField(url, { url = it },
                            label = { Text("直播源地址（M3U/TXT）") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(epg, { epg = it },
                            label = { Text("节目单 EPG 地址（可空）") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    val newName = name.trim().ifBlank { "直播源" }
                    when {
                        base?.isLocal == true -> {
                            store.liveEntries = store.liveEntries.map {
                                if (it.url == base.url) it.copy(name = newName) else it
                            }
                            showAdd = false; editing = null; refresh()
                            notice = "已改名「$newName」"
                        }
                        url.isBlank() -> notice = "地址不能为空"
                        base != null && url.trim() == base.url -> {
                            store.liveEntries = store.liveEntries.map {
                                if (it.url == base.url)
                                    it.copy(name = newName, epg = epg.trim()) else it
                            }
                            showAdd = false; editing = null; refresh()
                            notice = "已保存「$newName」"
                        }
                        else -> {
                            busy = true
                            val candidate = LiveEntry(newName, url.trim(), epg.trim())
                            scope.launch {
                                val r = withContext(Dispatchers.IO) {
                                    runCatching { LiveProbe.probe(context, candidate) }
                                }
                                busy = false
                                if (r.isSuccess) {
                                    val (count, ms) = r.getOrThrow()
                                    val saved = candidate.copy(channels = count)
                                    store.liveEntries =
                                        (listOf(saved) + store.liveEntries.filterNot {
                                            it.url == base?.url || it.url == saved.url
                                        }).distinctBy { it.url }
                                    store.saveLiveHealth(saved.url, ms)
                                    if (base == null || store.activeLiveUrl == base.url)
                                        store.activeLiveUrl = saved.url
                                    showAdd = false; editing = null; refresh()
                                    notice = "「$newName」可用（$count 个频道），已保存"
                                } else {
                                    notice = "「$newName」检测不可用，未保存：" +
                                        (r.exceptionOrNull()?.message ?: "网络问题")
                                }
                            }
                        }
                    }
                }) { Text(if (busy) "检测中…" else "检测并保存") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false; editing = null }) { Text("取消") }
            }
        )
    }

    if (showPaste) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPaste = false },
            title = { Text("批量导入直播源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "整份粘贴：名称+地址一行一条的清单，或整份 M3U/TXT 播放列表。" +
                            "导入先检测，可用保留、不可用不保存。",
                        fontSize = 13.sp
                    )
                    OutlinedTextField(text, { text = it },
                        placeholder = { Text("粘贴直播源清单或播放列表") },
                        modifier = Modifier.fillMaxWidth().height(180.dp))
                }
            },
            confirmButton = {
                Button(onClick = { showPaste = false; doImport(text) }) { Text("检测并导入") }
            },
            dismissButton = {
                TextButton(onClick = { showPaste = false }) { Text("取消") }
            }
        )
    }

    pendingDelete?.let { entry ->
        ConfirmDialog("删除直播源？", "确定删除「${entry.name}」吗？删了可以重新导入。",
            onConfirm = {
                deleteEntries(setOf(entry.url)); pendingDelete = null
                notice = "已删除「${entry.name}」"
            }, onDismiss = { pendingDelete = null })
    }
    if (confirmBatch) {
        val names = entries.filter { it.url in selected }.joinToString("、") { it.name }
        ConfirmDialog("批量删除直播源？",
            "确定删除勾选的 ${selected.size} 条吗？\n$names",
            onConfirm = {
                val n = selected.size
                deleteEntries(selected); confirmBatch = false
                notice = "已删除 $n 条直播源"
            }, onDismiss = { confirmBatch = false })
    }
}

@Composable
fun LiveEntryRow(
    entry: LiveEntry, status: String?, active: Boolean, checked: Boolean?,
    onClick: () -> Unit, onToggleCheck: (() -> Unit)?,
    onEdit: (() -> Unit)?, onDelete: (() -> Unit)?
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (focused) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surface)
            .border(
                when { active -> 2.dp; status?.startsWith("可用") == true -> 1.dp; else -> 0.dp },
                when {
                    active -> MaterialTheme.colorScheme.primary
                    status?.startsWith("可用") == true -> Color(0xFF1E9E4A)
                    else -> Color.Transparent
                },
                RoundedCornerShape(10.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }.padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onToggleCheck != null) {
            TextButton(onClick = onToggleCheck) {
                Text(if (checked == true) "☑" else "☐", fontSize = 18.sp,
                    color = if (focused) Color(0xFF1A1405)
                        else MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(entry.name, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (focused) Color(0xFF1A1405)
                        else MaterialTheme.colorScheme.onSurface)
                if (active) StatusBadge(status, active = true)
                if (status != null) StatusBadge(status)
                if (entry.channels > 0) Text("${entry.channels} 个频道", fontSize = 11.sp,
                    color = if (focused) Color(0xFF1A1405)
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            }
            Text(
                if (entry.isLocal) "本机播放列表"
                else runCatching { java.net.URL(entry.url).host }.getOrDefault(entry.url),
                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (focused) Color(0xFF1A1405)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
            )
        }
        if (onEdit != null) TextButton(onClick = onEdit) {
            Text("修改", fontSize = 12.sp,
                color = if (focused) Color(0xFF1A1405)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
        }
        if (onDelete != null) TextButton(onClick = onDelete) {
            Text("删除", fontSize = 12.sp,
                color = if (focused) Color(0xFF1A1405)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
    }
}
