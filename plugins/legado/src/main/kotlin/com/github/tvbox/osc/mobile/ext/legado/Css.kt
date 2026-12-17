package com.github.tvbox.osc.mobile.ext.legado

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * legado 的 CSS / jsoup 规则：`class.item@text`、`tag.a.0@href`、`div.item!0`、`[0:3]` 索引、
 * `@text/@ownText/@textNodes/@html/@all/@href/@src/@content/任意属性`。
 */
object Css {

    fun parse(html: String, baseUrl: String): Document =
        Jsoup.parse(html, baseUrl.ifBlank { null })

    fun select(start: Element, rule: String): List<Element> {
        var elements: List<Element> = listOf(start)
        for (raw in splitTop(rule, '@')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val (selector, indexes) = splitIndex(part)
            val next = ArrayList<Element>()
            for (el in elements) next.addAll(applyIndex(selectOne(el, selector), indexes))
            elements = next
            if (elements.isEmpty()) return emptyList()
        }
        return elements
    }

    /** 单段选择器（含索引后缀），供规则引擎按 `@` 拆链后逐段调用 */
    fun selectSegment(el: Element, segment: String): List<Element> {
        val (selector, indexes) = splitIndex(segment)
        return applyIndex(selectOne(el, selector), indexes)
    }

    /** 单段选择器，不含取值方法 */
    fun selectOne(el: Element, selector: String): List<Element> {
        if (selector.isEmpty()) return listOf(el)
        return runCatching {
            when {
                selector == "children" -> el.children().toList()
                // class.list.ul 这类多段写法：先定位 class.list，再在结果里找 ul
                selector.startsWith("class.") -> descend(el, selector.substring(6), "class")
                selector.startsWith("tag.") -> descend(el, selector.substring(4), "tag")
                selector.startsWith("id.") -> descend(el, selector.substring(3), "id")
                selector.startsWith("text.") -> el.getElementsContainingOwnText(selector.substring(5)).toList()
                else -> el.select(selector).toList()
            }
        }.getOrDefault(emptyList())
    }

    /** `class.a.b.c` / `tag.div.span` 逐段下降取子元素 */
    private fun descend(root: Element, body: String, first: String): List<Element> {
        val parts = body.split('.').filter { it.isNotBlank() }
        if (parts.isEmpty()) return emptyList()
        var cur: List<Element> = when (first) {
            "class" -> root.getElementsByClass(parts[0]).toList()
            "tag" -> root.getElementsByTag(parts[0]).toList()
            "id" -> root.getElementById(parts[0])?.let { listOf(it) } ?: emptyList()
            else -> emptyList()
        }
        for (p in parts.drop(1)) {
            if (cur.isEmpty()) return emptyList()
            cur = cur.flatMap { e ->
                val direct = e.children().filter { it.tagName().equals(p, true) || it.hasClass(p) }
                if (direct.isNotEmpty()) direct
                else e.getElementsByTag(p).toList().ifEmpty { e.getElementsByClass(p).toList() }
            }
        }
        return cur
    }

    private fun splitIndex(rule: String): Pair<String, String?> {
        val r = rule.trim()
        if (r.isEmpty()) return "" to null
        if (r.endsWith("]")) {
            val start = r.lastIndexOf('[')
            if (start > 0) {
                val inner = r.substring(start + 1, r.length - 1).trim().removePrefix("!")
                val negative = r.substring(start + 1, r.length - 1).trim().startsWith("!")
                if (inner.isNotEmpty() && inner.all { it.isDigit() || it == ',' || it == ':' || it == '-' || it == ' ' }) {
                    val sel = r.substring(0, start).trim()
                    return sel to (if (negative) "!" + inner else "[" + inner + "]")
                }
            }
        }
        val m = Regex("""^(.*?)\.(-?\d+)$""").find(r)
        if (m != null) {
            val sel = m.groupValues[1].trim()
            if (sel.isNotEmpty()) return sel to m.groupValues[2]
        }
        return r to null
    }

    private fun applyIndex(list: List<Element>, indexes: String?): List<Element> {
        if (indexes == null || list.isEmpty()) return list
        val exclude = indexes.startsWith("!")
        var body = if (exclude) indexes.substring(1) else indexes
        val bracket = body.startsWith("[") && body.endsWith("]")
        if (bracket) body = body.substring(1, body.length - 1)

        val picked = ArrayList<Element>()
        for (segRaw in body.split(',')) {
            val seg = segRaw.trim()
            if (seg.isEmpty()) continue
            if (seg.contains(':')) {
                val ps = seg.split(':')
                var start = ps.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
                var end = ps.getOrNull(1)?.trim()?.toIntOrNull() ?: (list.size - 1)
                val step = (ps.getOrNull(2)?.trim()?.toIntOrNull() ?: 1).let { if (it == 0) 1 else it }
                if (start < 0) start += list.size
                if (end < 0) end += list.size
                start = start.coerceIn(0, list.size - 1)
                end = end.coerceIn(0, list.size - 1)
                if (start <= end) {
                    var i = start
                    while (i <= end) { picked.add(list[i]); i += step }
                } else {
                    var i = start
                    while (i >= end) { picked.add(list[i]); i -= step }
                }
            } else {
                val n = seg.toIntOrNull() ?: continue
                val i = if (n < 0) list.size + n else n
                if (i in list.indices) picked.add(list[i])
            }
        }
        if (!exclude) return picked
        return list.filterNot { picked.contains(it) }
    }

    fun valueOf(element: Element, method: String): String = when (method) {
        "text" -> element.text()
        "ownText" -> element.ownText()
        "textNodes" -> element.textNodes().joinToString("\n") { it.text().trim() }.trim()
        "html", "innerHtml" -> element.html()
        "outerHtml", "all" -> element.clone().also { clone -> clone.select("script,style").remove() }.outerHtml()
        "absHref" -> element.absUrl("href")
        "absSrc" -> element.absUrl("src")
        else -> element.attr(method)
    }

    /** 规则最后一段是取值方法（内置方法或属性名），还是选择器 */
    fun isValueMethod(segment: String): Boolean {
        if (segment.isEmpty()) return false
        if (segment in setOf("text", "ownText", "textNodes", "html", "innerHtml", "outerHtml", "all", "absHref", "absSrc")) return true
        if (segment == "children" || segment == "*") return false
        if (segment.any { it == '.' || it == '[' || it == '#' || it == '>' || it == ':' }) return false
        // `class.list.ul@li`、`tag.div@p` 这类末段是标签名，属于元素选择而不是取属性
        if (segment.lowercase() in HTML_TAGS) return false
        return true
    }

    private val HTML_TAGS = setOf(
        "a", "abbr", "article", "aside", "audio", "b", "blockquote", "body", "br", "button",
        "canvas", "center", "code", "dd", "div", "dl", "dt", "em", "embed", "figcaption", "figure",
        "font", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "head", "header", "hr",
        "i", "iframe", "img", "input", "label", "li", "main", "nav", "object", "ol", "option",
        "p", "path", "pre", "s", "script", "section", "select", "small", "source", "span",
        "strong", "style", "sub", "sup", "svg", "table", "tbody", "td", "textarea", "tfoot",
        "th", "thead", "tr", "u", "ul", "video",
    )

    fun splitTop(rule: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var depthBrace = 0
        var depthBracket = 0
        var depthParen = 0
        var quote: Char? = null
        for (c in rule) {
            if (quote != null) {
                sb.append(c)
                if (c == quote) quote = null
                continue
            }
            when (c) {
                '\'', '"' -> { quote = c; sb.append(c) }
                '{' -> { depthBrace++; sb.append(c) }
                '}' -> { depthBrace--; sb.append(c) }
                '[' -> { depthBracket++; sb.append(c) }
                ']' -> { depthBracket--; sb.append(c) }
                '(' -> { depthParen++; sb.append(c) }
                ')' -> { depthParen--; sb.append(c) }
                sep -> if (depthBrace == 0 && depthBracket == 0 && depthParen == 0) {
                    out.add(sb.toString()); sb.clear()
                } else sb.append(c)
                else -> sb.append(c)
            }
        }
        out.add(sb.toString())
        return out
    }
}
