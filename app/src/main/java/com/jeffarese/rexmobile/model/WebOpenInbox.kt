package com.jeffarese.rexmobile.model

import com.jeffarese.rexmobile.rex.WebDestination
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** A directed Rex request can offer a browser action, never start Android itself. */
internal class WebOpenInbox {
    class Request(val hostLabel: String, val link: WebDestination, val stillConnected: () -> Boolean) {
        internal val result = CompletableDeferred<Boolean>()
    }

    private val current = MutableStateFlow<Request?>(null)
    val pending = current.asStateFlow()

    suspend fun offer(hostLabel: String, link: WebDestination, stillConnected: () -> Boolean): Boolean {
        val request = Request(hostLabel, link, stillConnected)
        if (!stillConnected() || !current.compareAndSet(null, request)) return false
        return try {
            // Rex's default client.perform timeout is ten seconds. Don't leave an old prompt open.
            withTimeoutOrNull(8_000) { request.result.await() } ?: false
        } finally {
            current.compareAndSet(request, null)
        }
    }

    fun finish(request: Request, open: (() -> Boolean)? = null) {
        if (!current.compareAndSet(request, null)) return
        request.result.complete(open != null && request.stillConnected() && open())
    }
}
