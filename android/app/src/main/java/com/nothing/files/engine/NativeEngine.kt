package com.nothing.files.engine

/**
 * Pont JNI vers le moteur Rust (libnf_engine.so).
 * Toutes les fonctions sont bloquantes : à appeler depuis Dispatchers.IO.
 * Les résultats sont des JSON {"ok":true,"data":…} / {"ok":false,"code":…,"message":…}.
 */
object NativeEngine {
    val loaded: Boolean = try {
        System.loadLibrary("nf_engine"); true
    } catch (t: Throwable) {
        false
    }

    @JvmStatic external fun capabilities(): String
    @JvmStatic external fun taskCreate(): Long
    @JvmStatic external fun taskCancel(id: Long)
    @JvmStatic external fun taskPause(id: Long, paused: Boolean)
    @JvmStatic external fun taskSetWriteLimit(id: Long, bytes: Long)
    @JvmStatic external fun taskRelease(id: Long)
    @JvmStatic external fun taskSnapshot(id: Long): String
    @JvmStatic external fun detectFormat(path: String): String
    @JvmStatic external fun listArchive(path: String, password: String?): String
    @JvmStatic external fun extract(id: Long, path: String, optsJson: String, password: String?): String
    @JvmStatic external fun create(id: Long, optsJson: String, password: String?): String
    @JvmStatic external fun zipAdd(id: Long, archive: String, sourcesJson: String, level: Int, password: String?): String
    @JvmStatic external fun testArchive(id: Long, path: String, password: String?): String
    @JvmStatic external fun readEntry(path: String, entry: String, password: String?, max: Long): ByteArray?
    @JvmStatic external fun hash(id: Long, path: String): String
    @JvmStatic external fun copy(id: Long, sourcesJson: String, dest: String, policy: String): String
    @JvmStatic external fun move(id: Long, sourcesJson: String, dest: String, policy: String): String
    @JvmStatic external fun delete(id: Long, sourcesJson: String): String
    @JvmStatic external fun cleanupPartials(dir: String): Int
    @JvmStatic external fun exportLogs(): String
}
