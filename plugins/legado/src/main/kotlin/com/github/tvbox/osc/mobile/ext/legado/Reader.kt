package com.github.tvbox.osc.mobile.ext.legado

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ReaderScreen(book: Book, chapters: List<Chapter>, startIndex: Int, onBack: () -> Unit) {
    if (chapters.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp)) {
            Text("这本书没有目录")
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack) { Text("返回") }
        }
        return
    }

    var index by remember { mutableStateOf(startIndex.coerceIn(0, chapters.size - 1)) }
    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var fontSize by remember { mutableStateOf(Store.fontSize()) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun load(target: Int) {
        if (target !in chapters.indices) return
        index = target
    }

    LaunchedEffect(index) {
        loading = true
        error = null
        text = ""
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val src = Store.loadSources().firstOrNull { it.baseUrl == book.sourceUrl }
                    ?: throw IllegalStateException("书源已被删除或停用")
                Repo.content(src, book, chapters[index])
            }
        }
        result.onSuccess {
            text = it
            Store.saveProgressOne(book.key, Progress(index, 0, System.currentTimeMillis()))
        }.onFailure {
            error = it.message ?: "正文加载失败"
        }
        loading = false
        runCatching { listState.scrollToItem(0) }
    }

    DisposableEffect(index) {
        onDispose {
            Store.saveProgressOne(book.key, Progress(index, listState.firstVisibleItemIndex, System.currentTimeMillis()))
        }
    }

    val paragraphs = remember(text) { text.split("\n").map { it.trim() }.filter { it.isNotBlank() } }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Column(Modifier.weight(1f)) {
                Text(
                    chapters.getOrNull(index)?.title ?: "",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${index + 1}/${chapters.size} · ${book.name}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { if (index > 0) load(index - 1) }) { Text("上一章", fontSize = 12.sp) }
            TextButton(onClick = { if (index < chapters.size - 1) load(index + 1) }) { Text("下一章", fontSize = 12.sp) }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在取正文…", fontSize = 13.sp)
                }

                error != null -> Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("取正文失败", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text(error ?: "", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    Row {
                        Button(onClick = { load(index) }) { Text("重试") }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { if (index < chapters.size - 1) load(index + 1) }) { Text("下一章") }
                    }
                }

                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
                ) {
                    items(paragraphs) { p ->
                        Text(
                            p,
                            fontSize = fontSize.sp,
                            lineHeight = (fontSize + 8).sp,
                            modifier = Modifier.padding(vertical = 5.dp),
                        )
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 20.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (index > 0) {
                                Button(onClick = { load(index - 1) }) { Text("上一章") }
                                Spacer(Modifier.width(10.dp))
                            }
                            if (index < chapters.size - 1) {
                                Button(onClick = { load(index + 1) }) { Text("下一章") }
                            } else {
                                Text("已经是最后一章了", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("字号", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = {
                fontSize = (fontSize - 2).coerceAtLeast(12)
                Store.setFontSize(fontSize)
            }) { Text("A-", fontSize = 13.sp) }
            Text("$fontSize", fontSize = 13.sp)
            TextButton(onClick = {
                fontSize = (fontSize + 2).coerceAtMost(34)
                Store.setFontSize(fontSize)
            }) { Text("A+", fontSize = 13.sp) }
            Spacer(Modifier.weight(1f))
            Text("${text.length} 字", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = {
                val saved = Store.getProgress(book.key)
                scope.launch { if (saved != null) load(saved.chapterIndex) }
            }) { Text("存进度", fontSize = 11.sp) }
        }
    }
}
