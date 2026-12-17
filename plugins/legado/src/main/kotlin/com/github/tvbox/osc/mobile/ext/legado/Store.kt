package com.github.tvbox.osc.mobile.ext.legado

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File

/**
 * 本地持久化：书源存文件（几百个源序列化后体积不小，不适合塞 SharedPreferences），
 * 书架和阅读进度走 SharedPreferences。全部在插件自己的目录里，不碰宿主数据。
 */
object Store {

    private const val SP_NAME = "legado_plugin_store"
    private const val K_SHELF = "shelf"
    private const val K_PROGRESS = "progress"

    val gson: Gson = Gson()

    @Volatile
    private var sp: SharedPreferences? = null

    @Volatile
    private var baseDir: File? = null

    @Volatile
    private var sourceCache: MutableList<BookSource>? = null

    fun init(context: Context) {
        if (sp == null) {
            synchronized(this) {
                if (sp == null) {
                    sp = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                    baseDir = File(context.filesDir, "legado_plugin").apply { mkdirs() }
                }
            }
        }
    }

    private fun prefs(): SharedPreferences? = sp

    private fun sourcesFile(): File? = baseDir?.let { File(it, "sources.json") }

    fun loadSources(): MutableList<BookSource> {
        sourceCache?.let { return it }
        synchronized(this) {
            sourceCache?.let { return it }
            val file = sourcesFile()
            val list = if (file != null && file.isFile) {
                runCatching {
                    val type = object : TypeToken<MutableList<BookSource>>() {}.type
                    gson.fromJson<MutableList<BookSource>>(file.readText(), type) ?: mutableListOf()
                }.getOrDefault(mutableListOf())
            } else {
                mutableListOf()
            }
            sourceCache = list
            return list
        }
    }

    fun saveSources(list: List<BookSource>) {
        synchronized(this) {
            sourceCache = list.toMutableList()
            val file = sourcesFile() ?: return
            runCatching { file.writeText(gson.toJson(list)) }
        }
    }

    fun loadShelf(): MutableList<Book> {
        val raw = prefs()?.getString(K_SHELF, null) ?: return mutableListOf()
        return runCatching {
            val type = object : TypeToken<MutableList<Book>>() {}.type
            gson.fromJson<MutableList<Book>>(raw, type) ?: mutableListOf()
        }.getOrDefault(mutableListOf())
    }

    fun saveShelf(list: List<Book>) {
        runCatching { prefs()?.edit()?.putString(K_SHELF, gson.toJson(list))?.apply() }
    }

    fun loadProgress(): MutableMap<String, Progress> {
        val raw = prefs()?.getString(K_PROGRESS, null) ?: return mutableMapOf()
        return runCatching {
            val type = object : TypeToken<MutableMap<String, Progress>>() {}.type
            gson.fromJson<MutableMap<String, Progress>>(raw, type) ?: mutableMapOf()
        }.getOrDefault(mutableMapOf())
    }

    fun saveProgress(map: Map<String, Progress>) {
        runCatching { prefs()?.edit()?.putString(K_PROGRESS, gson.toJson(map))?.apply() }
    }

    fun saveProgressOne(bookKey: String, progress: Progress) {
        val all = loadProgress()
        all[bookKey] = progress
        saveProgress(all)
    }

    fun getProgress(bookKey: String): Progress? = loadProgress()[bookKey]

    fun fontSize(): Int = prefs()?.getInt("font_size", 18) ?: 18
    fun setFontSize(v: Int) { prefs()?.edit()?.putInt("font_size", v.coerceIn(12, 34))?.apply() }
    fun darkTheme(): Boolean = prefs()?.getBoolean("dark", true) ?: true
    fun setDarkTheme(v: Boolean) { prefs()?.edit()?.putBoolean("dark", v)?.apply() }
    fun searchSourcesLimit(): Int = prefs()?.getInt("search_limit", 24) ?: 24
    fun setSearchSourcesLimit(v: Int) { prefs()?.edit()?.putInt("search_limit", v.coerceIn(4, 80))?.apply() }

    fun clearAll() {
        synchronized(this) {
            sourceCache = mutableListOf()
            sourcesFile()?.delete()
            prefs()?.edit()?.clear()?.apply()
        }
    }
}
