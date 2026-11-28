package com.nothing.files.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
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
import androidx.compose.ui.graphics.Color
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
import com.nothing.files.ui.components.dotGrid
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun app(): NothingFilesApp = LocalContext.current.applicationContext as NothingFilesApp

private val WidgetShape = RoundedCornerShape(26.dp)

/**
 * Accueil : structure de « Parcourir » (Files by Google) — recherche, récents,
 * catégories, collections, stockage — habillée en widgets Nothing :
 * carrés arrondis, chiffres en points, trame pointillée, rouge parcimonieux.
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
    var counts by remember { mutableStateOf<Map<Category, Int>>(emptyMap()) }

    LaunchedEffect(Unit) {
        volumes = withContext(Dispatchers.IO) { a.repo.volumes() }
        recents = a.repo.recentFiles(ctx)
        counts = a.repo.counts()
    }
    val c = Nf.c
    val running = tasks.count { it.state == TaskState.RUNNING }
    val gap = 10.dp

    LazyColumn(Modifier.fillMaxSize().background(c.bg), contentPadding = PaddingValues(bottom = 110.dp)) {
        // ---------- En-tête ----------
        item {
            Column(
                Modifier.fillMaxWidth().dotGrid(c.surfaceHigh, spacing = 14.dp).statusBarsPadding()
                    .padding(horizontal = Nf.d.padH)
            ) {
                Spacer(Modifier.height(22.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DotMatrixText("FILES.", c.text, dot = 5.dp, highlightLast = c.accent)
                    Spacer(Modifier.weight(1f))
                    if (running > 0) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(c.bg).border(1.dp, c.line, RoundedCornerShape(50))
                                .clickable { state.push(Screen.Tasks) }.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(c.accent))
                            Spacer(Modifier.width(8.dp))
                            Text("$running EN COURS", style = MaterialTheme.typography.labelSmall, color = c.text)
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                SearchPill(onClick = { state.push(Screen.Search(a.repo.rootPath)) }, onSettings = { state.push(Screen.Settings) })
                Spacer(Modifier.height(6.dp))
            }
        }

        // ---------- Stockage : widget principal ----------
        volumes.firstOrNull()?.let { v ->
            item {
                Box(Modifier.padding(start = Nf.d.padH, end = Nf.d.padH, top = 18.dp)) {
                    StorageWidget(v, others = volumes.drop(1), onOpen = { state.openFolder(it) })
                }
            }
        }

        // ---------- Récents ----------
        if (recents.isNotEmpty()) {
            item { SectionLabel("Récents") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = Nf.d.padH), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    items(recents, key = { it.path }) { f -> RecentCard(f, settings.thumbnails) { onOpenFile(f.path) } }
                }
            }
        }

        // ---------- Catégories : widgets carrés, 3 par ligne ----------
        item { SectionLabel("Catégories") }
        val cats = listOf(
            Triple(Category.DOWNLOADS, Icons.Outlined.Download, "Téléchargements"),
            Triple(Category.IMAGES, Icons.Outlined.Image, "Images"),
            Triple(Category.VIDEOS, Icons.Outlined.Movie, "Vidéos"),
            Triple(Category.AUDIO, Icons.Outlined.MusicNote, "Audio"),
            Triple(Category.DOCUMENTS, Icons.Outlined.Description, "Documents"),
            Triple(Category.APKS, Icons.Outlined.Android, "Applications"),
        )
        items(cats.chunked(3)) { row ->
            Row(Modifier.padding(horizontal = Nf.d.padH).padding(bottom = gap), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { (cat, icon, label) ->
                    CategoryWidget(icon, label, counts[cat], Modifier.weight(1f)) {
                        if (cat == Category.DOWNLOADS) state.openFolder(File(a.repo.rootPath, "Download").absolutePath)
                        else state.push(Screen.CategoryList(cat))
                    }
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = Nf.d.padH)) {
                ArchivesWidget(counts[Category.ARCHIVES]) { state.push(Screen.CategoryList(Category.ARCHIVES)) }
            }
        }

        // ---------- Collections ----------
        item { SectionLabel("Collections") }
        item {
            Column(Modifier.padding(horizontal = Nf.d.padH).clip(WidgetShape).background(c.surface).border(1.dp, c.line, WidgetShape)) {
                ListLine(Icons.Outlined.StarOutline, "Favoris", if (favorites.isEmpty()) "AUCUN" else "${favorites.size}") { state.push(Screen.Favorites) }
                Hairline()
                ListLine(Icons.Outlined.Delete, "Corbeille", "RESTAURER · SUPPRIMER") { state.push(Screen.Trash) }
                Hairline()
                ListLine(Icons.Outlined.History, "Historique", "${a.prefs.history.value.size} OPÉRATIONS") { state.push(Screen.Tasks) }
            }
        }
        if (favorites.any { File(it).isDirectory }) {
            item { SectionLabel("Dossiers favoris") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = Nf.d.padH), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(favorites.filter { File(it).isDirectory }, key = { "fav:$it" }) { p ->
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).border(1.dp, c.line, RoundedCornerShape(50)).clickable { state.openFolder(p) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(c.text))
                            Spacer(Modifier.width(8.dp))
                            Text(p.substringAfterLast('/'), color = c.text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchPill(onClick: () -> Unit, onSettings: () -> Unit) {
    val c = Nf.c
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(50)).background(c.surfaceHigh)
            .clickable(role = Role.Button, onClick = onClick).padding(start = 20.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = c.textDim)
        Spacer(Modifier.width(14.dp))
        Text("Rechercher dans les fichiers", color = c.textDim, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onSettings) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(c.bg), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Settings, contentDescription = "Paramètres", tint = c.text, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Widget stockage : pourcentage en points géants + jauge pointillée. */
@Composable
private fun StorageWidget(v: StorageVolume, others: List<StorageVolume>, onOpen: (String) -> Unit) {
    val c = Nf.c
    val pct = (v.fraction * 100).toInt()
    Column(Modifier.fillMaxWidth().clip(WidgetShape).background(c.surface).border(1.dp, c.line, WidgetShape).clickable { onOpen(v.path) }.padding(18.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("STOCKAGE INTERNE", style = MaterialTheme.typography.labelSmall, color = c.textDim)
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    DotMatrixText("$pct", c.text, dot = 7.dp)
                    Spacer(Modifier.width(6.dp))
                    DotMatrixText("%", if (v.fraction > 0.9f) c.accent else c.textDim, dot = 4.dp)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Icon(Icons.Outlined.OpenInNew, contentDescription = "Ouvrir", tint = c.textDim, modifier = Modifier.size(20.dp))
                Spacer(Modifier.height(26.dp))
                Text(formatSize(v.free), style = MaterialTheme.typography.titleMedium, color = c.text)
                Text("LIBRES / ${formatSize(v.total)}", style = MaterialTheme.typography.labelSmall, color = c.textDim)
            }
        }
        Spacer(Modifier.height(16.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val dots = (maxWidth / 9.dp).toInt().coerceIn(16, 60)
            DotBar(v.fraction, on = if (v.fraction > 0.9f) c.accent else c.text, off = c.surfaceHigh, dots = dots, dot = maxWidth / dots)
        }
        others.forEach { o ->
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surfaceHigh).clickable { onOpen(o.path) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(o.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = c.text, modifier = Modifier.weight(1f))
                Text("${(o.fraction * 100).toInt()} % · ${formatSize(o.free)} LIBRES", style = MaterialTheme.typography.labelSmall, color = c.textDim)
            }
        }
    }
}

@Composable
private fun RecentCard(f: FileItem, thumbs: Boolean, onClick: () -> Unit) {
    val c = Nf.c
    Column(Modifier.width(116.dp).clip(RoundedCornerShape(20.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(8.dp)) {
        FileIcon(f.kind, f.path, thumbs, box = 100.dp)
        Spacer(Modifier.height(8.dp))
        Text(f.name, color = c.text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(formatSize(f.size), color = c.textDim, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}

/** Widget carré : icône en cercle en haut, compteur en points, libellé en bas. */
@Composable
private fun CategoryWidget(icon: ImageVector, label: String, count: Int?, modifier: Modifier, onClick: () -> Unit) {
    val c = Nf.c
    Column(
        modifier.aspectRatio(1f).clip(WidgetShape).background(c.surface).border(1.dp, c.line, WidgetShape)
            .clickable(role = Role.Button, onClick = onClick).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(34.dp).clip(CircleShape).border(1.dp, c.line, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = c.text, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.weight(1f))
            if (count != null) DotMatrixText(compact(count), c.textDim, dot = 2.dp)
        }
        Spacer(Modifier.weight(1f))
        Text(label, color = c.text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun compact(n: Int) = when {
    n >= 10_000 -> "${n / 1000}K"
    n >= 1000 -> "${n / 1000}.${(n % 1000) / 100}K"
    else -> "$n"
}

/** Archives : le cœur de l'app, widget large sur trame de points avec accent rouge. */
@Composable
private fun ArchivesWidget(count: Int?, onClick: () -> Unit) {
    val c = Nf.c
    Row(
        Modifier.fillMaxWidth().height(92.dp).clip(WidgetShape).background(c.surface).dotGrid(c.surfaceHigh, spacing = 10.dp)
            .border(1.dp, c.line, WidgetShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.FolderZip, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Archives", color = c.text, style = MaterialTheme.typography.titleMedium)
            Text("ZIP · 7Z · RAR · TAR", color = c.textDim, style = MaterialTheme.typography.labelSmall)
        }
        if (count != null) DotMatrixText(compact(count), c.text, dot = 3.dp)
    }
}

@Composable
private fun Hairline() = Box(Modifier.fillMaxWidth().padding(start = 62.dp).height(1.dp).background(Nf.c.line))

@Composable
private fun ListLine(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    val c = Nf.c
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(24.dp))
        Text(title, color = c.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, color = c.textDim, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = c.textFaint)
    }
}
