package com.github.tvbox.osc.mobile.ext.legado

/** legado / 阅读 3.0 书源数据结构，字段名与书源 JSON 一致，直接由 Gson 反序列化。 */
class RuleSearch {
    var bookList: String? = null
    var name: String? = null
    var author: String? = null
    var intro: String? = null
    var kind: String? = null
    var lastChapter: String? = null
    var updateTime: String? = null
    var bookUrl: String? = null
    var coverUrl: String? = null
    var wordCount: String? = null
    var checkKeyWord: String? = null
}

class RuleBookInfo {
    var init: String? = null
    var name: String? = null
    var author: String? = null
    var intro: String? = null
    var kind: String? = null
    var lastChapter: String? = null
    var updateTime: String? = null
    var wordCount: String? = null
    var coverUrl: String? = null
    var tocUrl: String? = null
    var canReName: String? = null
}

class RuleToc {
    var chapterList: String? = null
    var chapterName: String? = null
    var chapterUrl: String? = null
    var isVolume: String? = null
    var isVip: String? = null
    var updateTime: String? = null
    var nextTocUrl: String? = null
}

class RuleContent {
    var content: String? = null
    var nextContentUrl: String? = null
    var webJs: String? = null
    var sourceRegex: String? = null
    var replaceRegex: String? = null
    var imageStyle: String? = null
}

class BookSource {
    var bookSourceUrl: String? = null
    var bookSourceName: String? = null
    var bookSourceGroup: String? = null
    var bookSourceComment: String? = null
    var bookSourceType: Int = 0
    var customOrder: Int = 0
    var enabled: Boolean = true
    var enabledExplore: Boolean = true
    var enabledCookieJar: Boolean = false
    var header: String? = null
    var loginUrl: String? = null
    var searchUrl: String? = null
    var exploreUrl: String? = null
    var bookUrlPattern: String? = null
    var ruleSearch: RuleSearch? = null
    var ruleExplore: RuleSearch? = null
    var ruleBookInfo: RuleBookInfo? = null
    var ruleToc: RuleToc? = null
    var ruleContent: RuleContent? = null

    val name: String get() = bookSourceName?.takeIf { it.isNotBlank() } ?: (bookSourceUrl ?: "未命名")
    val baseUrl: String get() = bookSourceUrl?.trim()?.trimEnd('/') ?: ""
    val isText: Boolean get() = bookSourceType == 0
}

/** 搜索结果 / 书架条目 */
class Book {
    var name: String = ""
    var author: String = ""
    var bookUrl: String = ""
    var tocUrl: String = ""
    var coverUrl: String = ""
    var intro: String = ""
    var kind: String = ""
    var lastChapter: String = ""
    var wordCount: String = ""
    var sourceUrl: String = ""
    var sourceName: String = ""
    var origin: String = "search"
    var originName: String = ""
    var variable: String? = null
    var latestChapter: String = ""

    val key: String get() = sourceUrl + "|" + bookUrl
}

class Chapter {
    var index: Int = 0
    var title: String = ""
    var url: String = ""
    var isVip: Boolean = false
    var isVolume: Boolean = false
}

class Progress(
    var chapterIndex: Int = 0,
    var scroll: Int = 0,
    var updatedAt: Long = 0L,
)
