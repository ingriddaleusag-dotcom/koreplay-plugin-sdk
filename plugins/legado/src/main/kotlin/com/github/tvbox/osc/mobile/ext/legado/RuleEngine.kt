package com.github.tvbox.osc.mobile.ext.legado

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * legado / 阅读 3.0 规则解释器。
 *
 * 支持：`@css:` `@json:` `@xpath:` `@@`、`##` 正则替换、`{{ }}` 模板（变量 / 规则 / 简单 JS）、
 * `||` 与 `&&` 并列、`@put:` `@get:` 变量、`@js:` 与 `<js>` 脚本（宿主有 QuickJS 时执行）、
 * 规则链 `@`、CSS 索引 `tag.div.0` / `[0:3]` / `!0`。
 */
class RuleEngine(var source: BookSource? = null) {

    var baseUrl: String = ""
    var page: Int = 1
    var key: String = ""
    var book: Book? = null
    var chapter: Chapter? = null

    val vars = HashMap<String, String>()

    private enum class Mode { AUTO, CSS, JSON }

    private val docCache = HashMap<String, Document>()
    private val jsonCache = HashMap<String, Any?>()

    // ---------- 对外 ----------

    fun getString(rule: String?, content: Any?): String {
        val list = getStringList(rule, content)
        return list.firstOrNull { it.isNotBlank() } ?: list.firstOrNull() ?: ""
    }

    fun getStringList(rule: String?, content: Any?): List<String> {
        val r = rule?.trim() ?: return emptyList()
        if (r.isEmpty()) return emptyList()
        val orParts = splitTopStr(r, "||")
        if (orParts.size > 1) {
            for (p in orParts) {
                val res = getStringListInner(p.trim(), content)
                if (res.any { it.isNotBlank() }) return res
            }
            return emptyList()
        }
        return getStringListInner(r, content)
    }

    fun getElements(rule: String?, content: Any?): List<Any> {
        val r = rule?.trim() ?: return emptyList()
        if (r.isEmpty()) return emptyList()
        val orParts = splitTopStr(r, "||")
        if (orParts.size > 1) {
            for (p in orParts) {
                val res = getElementsInner(p.trim(), content)
                if (res.isNotEmpty()) return res
            }
            return emptyList()
        }
        return getElementsInner(r, content)
    }

    fun toText(v: Any?): String = when (v) {
        null -> ""
        is String -> v
        is Element -> v.text()
        is Double -> if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
        is Map<*, *> -> JsonPath.asText(v)
        is List<*> -> v.mapNotNull { toText(it).takeIf { t -> t.isNotBlank() } }.joinToString("\n")
        else -> v.toString()
    }

    // ---------- 内部 ----------

    private fun getElementsInner(rule: String, content: Any?): List<Any> {
        var r = takePut(rule, content)
        r = expand(r, content)
        r = r.substringBefore("##").trim()
        if (r.isEmpty()) return emptyList()
        return evalRule(r, content).mapNotNull { it }
    }

    private fun getStringListInner(rule: String, content: Any?): List<String> {
        var r = takePut(rule, content)
        r = expand(r, content)
        if (r.isBlank()) return emptyList()

        // 1) JS 规则
        val jsIdx = r.indexOf("@js:")
        if (jsIdx >= 0) {
            val prefix = r.substring(0, jsIdx).trim()
            val js = r.substring(jsIdx + 4)
            val baseValue: Any? = if (prefix.isEmpty()) content else evalRule(prefix, content).firstOrNull()
            val input = toText(baseValue)
            val out = JsEngine.eval(js, jsBindings(input)) ?: return emptyList()
            return listOf(out)
        }

        // 2) <js> 块
        val blockIdx = r.indexOf("<js>")
        if (blockIdx >= 0) {
            val prefix = r.substring(0, blockIdx).trim()
            val js = r.substring(blockIdx + 4).replace("</js>", "")
            val baseValue: Any? = if (prefix.isEmpty()) content else evalRule(prefix, content).firstOrNull()
            val out = JsEngine.eval(js, jsBindings(toText(baseValue))) ?: return emptyList()
            return listOf(out)
        }

        // 3) ## 正则替换
        var regex: String? = null
        var replacement = ""
        var firstOnly = false
        val hashParts = splitTopStr(r, "##")
        var main = hashParts[0].trim()
        if (hashParts.size > 1) {
            regex = hashParts[1]
            if (hashParts.size > 2) replacement = hashParts[2]
            firstOnly = hashParts.size > 3
        }
        if (main.isEmpty()) {
            // 形如 "##正则" 直接作用于内容
            val text = toText(content)
            return listOf(applyRegex(text, regex, replacement, firstOnly))
        }

        val values = evalRule(main, content).map { toText(it) }
        return values.map { applyRegex(it, regex, replacement, firstOnly) }
    }

    private fun applyRegex(text: String, regex: String?, replacement: String, firstOnly: Boolean): String {
        if (regex.isNullOrEmpty() || text.isEmpty()) return text
        return runCatching {
            val re = Regex(regex)
            if (firstOnly) re.replaceFirst(text, replacement) else re.replace(text, replacement)
        }.getOrDefault(text)
    }

    private fun evalRule(rule: String, content: Any?): List<Any?> {
        var r = rule.trim()
        if (r.isEmpty()) return emptyList()

        var mode = Mode.AUTO
        when {
            r.startsWith("@css:", true) -> { mode = Mode.CSS; r = r.substring(5).trim() }
            r.startsWith("@json:", true) -> { mode = Mode.JSON; r = r.substring(6).trim() }
            r.startsWith("@xpath:", true) -> { mode = Mode.CSS; r = r.substring(7).trim() }
            r.startsWith("@@") -> { mode = Mode.CSS; r = r.substring(2).trim() }
        }
        if (r.isEmpty()) return emptyList()

        val parts = splitTopStr(r, "@").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return emptyList()

        var current: List<Any?> = when {
            content is List<*> && !isJsonRoot(content) && parts.first().startsWith("$") -> listOf(content)
            else -> listOf(content)
        }

        for ((index, part) in parts.withIndex()) {
            val isLast = index == parts.lastIndex
            val next = ArrayList<Any?>()
            if (isLast && Css.isValueMethod(part)) {
                for (item in current) next.add(readValue(item, part, mode))
            } else {
                for (item in current) next.addAll(selectStep(part, item, mode))
            }
            current = next
            if (current.isEmpty()) return emptyList()
        }
        return current
    }

    private fun isJsonRoot(list: List<*>): Boolean =
        list.isNotEmpty() && list.all { it is Map<*, *> || it is List<*> || it is String || it is Number || it is Boolean }

    private fun readValue(item: Any?, method: String, mode: Mode): Any? = when (item) {
        null -> null
        is Element -> Css.valueOf(item, method)
        is Map<*, *> -> JsonPath.asText(JsonPath.eval(item, "$." + method))
        is List<*> -> JsonPath.asText(item)
        is String -> {
            if (isJsonText(item) || mode == Mode.JSON) JsonPath.asText(JsonPath.eval(parseJson(item), "$." + method))
            else if (method == "text") item
            else item
        }
        else -> if (method == "text") item.toString() else null
    }

    private fun selectStep(part: String, item: Any?, mode: Mode): List<Any?> {
        if (item == null) return emptyList()
        return when (item) {
            is Element -> Css.selectSegment(item, part)
            is Map<*, *> -> JsonPath.eval(item, if (part.trimStart().startsWith("$")) part else "$." + part)
            is List<*> -> {
                if (part.trimStart().startsWith("$")) return JsonPath.eval(item, part)
                // 元素集合逐项处理
                val out = ArrayList<Any?>()
                for (x in item) out.addAll(selectStep(part, x, mode))
                out
            }
            is String -> {
                if (mode == Mode.CSS || (!isJsonText(item))) {
                    if (isJsonText(item) && mode != Mode.CSS) {
                        JsonPath.eval(parseJson(item), if (part.trimStart().startsWith("$")) part else "$." + part)
                    } else {
                        val doc = parseHtml(item)
                        val root = doc.body() ?: doc
                        Css.selectSegment(root, part)
                    }
                } else {
                    JsonPath.eval(parseJson(item), if (part.trimStart().startsWith("$")) part else "$." + part)
                }
            }
            else -> emptyList()
        }
    }

    private fun isJsonText(text: String): Boolean {
        val t = text.trim()
        return t.startsWith("{") || t.startsWith("[")
    }

    private fun parseJson(text: String): Any? = jsonCache.getOrPut(text) { JsonPath.parseJson(text) }

    private fun parseHtml(text: String): Document = docCache.getOrPut(text) { Css.parse(text, baseUrl) }

    // ---------- 模板 / 变量 ----------

    private fun takePut(rule: String, content: Any?): String {
        val m = Regex("""@put:\{([^{}]*)\}""").find(rule) ?: return rule
        for (pair in splitTopStr(m.groupValues[1], ",")) {
            val idx = pair.indexOf(':')
            if (idx <= 0) continue
            val k = pair.substring(0, idx).trim().trim('"', '\'')
            val vRaw = pair.substring(idx + 1).trim()
            val value = if (vRaw.startsWith("$") || vRaw.startsWith("@") || vRaw.startsWith("{{")) {
                getString(vRaw, content)
            } else {
                vRaw.trim('"', '\'')
            }
            if (k.isNotEmpty() && value.isNotEmpty()) vars[k] = value
        }
        return rule.replace(m.value, "")
    }

    /** 对外暴露的模板展开（URL 规则用） */
    fun expandRule(rule: String, content: Any? = null): String = expand(rule, content)

    private fun expand(rule: String, content: Any?): String {
        var r = Regex("""@get:\{([^{}]+)\}""").replace(rule) { m -> vars[m.groupValues[1].trim()] ?: "" }
        if (!r.contains("{{")) return r
        val sb = StringBuilder()
        var i = 0
        while (i < r.length) {
            val start = r.indexOf("{{", i)
            if (start < 0) { sb.append(r.substring(i)); break }
            sb.append(r, i, start)
            val end = r.indexOf("}}", start + 2)
            if (end < 0) { sb.append(r.substring(start)); break }
            val expr = r.substring(start + 2, end).trim()
            sb.append(evalExpr(expr, content))
            i = end + 2
        }
        return sb.toString()
    }

    private fun evalExpr(expr: String, content: Any?): String {
        if (expr.isEmpty()) return ""
        if (expr.startsWith("@get:")) return vars[expr.substring(5).trim()] ?: ""
        if (expr.startsWith("$") || expr.startsWith("@") || expr.startsWith("//")) return getString(expr, content)
        vars[expr]?.let { return it }
        if (expr == "page") return page.toString()
        if (expr == "key") return key
        val evalVars = HashMap<String, String>(vars)
        evalVars["page"] = page.toString()
        evalVars["key"] = key
        SimpleEval.eval(expr, evalVars)?.let { return it }
        JsEngine.eval(expr, jsBindings(toText(content)))?.let { return it }
        // 简单算术兜底，例如 page-1 / page + 2
        val m = Regex("""^([A-Za-z_]\w*)\s*([+\-*/])\s*(\d+)$""").find(expr)
        if (m != null) {
            val base = vars[m.groupValues[1]]?.toIntOrNull() ?: return ""
            val n = m.groupValues[3].toIntOrNull() ?: return ""
            val v = when (m.groupValues[2]) {
                "+" -> base + n
                "-" -> base - n
                "*" -> base * n
                "/" -> if (n != 0) base / n else 0
                else -> base
            }
            return v.toString()
        }
        return ""
    }

    fun jsBindings(result: String): Map<String, Any?> {
        val map = HashMap<String, Any?>()
        map["result"] = result
        map["baseUrl"] = baseUrl
        map["page"] = page
        map["key"] = key
        book?.let {
            map["book"] = it.name
            map["bookName"] = it.name
            map["bookAuthor"] = it.author
        }
        chapter?.let {
            map["chapter"] = it.title
            map["title"] = it.title
        }
        for ((k, v) in vars) if (k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) map[k] = v
        return map
    }

    fun splitTopStr(rule: String, sep: String): List<String> {
        if (sep.isEmpty()) return listOf(rule)
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var i = 0
        var brace = 0
        var bracket = 0
        var paren = 0
        var quote: Char? = null
        while (i < rule.length) {
            val c = rule[i]
            if (quote != null) {
                sb.append(c)
                if (c == quote) quote = null
                i++
                continue
            }
            if (c == '\'' || c == '"') {
                quote = c; sb.append(c); i++; continue
            }
            if (brace == 0 && bracket == 0 && paren == 0 && rule.startsWith(sep, i)) {
                out.add(sb.toString()); sb.clear(); i += sep.length; continue
            }
            when (c) {
                '{' -> brace++
                '}' -> if (brace > 0) brace--
                '[' -> bracket++
                ']' -> if (bracket > 0) bracket--
                '(' -> paren++
                ')' -> if (paren > 0) paren--
            }
            sb.append(c)
            i++
        }
        out.add(sb.toString())
        return out
    }
}
