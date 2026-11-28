package com.nothing.files.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.nothing.files.BuildConfig
import com.nothing.files.util.uriFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Release(val version: String, val code: Int, val notes: String, val apkUrl: String, val apkSize: Long, val pageUrl: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val done: Long, val total: Long) : UpdateState
    data class Ready(val release: Release, val apk: File) : UpdateState
    data class Error(val message: String) : UpdateState
}

/**
 * Mises à jour via les releases GitHub du dépôt.
 * Seules requêtes réseau de l'application : lecture de l'API GitHub et
 * téléchargement de l'APK. Android vérifie que la signature est identique
 * à la version installée avant d'accepter la mise à jour.
 */
class Updater(private val context: Context) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val currentVersion: String = BuildConfig.VERSION_NAME
    private val currentCode: Int = BuildConfig.VERSION_CODE

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "NothingFiles/$currentVersion")
            instanceFollowRedirects = true
        }

    /** Le numéro de build est encodé dans le tag : v1.0.<code>. */
    private fun codeOf(tag: String): Int = tag.substringAfterLast('.').filter { it.isDigit() }.toIntOrNull() ?: 0

    suspend fun check(silent: Boolean = false): UpdateState = withContext(Dispatchers.IO) {
        if (_state.value is UpdateState.Downloading) return@withContext _state.value
        if (!silent) _state.value = UpdateState.Checking
        val result: UpdateState = try {
            val c = open("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest")
            if (c.responseCode == 404) UpdateState.UpToDate
            else if (c.responseCode != 200) UpdateState.Error("GitHub a répondu ${c.responseCode}. Réessayez plus tard.")
            else {
                val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val tag = o.optString("tag_name")
                val assets = o.optJSONArray("assets")
                var apk: JSONObject? = null
                for (i in 0 until (assets?.length() ?: 0)) {
                    val a = assets!!.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { apk = a; break }
                }
                val code = codeOf(tag)
                if (apk == null || code <= currentCode) UpdateState.UpToDate
                else UpdateState.Available(
                    Release(
                        version = tag.removePrefix("v"),
                        code = code,
                        notes = o.optString("body").take(2000),
                        apkUrl = apk.optString("browser_download_url"),
                        apkSize = apk.optLong("size"),
                        pageUrl = o.optString("html_url"),
                    )
                )
            }
        } catch (e: Exception) {
            UpdateState.Error("Pas de connexion à GitHub.")
        }
        // Une vérification silencieuse n'affiche ni erreur ni « à jour ».
        if (!silent || result is UpdateState.Available) _state.value = result
        result
    }

    suspend fun download(r: Release) = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val part = File(dir, "update.apk.part")
        val apk = File(dir, "NothingFiles-${r.version}.apk")
        try {
            _state.value = UpdateState.Downloading(r, 0, r.apkSize)
            val c = open(r.apkUrl)
            c.setRequestProperty("Accept", "application/octet-stream")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: r.apkSize
            var done = 0L
            var last = 0L
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - last > 256 * 1024) { last = done; _state.value = UpdateState.Downloading(r, done, total) }
                    }
                }
            }
            if (total > 0 && done != total) error("téléchargement incomplet")
            if (!part.renameTo(apk)) error("écriture impossible")
            _state.value = UpdateState.Ready(r, apk)
        } catch (e: Exception) {
            part.delete()
            _state.value = UpdateState.Error("Téléchargement interrompu. Aucun fichier incomplet n'a été conservé.")
        }
    }

    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Lance l'installeur Android ; il s'installe par-dessus (même signature). */
    fun install(apk: File) {
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriFor(context, apk), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
    }

    fun dismiss() { if (_state.value !is UpdateState.Downloading) _state.value = UpdateState.Idle }
}
