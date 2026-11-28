package com.nothing.files.util

import android.webkit.MimeTypeMap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val units = arrayOf("o", "Ko", "Mo", "Go", "To")

fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes o"
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return if (v >= 100) String.format(Locale.FRANCE, "%.0f %s", v, units[i])
    else String.format(Locale.FRANCE, "%.1f %s", v, units[i])
}

fun formatSpeed(bps: Long) = formatSize(bps) + "/s"

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> "${s} s"
        s < 3600 -> "${s / 60} min ${s % 60} s"
        else -> "${s / 3600} h ${(s % 3600) / 60} min"
    }
}

private val dateFmt = SimpleDateFormat("d MMM yyyy · HH:mm", Locale.FRANCE)
fun formatDate(millis: Long): String = if (millis <= 0) "—" else dateFmt.format(Date(millis))

fun extensionOf(name: String): String {
    val n = name.lowercase()
    for (multi in listOf(".tar.gz", ".tar.bz2", ".tar.xz")) if (n.endsWith(multi)) return multi.drop(1)
    return n.substringAfterLast('.', "")
}

fun mimeOf(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
        "7z" -> "application/x-7z-compressed"
        "rar" -> "application/vnd.rar"
        "xz" -> "application/x-xz"
        "bz2" -> "application/x-bzip2"
        else -> "*/*"
    }
}

enum class Kind { FOLDER, IMAGE, VIDEO, AUDIO, DOCUMENT, ARCHIVE, APK, TEXT, OTHER }

private val archiveExt = setOf("zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "tar.gz", "tar.bz2", "tar.xz", "001", "jar")
private val textExt = setOf("txt", "md", "log", "json", "xml", "csv", "ini", "cfg", "conf", "yml", "yaml", "kt", "java", "rs", "py", "js", "ts", "html", "css", "sh", "toml", "properties", "srt")
private val docExt = setOf("pdf", "doc", "docx", "odt", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "rtf", "epub")

fun kindOf(name: String, isDir: Boolean): Kind {
    if (isDir) return Kind.FOLDER
    val ext = extensionOf(name)
    if (ext in archiveExt) return Kind.ARCHIVE
    if (ext == "apk") return Kind.APK
    if (ext in textExt) return Kind.TEXT
    if (ext in docExt) return Kind.DOCUMENT
    val mime = mimeOf(name)
    return when {
        mime.startsWith("image/") -> Kind.IMAGE
        mime.startsWith("video/") -> Kind.VIDEO
        mime.startsWith("audio/") -> Kind.AUDIO
        else -> Kind.OTHER
    }
}

fun isArchiveName(name: String) = kindOf(name, false) == Kind.ARCHIVE

fun kindLabel(k: Kind) = when (k) {
    Kind.FOLDER -> "Dossier"
    Kind.IMAGE -> "Image"
    Kind.VIDEO -> "Vidéo"
    Kind.AUDIO -> "Audio"
    Kind.DOCUMENT -> "Document"
    Kind.ARCHIVE -> "Archive"
    Kind.APK -> "Application Android"
    Kind.TEXT -> "Texte"
    Kind.OTHER -> "Fichier"
}
