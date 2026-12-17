package com.github.tvbox.osc.mobile.ext.legado

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Shelf : Screen
    data object Search : Screen
    data object Sources : Screen
    data class Detail(val book: Book) : Screen
    data class Reader(val book: Book, val chapters: List<Chapter>, val index: Int) : Screen
}

@Composable
fun LegadoApp(bottomPadding: Dp) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { Store.init(context) }
        ready = true
    }
    if (!ready) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("正在准备书源…") }
        return
    }

    var screen by remember { mutableStateOf<Screen>(Screen.Shelf) }
    val dark = Store.darkTheme()

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize()) {
            BackHandler(enabled = screen !is Screen.Shelf) {
                screen = when (val s = screen) {
                    is Screen.Detail -> Screen.Shelf
                    is Screen.Reader -> Screen.Detail(s.book)
                    else -> Screen.Shelf
                }
            }
            when (val s = screen) {
                Screen.Shelf -> ShelfScreen(
                    bottomPadding = bottomPadding,
                    onSearch = { screen = Screen.Search },
                    onSources = { screen = Screen.Sources },
                    onOpen = { screen = Screen.Detail(it) },
                )
                Screen.Search -> SearchScreen(
                    bottomPadding = bottomPadding,
                    onBack = { screen = Screen.Shelf },
                    onOpen = { screen = Screen.Detail(it) },
                )
                Screen.Sources -> SourceScreen(
                    bottomPadding = bottomPadding,
                    onBack = { screen = Screen.Shelf },
                )
                is Screen.Detail -> DetailScreen(
                    book = s.book,
                    bottomPadding = bottomPadding,
                    onBack = { screen = Screen.Shelf },
                    onRead = { chapters, index -> screen = Screen.Reader(s.book, chapters, index) },
                )
                is Screen.Reader -> ReaderScreen(
                    book = s.book,
                    chapters = s.chapters,
                    startIndex = s.index,
                    onBack = { screen = Screen.Detail(s.book) },
                )
            }
        }
    }
}

@Composable
internal fun Header(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            TextButton(onClick = onBack) { Text("返回") }
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        actions()
    }
}

@Composable
fun ShelfScreen(bottomPadding: Dp, onSearch: () -> Unit, onSources: () -> Unit, onOpen: (Book) -> Unit) {
    var shelf by remember { mutableStateOf<List<Book>>(emptyList()) }
    var sourceCount by remember { mutableStateOf(0) }
    var version by remember { mutableStateOf(0) }

    LaunchedEffect(version) {
        withContext(Dispatchers.IO) {
            shelf = Store.loadShelf()
            sourceCount = Store.loadSources().count { it.isText }
        }
    }

    Column(Modifier.fillMaxSize().padding(bottom = bottomPadding)) {
        Header(
            title = "书架",
            subtitle = "书源 $sourceCount 个 · 书架 ${shelf.size} 本",
        ) {
            TextButton(onClick = onSearch) { Text("搜索") }
            TextButton(onClick = onSources) { Text("书源") }
        }

        if (shelf.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("书架还是空的", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (sourceCount == 0) "先去「书源」里导入书源 JSON，再搜索想看的书" else "去「搜索」找一本书，点一下就能加进来",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                if (sourceCount == 0) Button(onClick = onSources) { Text("导入书源") }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(shelf, key = { it.key }) { book ->
                    val progress = Store.getProgress(book.key)
                    BookRow(
                        book = book,
                        badge = progress?.let { "读到第 ${it.chapterIndex + 1} 章" } ?: book.lastChapter.ifBlank { null },
                        onClick = { onOpen(book) },
                        onRemove = {
                            val list = Store.loadShelf().filterNot { it.key == book.key }.toMutableList()
                            Store.saveShelf(list)
                            version++
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun BookRow(book: Book, badge: String?, onClick: () -> Unit, onRemove: (() -> Unit)? = null, extra: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(book.coverUrl, 46.dp, 64.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(book.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = buildString {
                if (book.author.isNotBlank()) append(book.author)
                if (book.sourceName.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(book.sourceName)
                }
            }
            if (sub.isNotBlank()) {
                Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val tail = extra ?: badge
            if (tail != null) {
                Text(tail, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onRemove != null) {
            TextButton(onClick = onRemove) { Text("移除", fontSize = 12.sp) }
        }
    }
}

@Composable
fun Cover(url: String, width: Dp, height: Dp) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier.size(width, height).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isBlank()) {
            Text("书", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
        }
    }
}

@Composable
fun SourceScreen(bottomPadding: Dp, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<BookSource>>(emptyList()) }
    var message by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var showPaste by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var total by remember { mutableStateOf(0) }

    fun reload() {
        scope.launch {
            withContext(Dispatchers.IO) {
                val all = Store.loadSources()
                total = all.size
                sources = all
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    fun importFromUri(uri: android.net.Uri) {
        importing = true
        message = "正在读取文件…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(Charsets.UTF_8)
                    } ?: throw IllegalStateException("读不到文件")
                    importJson(text)
                }
            }
            importing = false
            result.onSuccess { (added, skipped) ->
                message = "导入完成：新增 $added 个，跳过重复 $skipped 个"
                reload()
            }.onFailure {
                message = "导入失败：${it.message ?: "文件格式不对"}"
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(bottom = bottomPadding)) {
        Header(title = "书源管理", subtitle = "共 $total 个，文本源 ${sources.count { it.isText }} 个", onBack = onBack)

        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            PickFileButton(enabled = !importing, onPicked = { importFromUri(it) })
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { showPaste = !showPaste }) { Text("粘贴导入") }
        }

        if (message.isNotBlank()) {
            Text(
                message,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (showPaste) {
            OutlinedTextField(
                value = pasteText,
                onValueChange = { pasteText = it },
                label = { Text("粘贴书源 JSON") },
                modifier = Modifier.fillMaxWidth().height(140.dp).padding(horizontal = 12.dp),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp),
            )
            Row(Modifier.padding(horizontal = 12.dp)) {
                Button(onClick = {
                    val text = pasteText
                    if (text.isBlank()) return@Button
                    importing = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { importJson(text) } }
                        importing = false
                        result.onSuccess { (added, skipped) ->
                            message = "导入完成：新增 $added 个，跳过重复 $skipped 个"
                            pasteText = ""
                            showPaste = false
                            reload()
                        }.onFailure { message = "导入失败：${it.message ?: "格式不对"}" }
                    }
                }, enabled = !importing) { Text("导入") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { pasteText = "" }) { Text("清空") }
            }
        }

        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            label = { Text("筛选书源名 / 域名") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            singleLine = true,
        )

        val shown = sources.filter {
            filter.isBlank() || it.name.contains(filter, true) || it.baseUrl.contains(filter, true)
        }.take(300)

        if (sources.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("还没有书源，先选一个书源 JSON 文件导入", fontSize = 13.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown) { src ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(src.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(src.baseUrl)
                                    if (!src.isText) append(" · 非文本源")
                                    if (src.searchUrl.isNullOrBlank()) append(" · 无搜索")
                                },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = src.enabled,
                            onCheckedChange = { checked ->
                                src.enabled = checked
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        val all = Store.loadSources()
                                        all.firstOrNull { it.bookSourceUrl == src.bookSourceUrl }?.enabled = checked
                                        Store.saveSources(all)
                                    }
                                    reload()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 导入书源 JSON，返回 (新增, 跳过) */
fun importJson(text: String): Pair<Int, Int> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) throw IllegalArgumentException("内容为空")
    val parser = com.google.gson.JsonParser.parseString(trimmed)
    val array = when {
        parser.isJsonArray -> parser.asJsonArray
        parser.isJsonObject && parser.asJsonObject.has("bookSources") -> parser.asJsonObject.getAsJsonArray("bookSources")
        else -> throw IllegalArgumentException("不是书源数组")
    }
    val incoming = ArrayList<BookSource>(array.size())
    for (el in array) {
        if (!el.isJsonObject) continue
        runCatching { Store.gson.fromJson(el, BookSource::class.java) }.getOrNull()?.let { incoming.add(it) }
    }
    if (incoming.isEmpty()) throw IllegalArgumentException("里面没有解析出书源")
    val existing = Store.loadSources()
    val keys = existing.mapNotNull { it.bookSourceUrl }.toHashSet()
    var added = 0
    var skipped = 0
    for (src in incoming) {
        val key = src.bookSourceUrl ?: src.bookSourceName
        if (key == null) continue
        if (!keys.add(key)) { skipped++; continue }
        existing.add(src)
        added++
    }
    Store.saveSources(existing)
    return added to skipped
}

/** 文件选择依赖宿主的 ActivityResult 注册表；取不到时退回粘贴导入 */
@Composable
private fun PickFileButton(enabled: Boolean, onPicked: (android.net.Uri) -> Unit) {
    val owner = androidx.activity.compose.LocalActivityResultRegistryOwner.current
    if (owner == null) {
        Text("当前宿主不支持选文件，用下面的粘贴导入", fontSize = 12.sp)
        return
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) onPicked(uri) }
    Button(onClick = { launcher.launch(arrayOf("application/json", "text/plain", "*/*")) }, enabled = enabled) {
        Text("选择 JSON 文件")
    }
}
