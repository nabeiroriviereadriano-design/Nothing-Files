package com.nothing.files.data

import org.json.JSONObject
import java.io.File

data class TrashItem(val id: String, val name: String, val originalPath: String, val deletedAt: Long, val size: Long, val isDir: Boolean)

/**
 * Corbeille interne : les éléments sont déplacés (rename instantané, même volume)
 * dans `.NothingFilesTrash` à la racine du volume concerné, avec un index JSON.
 */
class Trash(private val root: String) {
    private val dir = File(root, ".NothingFilesTrash").apply { mkdirs(); File(this, ".nomedia").createNewFile() }
    private val index = File(dir, "index.json")

    private fun load(): JSONObject = runCatching { JSONObject(index.readText()) }.getOrDefault(JSONObject())
    private fun save(o: JSONObject) {
        val tmp = File(dir, "index.json.tmp"); tmp.writeText(o.toString()); tmp.renameTo(index)
    }

    fun supports(path: String) = path.startsWith(root) && !path.startsWith(dir.absolutePath)

    /** Renvoie la liste des chemins qui n'ont pas pu être mis à la corbeille. */
    @Synchronized
    fun moveToTrash(paths: List<String>): List<String> {
        val o = load()
        val failed = ArrayList<String>()
        for (p in paths) {
            val f = File(p)
            val id = "${System.currentTimeMillis()}_${(0..99999).random()}"
            val target = File(dir, id)
            val size = if (f.isDirectory) 0L else f.length()
            if (f.renameTo(target)) {
                o.put(id, JSONObject().put("name", f.name).put("orig", p).put("at", System.currentTimeMillis())
                    .put("size", size).put("dir", target.isDirectory))
            } else failed += p
        }
        save(o)
        return failed
    }

    fun items(): List<TrashItem> {
        val o = load()
        return o.keys().asSequence().mapNotNull { id ->
            val e = o.optJSONObject(id) ?: return@mapNotNull null
            if (!File(dir, id).exists()) return@mapNotNull null
            TrashItem(id, e.optString("name"), e.optString("orig"), e.optLong("at"), e.optLong("size"), e.optBoolean("dir"))
        }.sortedByDescending { it.deletedAt }.toList()
    }

    @Synchronized
    fun restore(id: String): String? {
        val o = load()
        val e = o.optJSONObject(id) ?: return null
        var dest = File(e.optString("orig"))
        dest.parentFile?.mkdirs()
        var i = 1
        while (dest.exists()) {
            val base = File(e.optString("orig"))
            dest = File(base.parentFile, "${base.nameWithoutExtension} (${i++})${if (base.extension.isNotEmpty()) "." + base.extension else ""}")
        }
        if (!File(dir, id).renameTo(dest)) return null
        o.remove(id); save(o)
        return dest.absolutePath
    }

    fun pathOf(id: String) = File(dir, id).absolutePath

    @Synchronized
    fun forget(ids: List<String>) {
        val o = load(); ids.forEach { o.remove(it) }; save(o)
    }
}
