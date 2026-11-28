package com.nothing.files.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nothing.files.data.FileItem
import com.nothing.files.engine.ArchiveEntry
import com.nothing.files.engine.ArchiveListing
import com.nothing.files.engine.Engine
import com.nothing.files.engine.EngineException
import com.nothing.files.engine.NativeEngine
import com.nothing.files.engine.userMessage
import com.nothing.files.ui.AppState
import com.nothing.files.ui.components.ConfirmDialog
import com.nothing.files.ui.components.DotMatrixText
import com.nothing.files.ui.components.EmptyState
import com.nothing.files.ui.dialogs.FolderPickerDialog
import com.nothing.files.ui.dialogs.PasswordDialog
import com.nothing.files.ui.dialogs.TextPreviewDialog
import com.nothing.files.ui.dialogs.nfFieldColors
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.Kind
import com.nothing.files.util.formatSize
import com.nothing.files.util.kindOf
import com.nothing.files.util.openExternally
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun formatName(f: String) = when (f) {
    "seven_z" -> "7Z"; "tar_gz" -> "TAR.GZ"; "tar_bz2" -> "TAR.BZ2"; "tar_xz" -> "TAR.XZ"; else -> f.uppercase()
}

/** Navigation dans une archive comme dans un dossier, sans extraction complète. */
@Composable
fun ArchiveScreen(state: AppState, path: String) {
    val a = app()
    val c = Nf.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by a.prefs.settings.collectAsState()
    var listing by remember(path) { mutableStateOf<ArchiveListing?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var password by remember(path) { mutableStateOf<String?>(null) }
    var askPassword by remember(path) { mutableStateOf(false) }
    var wrongPw by remember { mutableStateOf(false) }
    var dir by remember(path) { mutableStateOf("") }
    var selected by remember(path) { mutableStateOf(setOf<String>()) }
    var pickDest by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Triple<String, ByteArray, Boolean>?>(null) }
    var loadingEntry by remember { mutableStateOf(false) }
    var conflictAsk by remember { mutableStateOf<String?>(null) } // destination

    fun load(pw: String?) {
        scope.launch {
            try {
                val l = withContext(Dispatchers.IO) { Engine.list(path, pw) }
                listing = l; error = null
                // Archive chiffrée : demander le mot de passe dès l'ouverture puis le valider.
                if (l.encrypted && pw == null) askPassword = true
            } catch (e: EngineException) {
                if (e.code == "PASSWORD_REQUIRED" || e.code == "WRONG_PASSWORD") { wrongPw = pw != null; askPassword = true }
                else error = e.userMessage()
            } catch (t: Throwable) {
                error = if (!NativeEngine.loaded) "Le moteur natif n'est pas chargé sur cet appareil." else (t.message ?: "Erreur")
            }
        }
    }
    LaunchedEffect(path) { load(password) }

    /** Valide un mot de passe en lisant 1 octet de la première entrée chiffrée. */
    fun tryPassword(pw: String) {
        scope.launch {
            val l = listing
            val ok = withContext(Dispatchers.IO) {
                if (l == null) {
                    runCatching { Engine.list(path, pw) }.isSuccess
                } else {
                    val e = l.entries.firstOrNull { it.encrypted && !it.isDir && it.size > 0 } ?: return@withContext true
                    NativeEngine.readEntry(path, e.path, pw, 1) != null
                }
            }
            if (ok) { password = pw; askPassword = false; wrongPw = false; if (l == null) load(pw) }
            else wrongPw = true
        }
    }

    BackHandler(enabled = selected.isNotEmpty() || dir.isNotEmpty() || query != null) {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            query != null -> query = null
            else -> dir = dir.substringBeforeLast('/', "")
        }
    }

    val l = listing
    // Construit la vue « dossier » courante (dossiers implicites inclus).
    val view: List<ArchiveEntry> = remember(l, dir, query) {
        if (l == null) return@remember emptyList()
        val q = query?.trim()?.lowercase()
        if (!q.isNullOrEmpty()) return@remember l.entries.filter { it.name.lowercase().contains(q) }.sortedBy { it.path }
        val prefix = if (dir.isEmpty()) "" else "$dir/"
        val dirs = LinkedHashMap<String, ArchiveEntry>()
        val files = ArrayList<ArchiveEntry>()
        for (e in l.entries) {
            if (!e.path.startsWith(prefix) || e.path == dir) continue
            val rest = e.path.removePrefix(prefix)
            if (rest.isEmpty()) continue
            val slash = rest.indexOf('/')
            if (slash >= 0) {
                val name = rest.substring(0, slash)
                dirs.getOrPut(name) { ArchiveEntry(prefix + name, true, 0, null, null, false, false) }
            } else if (e.isDir) dirs.getOrPut(rest) { e } else files += e
        }
        // Taille cumulée des dossiers.
        val sized = dirs.values.map { d -> d.copy(size = l.entries.filter { !it.isDir && it.path.startsWith(d.path + "/") }.sumOf { it.size }) }
        sized.sortedBy { it.name.lowercase() } + files.sortedBy { it.name.lowercase() }
    }

    fun startExtract(dest: String, policy: String) {
        a.tasks.extract(path, dest, selected.toList(), password, settings.extractCreateFolder, policy)
        state.toast("Extraction lancée vers ${dest.substringAfterLast('/')}")
        selected = emptySet()
    }

    fun extractTo(dest: String) {
        // Conflit probable seulement si on n'extrait pas dans un nouveau dossier.
        val l2 = listing ?: return
        val tops = (if (selected.isEmpty()) l2.entries.map { it.path } else selected.toList()).map { it.substringBefore('/') }.distinct()
        val conflict = !settings.extractCreateFolder && tops.any { File(dest, it).exists() }
        val need = l2.totalSize
        val free = a.repo.freeSpace(dest)
        if (free in 1 until need && selected.isEmpty()) { state.toast("Espace insuffisant : ${formatSize(need)} nécessaires, ${formatSize(free)} libres."); return }
        if (conflict) conflictAsk = dest else startExtract(dest, settings.conflictPolicy)
    }

    fun openEntry(e: ArchiveEntry) {
        if (e.isDir) { dir = e.path; query = null; return }
        val kind = kindOf(e.name, false)
        loadingEntry = true
        scope.launch {
            val max = if (kind == Kind.TEXT) 65536L else 256L * 1024 * 1024
            val bytes = withContext(Dispatchers.IO) { NativeEngine.readEntry(path, e.path, password, max) }
            loadingEntry = false
            if (bytes == null) { state.toast("Impossible de lire cet élément (mot de passe ou archive endommagée)."); return@launch }
            if (kind == Kind.TEXT) { preview = Triple(e.name, bytes, e.size > 65536); return@launch }
            if (e.size > max) { state.toast("Élément trop volumineux pour l'aperçu : extrayez-le."); return@launch }
            // Aperçu via un fichier temporaire privé, supprimé au prochain démarrage.
            val tmp = withContext(Dispatchers.IO) {
                File(ctx.cacheDir, "preview").apply { deleteRecursively(); mkdirs() }.let { File(it, e.name).apply { writeBytes(bytes) } }
            }
            if (!openExternally(ctx, tmp.absolutePath)) state.toast("Aucune application ne peut ouvrir ce fichier.")
        }
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            if (selected.isNotEmpty()) {
                SelectionTopBar(selected.size, onClose = { selected = emptySet() }, onSelectAll = { selected = view.map { it.path }.toSet() })
            } else NfTopBar(File(path).name, if (dir.isEmpty()) "Racine de l'archive" else "/$dir", onBack = {
                if (dir.isNotEmpty()) dir = dir.substringBeforeLast('/', "") else state.pop()
            }) {
                IconButton(onClick = { query = if (query == null) "" else null }) { Icon(Icons.Outlined.Search, "Rechercher dans l'archive", tint = c.text) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "Plus", tint = c.text) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Vérifier l'intégrité") }, onClick = {
                            menu = false; a.tasks.test(path, password); state.toast("Vérification lancée — voir Tâches")
                        })
                        if (listing?.format == "zip") DropdownMenuItem(text = { Text("Ajouter des fichiers (presse-papiers)") }, onClick = {
                            menu = false
                            val clip = state.clip
                            if (clip == null) state.toast("Copiez d'abord des fichiers dans l'explorateur.")
                            else { a.tasks.addToZip(path, clip.paths, settings.compressionLevel, password); state.clip = null; state.toast("Ajout lancé") }
                        })
                        DropdownMenuItem(text = { Text("Afficher dans le dossier") }, onClick = { menu = false; state.openFolder(File(path).parent ?: a.repo.rootPath) })
                    }
                }
            }
            if (query != null) {
                OutlinedTextField(query!!, { query = it }, placeholder = { Text("Nom dans l'archive") }, singleLine = true,
                    colors = nfFieldColors(), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (loadingEntry) LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surfaceHigh)
            when {
                error != null -> Column(Modifier.padding(28.dp)) {
                    Icon(Icons.Outlined.Warning, null, tint = c.accent)
                    Spacer(Modifier.height(10.dp))
                    Text("Ouverture impossible", style = MaterialTheme.typography.titleMedium, color = c.text)
                    Spacer(Modifier.height(6.dp))
                    Text(error!!, color = c.textDim)
                }
                l == null -> Box(Modifier.fillMaxSize())
                else -> {
                    val items = view.map { e ->
                        FileItem(e.path, e.name, e.isDir, e.size, (e.mtime ?: 0) * 1000, childCount = -1)
                    }
                    FileCollection(
                        files = items, grid = false, selected = selected, showExt = true, thumbs = false,
                        onClick = { f -> val e = view.first { it.path == f.path }; if (selected.isNotEmpty()) selected = selected.toggle(f.path) else openEntry(e) },
                        onLong = { f -> selected = selected.toggle(f.path) },
                        modifier = Modifier.weight(1f),
                        header = { if (dir.isEmpty() && query == null) ArchiveHeader(l) },
                    )
                    if (items.isEmpty()) EmptyState("Aucun élément", if (query != null) "Aucun résultat pour cette recherche." else "Cette archive est vide.")
                }
            }
        }

        if (l != null && error == null) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.surface).navigationBarsPadding().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val parent = File(path).parent ?: a.repo.rootPath
                val label = if (selected.isEmpty()) "Tout extraire" else "Extraire (${selected.size})"
                Button(
                    onClick = { extractTo(settings.extractDest.ifEmpty { parent }) },
                    colors = ButtonDefaults.buttonColors(containerColor = c.text, contentColor = c.bg),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f).height(52.dp),
                ) { Icon(Icons.Outlined.Unarchive, null); Spacer(Modifier.width(8.dp)); Text(label) }
                OutlinedButton(onClick = { pickDest = true }, shape = RoundedCornerShape(16.dp), modifier = Modifier.height(52.dp)) {
                    Text("Vers…", color = c.text)
                }
            }
        }
    }

    if (askPassword) {
        PasswordDialog(File(path).name, wrongPw, onDismiss = { askPassword = false; if (listing == null) state.pop() }) { tryPassword(it) }
    }
    if (pickDest) {
        FolderPickerDialog(File(path).parent ?: a.repo.rootPath, "Extraire vers", onDismiss = { pickDest = false }) { d -> pickDest = false; extractTo(d) }
    }
    conflictAsk?.let { dest ->
        ConfirmDialog(
            "Des éléments existent déjà",
            "Certains éléments portent déjà ces noms dans la destination. Les nouveaux seront renommés pour ne rien écraser. Pour remplacer, changez le réglage « En cas de conflit ».",
            "Extraire en renommant",
            onDismiss = { conflictAsk = null },
        ) { startExtract(dest, "rename") }
    }
    preview?.let { (name, bytes, trunc) -> TextPreviewDialog(name, bytes, trunc, onOpenWith = null) { preview = null } }
}

@Composable
private fun ArchiveHeader(l: ArchiveListing) {
    val c = Nf.c
    val files = l.entries.count { !it.isDir }
    Column(
        Modifier.padding(16.dp).fillMaxWidth().background(c.surface, RoundedCornerShape(18.dp)).border(1.dp, c.line, RoundedCornerShape(18.dp)).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DotMatrixText(formatName(l.format), c.text, dot = 3.dp)
            Spacer(Modifier.weight(1f))
            if (l.encrypted) {
                Icon(Icons.Outlined.Lock, "Chiffrée", tint = c.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Chiffrée", color = c.accent, style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Stat("Fichiers", "$files", Modifier.weight(1f))
            Stat("Original", formatSize(l.totalSize), Modifier.weight(1f))
            l.totalPacked?.let { p ->
                Stat("Compressé", formatSize(p), Modifier.weight(1f))
                if (l.totalSize > 0) Stat("Taux", "${(100 - p * 100 / l.totalSize).coerceIn(0, 100)} %", Modifier.weight(1f))
            }
        }
        if (l.volumes.size > 1) {
            Spacer(Modifier.height(8.dp))
            Text("${l.volumes.size} volumes : ${l.volumes.first()} … ${l.volumes.last()}", color = c.textDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = Nf.c.textDim)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Nf.c.text)
    }
}
