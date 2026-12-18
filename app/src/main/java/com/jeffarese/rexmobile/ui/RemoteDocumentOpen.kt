package com.jeffarese.rexmobile.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale

class RemoteOpenFileProvider : FileProvider()

internal fun remoteDocumentMime(name: String): String {
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return if (extension == "apk") "application/vnd.android.package-archive"
    else MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
}

/** Only these private, disposable copies may be opened through Chompy's FileProvider. */
internal fun remoteOpenCacheFile(context: Context, name: String): File {
    require(name.isNotBlank() && name !in listOf(".", "..") && '/' !in name && name.none(Char::isISOControl))
    val cache = File(context.cacheDir, "remote-open")
    if (!cache.isDirectory && !cache.mkdirs()) throw IOException("Can't prepare a temporary file")
    val staleBefore = System.currentTimeMillis() - 24 * 60 * 60_000L
    cache.listFiles()?.forEach { dir ->
        if (dir.name.startsWith("copy-") && dir.lastModified() < staleBefore) dir.deleteRecursively()
    }
    return File(Files.createTempDirectory(cache.toPath(), "copy-").toFile(), name)
}

internal fun remoteOpenUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.remote-open", file)

/** Both a saved Android document and a private temporary copy are passed by read-only content URI. */
internal fun openRemoteDocument(context: Context, uri: Uri, name: String): Boolean {
    if (uri.scheme != "content") return false
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, remoteDocumentMime(name))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
