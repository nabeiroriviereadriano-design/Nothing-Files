package com.nothing.files

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.nothing.files.data.FileRepo
import com.nothing.files.data.Prefs
import com.nothing.files.data.Trash
import com.nothing.files.engine.NativeEngine
import com.nothing.files.tasks.TaskManager
import java.io.File

class NothingFilesApp : Application(), ImageLoaderFactory {
    lateinit var prefs: Prefs
        private set
    lateinit var repo: FileRepo
        private set
    lateinit var tasks: TaskManager
        private set
    val trash: Trash by lazy { Trash(repo.rootPath) }
    val updater: com.nothing.files.update.Updater by lazy { com.nothing.files.update.Updater(this) }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        repo = FileRepo(this)
        tasks = TaskManager(this, prefs, repo)
        // Nettoyage des fichiers temporaires laissés par un arrêt brutal.
        Thread {
            if (NativeEngine.loaded) {
                NativeEngine.cleanupPartials(cacheDir.absolutePath)
            }
            File(cacheDir, "incoming").listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.deleteRecursively() }
        }.start()
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(VideoFrameDecoder.Factory()) }
        .crossfade(false)
        .respectCacheHeaders(false)
        .build()
}
