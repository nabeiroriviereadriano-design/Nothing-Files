package com.nothing.files.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nothing.files.data.FileItem
import com.nothing.files.data.SortBy
import com.nothing.files.ui.AppState
import com.nothing.files.ui.Screen
import com.nothing.files.ui.components.EmptyState
import com.nothing.files.ui.theme.Nf
import java.io.File

@Composable
fun ExplorerScreen(state: AppState, path: String) {
    val a = app()
    val c = Nf.c
    val settings by a.prefs.settings.collectAsState()
    val favorites by a.prefs.favorites.collectAsState()
    var items by remember(path) { mutableStateOf<List<FileItem>?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var selected by remember(path) { mutableStateOf(setOf<String>()) }
    var grid by rememberSaveable { mutableStateOf(settings.gridDefault) }
    var reload by remember { mutableIntStateOf(0) }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var fabMenu by remember { mutableStateOf(false) }
    val fa = rememberFileActions(state) { reload++ }
    val root = a.repo.rootPath

    LaunchedEffect(path, reload, settings.showHidden, settings.sortBy, settings.sortAsc, settings.foldersFirst) {
        try {
            items = a.repo.list(path, settings); error = null
        } catch (e: Exception) {
            items = emptyList()
            error = if (a.repo.isRestricted(path))
                "Android protège ce dossier (données privées des applications). Il n'est pas accessible, même avec l'accès à tous les fichiers."
            else "Accès impossible à ce dossier. Vérifiez l'autorisation d'accès aux fichiers."
        }
    }
    // Rafraîchir quand une tâche touche ce dossier.
    LaunchedEffect(path) {
        a.tasks.events.collect { ev -> if (ev.touchedDirs.any { it == path || it.startsWith("$path/") || path.startsWith("$it/") }) reload++ }
    }

    androidx.compose.runtime.SideEffect { state.selectionActive = selected.isNotEmpty() }
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(enabled = selected.isEmpty() && path != root && File(path).parent != null) {
        state.openFolder(File(path).parent!!)
    }

    val list = items ?: emptyList()
    val selItems = list.filter { it.path in selected }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            if (selected.isNotEmpty()) {
                SelectionTopBar(selected.size, onClose = { selected = emptySet() }, onSelectAll = { selected = list.map { it.path }.toSet() })
            } else {
                NfTopBar(
                    title = if (path == root) "Stockage interne" else File(path).name,
                    subtitle = items?.let { "${it.size} élément${if (it.size > 1) "s" else ""}" },
                    onBack = if (state.stack.size > 1 || path != root) ({ if (path != root && File(path).parent != null) state.openFolder(File(path).parent!!) else state.pop() }) else null,
                ) {
                    IconButton(onClick = { state.push(Screen.Search(path)) }) { Icon(Icons.Outlined.Search, "Rechercher ici", tint = c.text) }
                    IconButton(onClick = { grid = !grid }) { Icon(if (grid) Icons.Outlined.ViewList else Icons.Outlined.GridView, if (grid) "Vue liste" else "Vue grille", tint = c.text) }
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.Outlined.Sort, "Trier", tint = c.text) }
                        DropdownMenu(sortMenu, { sortMenu = false }) {
                            listOf(SortBy.NAME to "Nom", SortBy.DATE to "Date", SortBy.SIZE to "Taille", SortBy.TYPE to "Type").forEach { (s, l) ->
                                DropdownMenuItem(
                                    text = { Text(l) },
                                    trailingIcon = { if (settings.sortBy == s) Icon(Icons.Outlined.Check, null, tint = c.accent) },
                                    onClick = { a.prefs.update { it.copy(sortBy = s) }; sortMenu = false },
                                )
                            }
                            DropdownMenuItem(text = { Text(if (settings.sortAsc) "Croissant" else "Décroissant") }, onClick = { a.prefs.update { it.copy(sortAsc = !it.sortAsc) } })
                            DropdownMenuItem(text = { Text("Dossiers en premier") }, trailingIcon = { if (settings.foldersFirst) Icon(Icons.Outlined.Check, null) },
                                onClick = { a.prefs.update { it.copy(foldersFirst = !it.foldersFirst) } })
                        }
                    }
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, "Plus d'options", tint = c.text) }
                        DropdownMenu(moreMenu, { moreMenu = false }) {
                            DropdownMenuItem(text = { Text(if (settings.showHidden) "Masquer les fichiers cachés" else "Afficher les fichiers cachés") },
                                onClick = { a.prefs.update { it.copy(showHidden = !it.showHidden) }; moreMenu = false })
                            DropdownMenuItem(text = { Text(if (path in favorites) "Retirer des favoris" else "Ajouter aux favoris") },
                                leadingIcon = { Icon(if (path in favorites) Icons.Outlined.Star else Icons.Outlined.StarOutline, null) },
                                onClick = { fa.toggleFavorite(path); moreMenu = false })
                            DropdownMenuItem(text = { Text("Actualiser") }, leadingIcon = { Icon(Icons.Outlined.Refresh, null) }, onClick = { reload++; moreMenu = false })
                            DropdownMenuItem(text = { Text("Copier le chemin") }, onClick = { fa.copyPath(path); moreMenu = false })
                        }
                    }
                }
            }
            Breadcrumbs(path, root) { state.openFolder(it) }

            when {
                items == null -> Box(Modifier.fillMaxSize())
                error != null -> RestrictedNotice(error!!)
                list.isEmpty() -> EmptyState("Dossier vide", "Utilisez + pour créer un dossier ou collez des éléments ici.")
                else -> FileCollection(
                    files = list, grid = grid, selected = selected,
                    showExt = settings.showExtensions, thumbs = settings.thumbnails,
                    onClick = { f -> if (selected.isNotEmpty()) selected = selected.toggle(f.path) else fa.open(f) },
                    onLong = { f -> selected = selected.toggle(f.path) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Barre de collage
        val clip = state.clip
        if (clip != null && selected.isEmpty()) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(16.dp).fillMaxWidth()
                    .background(c.surfaceHigh, RoundedCornerShape(20.dp)).border(1.dp, c.line, RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.ContentPaste, null, tint = c.text)
                Spacer(Modifier.width(12.dp))
                Text("${clip.paths.size} élément(s) · ${if (clip.cut) "déplacer" else "copier"}", color = c.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { state.clip = null }) { Text("Annuler", color = c.textDim) }
                TextButton(onClick = { fa.paste(path) }) { Text("Coller ici", color = c.accent) }
            }
        } else if (selected.isEmpty() && error == null) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 96.dp)) {
                FloatingActionButton(onClick = { fabMenu = true }, containerColor = c.text, contentColor = c.bg, shape = RoundedCornerShape(18.dp)) {
                    Icon(Icons.Outlined.Add, "Créer")
                }
                DropdownMenu(fabMenu, { fabMenu = false }) {
                    DropdownMenuItem(text = { Text("Nouveau dossier") }, leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) },
                        onClick = { fabMenu = false; fa.newItem = path to true })
                    DropdownMenuItem(text = { Text("Nouveau fichier texte") }, leadingIcon = { Icon(Icons.Outlined.NoteAdd, null) },
                        onClick = { fabMenu = false; fa.newItem = path to false })
                }
            }
        }
        if (selected.isNotEmpty()) {
            Box(Modifier.align(Alignment.BottomCenter)) { SelectionActions(selItems, fa, onDone = { selected = emptySet() }) }
        }
    }
    FileActionsHost(fa, state)
}

fun Set<String>.toggle(p: String) = if (p in this) this - p else this + p

@Composable
private fun Breadcrumbs(path: String, root: String, onGo: (String) -> Unit) {
    val c = Nf.c
    val parts = remember(path) {
        val rel = path.removePrefix(root).trim('/')
        val segs = if (rel.isEmpty()) emptyList() else rel.split('/')
        listOf("Interne" to root) + segs.mapIndexed { i, s -> s to root + "/" + segs.take(i + 1).joinToString("/") }
    }
    val st = rememberLazyListState()
    LaunchedEffect(parts.size) { st.scrollToItem(parts.lastIndex.coerceAtLeast(0)) }
    LazyRow(state = st, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(parts) { i, (label, p) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    color = if (i == parts.lastIndex) c.text else c.textDim,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clickable { onGo(p) }.padding(horizontal = 6.dp, vertical = 8.dp),
                )
                if (i < parts.lastIndex) Icon(Icons.Outlined.ChevronRight, null, tint = c.textFaint, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun RestrictedNotice(msg: String) {
    val c = Nf.c
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Outlined.Lock, null, tint = c.accent, modifier = Modifier.size(36.dp))
        Spacer(Modifier.size(14.dp))
        Text("Emplacement inaccessible", style = MaterialTheme.typography.titleMedium, color = c.text)
        Spacer(Modifier.size(8.dp))
        Text(msg, style = MaterialTheme.typography.bodyMedium, color = c.textDim)
    }
}
