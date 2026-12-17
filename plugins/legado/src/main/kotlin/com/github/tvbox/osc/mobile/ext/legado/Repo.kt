package com.github.tvbox.osc.mobile.ext.legado

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 书源的搜索 / 详情 / 目录 / 正文完整链路。 */
object Repo {

    class SourceError(message: String) : Exception(message)

    private fun newEngine(src: BookSource, key: String = "", page: Int = 1, book: Book? = null): RuleEngine {
        val engine = RuleEngine(src)
        engine.baseUrl = src.baseUrl
        engine.key = key
        engine.page = page
        engine.vars["page"] = page.toString()
        engine.vars["key"] = key
        engine.book = book
        if (book != null) {
            engine.vars.putAll(restoreVars(book.variable))
            book.name.let { engine.vars["bookName"] = it }
            book.author.let { engine.vars["bookAuthor"] = it }
        }
        return engine
    }

    private fun restoreVars(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val type = object : com.google.gson.reflect.TypeToken<Map<String, String>>() {}.type
            Store.gson.fromJson<Map<String, String>>(raw, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    private fun saveVars(book: Book, engine: RuleEngine) {
        book.variable = runCatching { Store.gson.toJson(engine.vars) }.getOrNull()
    }

    /** 展开 URL 规则；形如 `@js:...` 的网址规则交给 JS 引擎 */
    private fun buildUrl(src: BookSource, engine: RuleEngine, rule: String): String {
        val expanded = engine.expandRule(rule)
        val jsIdx = expanded.indexOf("@js:")
        if (jsIdx >= 0) {
            val js = expanded.substring(jsIdx + 4)
            val fromJs = JsEngine.eval(js, engine.jsBindings(""))
            if (!fromJs.isNullOrBlank()) return normalizeUrl(src, fromJs.trim())
        }
        return normalizeUrl(src, expanded.trim())
    }

    /**
     * URL 类规则：先展开模板，能拼出完整地址就直接用；
     * 否则按元素规则取（href / a@href / @css: / $.x）。
     */
    private fun urlOf(src: BookSource, engine: RuleEngine, rule: String?, content: Any?): String {
        if (rule.isNullOrBlank()) return ""
        val raw = rule.trim()
        val expanded = engine.expandRule(raw, content).trim()
        if (expanded.isEmpty()) return ""
        if (isLiteralUrl(raw, expanded)) return normalizeUrl(src, expanded)
        val picked = engine.getString(raw, content).trim()
        if (picked.isEmpty()) return ""
        return normalizeUrl(src, picked)
    }

    private fun isLiteralUrl(rawRule: String, expanded: String): Boolean {
        if (expanded.startsWith("http://") || expanded.startsWith("https://")) return true
        if (rawRule.contains("{{") && expanded != rawRule) return !expanded.contains(" ")
        if (expanded.startsWith("//")) {
            return !(expanded.contains("[") || expanded.contains("(") || expanded.trimStart('/').startsWith("@"))
        }
        if (expanded.startsWith("/")) {
            return !expanded.contains("@") && !expanded.contains("[") && !expanded.contains("*")
        }
        return false
    }

    private fun normalizeUrl(src: BookSource, url: String): String {
        val u = url.trim()
        if (u.isEmpty()) return u
        if (u.startsWith("http://") || u.startsWith("https://")) return u
        return Http.resolveUrl(src.baseUrl, u)
    }

    // ---------- 搜索 ----------

    suspend fun search(src: BookSource, keyword: String, page: Int = 1): List<Book> = withContext(Dispatchers.IO) {
        val rule = src.ruleSearch ?: throw SourceError("这个源没有搜索规则")
        val urlRule = src.searchUrl?.takeIf { it.isNotBlank() } ?: throw SourceError("这个源没配搜索地址")
        val engine = newEngine(src, keyword, page)
        val url = buildUrl(src, engine, urlRule)
        if (url.isBlank()) throw SourceError("搜索地址拼不出来")
        val body = Http.request(url, src, engine)
        if (body.isBlank()) return@withContext emptyList()
        val items = engine.getElements(rule.bookList, body)
        if (items.isEmpty()) return@withContext emptyList()
        val list = ArrayList<Book>(items.size)
        for (item in items) {
            val name = engine.getString(rule.name, item).trim()
            if (name.isBlank()) continue
            val book = Book()
            book.name = name
            book.author = engine.getString(rule.author, item).trim()
            book.intro = engine.getString(rule.intro, item).trim()
            book.kind = engine.getString(rule.kind, item).trim()
            book.lastChapter = engine.getString(rule.lastChapter, item).trim()
            book.wordCount = engine.getString(rule.wordCount, item).trim()
            book.coverUrl = urlOf(src, engine, rule.coverUrl, item)
            var bookUrl = urlOf(src, engine, rule.bookUrl, item)
            if (bookUrl.isBlank() && item is String) bookUrl = normalizeUrl(src, item.trim())
            book.bookUrl = bookUrl
            book.sourceUrl = src.baseUrl
            book.sourceName = src.name
            if (book.bookUrl.isBlank()) continue
            list.add(book)
        }
        list
    }

    // ---------- 详情 ----------

    suspend fun bookInfo(src: BookSource, book: Book): Book = withContext(Dispatchers.IO) {
        val rule = src.ruleBookInfo ?: return@withContext book
        val engine = newEngine(src, "", 1, book)
        val body = Http.request(book.bookUrl, src, engine)
        if (body.isBlank()) throw SourceError("详情页打不开")
        val name = engine.getString(rule.name, body).trim()
        if (name.isNotBlank()) book.name = name
        val author = engine.getString(rule.author, body).trim()
        if (author.isNotBlank()) book.author = author
        val intro = engine.getString(rule.intro, body).trim()
        if (intro.isNotBlank()) book.intro = intro
        val kind = engine.getString(rule.kind, body).trim()
        if (kind.isNotBlank()) book.kind = kind
        val last = engine.getString(rule.lastChapter, body).trim()
        if (last.isNotBlank()) book.lastChapter = last
        val cover = urlOf(src, engine, rule.coverUrl, body)
        if (cover.isNotBlank()) book.coverUrl = cover
        val toc = urlOf(src, engine, rule.tocUrl, body)
        if (toc.isNotBlank()) book.tocUrl = toc else if (book.tocUrl.isBlank()) book.tocUrl = book.bookUrl
        saveVars(book, engine)
        book
    }

    // ---------- 目录 ----------

    suspend fun chapters(src: BookSource, book: Book): List<Chapter> = withContext(Dispatchers.IO) {
        val rule = src.ruleToc ?: throw SourceError("这个源没有目录规则")
        val engine = newEngine(src, "", 1, book)
        val url = book.tocUrl.takeIf { it.isNotBlank() } ?: book.bookUrl
        val body = Http.request(url, src, engine)
        if (body.isBlank()) throw SourceError("目录页打不开")
        val items = engine.getElements(rule.chapterList, body)
        if (items.isEmpty()) throw SourceError("目录解析为空，可能这个源改版了")
        val list = ArrayList<Chapter>(items.size)
        var index = 0
        for (item in items) {
            val title = engine.getString(rule.chapterName, item).trim()
            var chUrl = urlOf(src, engine, rule.chapterUrl, item)
            if (title.isBlank() && chUrl.isBlank()) continue
            if (chUrl.isBlank() && item is org.jsoup.nodes.Element) chUrl = normalizeUrl(src, item.attr("href"))
            if (chUrl.isBlank()) continue
            val chapter = Chapter()
            chapter.index = index++
            chapter.title = title.ifBlank { "第${index}章" }
            chapter.url = chUrl
            chapter.isVip = engine.getString(rule.isVip, item).trim() in setOf("1", "true", "是")
            chapter.isVolume = engine.getString(rule.isVolume, item).trim() in setOf("1", "true", "是")
            list.add(chapter)
        }
        if (list.isEmpty()) throw SourceError("目录里没取到章节")
        book.latestChapter = list.lastOrNull()?.title ?: ""
        saveVars(book, engine)
        list
    }

    // ---------- 正文 ----------

    suspend fun content(src: BookSource, book: Book, chapter: Chapter): String = withContext(Dispatchers.IO) {
        val rule = src.ruleContent ?: throw SourceError("这个源没有正文规则")
        val engine = newEngine(src, "", 1, book)
        engine.chapter = chapter
        val body = Http.request(chapter.url, src, engine)
        if (body.isBlank()) throw SourceError("正文页打不开")
        val raw = engine.getString(rule.content, body)
        val text = htmlToPlain(raw)
        if (text.isBlank()) throw SourceError("正文是空的，可能这章要登录或这个源改版了")
        text
    }

    // ---------- 工具 ----------

    private val BR = Regex("(?i)<br\\s*/?>")
    private val P_END = Regex("(?i)</p\\s*>")
    private val BLOCK_END = Regex("(?i)</(div|h[1-6]|section|li)\\s*>")
    private val TAG = Regex("<[^>]+>")

    fun htmlToPlain(input: String): String {
        if (input.isBlank()) return ""
        var text = input
        if (text.contains('<') && text.contains('>')) {
            text = BR.replace(text, "\n")
            text = P_END.replace(text, "\n\n")
            text = BLOCK_END.replace(text, "\n")
            text = TAG.replace(text, "")
            text = unescape(text)
        }
        text = text.replace("\u00A0", " ").replace("\u3000", "  ")
        val lines = text.split("\n").map { it.trim() }
        val sb = StringBuilder()
        var blank = 0
        for (line in lines) {
            if (line.isEmpty()) {
                blank++
                if (blank <= 1) sb.append('\n')
            } else {
                blank = 0
                if (sb.isNotEmpty() && !sb.endsWith("\n")) sb.append('\n')
                sb.append(line).append('\n')
            }
        }
        return sb.toString().trim()
    }

    fun unescape(text: String): String {
        var t = text
        t = t.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")
        t = Regex("&#(\\d+);").replace(t) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value }
        t = Regex("&#x([0-9a-fA-F]+);").replace(t) { m -> m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value }
        return t
    }
}
