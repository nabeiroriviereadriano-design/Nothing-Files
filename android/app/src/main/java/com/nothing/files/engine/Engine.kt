package com.nothing.files.engine

import org.json.JSONArray
import org.json.JSONObject

/** Erreur du moteur, avec un code stable et un message lisible. */
class EngineException(val code: String, override val message: String) : Exception(message)

data class ArchiveEntry(
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val packedSize: Long?,
    val mtime: Long?,
    val encrypted: Boolean,
    val isLink: Boolean,
) {
    val name: String get() = path.substringAfterLast('/')
    val parent: String get() = path.substringBeforeLast('/', "")
}

data class ArchiveListing(
    val format: String,
    val entries: List<ArchiveEntry>,
    val totalSize: Long,
    val totalPacked: Long?,
    val encrypted: Boolean,
    val volumes: List<String>,
)

data class TaskSnapshot(
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val itemsDone: Long = 0,
    val itemsTotal: Long = 0,
    val itemsSkipped: Long = 0,
    val itemsFailed: Long = 0,
    val current: String = "",
    val bytesPerSec: Long = 0,
    val etaMs: Long? = null,
    val paused: Boolean = false,
) {
    val fraction: Float
        get() = when {
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            itemsTotal > 0 -> (itemsDone.toFloat() / itemsTotal).coerceIn(0f, 1f)
            else -> 0f
        }
}

data class Capabilities(
    val read: List<String>,
    val create: List<String>,
    val passwordCreate: List<String>,
    val version: String,
)

/** Enveloppe typée au-dessus de [NativeEngine]. */
object Engine {

    val available get() = NativeEngine.loaded

    private fun unwrap(json: String): Any? {
        val o = JSONObject(json)
        if (o.optBoolean("ok")) return o.opt("data")
        throw EngineException(o.optString("code", "IO"), o.optString("message", "Erreur inconnue"))
    }

    private fun JSONObject.optLongOrNull(k: String): Long? = if (isNull(k) || !has(k)) null else optLong(k)

    fun capabilities(): Capabilities {
        val d = unwrap(NativeEngine.capabilities()) as JSONObject
        fun list(k: String) = d.optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
        return Capabilities(list("read"), list("create"), list("password_create"), d.optString("version"))
    }

    fun detect(path: String): String? = unwrap(NativeEngine.detectFormat(path)) as? String

    fun list(path: String, password: String?): ArchiveListing {
        val d = unwrap(NativeEngine.listArchive(path, password)) as JSONObject
        val arr = d.getJSONArray("entries")
        val entries = ArrayList<ArchiveEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            entries += ArchiveEntry(
                path = e.getString("path"),
                isDir = e.optBoolean("is_dir"),
                size = e.optLong("size"),
                packedSize = e.optLongOrNull("packed_size"),
                mtime = e.optLongOrNull("mtime"),
                encrypted = e.optBoolean("encrypted"),
                isLink = e.optBoolean("is_link"),
            )
        }
        val vols = d.optJSONArray("volumes")
        return ArchiveListing(
            format = d.optString("format"),
            entries = entries,
            totalSize = d.optLong("total_size"),
            totalPacked = d.optLongOrNull("total_packed"),
            encrypted = d.optBoolean("encrypted"),
            volumes = vols?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
        )
    }

    fun snapshot(id: Long): TaskSnapshot {
        val d = runCatching { unwrap(NativeEngine.taskSnapshot(id)) as JSONObject }.getOrNull()
            ?: return TaskSnapshot()
        return TaskSnapshot(
            bytesDone = d.optLong("bytes_done"),
            bytesTotal = d.optLong("bytes_total"),
            itemsDone = d.optLong("items_done"),
            itemsTotal = d.optLong("items_total"),
            itemsSkipped = d.optLong("items_skipped"),
            itemsFailed = d.optLong("items_failed"),
            current = d.optString("current"),
            bytesPerSec = d.optLong("bytes_per_sec"),
            etaMs = d.optLongOrNull("eta_ms"),
            paused = d.optBoolean("paused"),
        )
    }

    fun paths(list: List<String>): String = JSONArray(list).toString()

    fun extract(id: Long, archive: String, dest: String, selection: List<String>, policy: String, createFolder: Boolean, password: String?): JSONObject {
        val opts = JSONObject()
            .put("dest", dest)
            .put("selection", JSONArray(selection))
            .put("policy", policy)
            .put("create_folder", createFolder)
        return unwrap(NativeEngine.extract(id, archive, opts.toString(), password)) as JSONObject
    }

    fun create(id: Long, sources: List<String>, output: String, format: String, level: Int, volumeSize: Long?, verify: Boolean, password: String?): JSONObject {
        val opts = JSONObject()
            .put("sources", JSONArray(sources))
            .put("output", output)
            .put("format", format)
            .put("level", level)
            .put("verify", verify)
            .put("policy", "rename")
        if (volumeSize != null && volumeSize > 0) opts.put("volume_size", volumeSize)
        return unwrap(NativeEngine.create(id, opts.toString(), password)) as JSONObject
    }

    fun test(id: Long, path: String, password: String?) { unwrap(NativeEngine.testArchive(id, path, password)) }
    fun hash(id: Long, path: String): JSONObject = unwrap(NativeEngine.hash(id, path)) as JSONObject
    fun copy(id: Long, src: List<String>, dest: String, policy: String): JSONObject = unwrap(NativeEngine.copy(id, paths(src), dest, policy)) as JSONObject
    fun move(id: Long, src: List<String>, dest: String, policy: String): JSONObject = unwrap(NativeEngine.move(id, paths(src), dest, policy)) as JSONObject
    fun delete(id: Long, src: List<String>): JSONObject = unwrap(NativeEngine.delete(id, paths(src))) as JSONObject
    fun zipAdd(id: Long, archive: String, src: List<String>, level: Int, password: String?) { unwrap(NativeEngine.zipAdd(id, archive, paths(src), level, password)) }
}

/** Messages d'erreur compréhensibles (cahier des charges §14). */
fun EngineException.userMessage(): String = when (code) {
    "CANCELLED" -> "Opération annulée. Aucun fichier incomplet n'a été conservé."
    "PASSWORD_REQUIRED" -> "Cette archive est protégée par un mot de passe."
    "WRONG_PASSWORD" -> "Mot de passe incorrect. Aucune donnée n'a été modifiée."
    "CORRUPT" -> "L'archive est corrompue, tronquée ou incomplète. $message"
    "UNSUPPORTED" -> "Format non pris en charge. $message"
    "UNSAFE_PATH" -> "Chemin dangereux bloqué pour protéger vos fichiers."
    "MISSING_VOLUME" -> "Un volume de l'archive est manquant : $message. Placez tous les volumes dans le même dossier."
    "NO_SPACE" -> "Espace de stockage insuffisant. Les fichiers partiels ont été supprimés."
    "NOT_FOUND" -> "Élément introuvable : il a peut-être été déplacé ou supprimé."
    "PERMISSION_DENIED" -> "Accès refusé à cet emplacement. Vérifiez l'autorisation d'accès aux fichiers."
    else -> message
}
