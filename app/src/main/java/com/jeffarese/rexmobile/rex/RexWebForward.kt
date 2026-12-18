package com.jeffarese.rexmobile.rex

import android.util.Log
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.Semaphore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

private const val TAG = "RexWebForward"
private const val CONNECT_MS = 8_000L
private const val MAX_FRAME_BYTES = 65_536
private const val MAX_QUEUED_BYTES = 256 * 1024
private const val SOCKET_BUFFER_BYTES = 16 * 1024
private const val BACKPRESSURE_TIMEOUT_MS = 30_000L
private const val BACKPRESSURE_POLL_MS = 25L

/** A temporary, phone-loopback-only browser listener for one owned Rex tunnel block. */
internal class RexWebForward private constructor(val address: InetSocketAddress, private val job: Job) : AutoCloseable {
    override fun close() { job.cancel() }
    suspend fun awaitClosed() = job.join()

    companion object {
        private const val TUNNEL_REVISION = 14
        private const val POLL_MS = 250

        suspend fun start(
            scope: CoroutineScope,
            http: OkHttpClient,
            baseUrl: String,
            sessionId: String,
            port: Int,
            lifetimeMs: Long = 10 * 60_000L,
            host: String = "127.0.0.1",
            browserReadPollMs: Int = 500,
        ): RexWebForward = withContext(Dispatchers.IO) {
            require(port in 1..65535 && lifetimeMs > 0 && browserReadPollMs > 0)
            require(host.isNotBlank() && host.none { it.isWhitespace() || it.isISOControl() })
            val listener = ServerSocket()
            val welcome = CompletableDeferred<Welcome>()
            val label = "Chompy forward ${UUID.randomUUID()}"
            var control: ControlConnection? = null
            var tunnel: String? = null
            var creating = false
            try {
                listener.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 8)
                listener.soTimeout = POLL_MS
                val address = listener.localSocketAddress as InetSocketAddress
                Log.d(TAG, "Forwarding $host:$port through loopback port ${address.port}")
                val c = ControlConnection(http, baseUrl, object : ControlListener {
                    override fun onWelcome(welcomeValue: Welcome) { welcome.complete(welcomeValue) }
                    override fun onEvent(seq: Long, event: JsonObject) = Unit
                    override fun onClosed(code: Int, reason: String) { welcome.completeExceptionally(IOException(reason)) }
                }, reconnectToken = null, apiRevision = TUNNEL_REVISION)
                control = c
                val id = withTimeout(CONNECT_MS) { welcome.await() }.clientId ?: throw IOException("Rex did not identify the tunnel client")
                c.call("session.attach", buildJsonObject { put("session_id", sessionId) }, CONNECT_MS)
                creating = true
                val block = (c.call("session.new_block", buildJsonObject {
                    put("session_id", sessionId)
                    put("flavor", "com.superlogical.tunnel.dial")
                    put("label", label)
                    putJsonObject("options") {
                        put("host", host); put("port", port)
                        put("client_address", "127.0.0.1:${address.port}")
                    }
                }, CONNECT_MS) as? JsonObject)?.str("block_id") ?: throw IOException("Rex did not create the forward")
                tunnel = block
                val owned = c.call("session.own_block", buildJsonObject {
                    put("session_id", sessionId)
                    putJsonArray("block_ids") { add(JsonPrimitive(block)) }
                    put("mode", "request")
                }, CONNECT_MS) as? JsonObject
                if (owned?.get("blocks").let { it as? kotlinx.serialization.json.JsonArray }?.any {
                        val item = it as? JsonObject
                        item?.str("block_id") == block && item.str("owner") == id
                    } != true) throw IOException("Rex did not grant ownership of the forward")
                currentCoroutineContext().ensureActive()
                Log.d(TAG, "Owns tunnel block $block")
                val job = scope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        yield() // Return the handle before starting the blocking accept loop.
                        withTimeoutOrNull(lifetimeMs) { serve(listener, http, c, sessionId, block, browserReadPollMs) }
                    } finally {
                        listener.close()
                        dispose(c, sessionId, block, null)
                    }
                }
                RexWebForward(address, job)
            } catch (e: Throwable) {
                if (e !is CancellationException) Log.w(TAG, "Forward setup failed", e)
                listener.close()
                control?.let { dispose(it, sessionId, tunnel, label.takeIf { creating && tunnel == null }) }
                throw e
            }
        }

        private suspend fun dispose(c: ControlConnection, session: String, block: String?, label: String?) = withContext(NonCancellable) {
            try {
                withTimeoutOrNull(3_000) {
                    if (!c.isOpen) return@withTimeoutOrNull
                    val ownedBlock = block ?: label?.let {
                        val reply = c.call("session.list_blocks", buildJsonObject { put("session_id", session) }) as? JsonObject
                        (reply?.get("blocks") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { row -> row as? JsonObject }
                            ?.singleOrNull { row -> row.str("label") == it }?.str("block_id")
                    }
                    if (ownedBlock != null) c.call("block.close", buildJsonObject {
                        put("session_id", session); put("block_id", ownedBlock)
                    })
                }
            } catch (_: Exception) {
                // The listener and sockets are already closed; remote cleanup is best effort.
            } finally { c.close() }
        }

        private suspend fun serve(listener: ServerSocket, http: OkHttpClient, c: ControlConnection,
                                  session: String, block: String, browserReadPollMs: Int) = coroutineScope {
            val slots = Semaphore(8)
            val peers = HashSet<Socket>()
            try {
                while (isActive && c.isOpen) {
                    val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
                    if (!slots.tryAcquire()) { socket.close(); continue }
                    synchronized(peers) { peers.add(socket) }
                    launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                        try {
                            val ticket = c.callAs<TicketResult>("data.connect", buildJsonObject {
                                put("session_id", session); put("block_id", block)
                                put("data_ref_id", connectionRef())
                                put("subprotocol", BYTES_SUBPROTOCOL)
                            })
                            relayTunnel(http, c.baseUrl, ticket.ticket, socket, browserReadPollMs)
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            Log.d(TAG, "Forwarded connection failed: ${e.message}")
                        } finally {
                            socket.close()
                            synchronized(peers) { peers.remove(socket) }
                            slots.release()
                        }
                    }
                }
            } finally {
                synchronized(peers) { peers.forEach { runCatching { it.close() } } }
            }
        }

        private fun connectionRef() = "conn:" + UUID.randomUUID().toString().replace("-", "")
    }
}

/** Relays bytes between one browser socket and its own Rex tunnel stream until both sides finish. */
private suspend fun relayTunnel(http: OkHttpClient, baseUrl: String, ticket: String, socket: Socket, browserReadPollMs: Int) {
    val ready = CompletableDeferred<Unit>()
    val remoteEof = CompletableDeferred<Unit>()
    val hello = DataHandshake.hello(ticket).toByteString()
    fun failed(error: Throwable) {
        ready.completeExceptionally(error)
        remoteEof.completeExceptionally(error)
        runCatching { socket.close() }
    }
    val ws = http.newWebSocket(Request.Builder().url("${ControlConnection.toWs(baseUrl)}/api/data")
        .header("Sec-WebSocket-Protocol", BYTES_SUBPROTOCOL).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(hello) }
        override fun onMessage(webSocket: WebSocket, text: String) { failed(IOException("Unexpected tunnel text")) }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            try {
                if (!ready.isCompleted) {
                    if (DataHandshake.decode(bytes.toByteArray()) is DataHandshake.Welcome) ready.complete(Unit)
                    else failed(IOException("Rex rejected the tunnel connection"))
                } else if (bytes.size == 0) {
                    socket.shutdownOutput()
                    remoteEof.complete(Unit)
                } else {
                    if (bytes.size > MAX_FRAME_BYTES || remoteEof.isCompleted) throw IOException("Invalid tunnel data")
                    socket.getOutputStream().write(bytes.toByteArray())
                }
            } catch (error: IOException) { failed(error) }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            failed(IOException("Tunnel closed"))
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = failed(t)
    })
    try {
        withTimeout(CONNECT_MS) { ready.await() }
        socket.soTimeout = browserReadPollMs
        val input = socket.getInputStream()
        val buffer = ByteArray(SOCKET_BUFFER_BYTES)
        while (currentCoroutineContext().isActive) {
            // A browser may send nothing during a long response or SSE stream.
            // Poll so cancellation is observed, but silence in this direction isn't an error.
            val n = try { input.read(buffer) } catch (_: SocketTimeoutException) { continue }
            withTimeout(BACKPRESSURE_TIMEOUT_MS) { while (ws.queueSize() > MAX_QUEUED_BYTES) delay(BACKPRESSURE_POLL_MS) }
            if (!ws.send(if (n == -1) ByteString.EMPTY else buffer.toByteString(0, n))) throw IOException("Tunnel closed")
            if (n == -1) break
        }
        remoteEof.await()
    } finally { ws.cancel() }
}
