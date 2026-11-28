package com.nothing.files.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nothing.files.tasks.TaskKind
import com.nothing.files.tasks.TaskState
import com.nothing.files.tasks.TaskUi
import com.nothing.files.ui.AppState
import com.nothing.files.ui.components.DotBar
import com.nothing.files.ui.components.DotMatrixText
import com.nothing.files.ui.components.EmptyState
import com.nothing.files.ui.components.SectionLabel
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.formatDate
import com.nothing.files.util.formatDuration
import com.nothing.files.util.formatSize
import com.nothing.files.util.formatSpeed

@Composable
fun TasksScreen(state: AppState) {
    val a = app()
    val tasks by a.tasks.tasks.collectAsState()
    val history by a.prefs.history.collectAsState()
    val active = tasks.filter { it.active }
    val done = tasks.filter { !it.active }.reversed()
    LazyColumn(Modifier.fillMaxSize().background(Nf.c.bg), contentPadding = PaddingValues(bottom = 110.dp)) {
        item { NfTopBar("Tâches", if (active.isEmpty()) "Aucune tâche en cours" else "${active.size} en cours", dotTitle = true, onBack = if (state.stack.size > 1) ({ state.pop() }) else null) {
            if (done.isNotEmpty()) TextButton(onClick = { a.tasks.clearFinished() }) { Text("Effacer", color = Nf.c.textDim) }
        } }
        if (tasks.isEmpty()) item { EmptyState("Rien en cours", "Copies, extractions et compressions apparaîtront ici avec leur progression.") }
        if (active.isNotEmpty()) item { SectionLabel("En cours") }
        items(active, key = { it.uid }) { t -> TaskCard(t, state) }
        if (done.isNotEmpty()) item { SectionLabel("Terminées") }
        items(done, key = { it.uid }) { t -> TaskCard(t, state) }
        if (history.isNotEmpty()) {
            item { SectionLabel("Historique", action = "Effacer", onAction = { a.prefs.clearHistory() }) }
            items(history.take(50)) { line ->
                val p = line.split('|')
                if (p.size >= 4) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Text(formatDate(p[0].toLongOrNull() ?: 0), color = Nf.c.textFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 12.dp))
                    Text("${p[1]} · ${p[2]}", color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(when (p[3]) { "DONE" -> "OK"; "CANCELLED" -> "annulée"; else -> "échec" },
                        color = if (p[3] == "FAILED") Nf.c.danger else Nf.c.textDim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun TaskCard(t: TaskUi, state: AppState) {
    val a = app()
    val c = Nf.c
    var details by remember { mutableStateOf(false) }
    val s = t.snap
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
            .background(c.surface, RoundedCornerShape(18.dp)).border(1.dp, c.line, RoundedCornerShape(18.dp)).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val dotColor = when (t.state) {
                TaskState.RUNNING -> if (s.paused) c.textDim else c.accent
                TaskState.FAILED -> c.danger
                TaskState.DONE -> c.text
                else -> c.textFaint
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(t.kind.verb.uppercase(), style = MaterialTheme.typography.labelSmall, color = c.textDim)
                Text(t.title, style = MaterialTheme.typography.titleMedium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (t.state == TaskState.RUNNING) {
                DotMatrixText("${(s.fraction * 100).toInt()}%", c.text, dot = 3.dp)
                IconButton(onClick = { a.tasks.pause(t.uid, !s.paused) }) {
                    Icon(if (s.paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (s.paused) "Reprendre" else "Mettre en pause", tint = c.text)
                }
            }
            if (t.active) IconButton(onClick = { a.tasks.cancel(t.uid) }) { Icon(Icons.Outlined.Close, "Annuler", tint = c.danger) }
            else IconButton(onClick = { a.tasks.remove(t.uid) }) { Icon(Icons.Outlined.Close, "Retirer de la liste", tint = c.textDim) }
        }
        if (t.state == TaskState.RUNNING || t.state == TaskState.QUEUED) {
            Spacer(Modifier.height(12.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val n = (maxWidth / 8.dp).toInt().coerceIn(16, 64)
                DotBar(s.fraction, c.accent, c.surfaceHigh, dots = n, dot = maxWidth / n)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                buildString {
                    if (t.state == TaskState.QUEUED) append("En attente d'un emplacement libre") else {
                        if (s.bytesTotal > 0) append("${formatSize(s.bytesDone)} / ${formatSize(s.bytesTotal)}")
                        if (s.itemsTotal > 0) append("  ·  ${s.itemsDone}/${s.itemsTotal} éléments")
                        if (s.bytesPerSec > 0 && !s.paused) append("  ·  ${formatSpeed(s.bytesPerSec)}")
                        s.etaMs?.let { if (!s.paused) append("  ·  ${formatDuration(it)} restantes") }
                        if (s.paused) append("  ·  en pause")
                    }
                },
                style = MaterialTheme.typography.bodySmall, color = c.textDim,
            )
            if (s.current.isNotEmpty()) Text(s.current.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall, color = c.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Spacer(Modifier.height(8.dp))
            Text(t.message ?: "", color = if (t.state == TaskState.FAILED) c.danger else c.textDim, style = MaterialTheme.typography.bodyMedium)
            val counts = listOfNotNull(
                "${s.itemsDone} terminé(s)".takeIf { s.itemsDone > 0 },
                "${s.itemsSkipped} ignoré(s)".takeIf { s.itemsSkipped > 0 },
                "${s.itemsFailed} en échec".takeIf { s.itemsFailed > 0 },
            )
            if (counts.isNotEmpty()) Text(counts.joinToString(" · "), color = c.textFaint, style = MaterialTheme.typography.bodySmall)
            if (t.kind == TaskKind.HASH && t.state == TaskState.DONE) {
                Text("SHA-256  " + (t.result?.optString("sha256") ?: ""), color = c.text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
            }
            Row {
                if (t.failures.isNotEmpty() || t.skipped.isNotEmpty()) TextButton(onClick = { details = !details }) { Text(if (details) "Masquer les détails" else "Détails", color = c.text) }
                if ((t.state == TaskState.FAILED || t.failures.isNotEmpty()) && t.retry != null) TextButton(onClick = { a.tasks.remove(t.uid); t.retry.invoke() }) { Text("Réessayer", color = c.text) }
                val dest = t.result?.optString("dest")?.takeIf { it.isNotEmpty() }
                    ?: t.result?.optJSONArray("files")?.optString(0)?.substringBeforeLast('/')
                if (t.state == TaskState.DONE && dest != null) TextButton(onClick = { state.openFolder(dest) }) { Text("Ouvrir le dossier", color = c.accent) }
            }
            if (details) {
                t.failures.take(100).forEach { f ->
                    Text("✕ ${f.path.substringAfterLast('/')} — ${f.message}", color = c.danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
                }
                t.skipped.take(100).forEach { p ->
                    Text("– ${p.substringAfterLast('/')} (ignoré)", color = c.textDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}
