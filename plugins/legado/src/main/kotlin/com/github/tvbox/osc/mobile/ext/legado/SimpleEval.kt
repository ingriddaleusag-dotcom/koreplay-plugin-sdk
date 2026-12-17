package com.github.tvbox.osc.mobile.ext.legado

/**
 * 极简表达式求值：处理书源里大量出现的 `{{(page-1)*20}}`、`{{page*20}}`、`{{key}}` 这类写法。
 * 只做四则运算和括号，遇到函数调用等复杂表达式返回 null，交给 JS 引擎。
 */
object SimpleEval {

    fun eval(expr: String, vars: Map<String, String>): String? {
        val text = expr.trim()
        if (text.isEmpty()) return null
        if (text.any { it == '\'' || it == '"' || it == '[' || it == '{' }) return null
        val parser = Parser(text, vars) ?: return null
        return runCatching {
            val v = parser.parseExpression()
            parser.skipSpace()
            if (!parser.atEnd()) return null
            if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()
        }.getOrNull()
    }

    private class Parser(private val s: String, private val vars: Map<String, String>) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= s.length

        fun skipSpace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun parseExpression(): Double {
            var v = parseTerm()
            while (true) {
                skipSpace()
                if (atEnd()) return v
                when (s[pos]) {
                    '+' -> { pos++; v += parseTerm() }
                    '-' -> { pos++; v -= parseTerm() }
                    else -> return v
                }
            }
        }

        private fun parseTerm(): Double {
            var v = parseFactor()
            while (true) {
                skipSpace()
                if (atEnd()) return v
                when (s[pos]) {
                    '*' -> { pos++; v *= parseFactor() }
                    '/' -> {
                        pos++
                        val d = parseFactor()
                        v = if (d == 0.0) 0.0 else v / d
                    }
                    '%' -> {
                        pos++
                        val d = parseFactor()
                        v = if (d == 0.0) 0.0 else v % d
                    }
                    else -> return v
                }
            }
        }

        private fun parseFactor(): Double {
            skipSpace()
            if (atEnd()) return 0.0
            val c = s[pos]
            if (c == '(') {
                pos++
                val v = parseExpression()
                skipSpace()
                if (!atEnd() && s[pos] == ')') pos++
                return v
            }
            if (c == '-') { pos++; return -parseFactor() }
            if (c == '+') { pos++; return parseFactor() }
            if (c.isDigit()) {
                val start = pos
                while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                return s.substring(start, pos).toDoubleOrNull() ?: 0.0
            }
            if (c.isLetter() || c == '_') {
                val start = pos
                while (pos < s.length && (s[pos].isLetterOrDigit() || s[pos] == '_')) pos++
                val name = s.substring(start, pos)
                skipSpace()
                if (!atEnd() && s[pos] == '(') throw IllegalStateException("function call")
                return vars[name]?.toDoubleOrNull() ?: 0.0
            }
            throw IllegalStateException("unexpected char")
        }
    }
}
