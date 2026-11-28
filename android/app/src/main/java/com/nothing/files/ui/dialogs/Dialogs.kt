package com.nothing.files.ui.dialogs

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nothing.files.data.FileItem
import com.nothing.files.tasks.TaskState
import com.nothing.files.ui.components.Pill
import com.nothing.files.ui.screens.app
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.copyToClipboard
import com.nothing.files.util.formatDate
import com.nothing.files.util.formatDuration
import com.nothing.files.util.formatSize
import com.nothing.files.util.kindLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun nfFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Nf.c.text,
    unfocusedBorderColor = Nf.c.line,
    focusedTextColor = Nf.c.text,
    unfocusedTextColor = Nf.c.text,
    cursorColor = Nf.c.accent,
    focusedLabelColor = Nf.c.text,
    unfocusedLabelColor = Nf.c.textDim,
)

/** Nom de fichier valide pour Android (FAT/ext4). */
fun validName(n: String): String? = when {
    n.isBlank() -> "Le nom ne peut pas être vide"
    n == "." || n == ".." -> "Nom réservé"
    n.any { it in "/\\:*?\"<>|\u0000" } -> "Caractères interdits : / \\ : * ? \" < > |"
    n.toByteArray().size > 255 -> "Nom trop long"
    else -> null
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, existing: (String) -> Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val err = validName(name) ?: if (name != initial && existing(name)) "Un élément porte déjà ce nom" else null
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nf.c.surface,
        title = { Text(title, color = Nf.c.text) },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                isError = err != null && name.isNotEmpty(),
                supportingText = { if (err != null && name.isNotEmpty()) Text(err, color = Nf.c.danger) },
                colors = nfFieldColors(),
            )
        },
        confirmButton = { TextButton(enabled = err == null, onClick = { onConfirm(name.trim()) }) { Text(confirm, color = if (err == null) Nf.c.text else Nf.c.textFaint) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = Nf.c.textDim) } },
    )
}

@Composable
fun PasswordField(value: String, onChange: (String) -> Unit, label: String = "Mot de passe") {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, label = { Text(label) },
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { show = !show }) {
                Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = if (show) "Masquer" else "Afficher", tint = Nf.c.textDim)
            }
        },
        colors = nfFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
fun PasswordDialog(archiveName: String, wrong: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nf.c.surface,
        title = { Text("Archive protégée", color = Nf.c.text) },
        text = {
            Column {
                Text(archiveName, color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                PasswordField(pw, { pw = it })
                if (wrong) {
                    Spacer(Modifier.height(8.dp))
                    Text("Mot de passe incorrect. Réessayez.", color = Nf.c.danger, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                Text("Le mot de passe n'est jamais enregistré.", color = Nf.c.textFaint, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = pw.isNotEmpty(), onClick = { onConfirm(pw) }) { Text("Déverrouiller", color = Nf.c.text) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = Nf.c.textDim) } },
    )
}

/** Choix appliqué à tous les conflits, avec comparaison du premier conflit. */
@Composable
fun ConflictDialog(conflicts: List<Pair<File, File>>, onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    val (src, dst) = conflicts.first()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nf.c.surface,
        title = { Text(if (conflicts.size == 1) "Un élément existe déjà" else "${conflicts.size} éléments existent déjà", color = Nf.c.text) },
        text = {
            Column {
                Text(dst.name, color = Nf.c.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                CompareLine("Nouveau", src)
                CompareLine("Existant", dst)
                Spacer(Modifier.height(10.dp))
                Text("Le choix s'applique à tous les conflits.", color = Nf.c.textFaint, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onChoose("rename") }) { Text("Conserver les deux (renommer)", color = Nf.c.text) }
                TextButton(onClick = { onChoose("skip") }) { Text("Ignorer", color = Nf.c.text) }
                TextButton(onClick = { onChoose("overwrite") }) { Text("Remplacer", color = Nf.c.danger) }
                TextButton(onClick = onDismiss) { Text("Annuler", color = Nf.c.textDim) }
            }
        },
    )
}

@Composable
private fun CompareLine(label: String, f: File) {
    Row {
        Text(label, color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(70.dp))
        Text(
            (if (f.isDirectory) "Dossier" else formatSize(f.length())) + " · " + formatDate(f.lastModified()),
            color = Nf.c.text, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Sélecteur de dossier de destination intégré. */
@Composable
fun FolderPickerDialog(start: String, title: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val root = app().repo.rootPath
    var cur by remember { mutableStateOf(File(start).let { if (it.isDirectory) it else File(root) }) }
    var dirs by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(cur) {
        dirs = withContext(Dispatchers.IO) {
            (cur.listFiles() ?: emptyArray()).filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nf.c.surface,
        title = {
            Column {
                Text(title, color = Nf.c.text)
                Text(cur.absolutePath.removePrefix(root).ifEmpty { "/" }, color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (cur.absolutePath != root && cur.parentFile != null) {
                    item {
                        Row(Modifier.fillMaxWidth().clickable { cur = cur.parentFile!! }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.ArrowUpward, null, tint = Nf.c.textDim); Spacer(Modifier.width(14.dp)); Text("Dossier parent", color = Nf.c.textDim)
                        }
                    }
                }
                items(dirs, key = { it.absolutePath }) { d ->
                    Row(Modifier.fillMaxWidth().clickable { cur = d }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, tint = Nf.c.text); Spacer(Modifier.width(14.dp))
                        Text(d.name, color = Nf.c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(cur.absolutePath) }) { Text("Choisir ce dossier", color = Nf.c.text) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = Nf.c.textDim) } },
    )
}

data class CompressRequest(val name: String, val format: String, val level: Int, val password: String?, val volumeMb: Int, val verify: Boolean)

private val formatLabels = linkedMapOf(
    "zip" to "ZIP", "seven_z" to "7Z", "tar" to "TAR", "tar_gz" to "TAR.GZ", "tar_bz2" to "TAR.BZ2", "tar_xz" to "TAR.XZ",
    "gz" to "GZ", "bz2" to "BZ2", "xz" to "XZ",
)
fun extFor(format: String) = when (format) {
    "seven_z" -> "7z"; "tar_gz" -> "tar.gz"; "tar_bz2" -> "tar.bz2"; "tar_xz" -> "tar.xz"; else -> format
}

@Composable
fun CompressDialog(baseName: String, singleFile: Boolean, available: List<String>, passwordFormats: List<String>, onDismiss: () -> Unit, onConfirm: (CompressRequest) -> Unit) {
    val s by app().prefs.settings.collectAsState()
    val formats = formatLabels.keys.filter { it in available && (singleFile || it !in listOf("gz", "bz2", "xz")) }
    var format by remember { mutableStateOf(if ("zip" in formats) "zip" else formats.firstOrNull() ?: "zip") }
    var name by remember { mutableStateOf(baseName) }
    var level by remember { mutableStateOf(s.compressionLevel.toFloat()) }
    var usePw by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var split by remember { mutableStateOf(s.defaultVolumeMb > 0) }
    var volMb by remember { mutableStateOf(if (s.defaultVolumeMb > 0) s.defaultVolumeMb.toString() else "100") }
    var verify by remember { mutableStateOf(s.verifyAfterCreate) }
    val pwOk = format in passwordFormats
    val nameErr = validName("$name.${extFor(format)}")
    val pwErr = if (usePw && pwOk) when {
        pw.length < 4 -> "Au moins 4 caractères"
        pw != pw2 -> "Les mots de passe ne correspondent pas"
        else -> null
    } else null
    val canGo = nameErr == null && pwErr == null && (!split || (volMb.toIntOrNull() ?: 0) > 0)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nf.c.surface,
        title = { Text("Compresser", color = Nf.c.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Nom") }, singleLine = true, colors = nfFieldColors(),
                    suffix = { Text(".${extFor(format)}", color = Nf.c.textDim) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(14.dp))
                Text("FORMAT", style = MaterialTheme.typography.labelSmall, color = Nf.c.textDim)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    formats.forEach { f -> Pill(formatLabels[f]!!, f == format) { format = f } }
                }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NIVEAU", style = MaterialTheme.typography.labelSmall, color = Nf.c.textDim, modifier = Modifier.weight(1f))
                    Text(when (level.toInt()) { 0 -> "Stockage"; in 1..3 -> "Rapide"; in 4..6 -> "Normal"; else -> "Maximum" } + " · ${level.toInt()}",
                        style = MaterialTheme.typography.bodySmall, color = Nf.c.text)
                }
                Slider(level, { level = it }, valueRange = 0f..9f, steps = 8,
                    colors = SliderDefaults.colors(thumbColor = Nf.c.text, activeTrackColor = Nf.c.text, inactiveTrackColor = Nf.c.line))
                if (pwOk) {
                    CheckLine("Protéger par mot de passe", usePw) { usePw = it }
                    if (usePw) {
                        PasswordField(pw, { pw = it })
                        Spacer(Modifier.height(6.dp))
                        PasswordField(pw2, { pw2 = it }, "Confirmer")
                        Text(
                            if (format == "zip") "Chiffrement AES-256. Les noms des fichiers restent visibles dans un ZIP."
                            else "Chiffrement AES-256 du contenu et des noms de fichiers.",
                            color = Nf.c.textFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp),
                        )
                        if (pwErr != null) Text(pwErr, color = Nf.c.danger, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text("Ce format ne prend pas en charge les mots de passe.", color = Nf.c.textFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                }
                CheckLine("Fractionner en volumes", split) { split = it }
                if (split) {
                    OutlinedTextField(volMb, { v -> volMb = v.filter { it.isDigit() }.take(6) }, label = { Text("Taille d'un volume (Mo)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = nfFieldColors(), modifier = Modifier.fillMaxWidth())
                }
                CheckLine("Vérifier l'archive après création", verify) { verify = it }
            }
        },
        confirmButton = {
            TextButton(enabled = canGo, onClick = {
                onConfirm(CompressRequest(name.trim(), format, level.toInt(), if (usePw && pwOk) pw else null, if (split) volMb.toIntOrNull() ?: 0 else 0, verify))
            }) { Text("Créer", color = if (canGo) Nf.c.text else Nf.c.textFaint) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler", color = Nf.c.textDim) } },
    )
}

@Composable
fun CheckLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange, colors = CheckboxDefaults.colors(checkedColor = Nf.c.accent, uncheckedColor = Nf.c.textDim, checkmarkColor = androidx.compose.ui.graphics.Color.White))
        Text(label, color = Nf.c.text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Propriétés d'un élément, empreinte SHA-256 à la demande. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PropertiesSheet(item: FileItem, onDismiss: () -> Unit) {
    val a = app()
    val ctx = LocalContext.current
    var size by remember { mutableStateOf(item.size) }
    var count by remember { mutableStateOf(0) }
    var media by remember { mutableStateOf<String?>(null) }
    var hashUid by remember { mutableStateOf<Long?>(null) }
    val tasks by a.tasks.tasks.collectAsState()
    val hashTask = hashUid?.let { id -> tasks.firstOrNull { it.uid == id } }

    LaunchedEffect(item.path) {
        withContext(Dispatchers.IO) {
            val f = File(item.path)
            if (f.isDirectory) {
                var s = 0L; var n = 0
                f.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }.forEach { if (it.isFile) { s += it.length(); n++ } ; if (n % 500 == 0) { size = s; count = n } }
                size = s; count = n
            } else {
                media = runCatching {
                    when (item.kind) {
                        com.nothing.files.util.Kind.IMAGE -> {
                            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(item.path, o)
                            if (o.outWidth > 0) "${o.outWidth} × ${o.outHeight} px" else null
                        }
                        com.nothing.files.util.Kind.VIDEO, com.nothing.files.util.Kind.AUDIO -> {
                            val r = MediaMetadataRetriever()
                            try {
                                r.setDataSource(item.path)
                                val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                                val artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                                listOfNotNull(d?.let { formatDuration(it) }, if (w != null && h != null) "$w × $h" else null, artist).joinToString(" · ")
                            } finally { r.release() }
                        }
                        else -> null
                    }
                }.getOrNull()
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Nf.c.surface) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleLarge, color = Nf.c.text)
            Spacer(Modifier.height(16.dp))
            Prop("Type", kindLabel(item.kind) + if (!item.isDir) " · " + com.nothing.files.util.mimeOf(item.name) else "")
            Prop("Taille", formatSize(size) + if (!item.isDir) " (${"%,d".format(size).replace(',', ' ')} octets)" else " · $count fichier(s)")
            Prop("Emplacement", item.path.substringBeforeLast('/'), copyable = true)
            Prop("Modifié", formatDate(item.modified))
            media?.takeIf { it.isNotBlank() }?.let { Prop("Média", it) }
            if (a.repo.isRestricted(item.path)) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Warning, null, tint = Nf.c.accent, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                    Text("Emplacement protégé par Android : accès limité.", color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!item.isDir) {
                Spacer(Modifier.height(8.dp))
                when {
                    hashTask == null -> TextButton(onClick = { hashUid = a.tasks.hash(item.path) }) { Text("Calculer l'empreinte SHA-256", color = Nf.c.text) }
                    hashTask.state == TaskState.DONE -> {
                        val sha = hashTask.result?.optString("sha256") ?: ""
                        val crc = hashTask.result?.optString("crc32") ?: ""
                        Prop("SHA-256", sha, mono = true, copyable = true)
                        Prop("CRC32", crc, mono = true, copyable = true)
                    }
                    hashTask.active -> Text("Calcul… ${(hashTask.snap.fraction * 100).toInt()} %", color = Nf.c.textDim, modifier = Modifier.padding(vertical = 12.dp))
                    else -> Text(hashTask.message ?: "Échec", color = Nf.c.danger)
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = { copyToClipboard(ctx, "chemin", item.path) }) { Text("Copier le chemin", color = Nf.c.textDim) }
        }
    }
}

@Composable
private fun Prop(label: String, value: String, mono: Boolean = false, copyable: Boolean = false) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().then(if (copyable) Modifier.clickable { copyToClipboard(ctx, label, value) } else Modifier).padding(vertical = 7.dp)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = Nf.c.textDim)
        Spacer(Modifier.height(2.dp))
        Text(value, color = Nf.c.text, style = if (mono) MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyMedium)
    }
}

/** Aperçu texte en lecture seule (64 Ko max). */
@Composable
fun TextPreviewDialog(title: String, bytes: ByteArray, truncated: Boolean, onOpenWith: (() -> Unit)?, onDismiss: () -> Unit) {
    val text = remember(bytes) { String(bytes, Charsets.UTF_8).replace("\u0000", "·") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Nf.c.surface,
        title = { Text(title, color = Nf.c.text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Box(Modifier.heightIn(max = 440.dp).background(Nf.c.bg).padding(10.dp)) {
                Text(
                    text + if (truncated) "\n\n… (aperçu limité à 64 Ko)" else "",
                    color = Nf.c.text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer", color = Nf.c.text) } },
        dismissButton = { if (onOpenWith != null) TextButton(onClick = onOpenWith) { Text("Ouvrir avec…", color = Nf.c.textDim) } },
    )
}
