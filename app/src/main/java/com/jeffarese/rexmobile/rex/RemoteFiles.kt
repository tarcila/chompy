package com.jeffarese.rexmobile.rex

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** One entry of a directory on the terminal's machine. */
@Serializable
data class RemoteEntry(val name: String, val file: Boolean = false, val symlink: Boolean = false)

/** A directory on the terminal's machine, as `list_dir` gives it. */
@Serializable
data class RemoteListing(
    val path: String,
    val home: String = "",
    val status: String = "ok",
    val entries: List<RemoteEntry>? = null,
    val truncated: Boolean = false,
)

@Serializable
private data class DownloadTicket(
    val path: String,
    val name: String,
    val size: Long,
    val ticket: String? = null,
)

/** A file read from the terminal's machine; [truncated] if it was bigger than asked for, and [bytes] holds its start. */
class RemoteFile(val size: Long, val bytes: ByteArray, val truncated: Boolean)

class RemoteFileException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Browses the files of a terminal's machine: `list_dir` lists a directory, and `download_begin` opens a
 * file whose bytes come over a `rex.data.bytes.v1` data connection, the reverse of an upload. A relative
 * path, or an empty one, is the working directory of the terminal's foreground program.
 *
 * Calls go over a control connection of its own at [FILES_REVISION], opened on first use and
 * kept until [close], so going from folder to folder doesn't wait for a new connection each time.
 */
class RemoteFiles(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val sessionId: String,
    private val blockId: String,
) : AutoCloseable {
    private val lock = Mutex()
    private var conn: ControlConnection? = null
    @Volatile private var closed = false

    suspend fun list(path: String): RemoteListing = RexJson.decodeFromJsonElement(call("list_dir", buildJsonObject {
        put("path", path)
        put("files", true)
    }))

    /** Read [path], keeping at most [maxBytes] of it. */
    suspend fun read(path: String, maxBytes: Int): RemoteFile {
        val t = beginDownload(path)
        val (bytes, truncated) = receive(ticketOf(t), maxBytes)
        return RemoteFile(t.size, bytes, truncated)
    }

    /** Stream a complete download; the caller owns and closes [out]. */
    suspend fun save(path: String, out: OutputStream, progress: (Long, Long) -> Unit) {
        val t = beginDownload(path)
        if (t.size < 0) throw RemoteFileException("Rex returned an invalid file size")
        var written = 0L
        transfer(ticketOf(t), IDLE_MS) { bytes ->
            if (bytes.size > t.size - written) throw RemoteFileException("The remote file grew during transfer")
            out.write(bytes.toByteArray())
            written += bytes.size
            progress(written, t.size)
            false
        }
        if (written != t.size) throw RemoteFileException("The download ended before the whole file arrived")
    }

    private suspend fun beginDownload(path: String) =
        RexJson.decodeFromJsonElement<DownloadTicket>(call("download_begin", buildJsonObject {
            put("ref", "download:${UUID.randomUUID()}")
            put("path", path)
        }))

    private fun ticketOf(t: DownloadTicket) = t.ticket ?: throw RemoteFileException("no ticket for ${t.name}")

    private suspend fun call(method: String, args: JsonObject) = lock.withLock {
        // A connection that dropped while the browser sat open is opened again, once.
        for (attempt in 0..1) {
            if (closed) throw RemoteFileException("closed")
            val c = conn?.takeIf { it.isOpen } ?: open().also { conn = it }
            try {
                return@withLock c.call("$TERMINAL_CREATOR.$method", buildJsonObject {
                    put("session_id", sessionId)
                    put("block_id", blockId)
                    put("args", args)
                })
            } catch (e: ConnectionClosedException) {
                c.close()
                conn = null
                if (attempt == 1) throw RemoteFileException(e.message ?: "connection lost", e)
            } catch (e: TimeoutCancellationException) {
                // No answer: the connection is likely dead (the phone slept), so the next call opens a new one.
                c.abandon()
                conn = null
                throw RemoteFileException("Rex didn't answer", e)
            }
        }
        error("unreachable")
    }

    private suspend fun open(): ControlConnection {
        val welcomed = CompletableDeferred<Unit>()
        val c = ControlConnection(http, baseUrl, object : ControlListener {
            override fun onWelcome(welcome: Welcome) { welcomed.complete(Unit) }
            override fun onEvent(seq: Long, event: JsonObject) {}
            override fun onClosed(code: Int, reason: String) {
                welcomed.completeExceptionally(RemoteFileException(reason.ifBlank { "couldn't connect ($code)" }))
            }
        }, reconnectToken = null, apiRevision = FILES_REVISION)
        try {
            withTimeout(TIMEOUT_MS) { welcomed.await() }
            c.call("session.attach", buildJsonObject { put("session_id", sessionId) })
        } catch (e: Throwable) {
            c.close()
            // A timeout is a kind of cancellation, which callers pass on silently: make it an error they show.
            throw if (e is TimeoutCancellationException) RemoteFileException("Rex didn't answer", e) else e
        }
        return c
    }

    /** Take a download's bytes off its data connection: after the WELCOME, every binary message until the server closes. */
    internal suspend fun receive(ticket: String, maxBytes: Int, idleMs: Long = IDLE_MS): Pair<ByteArray, Boolean> {
        val out = ByteArrayOutputStream()
        val truncated = transfer(ticket, idleMs) { bytes ->
            val room = maxBytes - out.size()
            val count = minOf(room, bytes.size)
            if (count > 0) out.write(bytes.toByteArray(), 0, count)
            bytes.size > count
        }
        return out.toByteArray() to truncated
    }

    private suspend fun transfer(ticket: String, idleMs: Long, consume: (ByteString) -> Boolean): Boolean {
        val hello = DataHandshake.hello(ticket)
        val sink = Any()
        var stopped = false
        val done = CompletableDeferred<Boolean>()
        val welcomed = AtomicBoolean(false)
        val lastHeard = AtomicLong(System.nanoTime())
        val request = Request.Builder()
            .url("${ControlConnection.toWs(baseUrl)}/api/data")
            .header("Sec-WebSocket-Protocol", BYTES_SUBPROTOCOL)
            .build()
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(hello.toByteString())
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                lastHeard.set(System.nanoTime())
                if (!welcomed.get()) {
                    when (val reply = DataHandshake.decode(bytes.toByteArray())) {
                        is DataHandshake.Welcome -> welcomed.set(true)
                        is DataHandshake.Reject -> done.completeExceptionally(
                            RemoteFileException(DataHandshake.rejectReasons[reply.reason] ?: "rejected (${reply.reason})"))
                        null -> Unit
                    }
                    return
                }
                synchronized(sink) {
                    if (stopped || done.isCompleted) return
                    try {
                        if (consume(bytes)) {
                            done.complete(true)
                            webSocket.cancel()
                        }
                    } catch (e: Exception) {
                        done.completeExceptionally(e)
                        webSocket.cancel()
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                closed(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed(code, reason)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                done.completeExceptionally(RemoteFileException(t.message ?: "connection lost", t))
            }

            private fun closed(code: Int, reason: String) {
                if (code == 1000 && welcomed.get()) done.complete(false)
                else done.completeExceptionally(RemoteFileException(reason.ifBlank { "closed ($code)" }))
            }
        })
        try {
            // Wait as long as data keeps coming, so a big file on a slow link can finish; give up after idleMs of silence.
            while (true) {
                val truncated = withTimeoutOrNull(minOf(idleMs, 1_000)) { done.await() }
                if (truncated != null) return truncated
                if ((System.nanoTime() - lastHeard.get()) / 1_000_000 >= idleMs) throw RemoteFileException("The download stopped")
            }
        } finally {
            socket.cancel()
            // Never write to a destination once the caller is allowed to close it.
            synchronized(sink) { stopped = true }
        }
    }

    override fun close() {
        closed = true
        conn?.close()
        conn = null
    }

    companion object {
        /** The API revision that brought download_begin. */
        const val FILES_REVISION = 13
        private const val TIMEOUT_MS = 15_000L
        private const val IDLE_MS = 30_000L
    }
}
