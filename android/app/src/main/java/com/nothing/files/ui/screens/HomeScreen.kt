package com.nothing.files.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nothing.files.NothingFilesApp
import com.nothing.files.data.Category
import com.nothing.files.data.FileItem
import com.nothing.files.data.StorageVolume
import com.nothing.files.data.recentFiles
import com.nothing.files.tasks.TaskState
import com.nothing.files.ui.AppState
import com.nothing.files.ui.Screen
import com.nothing.files.ui.components.DotBar
import com.nothing.files.ui.components.DotMatrixText
import com.nothing.files.ui.components.FileIcon
import com.nothing.files.ui.components.SectionLabel
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun app(): NothingFilesApp = LocalContext.current.applicationContext as NothingFilesApp

/**
 * Accueil organisé comme « Parcourir » de Files by Google :
 * barre de recherche, récents, catégories, collections, espaces de stockage.
 * Habillage : noir profond, motifs en points, accent rouge parcimonieux.
 */
@Composable
fun HomeScreen(state: AppState, onOpenFile: (String) -> Unit) {
    val a = app()
    val ctx = LocalContext.current
    val settings by a.prefs.settings.collectAsState()
    val favorites by a.prefs.favorites.collectAsState()
    val tasks by a.tasks.tasks.collectAsState()
    var recents by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var volumes by remember { mutableStateOf<List<StorageVolume>>(emptyList()) }

    LaunchedEffect(Unit) {
        volumes = withContext(Dispatchers.IO) { a.repo.volumes() }
        recents = a.repo.recentFiles(ctx)
    }
    val c = Nf.c
    val running = tasks.count { it.state == TaskState.RUNNING }

    LazyColumn(Modifier.fillMaxSize().background(c.bg), contentPadding = PaddingValues(bottom = 24.dp)) {
        // ---------- En-tête + barre de recherche ----------
        item {
            Column(Modifier.statusBarsPadding().padding(horizontal = Nf.d.padH)) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DotMatrixText("FILES.", c.text, dot = 4.dp, highlightLast = c.accent)
                    Spacer(Modifier.weight(1f))
                    if (running > 0) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).border(1.dp, c.line, RoundedCornerShape(50))
                                .clickable { state.push(Screen.Tasks) }.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(c.accent))
                            Spacer(Modifier.width(8.dp))
                            Text("$running en cours", style = MaterialTheme.typography.labelMedium, color = c.text)
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                SearchPill(
                    onClick = { state.push(Screen.Search(a.repo.rootPath)) },
                    onSettings = { state.push(Screen.Settings) },
                )
            }
        }

        // ---------- Récents ----------
        if (recents.isNotEmpty()) {
            item { SectionLabel("Récents") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = Nf.d.padH), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recents, key = { it.path }) { f -> RecentCard(f, settings.thumbnails) { onOpenFile(f.path) } }
                }
            }
        }

        // ---------- Catégories (grille 2 colonnes, comme Google) ----------
        item { SectionLabel("Catégories") }
        val cats = listOf(
            Triple(Category.DOWNLOADS, Icons.Outlined.Download, "Téléchargements"),
            Triple(Category.IMAGES, Icons.Outlined.Image, "Images"),
            Triple(Category.VIDEOS, Icons.Outlined.Movie, "Vidéos"),
            Triple(Category.AUDIO, Icons.Outlined.MusicNote, "Audio"),
            Triple(Category.DOCUMENTS, Icons.Outlined.Description, "Documents"),
            Triple(Category.APKS, Icons.Outlined.Android, "Applications"),
        )
        items(cats.chunked(2)) { row ->
            Row(Modifier.padding(horizontal = Nf.d.padH - 4.dp)) {
                row.forEach { (cat, icon, label) ->
                    CategoryTile(icon, label, Modifier.weight(1f)) {
                        if (cat == Category.DOWNLOADS) state.openFolder(File(a.repo.rootPath, "Download").absolutePath)
                        else state.push(Screen.CategoryList(cat))
                    }
                }
            }
        }
        // Archives : le cœur de l'application, tuile pleine largeur.
        item {
            Box(Modifier.padding(horizontal = Nf.d.padH - 4.dp)) {
                CategoryTile(Icons.Outlined.FolderZip, "Archives", Modifier.fillMaxWidth(), accent = true, hint = "ZIP · 7Z · RAR · TAR") {
                    state.push(Screen.CategoryList(Category.ARCHIVES))
                }
            }
        }

        // ---------- Collections ----------
        item { SectionLabel("Collections") }
        item {
            Column(Modifier.padding(horizontal = Nf.d.padH)) {
                Card {
                    ListLine(Icons.Outlined.StarOutline, "Favoris", if (favorites.isEmpty()) "Aucun favori" else "${favorites.size}") { state.push(Screen.Favorites) }
                    Divider()
                    ListLine(Icons.Outlined.Delete, "Corbeille", "Restaurer ou supprimer définitivement") { state.push(Screen.Trash) }
                    Divider()
                    ListLine(Icons.Outlined.History, "Historique des opérations", "${a.prefs.history.value.size} opération(s)") { state.push(Screen.Tasks) }
                }
            }
        }

        // ---------- Espaces de stockage ----------
        item { SectionLabel("Espaces de stockage") }
        items(volumes, key = { it.path }) { v ->
            Box(Modifier.padding(horizontal = Nf.d.padH, vertical = 4.dp)) {
                StorageCard(v) { state.openFolder(v.path) }
            }
        }
        if (favorites.isNotEmpty()) {
            item { SectionLabel("Dossiers favoris") }
            items(favorites.filter { File(it).isDirectory }.take(6), key = { "fav:$it" }) { p ->
                Box(Modifier.padding(horizontal = Nf.d.padH, vertical = 3.dp)) {
                    Card { ListLine(Icons.Outlined.StarOutline, p.substringAfterLast('/'), p.removePrefix(a.repo.rootPath).ifEmpty { "/" }) { state.openFolder(p) } }
                }
            }
        }
    }
}

@Composable
private fun SearchPill(onClick: () -> Unit, onSettings: () -> Unit) {
    val c = Nf.c
    Row(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(50))
            .background(c.surfaceHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = c.textDim)
        Spacer(Modifier.width(14.dp))
        Text("Rechercher dans les fichiers", color = c.textDim, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Paramètres", tint = c.text) }
    }
}

@Composable
private fun RecentCard(f: FileItem, thumbs: Boolean, onClick: () -> Unit) {
    val c = Nf.c
    Column(
        Modifier.width(112.dp).clip(RoundedCornerShape(16.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(8.dp)
    ) {
        FileIcon(f.kind, f.path, thumbs, box = 96.dp)
        Spacer(Modifier.height(8.dp))
        Text(f.name, color = c.text, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(formatSize(f.size), color = c.textDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}

@Composable
private fun CategoryTile(icon: ImageVector, label: String, modifier: Modifier, accent: Boolean = false, hint: String? = null, onClick: () -> Unit) {
    val c = Nf.c
    Row(
        modifier
            .padding(4.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(if (accent) c.accent else c.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (accent) androidx.compose.ui.graphics.Color.White else c.text, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(label, color = c.text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (hint != null) {
            Spacer(Modifier.weight(1f))
            Text(hint, color = c.textDim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val c = Nf.c
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(18.dp))) { content() }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(1.dp).background(Nf.c.line))

@Composable
private fun ListLine(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    val c = Nf.c
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(26.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = c.textDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = c.textFaint)
    }
}

@Composable
private fun StorageCard(v: StorageVolume, onClick: () -> Unit) {
    val c = Nf.c
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (v.removable) Icons.Outlined.SdCard else Icons.Outlined.Smartphone, contentDescription = null, tint = c.text)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(v.label, color = c.text, style = MaterialTheme.typography.titleMedium)
                Text("${formatSize(v.free)} libres sur ${formatSize(v.total)}", color = c.textDim, style = MaterialTheme.typography.bodySmall)
            }
            DotMatrixText("${(v.fraction * 100).toInt()}%", c.text, dot = 3.dp)
        }
        Spacer(Modifier.height(14.dp))
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val dots = (maxWidth / 9.dp).toInt().coerceIn(16, 60)
            DotBar(v.fraction, on = if (v.fraction > 0.9f) c.accent else c.text, off = c.surfaceHigh, dots = dots, dot = maxWidth / dots)
        }
    }
}
