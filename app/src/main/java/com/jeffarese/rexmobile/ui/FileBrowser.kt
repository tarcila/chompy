package com.jeffarese.rexmobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jeffarese.rexmobile.rex.RemoteEntry
import com.jeffarese.rexmobile.rex.RemoteFiles
import com.jeffarese.rexmobile.rex.RemoteListing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the viewer shows of an opened file. */
private sealed interface Opened {
    val name: String
    val path: String
    data class Loading(override val name: String, override val path: String) : Opened
    data class Code(override val name: String, override val path: String, val size: Long, val text: String, val lines: List<AnnotatedString>, val cut: Boolean) : Opened
    data class Picture(override val name: String, override val path: String, val size: Long, val bitmap: Bitmap) : Opened
    data class Cannot(override val name: String, override val path: String, val why: String) : Opened
}

/**
 * The files of the pane's machine, from the folder its program is in: folders to go into, and files to
 * open. Code and text show with line numbers and colours, pictures show to pinch and zoom. Read only.
 */
@Composable
fun FileBrowserDialog(files: RemoteFiles, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var path by remember { mutableStateOf("") }
    var listing by remember { mutableStateOf<RemoteListing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var showHidden by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<Opened?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(path, reload) {
        loading = true
        error = null
        try {
            val l = files.list(path)
            listing = l
            if (l.status != "ok") error = when (l.status) {
                "denied" -> "Rex isn't allowed to read this folder"
                "missing" -> "This folder doesn't exist any more"
                else -> "Can't open this folder (${l.status})"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Couldn't list this folder"
        }
        loading = false
    }

    val here = listing?.path.orEmpty()
    val home = listing?.home.orEmpty()
    fun up() {
        path = here.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
    }
    val atRoot = here == "/" || here.isEmpty()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Rex.bg).systemBarsPadding()) {
            val o = opened
            if (o != null) {
                BackHandler { opened = null }
                FileViewer(o, onClose = { opened = null }, files = files, onLoaded = { opened = it }, context = context)
            } else {
                BackHandler { if (atRoot) onDismiss() else up() }
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "Close", tint = Rex.text) }
                        Text(
                            here.substringAfterLast('/').ifEmpty { "/" }, color = Rex.text, fontWeight = FontWeight.Bold, fontSize = 20.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        if (loading) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), color = Rex.textDim, strokeWidth = 1.5.dp)
                        IconButton(onClick = { showHidden = !showHidden }) {
                            Icon(
                                if (showHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                if (showHidden) "Hide hidden files" else "Show hidden files",
                                tint = if (showHidden) Rex.accent else Rex.textDim,
                            )
                        }
                    }
                    Breadcrumbs(here, home) { path = it }
                    val entries = remember(listing, showHidden) { sortedEntries(listing?.entries.orEmpty(), showHidden) }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 16.dp)) {
                        error?.let { e ->
                            item("error") {
                                Column(Modifier.padding(16.dp)) {
                                    Text(e, color = Rex.error, fontSize = 14.sp)
                                    TextButton(onClick = { reload++ }) { Text("Try again", color = Rex.accent) }
                                }
                            }
                        }
                        if (listing?.truncated == true) item("cut") {
                            Text("Only the first entries are shown.", color = Rex.textFaint, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        }
                        items(entries, key = { "entry:" + it.name }) { e ->
                            val full = if (here.endsWith('/')) here + e.name else "$here/${e.name}"
                            EntryRow(e) { if (e.file) opened = Opened.Loading(e.name, full) else path = full }
                        }
                        if (!loading && error == null && entries.isEmpty()) item("empty") {
                            Text("Nothing here", color = Rex.textFaint, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RemoteFilePreview(files: RemoteFiles, path: String, name: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var opened by remember(files, path) { mutableStateOf<Opened>(Opened.Loading(name, path)) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Rex.bg).systemBarsPadding()) {
            BackHandler(onBack = onDismiss)
            FileViewer(opened, files, onDismiss, { opened = it }, context)
        }
    }
}

/** The folder's path as chips, home as ~, each one a tap away; it keeps the deepest in view. */
@Composable
private fun Breadcrumbs(here: String, home: String, onGo: (String) -> Unit) {
    val crumbs = remember(here, home) { crumbsOf(here, home) }
    val scroll = rememberScrollState()
    // Once the row is measured, and again whenever it grows: before then maxValue is still 0.
    LaunchedEffect(crumbs) { snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, (label, full) ->
            val last = i == crumbs.lastIndex
            if (i > 0) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Rex.textFaint, modifier = Modifier.size(16.dp))
            Text(
                label, color = if (last) Rex.text else Rex.textDim, fontSize = 13.sp,
                fontWeight = if (last) FontWeight.SemiBold else null,
                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .background(if (last) Rex.surfaceHigh else Color.Transparent)
                    .clickable(enabled = !last, role = Role.Button, onClickLabel = "Go to this folder") { onGo(full) }
                    .semantics { if (label == "~") contentDescription = "Home" }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/** Each folder on the way to [here], as its label and full path: ~ for the home folder, / for the root. */
internal fun crumbsOf(here: String, home: String): List<Pair<String, String>> {
    if (here.isEmpty()) return emptyList()
    val underHome = home.isNotEmpty() && (here == home || here.startsWith("$home/"))
    val base = if (underHome) home else ""
    val out = mutableListOf(if (underHome) "~" to home else "/" to "/")
    var at = base
    for (part in here.removePrefix(base).split('/').filter { it.isNotEmpty() }) {
        at = "$at/$part"
        out += part to at
    }
    return out
}

@Composable
internal fun EntryRow(e: RemoteEntry, onClick: () -> Unit) {
    val lang = if (e.file) langOf(e.name) else null
    val picture = e.file && e.name.substringAfterLast('.', "").lowercase() in PICTURES
    val tint = when {
        !e.file -> Rex.accent
        picture -> PICTURE_BADGE
        lang!!.plain -> Rex.textDim
        else -> lang.badge
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = if (e.file) "Open file" else "Open folder", onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(
                when {
                    !e.file -> Icons.Outlined.Folder
                    picture -> Icons.Outlined.Image
                    lang!!.plain -> Icons.AutoMirrored.Outlined.InsertDriveFile
                    else -> Icons.Outlined.Code
                },
                // A file's language is read from the line under its name; a folder says it is one here.
                if (e.file) null else "Folder", tint = tint, modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, color = Rex.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val note = listOfNotNull(
                when {
                    !e.file -> null
                    picture -> "Image"
                    else -> lang!!.name
                },
                if (e.symlink) "link" else null,
            ).joinToString(" · ")
            if (note.isNotEmpty()) Text(note, color = Rex.textFaint, fontSize = 12.sp, maxLines = 1)
        }
        if (!e.file) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Rex.textFaint, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun FileViewer(o: Opened, files: RemoteFiles, onClose: () -> Unit, onLoaded: (Opened) -> Unit, context: Context) {
    var wrap by remember { mutableStateOf(true) }
    val lang = remember(o.name) { langOf(o.name) }
    if (o is Opened.Loading) {
        val colors = syntaxColors(Rex.palette.dark)
        LaunchedEffect(o.path) { onLoaded(load(files, o, lang, colors)) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to the folder", tint = Rex.text) }
            Column(Modifier.weight(1f)) {
                Text(o.name, color = Rex.text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when (o) {
                    is Opened.Code -> listOfNotNull(
                        lang.name.takeUnless { lang.plain }, size(o.size), "${o.lines.size} lines",
                        if (o.cut) "first ${size(MAX_TEXT_BYTES.toLong())}" else null,
                    ).joinToString(" · ")
                    is Opened.Picture -> "${size(o.size)} · ${o.bitmap.width} × ${o.bitmap.height}"
                    else -> null
                }
                if (sub != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    if (o is Opened.Code && !lang.plain) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(lang.badge))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(sub, color = Rex.textFaint, fontSize = 12.sp, maxLines = 1)
                }
            }
            if (o is Opened.Code) IconButton(onClick = { wrap = !wrap }) {
                Icon(Icons.AutoMirrored.Outlined.WrapText, if (wrap) "Don't wrap lines" else "Wrap lines", tint = if (wrap) Rex.accent else Rex.textDim)
            }
            var copyMenu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { copyMenu = true }) { Icon(Icons.Outlined.ContentCopy, "Copy", tint = Rex.textDim) }
                DropdownMenu(expanded = copyMenu, onDismissRequest = { copyMenu = false }) {
                    if (o is Opened.Code) DropdownMenuItem(text = { Text("Copy code") }, onClick = { copyMenu = false; copyText(context, o.text) })
                    DropdownMenuItem(text = { Text("Copy path") }, onClick = { copyMenu = false; copyText(context, o.path) })
                }
            }
        }
        when (o) {
            is Opened.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), color = Rex.accent, strokeWidth = 2.dp)
            }
            is Opened.Cannot -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(o.why, color = Rex.textDim, fontSize = 14.sp)
            }
            is Opened.Picture -> PictureView(o.bitmap, o.name)
            is Opened.Code -> CodeView(o.lines, wrap, syntaxColors(Rex.palette.dark).plain)
        }
    }
}

@Composable
private fun CodeView(lines: List<AnnotatedString>, wrap: Boolean, plain: Color) {
    val gutter = (lines.size.toString().length * 8 + 20).dp
    val sideways = rememberScrollState()
    // Unwrapped, every line shares one sideways scroll, so each must be as wide as the widest: a short one
    // would otherwise lower how far the scroll can go and pull every line back to the left.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = remember(lines) {
        val charPx = measurer.measure("0", TextStyle(fontFamily = Rex.mono, fontSize = 12.5.sp)).size.width
        with(density) { (charPx * (lines.maxOfOrNull { it.length } ?: 0)).toDp() }
    }
    // The code on a panel of its own, the line numbers on the page beside it.
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 8.dp).padding(bottom = 8.dp)
            .clip(RoundedCornerShape(14.dp)).background(Rex.surface),
        contentPadding = PaddingValues(vertical = 10.dp),
    ) {
        itemsIndexed(lines) { i, line ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(
                    "${i + 1}", color = Rex.textFaint.copy(alpha = 0.7f), fontFamily = Rex.mono, fontSize = 12.sp, lineHeight = 19.sp,
                    modifier = Modifier.width(gutter).padding(end = 12.dp), textAlign = TextAlign.End,
                )
                Text(
                    line, color = plain, fontFamily = Rex.mono, fontSize = 12.5.sp, lineHeight = 19.sp, softWrap = wrap,
                    modifier = if (wrap) Modifier.weight(1f).padding(end = 12.dp) else Modifier.horizontalScroll(sideways).padding(end = 24.dp).width(widest),
                )
            }
        }
    }
}

@Composable
private fun PictureView(bitmap: Bitmap, name: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 8f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Box(Modifier.fillMaxSize().transformable(state).background(Color.Black), contentAlignment = Alignment.Center) {
        Image(
            image, name, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
        )
    }
}

/** Read the file and make it something to show. */
private suspend fun load(files: RemoteFiles, o: Opened, lang: Lang, colors: SyntaxColors): Opened = try {
    val ext = o.name.substringAfterLast('.', "").lowercase()
    if (ext in PICTURES) {
        val f = files.read(o.path, MAX_PICTURE_BYTES)
        if (f.truncated) Opened.Cannot(o.name, o.path, "This picture is over ${size(MAX_PICTURE_BYTES.toLong())}, too big to show here.")
        else withContext(Dispatchers.Default) { decodePicture(f.bytes) }?.let { Opened.Picture(o.name, o.path, f.size, it) }
            ?: Opened.Cannot(o.name, o.path, "Couldn't read this picture.")
    } else {
        val f = files.read(o.path, MAX_TEXT_BYTES)
        if (looksBinary(f.bytes)) Opened.Cannot(o.name, o.path, "This file isn't text (${size(f.size)}), so there's nothing to show here.")
        else withContext(Dispatchers.Default) {
            val text = String(f.bytes, Charsets.UTF_8)
            Opened.Code(o.name, o.path, f.size, text, highlight(text, lang, colors), f.truncated)
        }
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Opened.Cannot(o.name, o.path, e.message ?: "Couldn't open this file.")
}

/** Decode a picture, scaled down so it fits in memory. */
private fun decodePicture(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    // At most 4096 on a side and about 8 million pixels (32 MB), so a camera photo can't run the phone out of memory.
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096 || bounds.outWidth.toLong() * bounds.outHeight / (sample * sample) > 8_000_000) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** Folders first, then files, by name; hidden ones (a leading dot) only when asked. */
internal fun sortedEntries(entries: List<RemoteEntry>, showHidden: Boolean): List<RemoteEntry> =
    entries.filter { showHidden || !it.name.startsWith('.') }
        .sortedWith(compareBy<RemoteEntry> { it.file }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

/** A NUL in the first few kilobytes: not text. */
internal fun looksBinary(bytes: ByteArray): Boolean {
    val n = minOf(bytes.size, 8000)
    for (i in 0 until n) if (bytes[i] == 0.toByte()) return true
    return false
}

internal fun size(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024))
}

private fun copyText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    // A clip goes through a binder call, which refuses one over about 1 MB.
    val copied = runCatching { cm.setPrimaryClip(ClipData.newPlainText("file", text)) }.isSuccess
    if (!copied) Toast.makeText(context, "Too big to copy", Toast.LENGTH_SHORT).show()
    else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

private const val MAX_TEXT_BYTES = 1024 * 1024
private const val MAX_PICTURE_BYTES = 20 * 1024 * 1024
private val PICTURES = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")
private val PICTURE_BADGE = Color(0xFFE879F9)
