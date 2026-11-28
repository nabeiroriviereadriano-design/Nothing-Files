package com.nothing.files.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.nothing.files.data.Category
import com.nothing.files.data.FileItem
import com.nothing.files.data.TrashItem
import com.nothing.files.ui.AppState
import com.nothing.files.ui.components.ConfirmDialog
import com.nothing.files.ui.components.EmptyState
import com.nothing.files.ui.components.FileIcon
import com.nothing.files.ui.components.Pill
import com.nothing.files.ui.components.SectionLabel
import com.nothing.files.ui.dialogs.nfFieldColors
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.Kind
import com.nothing.files.util.formatDate
import com.nothing.files.util.formatSize
import com.nothing.files.util.kindOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Liste d'une catégorie (MediaStore) avec les mêmes actions que l'explorateur. */
@Composable
fun CategoryScreen(state: AppState, cat: Category) {
    val a = app()
    val settings by a.prefs.settings.collectAsState()
    var items by remember(cat) { mutableStateOf<List<FileItem>?>(null) }
    var selected by remember(cat) { mutableStateOf(setOf<String>()) }
    var grid by remember(cat) { mutableStateOf(cat == Category.IMAGES || cat == Category.VIDEOS) }
    var reload by remember { mutableIntStateOf(0) }
    val fa = rememberFileActions(state) { reload++ }
    LaunchedEffect(cat, reload) { items = a.repo.category(cat) }
    LaunchedEffect(cat) { a.tasks.events.collect { reload++ } }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    val list = items ?: emptyList()
    Box(Modifier.fillMaxSize().background(Nf.c.bg)) {
        Column(Modifier.fillMaxSize()) {
            if (selected.isNotEmpty()) SelectionTopBar(selected.size, { selected = emptySet() }, { selected = list.map { it.path }.toSet() })
            else NfTopBar(cat.label, items?.let { "${it.size} élément(s) · ${formatSize(it.sumOf { f -> f.size })}" }, dotTitle = true, onBack = { state.pop() }) {
                IconButton(onClick = { grid = !grid }) { Icon(if (grid) Icons.Outlined.ViewList else Icons.Outlined.GridView, "Changer de vue", tint = Nf.c.text) }
            }
            if (items != null && list.isEmpty()) EmptyState("Rien ici", "Aucun fichier de cette catégorie dans les emplacements autorisés.")
            FileCollection(list, grid, selected, settings.showExtensions, settings.thumbnails,
                onClick = { f -> if (selected.isNotEmpty()) selected = selected.toggle(f.path) else fa.open(f) },
                onLong = { f -> selected = selected.toggle(f.path) }, modifier = Modifier.weight(1f))
        }
        if (selected.isNotEmpty()) Box(Modifier.align(Alignment.BottomCenter)) {
            SelectionActions(list.filter { it.path in selected }, fa, { selected = emptySet() })
        }
    }
    FileActionsHost(fa, state)
}

private enum class SizeFilter(val label: String, val min: Long) { ANY("Toute taille", 0), M10("> 10 Mo", 10L shl 20), M100("> 100 Mo", 100L shl 20), G1("> 1 Go", 1L shl 30) }
private enum class DateFilter(val label: String, val days: Int) { ANY("Toute date", 0), D1("24 h", 1), D7("7 jours", 7), D30("30 jours", 30) }

/** Recherche récursive progressive avec filtres et historique effaçable. */
@Composable
fun SearchScreen(state: AppState, root: String) {
    val a = app()
    val settings by a.prefs.settings.collectAsState()
    val history by a.prefs.searches.collectAsState()
    var q by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    val results = remember { mutableStateListOf<FileItem>() }
    var searching by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf<Kind?>(null) }
    var size by remember { mutableStateOf(SizeFilter.ANY) }
    var date by remember { mutableStateOf(DateFilter.ANY) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    val fa = rememberFileActions(state) {}
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    LaunchedEffect(submitted) {
        results.clear()
        if (submitted.isBlank()) return@LaunchedEffect
        searching = true
        a.prefs.addSearch(submitted)
        a.repo.search(root, submitted, settings.showHidden).collect { batch -> results.addAll(batch) }
        searching = false
    }
    val now = System.currentTimeMillis()
    val filtered = results.filter { f ->
        (kind == null || f.kind == kind) && f.size >= size.min && (date.days == 0 || now - f.modified < date.days * 86_400_000L)
    }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }

    Box(Modifier.fillMaxSize().background(Nf.c.bg)) {
        Column(Modifier.fillMaxSize()) {
            if (selected.isNotEmpty()) SelectionTopBar(selected.size, { selected = emptySet() }, { selected = filtered.map { it.path }.toSet() })
            else NfTopBar("Rechercher", "dans " + (if (root == a.repo.rootPath) "Stockage interne" else root.substringAfterLast('/')), dotTitle = true, onBack = { state.pop() })
            OutlinedTextField(
                q, { q = it }, singleLine = true, placeholder = { Text("Nom ou extension (ex. .pdf)") },
                colors = nfFieldColors(), shape = RoundedCornerShape(50),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { submitted = q }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                trailingIcon = { TextButton(onClick = { submitted = q }) { Text("OK", color = Nf.c.text) } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Tout", kind == null) { kind = null }
                listOf(Kind.IMAGE to "Images", Kind.VIDEO to "Vidéos", Kind.AUDIO to "Audio", Kind.DOCUMENT to "Documents", Kind.ARCHIVE to "Archives", Kind.FOLDER to "Dossiers")
                    .forEach { (k, l) -> Pill(l, kind == k) { kind = if (kind == k) null else k } }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SizeFilter.entries.forEach { s -> Pill(s.label, size == s) { size = s } }
                DateFilter.entries.forEach { d -> Pill(d.label, date == d) { date = d } }
            }
            if (submitted.isBlank() && history.isNotEmpty()) {
                SectionLabel("Recherches récentes", action = "Effacer", onAction = { a.prefs.clearHistory() })
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    history.forEach { h -> Pill(h, false) { q = h; submitted = h } }
                }
            }
            if (submitted.isNotBlank()) {
                Text(
                    if (searching) "Recherche… ${filtered.size} résultat(s)" else "${filtered.size} résultat(s)",
                    style = MaterialTheme.typography.labelSmall, color = Nf.c.textDim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
            FileCollection(filtered, false, selected, settings.showExtensions, settings.thumbnails,
                onClick = { f -> if (selected.isNotEmpty()) selected = selected.toggle(f.path) else fa.open(f) },
                onLong = { f -> selected = selected.toggle(f.path) }, modifier = Modifier.weight(1f))
        }
        if (selected.isNotEmpty()) Box(Modifier.align(Alignment.BottomCenter)) {
            SelectionActions(filtered.filter { it.path in selected }, fa, { selected = emptySet() })
        }
    }
    FileActionsHost(fa, state)
}

@Composable
fun FavoritesScreen(state: AppState) {
    val a = app()
    val settings by a.prefs.settings.collectAsState()
    val favs by a.prefs.favorites.collectAsState()
    val fa = rememberFileActions(state) {}
    var items by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    LaunchedEffect(favs) { items = withContext(Dispatchers.IO) { favs.map { File(it) }.filter { it.exists() }.map { a.repo.toItem(it) } } }
    Column(Modifier.fillMaxSize().background(Nf.c.bg)) {
        NfTopBar("Favoris", "${items.size} élément(s)", dotTitle = true, onBack = { state.pop() })
        if (items.isEmpty()) EmptyState("Aucun favori", "Ajoutez un fichier ou un dossier aux favoris depuis son menu.")
        FileCollection(items, false, emptySet(), settings.showExtensions, settings.thumbnails, onClick = { fa.open(it) }, onLong = { fa.toggleFavorite(it.path) })
    }
    FileActionsHost(fa, state)
}

@Composable
fun TrashScreen(state: AppState) {
    val a = app()
    var trashed by remember { mutableStateOf<List<TrashItem>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmOne by remember { mutableStateOf<TrashItem?>(null) }
    LaunchedEffect(reload) { trashed = withContext(Dispatchers.IO) { a.trash.items() } }
    LaunchedEffect(Unit) { a.tasks.events.collect { reload++ } }
    val c = Nf.c
    Column(Modifier.fillMaxSize().background(c.bg)) {
        NfTopBar("Corbeille", "${trashed.size} élément(s) · ${formatSize(trashed.sumOf { it.size })}", dotTitle = true, onBack = { state.pop() }) {
            if (trashed.isNotEmpty()) TextButton(onClick = { confirmEmpty = true }) { Text("Vider", color = c.danger) }
        }
        Text(
            "Les éléments supprimés depuis le stockage interne sont conservés ici jusqu'à suppression définitive. Les cartes SD et certains emplacements imposent une suppression immédiate.",
            color = c.textDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        if (trashed.isEmpty()) EmptyState("Corbeille vide", "Rien à restaurer.")
        LazyColumn(Modifier.fillMaxSize()) {
            items(trashed, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileIcon(kindOf(t.name, t.isDir), null, false)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, color = c.text, maxLines = 1)
                        Text("${t.originalPath.substringBeforeLast('/').removePrefix(a.repo.rootPath).ifEmpty { "/" }} · ${formatDate(t.deletedAt)}", color = c.textDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    IconButton(onClick = {
                        val r = a.trash.restore(t.id)
                        state.toast(if (r != null) "Restauré dans ${r.substringBeforeLast('/').substringAfterLast('/')}" else "Restauration impossible")
                        reload++
                    }) { Icon(Icons.Outlined.Restore, "Restaurer", tint = c.text) }
                    IconButton(onClick = { confirmOne = t }) { Icon(Icons.Outlined.DeleteForever, "Supprimer définitivement", tint = c.danger) }
                }
            }
        }
    }
    if (confirmEmpty) ConfirmDialog("Vider la corbeille ?", "${trashed.size} élément(s) seront supprimés définitivement. Cette action est irréversible.", "Vider", true,
        onDismiss = { confirmEmpty = false }) {
        val ids = trashed.map { it.id }
        a.tasks.delete(ids.map { a.trash.pathOf(it) }); a.trash.forget(ids); reload++
    }
    confirmOne?.let { t ->
        ConfirmDialog("Supprimer définitivement ?", "« ${t.name} » sera supprimé sans possibilité de restauration.", "Supprimer", true, onDismiss = { confirmOne = null }) {
            a.tasks.delete(listOf(a.trash.pathOf(t.id))); a.trash.forget(listOf(t.id)); reload++
        }
    }
}

/** Écran d'autorisation : explique pourquoi l'accès est nécessaire, sans contournement. */
@Composable
fun PermissionScreen(onGrant: () -> Unit) {
    val c = Nf.c
    Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().padding(28.dp), verticalArrangement = Arrangement.Center) {
        com.nothing.files.ui.components.DotMatrixText("FILES.", c.text, dot = 6.dp, highlightLast = c.accent)
        Spacer(Modifier.height(32.dp))
        Text("Accès aux fichiers", style = MaterialTheme.typography.headlineMedium, color = c.text)
        Spacer(Modifier.height(12.dp))
        Text(
            "Pour parcourir, copier et extraire vos fichiers comme un gestionnaire de fichiers, Android demande l'autorisation « Accès à tous les fichiers ».\n\n" +
                "• Tout reste sur l'appareil : la seule connexion sert à vérifier les mises à jour sur GitHub (désactivable).\n" +
                "• Les dossiers privés des autres applications (Android/data, Android/obb) restent protégés par Android.\n" +
                "• Vous pouvez retirer cet accès à tout moment dans les réglages du téléphone.",
            color = c.textDim, style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onGrant, colors = ButtonDefaults.buttonColors(containerColor = c.text, contentColor = c.bg), shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(54.dp)) { Text("Autoriser l'accès") }
    }
}
