package com.nothing.files.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nothing.files.data.Density
import com.nothing.files.data.SortBy
import com.nothing.files.data.ThemeMode
import com.nothing.files.engine.Engine
import com.nothing.files.engine.NativeEngine
import com.nothing.files.ui.AppState
import com.nothing.files.ui.components.ConfirmDialog
import com.nothing.files.ui.components.Pill
import com.nothing.files.ui.components.SectionLabel
import com.nothing.files.ui.dialogs.FolderPickerDialog
import com.nothing.files.ui.theme.Nf
import com.nothing.files.util.copyToClipboard
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(state: AppState) {
    val a = app()
    val ctx = LocalContext.current
    val s by a.prefs.settings.collectAsState()
    var pickHome by remember { mutableStateOf(false) }
    var pickExtract by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf(false) }
    val caps = remember { runCatching { Engine.capabilities() }.getOrNull() }

    LazyColumn(Modifier.fillMaxSize().background(Nf.c.bg), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { NfTopBar("Paramètres", null, dotTitle = true, onBack = { state.pop() }) }

        item { SectionLabel("Apparence") }
        item { Choice("Thème", listOf(ThemeMode.DARK to "Sombre", ThemeMode.LIGHT to "Clair", ThemeMode.SYSTEM to "Système"), s.theme) { v -> a.prefs.update { it.copy(theme = v) } } }
        item { Toggle("Accent rouge", "Couleur d'accent pour les actions importantes", s.redAccent) { v -> a.prefs.update { it.copy(redAccent = v) } } }
        item { Choice("Densité", listOf(Density.COMPACT to "Compacte", Density.STANDARD to "Standard", Density.COMFORTABLE to "Confortable"), s.density) { v -> a.prefs.update { it.copy(density = v) } } }
        item { Toggle("Vue grille par défaut", null, s.gridDefault) { v -> a.prefs.update { it.copy(gridDefault = v) } } }
        item { Toggle("Réduire les animations", null, s.reduceMotion) { v -> a.prefs.update { it.copy(reduceMotion = v) } } }
        item { Toggle("Miniatures", "Aperçus des images et vidéos", s.thumbnails) { v -> a.prefs.update { it.copy(thumbnails = v) } } }

        item { SectionLabel("Explorateur") }
        item { Toggle("Fichiers cachés", null, s.showHidden) { v -> a.prefs.update { it.copy(showHidden = v) } } }
        item { Toggle("Extensions", null, s.showExtensions) { v -> a.prefs.update { it.copy(showExtensions = v) } } }
        item { Choice("Tri par défaut", listOf(SortBy.NAME to "Nom", SortBy.DATE to "Date", SortBy.SIZE to "Taille", SortBy.TYPE to "Type"), s.sortBy) { v -> a.prefs.update { it.copy(sortBy = v) } } }
        item { Toggle("Ordre croissant", null, s.sortAsc) { v -> a.prefs.update { it.copy(sortAsc = v) } } }
        item { Line("Dossier d'accueil", s.homeFolder.ifEmpty { "Stockage interne" }) { pickHome = true } }
        item { Toggle("Confirmer avant suppression", null, s.confirmDelete) { v -> a.prefs.update { it.copy(confirmDelete = v) } } }
        item { Toggle("Utiliser la corbeille", "Sinon, suppression définitive", s.useTrash) { v -> a.prefs.update { it.copy(useTrash = v) } } }

        item { SectionLabel("Archives") }
        item { Line("Destination d'extraction", s.extractDest.ifEmpty { "Dossier de l'archive" }) { pickExtract = true } }
        item { Toggle("Créer un dossier à l'extraction", "Au nom de l'archive", s.extractCreateFolder) { v -> a.prefs.update { it.copy(extractCreateFolder = v) } } }
        item { Choice("En cas de conflit", listOf("rename" to "Renommer", "skip" to "Ignorer", "overwrite" to "Remplacer"), s.conflictPolicy) { v -> a.prefs.update { it.copy(conflictPolicy = v) } } }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                Text("Niveau de compression par défaut · ${s.compressionLevel}", color = Nf.c.text)
                Slider(s.compressionLevel.toFloat(), { v -> a.prefs.update { it.copy(compressionLevel = v.toInt()) } }, valueRange = 0f..9f, steps = 8,
                    colors = SliderDefaults.colors(thumbColor = Nf.c.text, activeTrackColor = Nf.c.text, inactiveTrackColor = Nf.c.line))
            }
        }
        item { Toggle("Vérifier après création", null, s.verifyAfterCreate) { v -> a.prefs.update { it.copy(verifyAfterCreate = v) } } }
        item { Choice("Taille de volume par défaut", listOf(0 to "Aucune", 100 to "100 Mo", 700 to "700 Mo", 4000 to "4 Go"), s.defaultVolumeMb) { v -> a.prefs.update { it.copy(defaultVolumeMb = v) } } }
        item {
            Choice("Tâches simultanées", listOf(1 to "1", 2 to "2", 3 to "3", 4 to "4"), s.maxParallelTasks) { v ->
                a.prefs.update { it.copy(maxParallelTasks = v) }; a.tasks.setParallel(v)
            }
        }
        item {
            Text("Le mot de passe d'une archive est demandé à chaque utilisation ; il n'est jamais enregistré.",
                color = Nf.c.textFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }

        item { SectionLabel("Confidentialité") }
        item {
            Line("Accès à tous les fichiers", if (a.repo.hasAllFilesAccess()) "Accordé · toucher pour gérer ou retirer" else "Non accordé") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
        item { Line("Effacer l'historique et les fichiers temporaires", "Récents, recherches, opérations, aperçus") { confirmClear = true } }
        item {
            Line("Exporter le journal technique", "Anonymisé : aucun nom de fichier, contenu ni mot de passe") {
                val log = if (NativeEngine.loaded) NativeEngine.exportLogs() else ""
                copyToClipboard(ctx, "journal", log.ifEmpty { "(journal vide)" })
                state.toast("Journal copié dans le presse-papiers")
            }
        }

        item {
            Line("Désinstaller Nothing Files", "Vide la corbeille interne puis lance la désinstallation Android") { confirmUninstall = true }
        }

        item { SectionLabel("Mises à jour") }
        item {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Line("Rechercher une mise à jour", "Version installée : ${a.updater.currentVersion} · source : GitHub Releases") {
                scope.launch { a.updater.check(silent = false) }
            }
        }
        item { Toggle("Vérifier au démarrage", "Seule connexion réseau de l'app ; aucun fichier n'est envoyé", s.autoUpdateCheck) { v -> a.prefs.update { it.copy(autoUpdateCheck = v) } } }

        item { SectionLabel("À propos") }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                Text("Nothing Files ${a.updater.currentVersion} · moteur ${caps?.version ?: "non chargé"}", color = Nf.c.text)
                Text("Lecture : " + (caps?.read?.joinToString(", ") { it.replace("seven_z", "7z").replace('_', '.') } ?: "—"), color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall)
                Text("Création : " + (caps?.create?.joinToString(", ") { it.replace("seven_z", "7z").replace('_', '.') } ?: "—"), color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall)
                Text("Mot de passe : ZIP (AES-256), 7z (AES-256). Création RAR et ISO non prises en charge.", color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall)
                Text("Application inspirée de l'esthétique Nothing OS ; projet indépendant, non affilié à Nothing Technology.", color = Nf.c.textFaint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }

    if (pickHome) FolderPickerDialog(s.homeFolder.ifEmpty { a.repo.rootPath }, "Dossier d'accueil", { pickHome = false }) { p -> pickHome = false; a.prefs.update { it.copy(homeFolder = p) } }
    if (pickExtract) FolderPickerDialog(s.extractDest.ifEmpty { a.repo.rootPath }, "Destination d'extraction", { pickExtract = false }) { p -> pickExtract = false; a.prefs.update { it.copy(extractDest = p) } }
    if (confirmUninstall) UninstallDialog { confirmUninstall = false }
    if (confirmClear) ConfirmDialog("Effacer l'historique ?", "Les fichiers récents, l'historique des recherches et des opérations ainsi que les aperçus temporaires seront effacés. Vos fichiers ne sont pas touchés.", "Effacer",
        onDismiss = { confirmClear = false }) {
        a.prefs.clearHistory()
        File(ctx.cacheDir, "preview").deleteRecursively()
        File(ctx.cacheDir, "incoming").deleteRecursively()
        state.toast("Historique effacé")
    }
}

@Composable
private fun UninstallDialog(onDismiss: () -> Unit) {
    val a = app()
    val ctx = LocalContext.current
    val trashCount = remember { runCatching { a.trash.items().size }.getOrDefault(0) }
    ConfirmDialog(
        "Désinstaller Nothing Files ?",
        "La corbeille interne (dossier .NothingFilesTrash, $trashCount élément(s)) sera supprimée définitivement, puis Android vous demandera de confirmer la désinstallation. Vos autres fichiers ne sont pas touchés.",
        "Désinstaller", destructive = true, onDismiss = onDismiss,
    ) {
        File(a.repo.rootPath, ".NothingFilesTrash").deleteRecursively()
        File(ctx.cacheDir, "preview").deleteRecursively()
        File(ctx.cacheDir, "incoming").deleteRecursively()
        ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun Toggle(title: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    val c = Nf.c
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, color = c.textDim, style = MaterialTheme.typography.bodySmall)
        }
        Switch(value, onChange, colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = c.accent, uncheckedThumbColor = c.textDim, uncheckedTrackColor = c.surfaceHigh, uncheckedBorderColor = c.line,
        ))
    }
}

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text(title, color = Nf.c.text, style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, l) -> Pill(l, v == value) { onChange(v) } }
        }
    }
}

@Composable
private fun Line(title: String, sub: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(title, color = Nf.c.text, style = MaterialTheme.typography.bodyLarge)
        Text(sub, color = Nf.c.textDim, style = MaterialTheme.typography.bodySmall)
    }
}
