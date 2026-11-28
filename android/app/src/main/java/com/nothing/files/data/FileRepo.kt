package com.nothing.files.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import com.nothing.files.util.Kind
import com.nothing.files.util.extensionOf
import com.nothing.files.util.kindOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File

data class FileItem(
    val path: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val childCount: Int = -1,
    val hidden: Boolean = name.startsWith("."),
) {
    val kind: Kind by lazy { kindOf(name, isDir) }
    val file get() = File(path)
}

data class StorageVolume(val label: String, val path: String, val total: Long, val free: Long, val removable: Boolean) {
    val used get() = total - free
    val fraction get() = if (total > 0) used.toFloat() / total else 0f
}

enum class Category(val label: String) {
    DOWNLOADS("Téléchargements"), IMAGES("Images"), VIDEOS("Vidéos"),
    AUDIO("Audio"), DOCUMENTS("Documents"), ARCHIVES("Archives"), APKS("Applications")
}

class FileRepo(private val context: Context) {

    val rootPath: String = Environment.getExternalStorageDirectory().absolutePath

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun toItem(f: File, countChildren: Boolean = false): FileItem {
        val dir = f.isDirectory
        return FileItem(
            path = f.absolutePath,
            name = f.name.ifEmpty { f.absolutePath },
            isDir = dir,
            size = if (dir) 0 else f.length(),
            modified = f.lastModified(),
            childCount = if (dir && countChildren) (f.list()?.size ?: -1) else -1,
        )
    }

    suspend fun list(dir: String, s: Settings): List<FileItem> = withContext(Dispatchers.IO) {
        val f = File(dir)
        val children = f.listFiles() ?: throw SecurityException("Accès refusé : $dir")
        val items = children.asSequence()
            .filter { s.showHidden || !it.name.startsWith(".") }
            .filter { !it.name.endsWith(".nfpart") }
            .map { toItem(it, countChildren = true) }
            .toList()
        sort(items, s)
    }

    fun sort(items: List<FileItem>, s: Settings): List<FileItem> {
        val cmp: Comparator<FileItem> = when (s.sortBy) {
            SortBy.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            SortBy.DATE -> compareBy { it.modified }
            SortBy.SIZE -> compareBy { it.size }
            SortBy.TYPE -> compareBy<FileItem> { extensionOf(it.name) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        }
        val dirCmp = if (s.sortAsc) cmp else cmp.reversed()
        return if (s.foldersFirst) items.sortedWith(compareBy<FileItem> { !it.isDir }.then(dirCmp))
        else items.sortedWith(dirCmp)
    }

    /** Recherche récursive progressive : les résultats arrivent par lots. */
    fun search(root: String, query: String, showHidden: Boolean): Flow<List<FileItem>> = flow {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@flow
        val batch = ArrayList<FileItem>()
        var last = System.currentTimeMillis()
        val stack = ArrayDeque<File>().apply { add(File(root)) }
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val kids = dir.listFiles() ?: continue
            for (k in kids) {
                if (!showHidden && k.name.startsWith(".")) continue
                if (k.name.lowercase().contains(q)) batch += toItem(k)
                if (k.isDirectory && !java.nio.file.Files.isSymbolicLink(k.toPath())) stack.add(k)
            }
            val now = System.currentTimeMillis()
            if (batch.isNotEmpty() && (now - last > 250 || batch.size >= 200)) {
                emit(batch.toList()); batch.clear(); last = now
            }
        }
        if (batch.isNotEmpty()) emit(batch.toList())
    }.flowOn(Dispatchers.IO)

    suspend fun category(cat: Category): List<FileItem> = withContext(Dispatchers.IO) {
        when (cat) {
            Category.DOWNLOADS -> {
                val d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                (d.listFiles() ?: emptyArray()).map { toItem(it) }.sortedByDescending { it.modified }
            }
            else -> mediaQuery(cat)
        }
    }

    private fun mediaQuery(cat: Category): List<FileItem> {
        val uri = MediaStore.Files.getContentUri("external")
        val (selection, args) = selectionFor(cat)
        val proj = arrayOf(
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
        )
        val out = ArrayList<FileItem>()
        context.contentResolver.query(uri, proj, selection, args, "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")?.use { c ->
            val iData = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val iDate = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
            while (c.moveToNext() && out.size < 5000) {
                val p = c.getString(iData) ?: continue
                if (p.contains("/.")) continue
                out += FileItem(p, p.substringAfterLast('/'), false, c.getLong(iSize), c.getLong(iDate) * 1000)
            }
        }
        return out
    }

    /** Nombre d'éléments par catégorie (affiché sur les tuiles de l'accueil). */
    suspend fun counts(): Map<Category, Int> = withContext(Dispatchers.IO) {
        val out = HashMap<Category, Int>()
        for (cat in Category.entries) {
            out[cat] = runCatching {
                if (cat == Category.DOWNLOADS) {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).list()?.size ?: 0
                } else {
                    val (sel, args) = selectionFor(cat)
                    context.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.Files.FileColumns._ID), sel, args, null)?.use { it.count } ?: 0
                }
            }.getOrDefault(0)
        }
        out
    }

    private fun selectionFor(cat: Category): Pair<String, Array<String>> = when (cat) {
        Category.IMAGES -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString())
        Category.VIDEOS -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
        Category.AUDIO -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString())
        Category.DOCUMENTS -> extSelection(listOf("pdf", "doc", "docx", "odt", "xls", "xlsx", "ods", "ppt", "pptx", "txt", "md", "epub", "rtf", "csv"))
        Category.ARCHIVES -> extSelection(listOf("zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz", "001"))
        Category.APKS -> extSelection(listOf("apk", "apks", "xapk"))
        Category.DOWNLOADS -> "1=1" to emptyArray()
    }

    private fun extSelection(exts: List<String>): Pair<String, Array<String>> {
        val sel = exts.joinToString(" OR ") { "LOWER(${MediaStore.Files.FileColumns.DISPLAY_NAME}) LIKE ?" }
        return "($sel)" to exts.map { "%.$it" }.toTypedArray()
    }

    fun volumes(): List<StorageVolume> {
        val out = ArrayList<StorageVolume>()
        val sm = context.getSystemService(StorageManager::class.java)
        val seen = HashSet<String>()
        fun add(label: String, path: String, removable: Boolean) {
            if (!seen.add(path)) return
            runCatching {
                val st = StatFs(path)
                out += StorageVolume(label, path, st.totalBytes, st.availableBytes, removable)
            }
        }
        add("Stockage interne", rootPath, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            sm.storageVolumes.forEach { v ->
                val dir = v.directory ?: return@forEach
                if (!v.isPrimary) add(v.getDescription(context) ?: "Carte SD", dir.absolutePath, v.isRemovable)
            }
        } else {
            context.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
                val root = d.absolutePath.substringBefore("/Android/")
                add("Carte SD", root, true)
            }
        }
        return out
    }

    fun freeSpace(path: String): Long = runCatching {
        var p: File? = File(path)
        while (p != null && !p.exists()) p = p.parentFile
        StatFs((p ?: File(rootPath)).absolutePath).availableBytes
    }.getOrDefault(0L)

    /** Emplacements protégés par Android : expliqués plutôt que contournés. */
    fun isRestricted(path: String): Boolean {
        val rel = path.removePrefix(rootPath)
        return rel.startsWith("/Android/data") || rel.startsWith("/Android/obb")
    }
}

/** Fichiers récents (tous types) via MediaStore, pour l'accueil. */
suspend fun FileRepo.recentFiles(context: Context, limit: Int = 12): List<FileItem> = withContext(Dispatchers.IO) {
    val out = ArrayList<FileItem>()
    val uri = MediaStore.Files.getContentUri("external")
    val proj = arrayOf(MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.SIZE, MediaStore.Files.FileColumns.DATE_MODIFIED)
    val since = System.currentTimeMillis() / 1000 - 60L * 60 * 24 * 30
    runCatching {
        context.contentResolver.query(
            uri, proj,
            "${MediaStore.Files.FileColumns.DATE_MODIFIED}>? AND ${MediaStore.Files.FileColumns.MIME_TYPE} IS NOT NULL",
            arrayOf(since.toString()),
            "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
        )?.use { c ->
            while (c.moveToNext() && out.size < limit) {
                val p = c.getString(0) ?: continue
                if (p.contains("/.") || p.endsWith(".nfpart")) continue
                if (!File(p).isFile) continue
                out += FileItem(p, p.substringAfterLast('/'), false, c.getLong(1), c.getLong(2) * 1000)
            }
        }
    }
    out
}
