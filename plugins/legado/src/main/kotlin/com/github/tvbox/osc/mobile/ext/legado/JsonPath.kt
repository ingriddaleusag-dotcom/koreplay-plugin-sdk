package com.github.tvbox.osc.mobile.ext.legado

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/**
 * 轻量 JSONPath 求值器，覆盖 legado 书源里常见的写法：
 * `$.a.b`、`$.list[*].name`、`$..name`、`$['a']`、`[0]`、`[-1]`、`[0,2]`、`.*`
 */
object JsonPath {

    private sealed class Step {
        data class Field(val name: String) : Step()
        object Wildcard : Step()
        data class Index(val index: Int) : Step()
        data class Multi(val indexes: List<Int>) : Step()
        data class Fields(val names: List<String>) : Step()
        data class Recursive(val name: String) : Step()
        data class Filter(val expr: String) : Step()
    }

    fun parseJson(text: String?): Any? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim()
        if (!(trimmed.startsWith("{") || trimmed.startsWith("["))) return null
        return runCatching { toAny(JsonParser.parseString(trimmed)) }.getOrNull()
    }

    private fun toAny(e: JsonElement?): Any? {
        if (e == null || e.isJsonNull) return null
        return when {
            e.isJsonObject -> {
                val o = e.asJsonObject
                val map = LinkedHashMap<String, Any?>(o.size())
                for ((k, v) in o.entrySet()) map[k] = toAny(v)
                map
            }
            e.isJsonArray -> {
                val a = e.asJsonArray
                val list = ArrayList<Any?>(a.size())
                for (v in a) list.add(toAny(v))
                list
            }
            else -> {
                val p = e.asJsonPrimitive
                when {
                    p.isBoolean -> p.asBoolean
                    p.isNumber -> p.asDouble
                    else -> p.asString
                }
            }
        }
    }

    fun isJson(text: String?): Boolean {
        val t = text?.trim() ?: return false
        if (!(t.startsWith("{") || t.startsWith("["))) return false
        return runCatching { JsonParser.parseString(t); true }.getOrDefault(false)
    }

    private fun parseSteps(path: String): List<Step> {
        val steps = ArrayList<Step>()
        var i = 0
        val p = path.trim()
        if (p.startsWith("$")) i = 1
        while (i < p.length) {
            when (p[i]) {
                '.' -> {
                    if (i + 1 < p.length && p[i + 1] == '.') {
                        // 递归下降 ..name
                        i += 2
                        val name = readName(p, i)
                        i = i + name.length
                        if (name == "*") steps.add(Step.Recursive("")) else steps.add(Step.Recursive(name))
                    } else {
                        i++
                        if (i < p.length && p[i] == '*') {
                            steps.add(Step.Wildcard); i++
                        } else {
                            val name = readName(p, i)
                            if (name.isNotEmpty()) steps.add(Step.Field(name))
                            i += name.length
                        }
                    }
                }
                '[' -> {
                    val end = findBracketEnd(p, i)
                    if (end < 0) break
                    val inner = p.substring(i + 1, end).trim()
                    i = end + 1
                    steps.add(parseBracket(inner))
                }
                '*' -> { steps.add(Step.Wildcard); i++ }
                else -> i++
            }
        }
        return steps
    }

    private fun readName(p: String, start: Int): String {
        var i = start
        while (i < p.length && p[i] != '.' && p[i] != '[' && p[i] != ']') i++
        return p.substring(start, i)
    }

    private fun findBracketEnd(p: String, start: Int): Int {
        var depth = 0
        var quote: Char? = null
        var i = start
        while (i < p.length) {
            val c = p[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else when (c) {
                '\'', '"' -> quote = c
                '[' -> depth++
                ']' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return -1
    }

    private fun parseBracket(inner: String): Step {
        if (inner == "*") return Step.Wildcard
        if (inner.startsWith("?")) return Step.Filter(inner)
        if (inner.startsWith("'") || inner.startsWith("\"")) {
            val names = inner.split(',').map { it.trim().trim('\'', '"', ' ') }.filter { it.isNotEmpty() }
            return if (names.size == 1) Step.Field(names[0]) else Step.Fields(names)
        }
        val parts = inner.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val indexes = parts.mapNotNull { it.toIntOrNull() }
        if (indexes.size == 1) return Step.Index(indexes[0])
        if (indexes.isNotEmpty()) return Step.Multi(indexes)
        return Step.Field(inner)
    }

    private fun children(node: Any?): List<Any?> = when (node) {
        is List<*> -> node
        is Map<*, *> -> node.values.toList()
        else -> emptyList()
    }

    private fun fieldOf(node: Any?, name: String): Any? =
        (node as? Map<*, *>)?.get(name)

    private fun recurse(node: Any?, name: String, out: MutableList<Any?>, depth: Int = 0) {
        if (depth > 8 || node == null) return
        when (node) {
            is Map<*, *> -> {
                for ((k, v) in node) {
                    if (k == name) out.add(v)
                    recurse(v, name, out, depth + 1)
                }
            }
            is List<*> -> for (v in node) recurse(v, name, out, depth + 1)
        }
    }

    fun eval(root: Any?, path: String): List<Any?> {
        var current: List<Any?> = listOf(root)
        for (step in parseSteps(path)) {
            val next = ArrayList<Any?>()
            when (step) {
                is Step.Field -> for (n in current) {
                    val v = fieldOf(n, step.name)
                    if (v != null) next.add(v)
                }
                Step.Wildcard -> for (n in current) next.addAll(children(n))
                is Step.Index -> for (n in current) {
                    val list = n as? List<*> ?: continue
                    val idx = if (step.index < 0) list.size + step.index else step.index
                    if (idx in list.indices) next.add(list[idx])
                }
                is Step.Multi -> for (n in current) {
                    val list = n as? List<*> ?: continue
                    for (raw in step.indexes) {
                        val idx = if (raw < 0) list.size + raw else raw
                        if (idx in list.indices) next.add(list[idx])
                    }
                }
                is Step.Fields -> for (n in current) {
                    for (name in step.names) {
                        val v = fieldOf(n, name)
                        if (v != null) next.add(v)
                    }
                }
                is Step.Recursive -> {
                    val hits = ArrayList<Any?>()
                    for (n in current) recurse(n, step.name, hits)
                    next.addAll(hits)
                }
                is Step.Filter -> {
                    // 仅支持 [?(@.key)] / [?(@.key=='v')] / [?(@.key)] 这类简单条件
                    val cond = step.expr.trim().removePrefix("?").trim().removePrefix("(").removeSuffix(")")
                    for (n in current) {
                        for (child in children(n)) {
                            if (matchFilter(child, cond)) next.add(child)
                        }
                    }
                }
            }
            current = next
            if (current.isEmpty()) return emptyList()
        }
        return current
    }

    private fun matchFilter(node: Any?, cond: String): Boolean {
        val m = Regex("""@\.([\w.\-]+)\s*(==|!=|=~|>|<|>=|<=)\s*['"]?([^'"]*)['"]?""").find(cond)
            ?: run {
                val only = Regex("""@\.([\w.\-]+)""").find(cond) ?: return false
                return fieldOf(node, only.groupValues[1]) != null
            }
        val value = fieldOf(node, m.groupValues[1])?.toString() ?: return false
        val target = m.groupValues[3]
        return when (m.groupValues[2]) {
            "==" -> value == target
            "!=" -> value != target
            "=~" -> runCatching { Regex(target).containsMatchIn(value) }.getOrDefault(false)
            ">" -> (value.toDoubleOrNull() ?: 0.0) > (target.toDoubleOrNull() ?: 0.0)
            "<" -> (value.toDoubleOrNull() ?: 0.0) < (target.toDoubleOrNull() ?: 0.0)
            ">=" -> (value.toDoubleOrNull() ?: 0.0) >= (target.toDoubleOrNull() ?: 0.0)
            "<=" -> (value.toDoubleOrNull() ?: 0.0) <= (target.toDoubleOrNull() ?: 0.0)
            else -> false
        }
    }

    fun asText(value: Any?): String = when (value) {
        null -> ""
        is String -> value
        is Double -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
        is Map<*, *> -> JsonObject().let { obj ->
            val e = GsonHolder.toJson(value)
            e?.toString() ?: ""
        }
        is List<*> -> value.joinToString("\n") { asText(it) }
        else -> value.toString()
    }

    private object GsonHolder {
        private val gson = com.google.gson.Gson()
        fun toJson(v: Any?): JsonElement? = runCatching { gson.toJsonTree(v) }.getOrNull()
    }
}

/** JsonElement 直转，给 @json 规则里再嵌路径的场合用 */
internal fun JsonElement?.valueText(): String {
    if (this == null || this.isJsonNull) return ""
    return when {
        this.isJsonPrimitive -> {
            val p: JsonPrimitive = this.asJsonPrimitive
            if (p.isString) p.asString else p.toString()
        }
        this.isJsonArray -> {
            val arr: JsonArray = this.asJsonArray
            arr.joinToString("\n") { it.valueText() }
        }
        else -> this.toString()
    }
}
