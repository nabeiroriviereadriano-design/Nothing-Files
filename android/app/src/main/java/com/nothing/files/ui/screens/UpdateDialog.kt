package com.nothing.files.ui.screens

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nothing.files.ui.components.DotBar
import com.nothing.files.ui.components.DotMatrixText
import com.nothing.files.ui.theme.Nf
import com.nothing.files.update.UpdateState
import com.nothing.files.util.formatSize
import kotlinx.coroutines.launch

/** Dialogue global de mise à jour (GitHub Releases). */
@Composable
fun UpdateDialog() {
    val a = app()
    val up = a.updater
    val st by up.state.collectAsState()
    val scope = rememberCoroutineScope()
    val c = Nf.c
    val show = st is UpdateState.Available || st is UpdateState.Downloading || st is UpdateState.Ready ||
        st is UpdateState.Error || st is UpdateState.UpToDate
    if (!show) return
    AlertDialog(
        onDismissRequest = { up.dismiss() },
        containerColor = c.surface,
        title = {
            Column {
                DotMatrixText("MAJ", c.accent, dot = 3.dp)
                Spacer(Modifier.height(10.dp))
                Text(
                    when (val s = st) {
                        is UpdateState.Available -> "Version ${s.release.version} disponible"
                        is UpdateState.Downloading -> "Téléchargement…"
                        is UpdateState.Ready -> "Prête à installer"
                        is UpdateState.UpToDate -> "Vous êtes à jour"
                        is UpdateState.Error -> "Mise à jour impossible"
                        else -> ""
                    },
                    color = c.text,
                )
            }
        },
        text = {
            Column {
                Text("Version installée : ${up.currentVersion}", color = c.textDim, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                when (val s = st) {
                    is UpdateState.Available -> {
                        Text("Taille : ${formatSize(s.release.apkSize)}", color = c.textDim, style = MaterialTheme.typography.bodySmall)
                        if (s.release.notes.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Text(s.release.notes, color = c.text, style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()))
                        }
                    }
                    is UpdateState.Downloading -> {
                        val f = if (s.total > 0) s.done.toFloat() / s.total else 0f
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val n = (maxWidth / 9.dp).toInt().coerceIn(12, 40)
                            DotBar(f, c.accent, c.surfaceHigh, dots = n, dot = maxWidth / n)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("${formatSize(s.done)} / ${formatSize(s.total)}", color = c.textDim, style = MaterialTheme.typography.bodySmall)
                    }
                    is UpdateState.Ready -> Text(
                        if (up.canInstall()) "Android va vous demander de confirmer l'installation. Vos réglages et favoris sont conservés."
                        else "Autorisez d'abord Nothing Files à installer des applications, puis revenez ici.",
                        color = c.text, style = MaterialTheme.typography.bodyMedium,
                    )
                    is UpdateState.Error -> Text(s.message, color = c.danger, style = MaterialTheme.typography.bodyMedium)
                    else -> {}
                }
            }
        },
        confirmButton = {
            when (val s = st) {
                is UpdateState.Available -> TextButton(onClick = { scope.launch { up.download(s.release) } }) { Text("Télécharger", color = c.accent) }
                is UpdateState.Ready -> TextButton(onClick = { if (up.canInstall()) up.install(s.apk) else up.openInstallPermission() }) {
                    Text(if (up.canInstall()) "Installer" else "Autoriser", color = c.accent)
                }
                is UpdateState.Downloading -> {}
                else -> TextButton(onClick = { up.dismiss() }) { Text("OK", color = c.text) }
            }
        },
        dismissButton = {
            if (st is UpdateState.Available || st is UpdateState.Ready) TextButton(onClick = { up.dismiss() }) { Text("Plus tard", color = c.textDim) }
        },
    )
}
