package com.jeffarese.rexmobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class RemoteSaveProgress(val received: Long, val total: Long) {
    val fraction: Float = if (total > 0) (received.toDouble() / total).coerceIn(0.0, 1.0).toFloat() else 1f
    val label: String get() = "${size(received)} of ${size(total)} (${(fraction * 100).roundToInt()}%)"
}

/** The UI may dismiss a cancelled transfer before the destination provider finishes cleanup. */
internal class RemoteSaveState {
    private var job: Job? = null
    private var cancelRequested by mutableStateOf(false)
    private val counts = MutableStateFlow<RemoteSaveProgress?>(null)
    val progress = counts.asStateFlow()
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
    val showProgress get() = busy && !cancelRequested

    fun start(
        scope: CoroutineScope,
        name: String,
        save: suspend ((Long, Long) -> Unit) -> Unit,
        removePartial: suspend () -> Boolean,
        whenSaved: () -> String? = { "Saved $name" },
    ): Job {
        check(!busy)
        cancelRequested = false
        counts.value = null
        notice = null
        busy = true
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var complete = false
            var problem: String? = null
            try {
                save { count, total -> counts.value = RemoteSaveProgress(count, total) }
                ensureActive()
                complete = true
                // The copy is complete even if Android can't launch an app to open it.
                notice = whenSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (complete) notice = "Downloaded $name, but couldn't open it"
                else problem = e.message ?: "Couldn't save the file"
            } finally {
                if (!complete) {
                    val removed = withContext(NonCancellable) {
                        try { removePartial() } catch (_: Exception) { false }
                    }
                    val message = if (cancelRequested) "Download cancelled" else problem
                    if (message != null) notice = if (removed) message else {
                        "${message.trimEnd('.')}. Android couldn't remove the partial file."
                    }
                }
                counts.value = null
                busy = false
            }
        }.also { job = it }
    }

    fun cancel(): Boolean {
        if (!showProgress) return false
        cancelRequested = true
        job?.cancel()
        return true
    }
}
