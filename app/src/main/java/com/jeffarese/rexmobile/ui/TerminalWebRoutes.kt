package com.jeffarese.rexmobile.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.jeffarese.rexmobile.rex.RexWebForward
import com.jeffarese.rexmobile.rex.WebDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

internal data class TerminalWebRouteTarget(val baseUrl: String, val session: String, val hostLabel: String, val link: WebDestination)

internal fun WebDestination.webPort(): Int = uri.port.takeIf { it > 0 } ?: if (uri.scheme.equals("https", true)) 443 else 80

internal fun WebDestination.phoneLoopback(port: Int): WebDestination = WebDestination.parse(buildString {
    append(uri.scheme).append("://127.0.0.1:").append(port).append(uri.rawPath.orEmpty())
    uri.rawQuery?.let { append('?').append(it) }
    uri.rawFragment?.let { append('#').append(it) }
}) ?: error("Invalid forwarded URL")

internal fun openWebOrNotify(context: Context, link: WebDestination) = openWebOnPhone(context, link).also {
    if (!it) Toast.makeText(context, "Can't open this link on the phone", Toast.LENGTH_SHORT).show()
}

@Composable
internal fun TerminalWebRoutes(http: OkHttpClient, target: TerminalWebRouteTarget?, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<Pair<TerminalWebRouteTarget, RexWebForward>?>(null) }
    var showActive by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val current = active
    DisposableEffect(current) { onDispose { current?.second?.close() } }
    LaunchedEffect(current) {
        current?.second?.awaitClosed()
        if (current != null && active == current) {
            active = null
            showActive = false
        }
    }
    fun forward(selected: TerminalWebRouteTarget, host: String) {
        starting = true
        dismiss()
        scope.launch {
            try {
                val handle = RexWebForward.start(scope, http, selected.baseUrl, selected.session, selected.link.webPort(), host = host)
                active = selected to handle
                showActive = true
                openWebOrNotify(context, selected.link.phoneLoopback(handle.address.port))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Couldn't forward through ${selected.hostLabel}. Port forwarding requires Rex API 14 or newer. ${e.message.orEmpty()}"
            } finally { starting = false }
        }
    }
    target?.let { selected ->
        AlertDialog(
            title = { Text("Open link on this phone") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(selected.link.url)
                Text("Other apps on this phone can reach a forward while it is active. Only forward services you intend to expose to this phone.")
                if (selected.link.uri.scheme.equals("https", true)) Text("Forwarded HTTPS may not match the site's certificate.")
                TextButton(onClick = { dismiss(); openWebOrNotify(context, selected.link) }) { Text("Open directly") }
                val namedHost = selected.link.uri.host.removePrefix("[").removeSuffix("]")
                if (namedHost.lowercase() !in setOf("localhost", "127.0.0.1", "0.0.0.0", "::1")) {
                    TextButton(enabled = !starting, onClick = { forward(selected, namedHost) }) {
                        Text("Forward via ${selected.hostLabel} · ${selected.link.uri.host}:${selected.link.webPort()}")
                    }
                }
                TextButton(enabled = !starting, onClick = { forward(selected, "127.0.0.1") }) {
                    Text("Server localhost · ${selected.hostLabel}:${selected.link.webPort()}")
                }
            } },
            onDismissRequest = dismiss,
            confirmButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        )
    }
    if (showActive && current != null && target == null) {
        val (origin, handle) = current
        AlertDialog(
            title = { Text("Forward active") }, text = { Text("${origin.link.url}\nCloses automatically after 10 minutes or when you leave this terminal screen.") },
            onDismissRequest = { handle.close() },
            confirmButton = { TextButton(onClick = { handle.close() }) { Text("Stop forwarding") } },
            dismissButton = { TextButton(onClick = { openWebOrNotify(context, origin.link.phoneLoopback(handle.address.port)) }) { Text("Open again") } },
        )
    }
    error?.let { detail -> AlertDialog(title = { Text("Port forwarding failed") }, text = { Text(detail) },
        onDismissRequest = { error = null }, confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }) }
}
