package com.github.tvbox.osc.mobile.ext.legado

/**
 * 书源里的 @js / <js> 规则。宿主带 QuickJS，用反射调用它，取不到引擎就返回 null，
 * 由调用方自动降级（其它规则不受影响）。
 */
object JsEngine {

    private val ctxClass: Class<*>? by lazy {
        runCatching { Class.forName("com.whl.quickjs.wrapper.QuickJSContext") }.getOrNull()
    }

    @Volatile
    private var context: Any? = null

    @Volatile
    private var dead = false

    private const val PREAMBLE = """
var java = (typeof java !== 'undefined' && java) ? java : {};
if (!java.encodeURI) java.encodeURI = function (s) { return encodeURIComponent(s === undefined || s === null ? '' : String(s)); };
if (!java.base64Encode) java.base64Encode = function (s) { try { return btoa(unescape(encodeURIComponent(String(s || '')))); } catch (e) { return ''; } };
if (!java.base64Decode) java.base64Decode = function (s) { try { return decodeURIComponent(escape(atob(String(s || '')))); } catch (e) { return ''; } };
if (!java.log) java.log = function () {};
if (!java.toast) java.toast = function () {};
if (!java.get) java.get = function () { return ''; };
if (!java.put) java.put = function (k, v) { return v; };
if (!java.ajax) java.ajax = function () { return ''; };
function str(v) { return (v === undefined || v === null) ? '' : String(v); }
"""

    private fun ensureContext(): Any? {
        if (dead) return null
        context?.let { return it }
        synchronized(this) {
            context?.let { return it }
            val cls = ctxClass ?: run { dead = true; return null }
            return runCatching {
                val created = cls.getMethod("create").invoke(null) ?: return null
                runCatching {
                    cls.getMethod("evaluate", String::class.java).invoke(created, PREAMBLE)
                }
                context = created
                created
            }.getOrElse {
                dead = true
                null
            }
        }
    }

    fun available(): Boolean = ensureContext() != null

    /** 执行 JS，返回字符串结果；失败返回 null */
    fun eval(code: String?, bindings: Map<String, Any?>): String? {
        val src = code?.trim()
        if (src.isNullOrEmpty()) return null
        val ctx = ensureContext() ?: return null
        return runCatching {
            val sb = StringBuilder(PREAMBLE)
            for ((k, v) in bindings) {
                if (!k.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) continue
                sb.append("\nvar ").append(k).append(" = ").append(literal(v)).append(";")
            }
            sb.append("\nvar __r = (function(){ ").append(src).append("\n})();")
            sb.append("\n(JSON.stringify(__r === undefined ? '' : __r));")
            val cls = ctx.javaClass
            val raw = cls.getMethod("evaluate", String::class.java).invoke(ctx, sb.toString()) ?: return null
            decode(raw.toString())
        }.getOrNull()
    }

    private fun literal(v: Any?): String = when (v) {
        null -> "null"
        is Number, is Boolean -> v.toString()
        is List<*> -> v.joinToString(",", "[", "]") { literal(it) }
        else -> quote(v.toString())
    }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun decode(raw: String): String {
        val t = raw.trim()
        if (t == "null" || t == "\"\"" ) return ""
        if (!(t.length >= 2 && t.startsWith("\"") && t.endsWith("\""))) return t
        val body = t.substring(1, t.length - 1)
        val sb = StringBuilder(body.length)
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c != '\\' || i == body.length - 1) { sb.append(c); i++; continue }
            when (val n = body[i + 1]) {
                'n' -> { sb.append('\n'); i += 2 }
                'r' -> { sb.append('\r'); i += 2 }
                't' -> { sb.append('\t'); i += 2 }
                'b' -> { sb.append('\b'); i += 2 }
                'f' -> { sb.append('\u000C'); i += 2 }
                '"' -> { sb.append('"'); i += 2 }
                '\\' -> { sb.append('\\'); i += 2 }
                '/' -> { sb.append('/'); i += 2 }
                'u' -> {
                    val hex = if (i + 5 < body.length) body.substring(i + 2, i + 6) else ""
                    val code = hex.toIntOrNull(16)
                    if (code != null) { sb.append(code.toChar()); i += 6 } else { sb.append(n); i += 2 }
                }
                else -> { sb.append(n); i += 2 }
            }
        }
        return sb.toString()
    }
}
