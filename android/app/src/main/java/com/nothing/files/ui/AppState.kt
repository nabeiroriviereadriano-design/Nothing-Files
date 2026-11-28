package com.nothing.files.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nothing.files.data.Category

sealed interface Screen {
    data object Home : Screen
    data class Explorer(val path: String) : Screen
    data class CategoryList(val cat: Category) : Screen
    data class Archive(val path: String, val displayName: String = path.substringAfterLast('/')) : Screen
    data class Search(val root: String) : Screen
    data object Favorites : Screen
    data object Trash : Screen
    data object Tasks : Screen
    data object Settings : Screen
}

enum class Tab { HOME, BROWSE, TASKS }

data class Clip(val paths: List<String>, val cut: Boolean)

/** État de navigation de l'application (pile simple, sans dépendance externe). */
class AppState(rootPath: String) {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    var tab by mutableStateOf(Tab.HOME)
    var clip by mutableStateOf<Clip?>(null)
    var explorerPath by mutableStateOf(rootPath)
    var snackbar by mutableStateOf<String?>(null)
    /** Vrai quand un écran affiche sa barre de sélection (la navigation se masque). */
    var selectionActive by mutableStateOf(false)

    val current: Screen get() = stack.last()

    fun push(s: Screen) {
        if (s is Screen.Explorer) explorerPath = s.path
        stack.add(s)
    }

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun replaceTop(s: Screen) {
        stack[stack.lastIndex] = s
    }

    fun selectTab(t: Tab) {
        tab = t
        stack.clear()
        stack.add(
            when (t) {
                Tab.HOME -> Screen.Home
                Tab.BROWSE -> Screen.Explorer(explorerPath)
                Tab.TASKS -> Screen.Tasks
            }
        )
    }

    fun openFolder(path: String) {
        explorerPath = path
        tab = Tab.BROWSE
        if (current is Screen.Explorer) replaceTop(Screen.Explorer(path)) else push(Screen.Explorer(path))
    }

    fun toast(msg: String) { snackbar = msg }
}
