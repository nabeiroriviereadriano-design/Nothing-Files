package com.nothing.files.ui.screens

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nothing.files.NothingFilesApp
import com.nothing.files.data.FileItem
import com.nothing.files.engine.Engine
import com.nothing.files.ui.AppState
import com.nothing.files.ui.Clip
import com.nothing.files.ui.Screen
import com.nothing.files.ui.components.ConfirmDialog
import com.nothing.files.ui.dialogs.CompressDialog
import com.nothing.files.ui.dialogs.ConflictDialog
import com.nothing.files.ui.dialogs.NameDialog
import com.nothing.files.ui.dialogs.PropertiesSheet
import com.nothing.files.ui.dialogs.TextPreviewDialog
import com.nothing.files.ui.dialogs.extFor
import com.nothing.files.util.Kind
import com.nothing.files.util.isArchiveName
import com.nothing.files.util.openExternally
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Actions communes sur les fichiers (explorateur, catégories, recherche, favoris). */
class FileActions(
    private val ctx: Context,
    private val app: NothingFilesApp,
    private val state: AppState,
    private val scope: CoroutineScope,
    val onChanged: () -> Unit,
) {
    var confirmDelete by mutableStateOf<List<String>?>(null)
    var rename by mutableStateOf<FileItem?>(null)
    var compress by mutableStateOf<List<String>?>(null)
    var props by mutableStateOf<FileItem?>(null)
    var preview by mutableStateOf<Triple<String, ByteArray, Boolean>?>(null)
    var conflicts by mutableStateOf<Pair<List<Pair<File, File>>, (String) -> Unit>?>(null)
    var newItem by mutableStateOf<Pair<String, Boolean>?>(null) // (dossier parent, estDossier)

    fun open(item: FileItem) {
        if (item.isDir) { state.openFolder(item.path); return }
        app.prefs.addRecent(item.path)
        when {
            isArchiveName(item.name) || runCatching { Engine.detect(item.path) != null }.getOrDefault(false) && item.kind == Kind.OTHER ->
                state.push(Screen.Archive(item.path))
            item.kind == Kind.TEXT -> scope.launch {
                val f = File(item.path)
                val bytes = withContext(Dispatchers.IO) { f.inputStream().use { s -> s.readNBytesCompat(65536) } }
                preview = Triple(item.path, bytes, f.length() > 65536)
            }
            else -> if (!openExternally(ctx, item.path)) state.toast("Aucune application ne peut ouvrir ce fichier.")
        }
    }

    fun requestDelete(paths: List<String>) {
        if (app.prefs.settings.value.confirmDelete) confirmDelete = paths else doDelete(paths)
    }

    private fun doDelete(paths: List<String>) {
        val s = app.prefs.settings.value
        val trashable = s.useTrash && paths.all { app.trash.supports(it) }
        if (trashable) app.tasks.trash(paths, app.trash) else app.tasks.delete(paths)
        state.toast(if (trashable) "Déplacé vers la corbeille" else "Suppression lancée")
    }

    fun copy(paths: List<String>, cut: Boolean) {
        state.clip = Clip(paths, cut)
        state.toast(if (cut) "${paths.size} élément(s) coupé(s) — choisissez une destination" else "${paths.size} élément(s) copié(s) — choisissez une destination")
    }

    /** Colle le presse-papiers dans [dest] après vérification des conflits et de l'espace. */
    fun paste(dest: String) {
        val clip = state.clip ?: return
        scope.launch {
            val (conf, need) = withContext(Dispatchers.IO) {
                val c = clip.paths.map { File(it) }.mapNotNull { s -> File(dest, s.name).takeIf { it.exists() && it.absolutePath != s.absolutePath }?.let { s to it } }
                val bytes = if (clip.cut) 0L else clip.paths.sumOf { p -> File(p).let { f -> if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length() } }
                c to bytes
            }
            if (clip.paths.any { dest == it || dest.startsWith("$it/") }) {
                state.toast("Impossible de coller un dossier dans lui-même."); return@launch
            }
            val free = app.repo.freeSpace(dest)
            if (need > 0 && free in 1 until need) {
                state.toast("Espace insuffisant : ${com.nothing.files.util.formatSize(need)} nécessaires, ${com.nothing.files.util.formatSize(free)} libres."); return@launch
            }
            val go: (String) -> Unit = { policy ->
                if (clip.cut) app.tasks.move(clip.paths, dest, policy) else app.tasks.copy(clip.paths, dest, policy)
                state.clip = null
            }
            if (conf.isEmpty()) go(app.prefs.settings.value.conflictPolicy) else conflicts = conf to go
        }
    }

    fun shareFiles(paths: List<String>) {
        if (paths.any { File(it).isDirectory }) state.toast("Les dossiers ne peuvent pas être partagés : compressez-les d'abord.")
        com.nothing.files.util.share(ctx, paths)
    }

    fun copyPath(path: String) {
        com.nothing.files.util.copyToClipboard(ctx, "chemin", path)
        state.toast("Chemin copié")
    }

    fun toggleFavorite(path: String) {
        app.prefs.toggleFavorite(path)
        state.toast(if (app.prefs.isFavorite(path)) "Ajouté aux favoris" else "Retiré des favoris")
    }
}

private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
    val buf = ByteArray(n)
    var off = 0
    while (off < n) {
        val r = read(buf, off, n - off)
        if (r < 0) break
        off += r
    }
    return buf.copyOf(off)
}

@Composable
fun rememberFileActions(state: AppState, onChanged: () -> Unit): FileActions {
    val ctx = LocalContext.current
    val a = app()
    val scope = rememberCoroutineScope()
    return remember { FileActions(ctx, a, state, scope, onChanged) }
}

/** Affiche les dialogues associés aux actions. */
@Composable
fun FileActionsHost(fa: FileActions, state: AppState) {
    val a = app()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    fa.confirmDelete?.let { paths ->
        val s = a.prefs.settings.value
        val toTrash = s.useTrash && paths.all { a.trash.supports(it) }
        ConfirmDialog(
            title = if (paths.size == 1) "Supprimer « ${paths[0].substringAfterLast('/')} » ?" else "Supprimer ${paths.size} éléments ?",
            text = if (toTrash) "Les éléments seront placés dans la corbeille et pourront être restaurés." else "Cette suppression est définitive et ne peut pas être annulée.",
            confirm = if (toTrash) "Mettre à la corbeille" else "Supprimer définitivement",
            destructive = true,
            onDismiss = { fa.confirmDelete = null },
            onConfirm = {
                if (toTrash) a.tasks.trash(paths, a.trash) else a.tasks.delete(paths)
            },
        )
    }

    fa.rename?.let { item ->
        val parent = File(item.path).parentFile
        NameDialog("Renommer", item.name, "Renommer", existing = { File(parent, it).exists() }, onDismiss = { fa.rename = null }) { newName ->
            fa.rename = null
            scope.launch {
                val ok = withContext(Dispatchers.IO) { File(item.path).renameTo(File(parent, newName)) }
                if (ok) {
                    if (a.prefs.isFavorite(item.path)) { a.prefs.toggleFavorite(item.path); a.prefs.toggleFavorite(File(parent, newName).absolutePath) }
                    fa.onChanged()
                } else state.toast("Impossible de renommer : accès refusé ou nom invalide pour ce stockage.")
            }
        }
    }

    fa.newItem?.let { (dir, isDir) ->
        NameDialog(if (isDir) "Nouveau dossier" else "Nouveau fichier", if (isDir) "Nouveau dossier" else "nouveau.txt", "Créer",
            existing = { File(dir, it).exists() }, onDismiss = { fa.newItem = null }) { name ->
            fa.newItem = null
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { if (isDir) File(dir, name).mkdir() else File(dir, name).createNewFile() }.getOrDefault(false) }
                if (ok) fa.onChanged() else state.toast("Création impossible à cet emplacement.")
            }
        }
    }

    fa.compress?.let { paths ->
        val caps = remember { runCatching { Engine.capabilities() }.getOrNull() }
        val base = if (paths.size == 1) File(paths[0]).name.substringBeforeLast('.').ifEmpty { File(paths[0]).name } else File(paths[0]).parentFile?.name ?: "archive"
        CompressDialog(
            baseName = base,
            singleFile = paths.size == 1 && File(paths[0]).isFile,
            available = caps?.create ?: emptyList(),
            passwordFormats = caps?.passwordCreate ?: emptyList(),
            onDismiss = { fa.compress = null },
        ) { req ->
            fa.compress = null
            val dir = File(paths[0]).parent ?: a.repo.rootPath
            val out = File(dir, "${req.name}.${extFor(req.format)}").absolutePath
            a.tasks.compress(paths, out, req.format, req.level, req.password, if (req.volumeMb > 0) req.volumeMb * 1024L * 1024L else null, req.verify)
            state.toast("Compression lancée")
        }
    }

    fa.props?.let { PropertiesSheet(it) { fa.props = null } }

    fa.preview?.let { (path, bytes, trunc) ->
        TextPreviewDialog(path.substringAfterLast('/'), bytes, trunc, onOpenWith = { fa.preview = null; openExternally(ctx, path) }) { fa.preview = null }
    }

    fa.conflicts?.let { (list, go) ->
        ConflictDialog(list, onDismiss = { fa.conflicts = null }) { policy -> fa.conflicts = null; go(policy) }
    }
}
