package com.nothing.files.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nothing.files.data.FileItem
import com.nothing.files.ui.components.FileGridCell
import com.nothing.files.ui.components.FileRow
import com.nothing.files.ui.theme.Nf

/** Barre supérieure sobre : retour, titre, actions. */
@Composable
fun NfTopBar(title: String, subtitle: String? = null, onBack: (() -> Unit)?, dotTitle: Boolean = false, actions: @Composable () -> Unit = {}) {
    val c = Nf.c
    Row(
        Modifier.fillMaxWidth().background(c.bg).statusBarsPadding().height(60.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Retour", tint = c.text) }
        else Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            if (dotTitle) {
                com.nothing.files.ui.components.DotMatrixText(title, c.text, dot = 3.dp)
                Spacer(Modifier.height(4.dp))
            } else Text(title, style = MaterialTheme.typography.titleLarge, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
fun SelectionTopBar(count: Int, onClose: () -> Unit, onSelectAll: () -> Unit) {
    val c = Nf.c
    Row(
        Modifier.fillMaxWidth().background(c.bg).statusBarsPadding().height(60.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Quitter la sélection", tint = c.text) }
        Text("$count sélectionné${if (count > 1) "s" else ""}", style = MaterialTheme.typography.titleLarge, color = c.text, modifier = Modifier.weight(1f))
        IconButton(onClick = onSelectAll) { Icon(Icons.Outlined.SelectAll, "Tout sélectionner", tint = c.text) }
    }
}

/** Liste ou grille de fichiers, avec sélection multiple. */
@Composable
fun FileCollection(
    files: List<FileItem>,
    grid: Boolean,
    selected: Set<String>,
    showExt: Boolean,
    thumbs: Boolean,
    onClick: (FileItem) -> Unit,
    onLong: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
) {
    val selMode = selected.isNotEmpty()
    if (grid) {
        LazyVerticalGrid(GridCells.Adaptive(118.dp), modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 120.dp)) {
            if (header != null) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
            items(files, key = { it.path }) { f ->
                FileGridCell(f, f.path in selected, showExt, thumbs, onClick = { onClick(f) }, onLongClick = { onLong(f) })
            }
        }
    } else {
        LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            if (header != null) item { header() }
            items(files, key = { it.path }) { f ->
                FileRow(f, f.path in selected, selMode, showExt, thumbs, onClick = { onClick(f) }, onLongClick = { onLong(f) })
            }
        }
    }
}

/** Barre d'actions de la sélection (bas d'écran). */
@Composable
fun SelectionActions(
    selected: List<FileItem>,
    fa: FileActions,
    onDone: () -> Unit,
    allowCopyCut: Boolean = true,
) {
    val c = Nf.c
    var more by remember { mutableStateOf(false) }
    val paths = selected.map { it.path }
    Row(
        Modifier.fillMaxWidth().background(c.surface).navigationBarsPadding().padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (allowCopyCut) {
            ActionIcon(Icons.Outlined.ContentCopy, "Copier") { fa.copy(paths, cut = false); onDone() }
            ActionIcon(Icons.Outlined.ContentCut, "Couper") { fa.copy(paths, cut = true); onDone() }
        }
        ActionIcon(Icons.Outlined.Share, "Partager") { fa.shareFiles(paths) }
        ActionIcon(Icons.Outlined.FolderZip, "Compresser") { fa.compress = paths; onDone() }
        ActionIcon(Icons.Outlined.Delete, "Supprimer", danger = true) { fa.requestDelete(paths); onDone() }
        Box {
            ActionIcon(Icons.Outlined.MoreVert, "Plus") { more = true }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                if (selected.size == 1) {
                    DropdownMenuItem(text = { Text("Renommer") }, leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) },
                        onClick = { more = false; fa.rename = selected[0]; onDone() })
                    DropdownMenuItem(text = { Text("Propriétés") }, leadingIcon = { Icon(Icons.Outlined.Info, null) },
                        onClick = { more = false; fa.props = selected[0] })
                    DropdownMenuItem(text = { Text("Favori") }, leadingIcon = { Icon(Icons.Outlined.Star, null) },
                        onClick = { more = false; fa.toggleFavorite(selected[0].path); onDone() })
                    DropdownMenuItem(text = { Text("Copier le chemin") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                        onClick = { more = false; fa.copyPath(selected[0].path); onDone() })
                } else {
                    DropdownMenuItem(text = { Text("Ajouter aux favoris") }, leadingIcon = { Icon(Icons.Outlined.Star, null) },
                        onClick = { more = false; paths.forEach { fa.toggleFavorite(it) }; onDone() })
                }
            }
        }
    }
}

@Composable
fun ActionIcon(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val c = Nf.c
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick) { Icon(icon, label, tint = if (danger) c.danger else c.text) }
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.textDim)
    }
}
