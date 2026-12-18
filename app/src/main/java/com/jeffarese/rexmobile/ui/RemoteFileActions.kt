package com.jeffarese.rexmobile.ui

import android.app.Activity
import android.content.Intent
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jeffarese.rexmobile.rex.RemoteFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal data class RemoteFileTarget(val files: RemoteFiles, val host: String, val path: String, val line: Int?) {
    val name: String get() = path.substringAfterLast('/').takeUnless { it.isBlank() || it == "." || it == ".." } ?: "Download"
}

private data class PendingRemoteSave(val target: RemoteFileTarget, val openAfter: Boolean)

@Composable
internal fun RemoteFileActions(target: RemoteFileTarget?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf<PendingRemoteSave?>(null) }
    var preview by remember { mutableStateOf<RemoteFileTarget?>(null) }
    val saving = remember { RemoteSaveState() }
    val progress by saving.progress.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val choice = picking
        picking = null
        val uri = result.data?.data
        if (result.resultCode != Activity.RESULT_OK || uri == null || choice == null) return@rememberLauncherForActivityResult
        val file = choice.target
        var destination = SavedDocumentName(uri, file.name)
        // Keep the specific host and pane that offered the file, even if the UI switched meanwhile.
        saving.start(scope, file.name, save = { publish ->
            withContext(Dispatchers.IO) {
                val resolver = context.contentResolver
                destination = prepareSavedDocument(resolver, uri, file.name)
                (resolver.openOutputStream(destination.uri, "w") ?: throw IOException("Can't write to this location")).use { out ->
                    file.files.save(file.path, out, publish)
                }
            }
        }, removePartial = {
            withContext(Dispatchers.IO) { DocumentsContract.deleteDocument(context.contentResolver, destination.uri) }
        }, whenSaved = {
            val message = when {
                !choice.openAfter -> "Saved ${destination.name}"
                openRemoteDocument(context, destination.uri, file.name) -> null
                else -> "Saved ${destination.name}, but no app could open it."
            }
            if (destination.misplacedCounter) {
                val saved = message ?: "Saved ${destination.name}"
                "${saved.trimEnd('.')}. The file provider kept the duplicate number after the extension; rename it in Files if needed."
            } else message
        })
    }
    fun chooseDestination(file: RemoteFileTarget, openAfter: Boolean) {
        picking = PendingRemoteSave(file, openAfter)
        onDismiss()
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(remoteDocumentMime(file.name)).putExtra(Intent.EXTRA_TITLE, file.name)
        try { picker.launch(intent) } catch (_: Exception) {
            picking = null
            saving.notice = "Android couldn't open the file picker"
        }
    }
    fun openTemporary(file: RemoteFileTarget) {
        onDismiss()
        var temporary: File? = null
        saving.start(scope, file.name, save = { publish ->
            withContext(Dispatchers.IO) {
                val copy = remoteOpenCacheFile(context, file.name).also { temporary = it }
                copy.outputStream().use { file.files.save(file.path, it, publish) }
            }
        }, removePartial = {
            withContext(Dispatchers.IO) { temporary?.parentFile?.deleteRecursively() ?: true }
        }, whenSaved = {
            val copy = checkNotNull(temporary)
            if (openRemoteDocument(context, remoteOpenUri(context, copy), file.name)) null
            else "No app could open ${file.name}. Use Save as… to keep a copy."
        })
    }
    target?.let { file ->
        val available = !saving.busy && picking == null
        AlertDialog(
            title = { Text("File on ${file.host}") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(file.path + (file.line?.let { ":$it" } ?: ""))
                TextButton(enabled = available, onClick = { preview = file; onDismiss() }) { Text("Preview") }
                TextButton(enabled = available, onClick = { chooseDestination(file, openAfter = false) }) { Text("Save as…") }
                TextButton(enabled = available, onClick = { openTemporary(file) }) { Text("Open with…") }
                TextButton(enabled = available, onClick = { chooseDestination(file, openAfter = true) }) { Text("Save and open…") }
            } },
            onDismissRequest = onDismiss,
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    }
    preview?.let { file -> RemoteFilePreview(file.files, file.path, file.name) { preview = null } }
    if (saving.showProgress) {
        AlertDialog(onDismissRequest = {}, title = { Text("Saving remote file") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val current = progress
                    Text(current?.label ?: "Connecting to Rex…")
                    if (current == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { current.fraction }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = {
                if (saving.cancel()) Toast.makeText(context, "Cancelling…", Toast.LENGTH_SHORT).show()
            }) { Text("Cancel download") } })
    }
    saving.notice?.let { message ->
        AlertDialog(onDismissRequest = { saving.notice = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { saving.notice = null }) { Text("OK") } })
    }
}
