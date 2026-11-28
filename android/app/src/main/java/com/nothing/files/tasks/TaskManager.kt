package com.nothing.files.tasks

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.nothing.files.data.FileRepo
import com.nothing.files.data.Prefs
import com.nothing.files.engine.Engine
import com.nothing.files.engine.EngineException
import com.nothing.files.engine.NativeEngine
import com.nothing.files.engine.TaskSnapshot
import com.nothing.files.engine.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

enum class TaskKind(val verb: String) {
    COPY("Copie"), MOVE("Déplacement"), DELETE("Suppression"), TRASH("Mise à la corbeille"),
    EXTRACT("Extraction"), COMPRESS("Compression"), HASH("Empreinte"), TEST("Vérification"), ADD("Ajout à l'archive")
}

enum class TaskState { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

data class Failure(val path: String, val message: String)

data class TaskUi(
    val uid: Long,
    val kind: TaskKind,
    val title: String,
    val state: TaskState = TaskState.QUEUED,
    val snap: TaskSnapshot = TaskSnapshot(),
    val message: String? = null,
    val failures: List<Failure> = emptyList(),
    val skipped: List<String> = emptyList(),
    val result: JSONObject? = null,
    val startedAt: Long = System.currentTimeMillis(),
    val retry: (() -> Unit)? = null,
) {
    val active get() = state == TaskState.QUEUED || state == TaskState.RUNNING
}

/** Événement émis à la fin d'une tâche, pour rafraîchir les écrans concernés. */
data class TaskEvent(val task: TaskUi, val touchedDirs: List<String>)

class TaskManager(private val app: Context, private val prefs: Prefs, private val repo: FileRepo) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<List<TaskUi>>(emptyList())
    val tasks: StateFlow<List<TaskUi>> = _tasks.asStateFlow()
    private val _events = MutableSharedFlow<TaskEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<TaskEvent> = _events.asSharedFlow()

    private var semaphore = Semaphore(prefs.settings.value.maxParallelTasks.coerceIn(1, 4))
    private val nativeIds = HashMap<Long, Long>()
    private var nextUid = 1L

    fun setParallel(n: Int) { semaphore = Semaphore(n.coerceIn(1, 4)) }

    private fun mutate(uid: Long, f: (TaskUi) -> TaskUi) = _tasks.update { l -> l.map { if (it.uid == uid) f(it) else it } }

    fun cancel(uid: Long) {
        synchronized(nativeIds) { nativeIds[uid] }?.let { NativeEngine.taskCancel(it) }
        mutate(uid) { if (it.state == TaskState.QUEUED) it.copy(state = TaskState.CANCELLED, message = "Annulée avant démarrage") else it }
    }
    fun pause(uid: Long, paused: Boolean) { synchronized(nativeIds) { nativeIds[uid] }?.let { NativeEngine.taskPause(it, paused) } }
    fun clearFinished() = _tasks.update { l -> l.filter { it.active } }
    fun remove(uid: Long) = _tasks.update { l -> l.filter { it.uid != uid || it.active } }

    /**
     * Lance une opération native suivie : progression interrogée 4 fois/s,
     * annulation/pause relayées, limite d'écriture = espace libre de la destination.
     */
    private fun launch(
        kind: TaskKind,
        title: String,
        destForSpace: String?,
        touched: List<String>,
        retry: (() -> Unit)? = null,
        op: (Long) -> JSONObject?,
    ): Long {
        val uid = synchronized(this) { nextUid++ }
        _tasks.update { it + TaskUi(uid, kind, title, retry = retry) }
        ensureService()
        scope.launch {
            semaphore.withPermit {
                if (_tasks.value.firstOrNull { it.uid == uid }?.state == TaskState.CANCELLED) return@withPermit
                val nid = NativeEngine.taskCreate()
                synchronized(nativeIds) { nativeIds[uid] = nid }
                if (destForSpace != null) {
                    val free = repo.freeSpace(destForSpace)
                    if (free > 0) NativeEngine.taskSetWriteLimit(nid, (free - 8L * 1024 * 1024).coerceAtLeast(1))
                }
                mutate(uid) { it.copy(state = TaskState.RUNNING) }
                val poller: Job = scope.launch {
                    while (isActive) {
                        val s = Engine.snapshot(nid)
                        mutate(uid) { it.copy(snap = s) }
                        delay(250)
                    }
                }
                var fin: TaskUi
                try {
                    val res = op(nid)
                    val failures = res?.optJSONArray("failures")?.let { a ->
                        List(a.length()) { i -> a.getJSONObject(i).let { Failure(it.optString("path"), it.optString("message")) } }
                    } ?: emptyList()
                    val skipped = res?.optJSONArray("skipped")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
                    fin = _tasks.value.first { it.uid == uid }.copy(
                        state = TaskState.DONE,
                        snap = Engine.snapshot(nid),
                        result = res,
                        failures = failures,
                        skipped = skipped,
                        message = when {
                            failures.isNotEmpty() -> "Terminé avec ${failures.size} échec(s)"
                            skipped.isNotEmpty() -> "Terminé · ${skipped.size} élément(s) ignoré(s)"
                            else -> "Terminé"
                        },
                    )
                } catch (e: EngineException) {
                    fin = _tasks.value.first { it.uid == uid }.copy(
                        state = if (e.code == "CANCELLED") TaskState.CANCELLED else TaskState.FAILED,
                        snap = Engine.snapshot(nid),
                        message = e.userMessage(),
                    )
                } catch (t: Throwable) {
                    fin = _tasks.value.first { it.uid == uid }.copy(state = TaskState.FAILED, message = t.message ?: "Erreur inattendue")
                } finally {
                    poller.cancel()
                }
                mutate(uid) { fin }
                NativeEngine.taskRelease(nid)
                synchronized(nativeIds) { nativeIds.remove(uid) }
                prefs.addHistory("${System.currentTimeMillis()}|${kind.verb}|$title|${fin.state.name}")
                _events.tryEmit(TaskEvent(fin, touched))
            }
        }
        return uid
    }

    private fun ensureService() {
        runCatching { ContextCompat.startForegroundService(app, Intent(app, TaskService::class.java)) }
    }

    private fun label(paths: List<String>) =
        if (paths.size == 1) paths[0].substringAfterLast('/') else "${paths.size} éléments"

    // ---------------- Opérations publiques ----------------

    fun copy(src: List<String>, dest: String, policy: String): Long =
        launch(TaskKind.COPY, "${label(src)} → ${dest.substringAfterLast('/')}", dest, listOf(dest), { copy(src, dest, policy) }) {
            Engine.copy(it, src, dest, policy)
        }

    fun move(src: List<String>, dest: String, policy: String): Long =
        launch(TaskKind.MOVE, "${label(src)} → ${dest.substringAfterLast('/')}", dest, listOf(dest) + src.map { it.substringBeforeLast('/') }, { move(src, dest, policy) }) {
            Engine.move(it, src, dest, policy)
        }

    fun delete(src: List<String>): Long =
        launch(TaskKind.DELETE, label(src), null, src.map { it.substringBeforeLast('/') }) { Engine.delete(it, src) }

    fun trash(src: List<String>, trash: com.nothing.files.data.Trash): Long =
        launch(TaskKind.TRASH, label(src), null, src.map { it.substringBeforeLast('/') }) {
            val failed = trash.moveToTrash(src)
            JSONObject().put("failures", org.json.JSONArray(failed.map { p ->
                JSONObject().put("path", p).put("message", "Impossible de déplacer vers la corbeille")
            }))
        }

    fun extract(archive: String, dest: String, selection: List<String>, password: String?, createFolder: Boolean, policy: String): Long =
        launch(TaskKind.EXTRACT, archive.substringAfterLast('/'), dest, listOf(dest)) {
            Engine.extract(it, archive, dest, selection, policy, createFolder, password)
        }

    fun compress(src: List<String>, output: String, format: String, level: Int, password: String?, volumeSize: Long?, verify: Boolean): Long =
        launch(TaskKind.COMPRESS, output.substringAfterLast('/'), output.substringBeforeLast('/'), listOf(output.substringBeforeLast('/'))) {
            Engine.create(it, src, output, format, level, volumeSize, verify, password)
        }

    fun addToZip(archive: String, src: List<String>, level: Int, password: String?): Long =
        launch(TaskKind.ADD, archive.substringAfterLast('/'), archive.substringBeforeLast('/'), listOf(archive.substringBeforeLast('/'))) {
            Engine.zipAdd(it, archive, src, level, password); null
        }

    fun hash(path: String): Long = launch(TaskKind.HASH, path.substringAfterLast('/'), null, emptyList()) { Engine.hash(it, path) }

    fun test(archive: String, password: String?): Long =
        launch(TaskKind.TEST, archive.substringAfterLast('/'), null, emptyList()) { Engine.test(it, archive, password); null }
}
