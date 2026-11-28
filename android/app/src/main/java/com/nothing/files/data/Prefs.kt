package com.nothing.files.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

enum class ThemeMode { DARK, LIGHT, SYSTEM }
enum class SortBy { NAME, DATE, SIZE, TYPE }
enum class Density { COMPACT, STANDARD, COMFORTABLE }

data class Settings(
    val theme: ThemeMode = ThemeMode.DARK,
    val redAccent: Boolean = true,
    val density: Density = Density.STANDARD,
    val gridDefault: Boolean = false,
    val reduceMotion: Boolean = false,
    val showHidden: Boolean = false,
    val showExtensions: Boolean = true,
    val sortBy: SortBy = SortBy.NAME,
    val sortAsc: Boolean = true,
    val foldersFirst: Boolean = true,
    val homeFolder: String = "",
    val confirmDelete: Boolean = true,
    val useTrash: Boolean = true,
    val thumbnails: Boolean = true,
    val extractCreateFolder: Boolean = true,
    val extractDest: String = "",
    val conflictPolicy: String = "rename",
    val compressionLevel: Int = 5,
    val verifyAfterCreate: Boolean = false,
    val defaultVolumeMb: Int = 0,
    val maxParallelTasks: Int = 2,
    val autoUpdateCheck: Boolean = true,
)

/** Préférences, favoris, récents, historique. Aucun mot de passe n'est stocké ici ni ailleurs. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("nf_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _favorites = MutableStateFlow(readList("favorites"))
    val favorites: StateFlow<List<String>> = _favorites.asStateFlow()

    private val _recents = MutableStateFlow(readList("recents"))
    val recents: StateFlow<List<String>> = _recents.asStateFlow()

    private val _history = MutableStateFlow(readList("history"))
    val history: StateFlow<List<String>> = _history.asStateFlow()

    private val _searches = MutableStateFlow(readList("searches"))
    val searches: StateFlow<List<String>> = _searches.asStateFlow()

    private fun load() = Settings(
        theme = runCatching { ThemeMode.valueOf(sp.getString("theme", "DARK")!!) }.getOrDefault(ThemeMode.DARK),
        redAccent = sp.getBoolean("redAccent", true),
        density = runCatching { Density.valueOf(sp.getString("density", "STANDARD")!!) }.getOrDefault(Density.STANDARD),
        gridDefault = sp.getBoolean("gridDefault", false),
        reduceMotion = sp.getBoolean("reduceMotion", false),
        showHidden = sp.getBoolean("showHidden", false),
        showExtensions = sp.getBoolean("showExtensions", true),
        sortBy = runCatching { SortBy.valueOf(sp.getString("sortBy", "NAME")!!) }.getOrDefault(SortBy.NAME),
        sortAsc = sp.getBoolean("sortAsc", true),
        foldersFirst = sp.getBoolean("foldersFirst", true),
        homeFolder = sp.getString("homeFolder", "") ?: "",
        confirmDelete = sp.getBoolean("confirmDelete", true),
        useTrash = sp.getBoolean("useTrash", true),
        thumbnails = sp.getBoolean("thumbnails", true),
        extractCreateFolder = sp.getBoolean("extractCreateFolder", true),
        extractDest = sp.getString("extractDest", "") ?: "",
        conflictPolicy = sp.getString("conflictPolicy", "rename") ?: "rename",
        compressionLevel = sp.getInt("compressionLevel", 5),
        verifyAfterCreate = sp.getBoolean("verifyAfterCreate", false),
        defaultVolumeMb = sp.getInt("defaultVolumeMb", 0),
        maxParallelTasks = sp.getInt("maxParallelTasks", 2),
        autoUpdateCheck = sp.getBoolean("autoUpdateCheck", true),
    )

    fun update(block: (Settings) -> Settings) {
        val s = block(_settings.value)
        _settings.value = s
        sp.edit()
            .putString("theme", s.theme.name)
            .putBoolean("redAccent", s.redAccent)
            .putString("density", s.density.name)
            .putBoolean("gridDefault", s.gridDefault)
            .putBoolean("reduceMotion", s.reduceMotion)
            .putBoolean("showHidden", s.showHidden)
            .putBoolean("showExtensions", s.showExtensions)
            .putString("sortBy", s.sortBy.name)
            .putBoolean("sortAsc", s.sortAsc)
            .putBoolean("foldersFirst", s.foldersFirst)
            .putString("homeFolder", s.homeFolder)
            .putBoolean("confirmDelete", s.confirmDelete)
            .putBoolean("useTrash", s.useTrash)
            .putBoolean("thumbnails", s.thumbnails)
            .putBoolean("extractCreateFolder", s.extractCreateFolder)
            .putString("extractDest", s.extractDest)
            .putString("conflictPolicy", s.conflictPolicy)
            .putInt("compressionLevel", s.compressionLevel)
            .putBoolean("verifyAfterCreate", s.verifyAfterCreate)
            .putInt("defaultVolumeMb", s.defaultVolumeMb)
            .putInt("maxParallelTasks", s.maxParallelTasks)
            .putBoolean("autoUpdateCheck", s.autoUpdateCheck)
            .apply()
    }

    private fun readList(key: String): List<String> = runCatching {
        val a = JSONArray(sp.getString(key, "[]"))
        List(a.length()) { a.getString(it) }
    }.getOrDefault(emptyList())

    private fun writeList(key: String, flow: MutableStateFlow<List<String>>, list: List<String>) {
        flow.value = list
        sp.edit().putString(key, JSONArray(list).toString()).apply()
    }

    fun isFavorite(path: String) = path in _favorites.value
    fun toggleFavorite(path: String) {
        val l = _favorites.value
        writeList("favorites", _favorites, if (path in l) l - path else l + path)
    }

    fun addRecent(path: String) = writeList("recents", _recents, (listOf(path) + (_recents.value - path)).take(40))

    fun addHistory(line: String) = writeList("history", _history, (listOf(line) + _history.value).take(100))

    fun addSearch(q: String) {
        if (q.isBlank()) return
        writeList("searches", _searches, (listOf(q) + (_searches.value - q)).take(15))
    }

    fun clearHistory() {
        writeList("history", _history, emptyList())
        writeList("recents", _recents, emptyList())
        writeList("searches", _searches, emptyList())
    }
}
