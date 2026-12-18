package com.jeffarese.rexmobile.rex

import com.jeffarese.rexmobile.FakeRex
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RexWebForwardTest {
    @Test fun separateServersUseDistinctPhoneLoopbackListenersAndCloseOwnedBlocks() = runBlocking {
        val a = FakeRex()
        val b = FakeRex()
        val target = CompletableFuture<JsonObject>()
        fixture(a, target)
        fixture(b, CompletableFuture())
        assertTrue(a.calls.isEmpty())
        val first = RexWebForward.start(this, a, "https://a.test", "s1", 8080)
        val second = RexWebForward.start(this, b, "https://b.test", "s1", 8080)
        try {
            assertEquals("127.0.0.1", first.address.address.hostAddress)
            assertNotEquals(first.address, second.address)
            assertEquals("127.0.0.1", target.get().obj("options")?.str("host"))
            assertEquals("8080", target.get().obj("options")?.str("port"))
        } finally {
            first.close(); second.close()
            withTimeout(3_000) { first.awaitClosed(); second.awaitClosed() }
        }
        assertEquals(1, a.count("block.close"))
        assertEquals(1, b.count("block.close"))
        ServerSocket(first.address.port, 1, InetAddress.getByName("127.0.0.1")).close()
    }

    @Test fun namedForwardUsesTheNameShownToTheUser() = runBlocking {
        val fake = FakeRex()
        val captured = CompletableFuture<JsonObject>()
        fixture(fake, captured)
        val forward = RexWebForward.start(this, fake, "https://a.test", "s1", 8443, host = "worker.local")
        try {
            assertEquals("worker.local", captured.get().obj("options")?.str("host"))
            assertEquals("8443", captured.get().obj("options")?.str("port"))
            assertEquals("a.test", fake.controls.single().request().url.host)
        } finally {
            forward.close()
            withTimeout(3_000) { forward.awaitClosed() }
        }
    }

    @Test fun expiryReleasesTheListener() = runBlocking {
        val fake = FakeRex()
        fixture(fake, CompletableFuture())
        val forward = RexWebForward.start(this, fake, "https://a.test", "s1", 8080, lifetimeMs = 30)
        withTimeout(3_000) { forward.awaitClosed() }
        assertEquals(1, fake.count("block.close"))
        ServerSocket(forward.address.port, 1, InetAddress.getByName("127.0.0.1")).close()
    }

    @Test fun browserRoundTripUsesTheRexByteStream() = runBlocking {
        val fake = FakeRex()
        fixture(fake, CompletableFuture())
        val ref = CompletableFuture<String?>()
        val answer = fake.handle
        fake.handle = { method, args ->
            if (method == "data.connect") ref.complete(args.str("data_ref_id"))
            answer(method, args)
        }
        val sent = CompletableFuture<String>()
        fake.onByteStreamInput = { bytes ->
            if (bytes.isNotEmpty()) {
                sent.complete(bytes.decodeToString())
                output("HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\npage".encodeToByteArray())
                output(byteArrayOf())
            }
        }
        val forward = RexWebForward.start(this, fake, "https://a.test", "s1", 8080)
        val request = "GET /local HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
        try {
            val body = withContext(Dispatchers.IO) {
                Socket().use { phone ->
                    phone.connect(forward.address, 2_000)
                    phone.soTimeout = 2_000
                    phone.getOutputStream().write(request.encodeToByteArray())
                    phone.shutdownOutput()
                    phone.getInputStream().readBytes().decodeToString()
                }
            }
            assertEquals(request, sent.get())
            assertTrue(body.endsWith("\r\n\r\npage"))
            assertTrue(Regex("conn:[0-9a-f]{32}").matches(ref.get().orEmpty()))
        } finally {
            forward.close()
            withTimeout(3_000) { forward.awaitClosed() }
        }
    }

    @Test fun aQuietBrowserCanStillReceiveTheRemoteResponse() = runBlocking {
        val fake = FakeRex()
        fixture(fake, CompletableFuture())
        val firstRequest = CompletableDeferred<FakeRex.Data>()
        fake.onByteStreamInput = { if (it.isNotEmpty()) firstRequest.complete(this) }
        val forward = RexWebForward.start(this, fake, "https://a.test", "s1", 8080, browserReadPollMs = 25)
        try {
            val response = async(Dispatchers.IO) {
                Socket().use { browser ->
                    browser.connect(forward.address, 2_000)
                    browser.soTimeout = 2_000
                    browser.getOutputStream().write("GET / HTTP/1.0\r\n\r\n".encodeToByteArray())
                    // Browser stays open and sends nothing while waiting for the response.
                    browser.getInputStream().readBytes().decodeToString()
                }
            }
            val stream = withTimeout(2_000) { firstRequest.await() }
            delay(150)
            stream.output("late page".encodeToByteArray())
            stream.output(byteArrayOf())
            assertEquals("late page", withTimeout(2_000) { response.await() })
        } finally {
            forward.close()
            withTimeout(3_000) { forward.awaitClosed() }
        }
    }

    @Test fun liveLoopbackHttpFixture() = runBlocking {
        val base = System.getenv("CHOMPY_FORWARD_FIXTURE_REX")
        val session = System.getenv("CHOMPY_FORWARD_FIXTURE_SESSION")
        val port = System.getenv("CHOMPY_FORWARD_FIXTURE_HTTP_PORT")?.toIntOrNull()
        org.junit.Assume.assumeTrue(base != null && session != null && port != null)
        val forward = RexWebForward.start(this, okhttp3.OkHttpClient(), base!!, session!!, port!!)
        try {
            val response = withContext(Dispatchers.IO) {
                Socket().use { browser ->
                    browser.connect(forward.address, 2_000)
                    browser.soTimeout = 8_000
                    browser.getOutputStream().write("GET / HTTP/1.0\r\n\r\n".encodeToByteArray())
                    browser.shutdownOutput()
                    browser.getInputStream().readBytes().decodeToString()
                }
            }
            assertTrue(response.startsWith("HTTP/1.0 200"))
            assertTrue(response.endsWith("Chompy loopback fixture"))
        } finally {
            forward.close()
            withTimeout(5_000) { forward.awaitClosed() }
        }
    }

    private fun fixture(fake: FakeRex, target: CompletableFuture<JsonObject>) {
        fake.handle = { method, args ->
            when (method) {
                "session.new_block" -> {
                    target.complete(args)
                    CompletableFuture.completedFuture(buildJsonObject { put("block_id", "only-this-tunnel") })
                }
                "session.own_block" -> CompletableFuture.completedFuture(com.jeffarese.rexmobile.rex.RexJson.parseToJsonElement(
                    """{"blocks":[{"block_id":"only-this-tunnel","owner":"c1"}]}"""))
                else -> fake.answer(method, args)
            }
        }
    }
}
