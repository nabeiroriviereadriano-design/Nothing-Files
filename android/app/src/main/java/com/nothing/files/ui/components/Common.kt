package com.nothing.files.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.nothing.files.data.FileItem
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.Kind
import com.nothing.files.util.formatDate
import com.nothing.files.util.formatSize
import java.io.File

fun kindIcon(k: Kind): ImageVector = when (k) {
    Kind.FOLDER -> Icons.Outlined.Folder
    Kind.IMAGE -> Icons.Outlined.Image
    Kind.VIDEO -> Icons.Outlined.Movie
    Kind.AUDIO -> Icons.Outlined.MusicNote
    Kind.DOCUMENT -> Icons.Outlined.Description
    Kind.ARCHIVE -> Icons.Outlined.FolderZip
    Kind.APK -> Icons.Outlined.Android
    Kind.TEXT -> Icons.Outlined.Article
    Kind.OTHER -> Icons.Outlined.InsertDriveFile
}

/** Icône géométrique : carré arrondi + pictogramme ; point rouge pour les archives. */
@Composable
fun FileIcon(kind: Kind, path: String?, thumbnails: Boolean, box: Dp = Nf.d.iconBox) {
    val c = Nf.c
    Box(
        Modifier
            .size(box)
            .clip(RoundedCornerShape(10.dp))
            .background(c.surfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbnails && path != null && (kind == Kind.IMAGE || kind == Kind.VIDEO)) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(File(path)).size(160).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(kindIcon(kind), contentDescription = null, tint = c.text, modifier = Modifier.size(box * 0.52f))
        }
        if (kind == Kind.ARCHIVE) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(c.accent)
            )
        }
    }
}

fun displayName(item: FileItem, showExt: Boolean): String =
    if (showExt || item.isDir || !item.name.contains('.') || item.name.startsWith(".")) item.name
    else item.name.substringBeforeLast('.')

fun subtitle(item: FileItem): String = buildString {
    if (item.isDir) {
        if (item.childCount >= 0) append("${item.childCount} élément${if (item.childCount > 1) "s" else ""}") else append("Dossier")
    } else append(formatSize(item.size))
    append("  ·  ")
    append(formatDate(item.modified))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    item: FileItem,
    selected: Boolean,
    selectionMode: Boolean,
    showExt: Boolean,
    thumbnails: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = Nf.c
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Nf.d.rowHeight)
            .background(if (selected) c.surfaceHigh else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = Nf.d.padH, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            Icon(
                if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = if (selected) "Sélectionné" else "Non sélectionné",
                tint = if (selected) c.accent else c.textFaint,
                modifier = Modifier.padding(end = 12.dp).size(22.dp),
            )
        }
        FileIcon(item.kind, item.path, thumbnails)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                displayName(item, showExt),
                style = MaterialTheme.typography.bodyLarge,
                color = if (item.hidden) c.textDim else c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(subtitle(item), style = MaterialTheme.typography.bodySmall, color = c.textDim, maxLines = 1)
        }
        trailing?.invoke(this)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileGridCell(
    item: FileItem,
    selected: Boolean,
    showExt: Boolean,
    thumbnails: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val c = Nf.c
    Column(
        Modifier
            .padding(6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) c.surfaceHigh else c.surface)
            .border(BorderStroke(1.dp, if (selected) c.accent else c.line), RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            FileIcon(item.kind, item.path, thumbnails, box = 72.dp)
        }
        Spacer(Modifier.height(8.dp))
        Text(displayName(item, showExt), style = MaterialTheme.typography.bodyMedium, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (item.isDir) "Dossier" else formatSize(item.size), style = MaterialTheme.typography.bodySmall, color = c.textDim, maxLines = 1)
    }
}

/** Titre de section façon Nothing : petites capitales espacées, monospace. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = Nf.d.padH, end = 8.dp, top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = Nf.c.textDim, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            TextButton(onClick = onAction) { Text(action, color = Nf.c.text, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Nf.c
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) c.text else Color.Transparent)
            .border(1.dp, if (selected) c.text else c.line, RoundedCornerShape(50))
            .combinedClickableCompat(onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text, color = if (selected) c.bg else c.text, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(onClick = onClick)

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        DotMatrixText("VIDE", Nf.c.textFaint, dot = 5.dp)
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = Nf.c.text)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Nf.c.textDim)
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    destructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nf.c.surface,
        title = { Text(title, color = Nf.c.text) },
        text = { Text(text, color = Nf.c.textDim) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onConfirm() }) {
                Text(confirm, color = if (destructive) Nf.c.danger else Nf.c.text, fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = Nf.c.textDim) } },
    )
}
