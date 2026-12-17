package com.github.tvbox.osc.mobile.ext.legado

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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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

@Composable
fun SearchScreen(bottomPadding: Dp, onBack: () -> Unit, onOpen: (Book) -> Unit) {
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Book>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var sourceLimit by remember { mutableStateOf(Store.searchSourcesLimit()) }
    var searchAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun startSearch() {
        val kw = keyword.trim()
        if (kw.isEmpty() || searching) return
        searching = true
        results = emptyList()
        summary = ""
        progress = "正在准备书源…"
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                val all = Store.loadSources().filter {
                    it.isText && it.enabled && !it.searchUrl.isNullOrBlank()
                }
                if (searchAll) all else all.take(sourceLimit)
            }
            if (found.isEmpty()) {
                searching = false
                summary = "没有可用的书源，先去「书源」导入"
                return@launch
            }
            val acc = ArrayList<Book>()
            var done = 0
            var failed = 0
            val semaphore = Semaphore(6)
            coroutineScope {
                val jobs = found.map { src ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val r = runCatching { Repo.search(src, kw) }.getOrElse {
                                failed++
                                emptyList()
                            }
                            r
                        }
                    }
                }
                for (job in jobs) {
                    val list = job.await()
                    done++
                    acc.addAll(list)
                    progress = "已搜 $done/${found.size} 个源，找到 ${acc.size} 本"
                }
            }
            results = acc.distinctBy { it.name + it.author }
            searching = false
            summary = "搜完 ${found.size} 个源：${results.size} 本（${failed} 个源没连上）"
        }
    }

    Column(Modifier.fillMaxSize().padding(bottom = bottomPadding)) {
        Header(title = "搜索", subtitle = if (summary.isNotBlank()) summary else "按书名或作者搜，多源同时搜", onBack = onBack)

        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                label = { Text("书名 / 作者") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { startSearch() }, enabled = !searching && keyword.isNotBlank()) {
                Text(if (searching) "搜索中" else "搜索")
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val enabledCount = remember { Store.loadSources().count { it.isText && it.enabled } }
            Text(
                if (searchAll) "全源搜索（$enabledCount 个源）"
                else "只搜前 $sourceLimit 个源",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { searchAll = !searchAll }) {
                Text(if (searchAll) "改回少源" else "全源搜", fontSize = 12.sp)
            }
            TextButton(onClick = {
                sourceLimit = if (sourceLimit >= 60) 12 else sourceLimit + 12
                Store.setSearchSourcesLimit(sourceLimit)
            }) { Text("+12", fontSize = 12.sp) }
        }

        if (searching) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(progress, fontSize = 12.sp)
            }
        }

        if (!searching && results.isEmpty() && summary.isNotBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("没搜到，换个关键词或后端源试试", fontSize = 13.sp)
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(results) { book ->
                BookRow(book = book, badge = book.lastChapter.ifBlank { book.kind.ifBlank { null } }, onClick = { onOpen(book) })
            }
        }
    }
}

@Composable
fun DetailScreen(book: Book, bottomPadding: Dp, onBack: () -> Unit, onRead: (List<Chapter>, Int) -> Unit) {
    var info by remember(book.key) { mutableStateOf(book) }
    var chapters by remember(book.key) { mutableStateOf<List<Chapter>>(emptyList()) }
    var loading by remember(book.key) { mutableStateOf(true) }
    var error by remember(book.key) { mutableStateOf<String?>(null) }
    var shelfMessage by remember(book.key) { mutableStateOf("") }
    var inShelf by remember(book.key) { mutableStateOf(Store.loadShelf().any { it.key == book.key }) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(book.key) {
        loading = true
        error = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val src = Store.loadSources().firstOrNull { it.baseUrl == book.sourceUrl }
                    ?: throw IllegalStateException("书源已被删除或停用")
                val detailed = Repo.bookInfo(src, book)
                val list = Repo.chapters(src, detailed)
                detailed to list
            }
        }
        result.onSuccess { (b, list) ->
            info = b
            chapters = list
            val current = Store.loadShelf()
            val idx = current.indexOfFirst { it.key == book.key }
            if (idx >= 0) {
                current[idx] = b
                Store.saveShelf(current)
            }
        }.onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    Column(Modifier.fillMaxSize().padding(bottom = bottomPadding)) {
        Header(title = info.name, subtitle = info.author.ifBlank { info.sourceName }, onBack = onBack)

        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(info.coverUrl, 80.dp, 110.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (info.kind.isNotBlank()) {
                    Text(info.kind, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (info.lastChapter.isNotBlank()) {
                    Text("最新：${info.lastChapter}", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("共 ${chapters.size} 章", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (shelfMessage.isNotBlank()) Text(shelfMessage, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    if (chapters.isEmpty()) return@Button
                    val saved = Store.getProgress(info.key)
                    val idx = saved?.chapterIndex?.coerceIn(0, chapters.size - 1) ?: 0
                    onRead(chapters, idx)
                },
                enabled = chapters.isNotEmpty(),
            ) { Text(if (chapters.isEmpty()) "加载中" else "开始阅读") }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = {
                val list = Store.loadShelf().toMutableList()
                if (list.none { it.key == info.key }) {
                    list.add(0, info)
                    Store.saveShelf(list)
                    inShelf = true
                    shelfMessage = "已加入书架"
                } else {
                    list.removeAll { it.key == info.key }
                    Store.saveShelf(list)
                    inShelf = false
                    shelfMessage = "已移出书架"
                }
            }) { Text(if (inShelf) "移出书架" else "加入书架") }
        }

        if (info.intro.isNotBlank()) {
            Text(
                info.intro,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }

        if (loading) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("正在取目录…", fontSize = 12.sp)
            }
        }

        if (error != null) {
            Column(Modifier.padding(16.dp)) {
                Text("加载失败：${error}", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            runCatching {
                                val src = Store.loadSources().firstOrNull { it.baseUrl == book.sourceUrl }
                                    ?: throw IllegalStateException("书源已被删除")
                                val detailed = Repo.bookInfo(src, book)
                                detailed to Repo.chapters(src, detailed)
                            }
                        }
                        r.onSuccess { (b, list) -> info = b; chapters = list; error = null }
                            .onFailure { error = it.message ?: "还是失败" }
                        loading = false
                    }
                }) { Text("重试") }
            }
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(chapters) { ch ->
                val saved = Store.getProgress(info.key)
                val isCurrent = saved != null && saved.chapterIndex == ch.index
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRead(chapters, ch.index) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        ch.title,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (isCurrent) Text("读到这里", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
