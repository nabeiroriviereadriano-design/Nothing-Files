package com.nothing.files.tasks

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.nothing.files.MainActivity
import com.nothing.files.NothingFilesApp
import com.nothing.files.util.formatSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/** Service de premier plan : garde les tâches en vie en arrière-plan et affiche leur progression. */
class TaskService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val channel = "tasks"
    private val notifId = 42

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(channel, "Tâches en cours", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("done", "Tâches terminées", NotificationManager.IMPORTANCE_DEFAULT))
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, notifId, build("Préparation…", 0, true), type)
        val tm = (application as NothingFilesApp).tasks
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        scope.launch {
            tm.tasks.sample(500).collectLatest { list ->
                val active = list.filter { it.active }
                if (active.isEmpty()) {
                    val last = list.lastOrNull()
                    if (last != null) notifyDone(last)
                    ServiceCompat.stopForeground(this@TaskService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collectLatest
                }
                val t = active.first()
                val pct = (t.snap.fraction * 100).toInt()
                val text = buildString {
                    append(t.kind.verb).append(" · ").append(t.title)
                    if (active.size > 1) append("  (+${active.size - 1})")
                }
                val sub = if (t.snap.bytesPerSec > 0) "$pct % · ${formatSpeed(t.snap.bytesPerSec)}" else "$pct %"
                getSystemService(NotificationManager::class.java).notify(notifId, build(text, pct, t.snap.bytesTotal == 0L && t.snap.itemsTotal == 0L, sub))
            }
        }
        return START_NOT_STICKY
    }

    private fun contentIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).putExtra("open_tasks", true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun build(title: String, pct: Int, indeterminate: Boolean, sub: String? = null) =
        NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(sub)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, pct, indeterminate)
            .setContentIntent(contentIntent())
            .build()

    private fun notifyDone(t: TaskUi) {
        val n = NotificationCompat.Builder(this, "done")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("${t.kind.verb} · ${t.title}")
            .setContentText(t.message)
            .setAutoCancel(true)
            .setContentIntent(contentIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(t.uid.toInt() + 1000, n)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
