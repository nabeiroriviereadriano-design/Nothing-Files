package com.nothing.files

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.nothing.files.ui.AppState
import com.nothing.files.ui.Screen
import com.nothing.files.ui.Tab
import com.nothing.files.ui.screens.ArchiveScreen
import com.nothing.files.ui.screens.CategoryScreen
import com.nothing.files.ui.screens.ExplorerScreen
import com.nothing.files.ui.screens.FavoritesScreen
import com.nothing.files.ui.screens.FileActionsHost
import com.nothing.files.ui.screens.HomeScreen
import com.nothing.files.ui.screens.PermissionScreen
import com.nothing.files.ui.screens.SearchScreen
import com.nothing.files.ui.screens.SettingsScreen
import com.nothing.files.ui.screens.TasksScreen
import com.nothing.files.ui.screens.TrashScreen
import com.nothing.files.ui.screens.rememberFileActions
import com.nothing.files.ui.screens.UpdateDialog
import com.nothing.files.ui.theme.LocalReduceMotion
import com.nothing.files.ui.theme.Nf
import com.nothing.files.ui.theme.NothingTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val app get() = application as NothingFilesApp
    private lateinit var state: AppState
    private var hasAccess by mutableStateOf(false)

    private val legacyPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { hasAccess = app.repo.hasAllFilesAccess() }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val home = app.prefs.settings.value.homeFolder.takeIf { it.isNotEmpty() && File(it).isDirectory } ?: app.repo.rootPath
        state = AppState(home)
        hasAccess = app.repo.hasAllFilesAccess()
        if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            val settings by app.prefs.settings.collectAsState()
            NothingTheme(settings) {
                if (!hasAccess) PermissionScreen(::requestAccess) else Root(state)
            }
        }
        handleIntent(intent)
        if (app.prefs.settings.value.autoUpdateCheck) lifecycleScope.launch { app.updater.check(silent = true) }
        // L'autorisation peut être accordée dans les réglages système puis retour à l'app.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { hasAccess = app.repo.hasAllFilesAccess() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            runCatching { startActivity(i) }.onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            legacyPerm.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    /** Ouverture d'archive (VIEW) et réception de fichiers (SEND). */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (intent.getBooleanExtra("open_tasks", false)) { state.selectTab(Tab.TASKS); return }
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.let { uri ->
                lifecycleScope.launch {
                    val path = withContext(Dispatchers.IO) { resolveToFile(uri, File(cacheDir, "incoming")) }
                    if (path != null) state.push(Screen.Archive(path)) else state.toast("Impossible d'ouvrir ce fichier.")
                }
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val uris: List<Uri> = if (intent.action == Intent.ACTION_SEND) {
                    listOfNotNull(if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                } else {
                    (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)) ?: emptyList()
                }
                if (uris.isEmpty()) return
                lifecycleScope.launch {
                    val dest = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Reçus")
                    val n = withContext(Dispatchers.IO) { dest.mkdirs(); uris.count { resolveToFile(it, dest) != null } }
                    state.toast("$n fichier(s) enregistré(s) dans Téléchargements/Reçus")
                    state.openFolder(dest.absolutePath)
                }
            }
        }
    }

    /** Copie un content:// dans [dir] (nom d'origine conservé) ; file:// est utilisé tel quel. */
    private fun resolveToFile(uri: Uri, dir: File): String? = runCatching {
        if (uri.scheme == "file") return@runCatching uri.path
        var name = "fichier"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { name = it.replace('/', '_') }
        }
        dir.mkdirs()
        var target = File(dir, name)
        var i = 1
        while (target.exists()) target = File(dir, "${name.substringBeforeLast('.')} (${i++})${if (name.contains('.')) "." + name.substringAfterLast('.') else ""}")
        val tmp = File(dir, ".${target.name}.nfpart")
        contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it, 256 * 1024) } }
        if (!tmp.renameTo(target)) error("rename")
        target.absolutePath
    }.getOrNull()
}

@Composable
private fun Root(state: AppState) {
    val c = Nf.c
    val reduce = LocalReduceMotion.current
    val fa = rememberFileActions(state) {}
    val a = app()
    BackHandler(enabled = state.stack.size > 1) { state.pop() }
    BackHandler(enabled = state.stack.size == 1 && state.tab != Tab.HOME && state.current !is Screen.Explorer) { state.selectTab(Tab.HOME) }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = state.current,
                    transitionSpec = { if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0)) else fadeIn(tween(140)) togetherWith fadeOut(tween(90)) },
                    contentKey = { s -> if (s is Screen.Explorer) "explorer" else s.toString() },
                    label = "screen",
                ) { s ->
                    when (s) {
                        Screen.Home -> HomeScreen(state, onOpenFile = { p -> fa.open(a.repo.toItem(File(p))) })
                        is Screen.Explorer -> ExplorerScreen(state, s.path)
                        is Screen.CategoryList -> CategoryScreen(state, s.cat)
                        is Screen.Archive -> ArchiveScreen(state, s.path)
                        is Screen.Search -> SearchScreen(state, s.root)
                        Screen.Favorites -> FavoritesScreen(state)
                        Screen.Trash -> TrashScreen(state)
                        Screen.Tasks -> TasksScreen(state)
                        Screen.Settings -> SettingsScreen(state)
                    }
                }
            }
        }
        val showNav = (state.current is Screen.Home || state.current is Screen.Tasks || (state.current is Screen.Explorer && state.clip == null)) && !(state.selectionActive && state.current is Screen.Explorer)
        if (showNav) Box(Modifier.align(Alignment.BottomCenter)) { BottomNav(state) }
        UpdateDialog()
        state.snackbar?.let { msg ->
            LaunchedEffect(msg) { delay(2800); if (state.snackbar == msg) state.snackbar = null }
            Snackbar(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 90.dp),
                containerColor = c.text, contentColor = c.bg,
            ) { Text(msg) }
        }
    }
    FileActionsHost(fa, state)
}

@Composable
private fun app(): NothingFilesApp = com.nothing.files.ui.screens.app()

/**
 * Barre de navigation flottante façon Nothing : pilule sombre, onglet actif
 * en cercle blanc, point rouge pour les tâches en cours.
 */
@Composable
private fun BottomNav(state: AppState) {
    val c = Nf.c
    val tasks by app().tasks.tasks.collectAsState()
    val running = tasks.count { it.active }
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(50)).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem(Icons.Outlined.Home, "Accueil", state.tab == Tab.HOME) { state.selectTab(Tab.HOME) }
            NavItem(Icons.Outlined.Folder, "Parcourir", state.tab == Tab.BROWSE) { state.selectTab(Tab.BROWSE) }
            NavItem(Icons.Outlined.TaskAlt, "Tâches", state.tab == Tab.TASKS, badge = running > 0) { state.selectTab(Tab.TASKS) }
        }
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, badge: Boolean = false, onClick: () -> Unit) {
    val c = Nf.c
    Row(
        Modifier.height(48.dp).clip(RoundedCornerShape(50)).background(if (selected) c.text else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = if (selected) 18.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Icon(icon, contentDescription = label, tint = if (selected) c.bg else c.textDim, modifier = Modifier.size(22.dp))
            if (badge) Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(c.accent))
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = c.bg)
        }
    }
}
