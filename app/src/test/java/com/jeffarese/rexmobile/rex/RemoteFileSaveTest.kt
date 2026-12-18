package com.jeffarese.rexmobile.rex

import com.jeffarese.rexmobile.FakeRex
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFileSaveTest {
    @Test fun saveUsesCapturedPaneAndStreamsEveryChunk() = runBlocking {
        val fake = fixture(6)
        val request = CompletableFuture<JsonObject>()
        val answer = fake.handle
        fake.handle = { method, args ->
            if (method.endsWith(".download_begin")) request.complete(args)
            answer(method, args)
        }
        fake.onDownload = { downloadChunks("abc", "def") }
        RemoteFiles(fake, "https://fake.test", "s1", "b1").use { files ->
            val out = ByteArrayOutputStream()
            val counts = mutableListOf<Long>()
            withTimeout(3_000) { files.save("/work/report", out) { count, _ -> counts += count } }
            assertArrayEquals("abcdef".encodeToByteArray(), out.toByteArray())
            assertEquals(listOf(3L, 6L), counts)
            assertEquals("b1", request.get().str("block_id"))
            assertEquals("s1", request.get().str("session_id"))
            assertEquals("/work/report", request.get().obj("args")?.str("path"))
        }
    }

    @Test fun truncatedPreviewIsAllowedButShortSaveFails() = runBlocking {
        val fake = fixture(6)
        fake.onDownload = { downloadChunks("abc") }
        RemoteFiles(fake, "https://fake.test", "s1", "b1").use { files ->
            val preview = withTimeout(3_000) { files.read("/report", 2) }
            assertTrue(preview.truncated)
            assertArrayEquals("ab".encodeToByteArray(), preview.bytes)
            val result = runCatching { withTimeout(3_000) { files.save("/report", ByteArrayOutputStream()) { _, _ -> } } }
            assertTrue(result.exceptionOrNull() is RemoteFileException)
        }
    }

    @Test fun cancellingStopsTheSaveBeforeTheRestArrives() = runBlocking {
        val fake = fixture(6)
        fake.onDownload = { output("abc".encodeToByteArray()) }
        RemoteFiles(fake, "https://fake.test", "s1", "b1").use { files ->
            val out = ByteArrayOutputStream()
            val first = CompletableDeferred<Unit>()
            val transfer = async { files.save("/report", out) { _, _ -> first.complete(Unit) } }
            withTimeout(3_000) { first.await(); transfer.cancelAndJoin() }
            fake.datas.single().output("def".encodeToByteArray())
            assertTrue(transfer.isCancelled)
            assertArrayEquals("abc".encodeToByteArray(), out.toByteArray())
        }
    }

    private fun fixture(size: Int) = FakeRex("b1").apply {
        handle = { method, payload ->
            if (method.endsWith(".download_begin")) CompletableFuture.completedFuture(buildJsonObject {
                put("name", "report"); put("path", "/report"); put("size", size)
                put("ticket", "AAAAAAAAAAAAAAAAAAAAAA")
            }) else answer(method, payload)
        }
    }
}
