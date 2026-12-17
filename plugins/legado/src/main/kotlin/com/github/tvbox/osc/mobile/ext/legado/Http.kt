package com.github.tvbox.osc.mobile.ext.legado

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit

/** 书源网络层：URL 规则解析、header、POST body、编码识别、Cookie。 */
object Http {

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/122.0.0.0 Safari/537.36"

    private val cookies = HashMap<String, MutableMap<String, String>>()

    private fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host ?: "" }.getOrDefault("")

    private fun cookieHeader(url: String): String? = synchronized(cookies) {
        cookies[hostOf(url)]?.entries?.joinToString("; ") { "${it.key}=${it.value}" }?.takeIf { it.isNotBlank() }
    }

    private fun saveCookies(url: String, setCookie: List<String>) {
        if (setCookie.isEmpty()) return
        val host = hostOf(url)
        synchronized(cookies) {
            val map = cookies.getOrPut(host) { HashMap() }
            for (raw in setCookie) {
                val first = raw.substringBefore(';')
                val i = first.indexOf('=')
                if (i <= 0) continue
                map[first.substring(0, i).trim()] = first.substring(i + 1).trim()
            }
        }
    }

    fun clearCookies() {
        synchronized(cookies) { cookies.clear() }
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * 执行一条 URL 规则。支持 legado 的
     * `url`、`url,{"method":"POST","body":"a=1&b=2","charset":"gbk","headers":{...}}`。
     */
    fun request(urlRule: String, src: BookSource?, engine: RuleEngine?): String {
        val cleaned = urlRule.trim()
        if (cleaned.isEmpty()) return ""
        val split = splitUrlAndConfig(cleaned)
        var url = split.first.trim()
        val config = split.second

        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            val base = engine?.baseUrl?.takeIf { it.isNotBlank() }
                ?: src?.baseUrl?.takeIf { it.isNotBlank() }
                ?: ""
            url = when {
                url.startsWith("//") -> "https:" + url
                base.isNotEmpty() -> resolveUrl(base, url)
                else -> url
            }
        }
        if (url.isBlank()) return ""

        val headers = parseHeaders(src?.header)
        config?.get("headers")?.let { h ->
            runCatching {
                val o = JsonParser.parseString(h.toString()).asJsonObject
                for ((k, v) in o.entrySet()) headers[k] = v.asString
            }
        }
        val builder = Request.Builder().url(url)
        val method = config?.get("method")?.asString?.uppercase() ?: "GET"
        val bodyRule = config?.get("body")?.let { if (it.isJsonPrimitive) it.asString else it.toString() }
        val charsetName = config?.get("charset")?.asString

        val defaultHeaders = linkedMapOf(
            "User-Agent" to DEFAULT_UA,
            "Accept" to "text/html,application/xhtml+xml,application/json,*/*;q=0.8",
            "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
        )
        for ((k, v) in defaultHeaders) if (!headers.containsKey(k)) headers[k] = v
        if (!headers.keys.any { it.equals("Cookie", true) }) {
            cookieHeader(url)?.let { headers["Cookie"] = it }
        }

        val mediaType = bodyRule?.let { MediaType.parse("application/x-www-form-urlencoded; charset=utf-8") }
        val requestBody: RequestBody? = if (method == "POST" || method == "PUT") {
            RequestBody.create(mediaType, bodyRule ?: "")
        } else null

        for ((k, v) in headers) {
            if (k.isBlank()) continue
            runCatching { builder.header(k.trim(), v) }
        }
        if (requestBody != null) builder.method(method, requestBody) else builder.method(method, null)

        val response = client.newCall(builder.build()).execute()
        response.use { resp ->
            saveCookies(url, resp.headers("Set-Cookie"))
            val bytes = resp.body()?.bytes() ?: return ""
            return decode(bytes, resp.header("Content-Type"), charsetName)
        }
    }

    fun resolveUrl(base: String, relative: String): String {
        val rel = relative.trim()
        if (rel.isEmpty()) return base
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        if (rel.startsWith("//")) return (if (base.startsWith("https")) "https:" else "http:") + rel
        val b = base.trimEnd('/')
        return when {
            rel.startsWith("/") -> {
                val host = Regex("^(https?://[^/]+)").find(b)?.groupValues?.get(1) ?: b
                host + rel
            }
            else -> {
                val dir = if (b.endsWith("/")) b else b.substringBeforeLast('/', b)
                dir.trimEnd('/') + "/" + rel
            }
        }
    }

    private fun splitUrlAndConfig(rule: String): Pair<String, JsonObject?> {
        val idx = rule.indexOf(",{")
        if (idx < 0) return rule to null
        val head = rule.substring(0, idx)
        val tail = rule.substring(idx + 1)
        val cfg = runCatching { JsonParser.parseString(tail).asJsonObject }.getOrNull()
        return if (cfg != null) head to cfg else rule to null
    }

    fun parseHeaders(raw: String?): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        val text = raw?.trim() ?: return map
        if (text.isEmpty()) return map
        if (text.startsWith("{")) {
            runCatching {
                val o = JsonParser.parseString(text).asJsonObject
                for ((k, v) in o.entrySet()) map[k] = if (v.isJsonPrimitive) v.asString else v.toString()
            }
            return map
        }
        for (line in text.split("\n")) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            map[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        return map
    }

    private fun decode(bytes: ByteArray, contentType: String?, declared: String?): String {
        val fromHeader = Regex("charset=([\\w\\-]+)", RegexOption.IGNORE_CASE)
            .find(contentType ?: "")?.groupValues?.get(1)
        val name = declared ?: fromHeader
        if (!name.isNullOrBlank()) {
            runCatching { return String(bytes, Charset.forName(name.trim())) }
        }
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            runCatching { String(bytes, Charset.forName("GBK")) }.getOrDefault(String(bytes, Charsets.UTF_8))
        }
    }
}
