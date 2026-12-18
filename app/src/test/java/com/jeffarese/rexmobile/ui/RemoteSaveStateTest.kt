package com.jeffarese.rexmobile.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSaveStateTest {
    @Test fun cancellingHidesProgressBeforeRemovalCompletes() = runBlocking {
        val state = RemoteSaveState()
        val cleanupStarted = CompletableDeferred<Unit>()
        val removed = CompletableDeferred<Boolean>()
        val job = state.start(this, "report.pdf", save = { publish ->
            publish(512 * 1024L, 2 * 1024 * 1024L)
            awaitCancellation()
        }, removePartial = { cleanupStarted.complete(Unit); removed.await() })

        val progress = state.progress.value!!
        assertEquals(0.25f, progress.fraction)
        assertEquals("${size(512 * 1024L)} of ${size(2 * 1024 * 1024L)} (25%)", progress.label)
        assertTrue(state.showProgress)
        assertTrue(state.cancel())
        assertFalse(state.showProgress)
        cleanupStarted.await()
        assertTrue(state.busy) // Another transfer cannot start while this file is being cleaned up.
        assertNull(state.notice)
        assertFalse(state.cancel())

        removed.complete(true)
        job.join()
        assertFalse(state.busy)
        assertEquals("Download cancelled", state.notice)
    }

    @Test fun failedRemovalWarnsAboutThePartialFile() = runBlocking {
        val state = RemoteSaveState()
        val job = state.start(this, "report.pdf", save = { awaitCancellation() }, removePartial = { false })
        assertTrue(state.cancel())
        job.join()
        assertEquals("Download cancelled. Android couldn't remove the partial file.", state.notice)
    }

    @Test fun completionRunsOnceAfterDownloadAndDoesNotRemoveTheCopyOnOpenFailure() = runBlocking {
        val state = RemoteSaveState()
        val finishedWriting = CompletableDeferred<Unit>()
        val opened = mutableListOf<String>()
        val job = state.start(this, "report.pdf", save = {
            opened += "writing"
            finishedWriting.await()
            opened += "closed"
        }, removePartial = { error("Must retain the completed document") }, whenSaved = {
            opened += "open saved document"
            "Saved report.pdf, but no app could open it."
        })
        assertEquals(listOf("writing"), opened)
        finishedWriting.complete(Unit)
        job.join()
        assertEquals(listOf("writing", "closed", "open saved document"), opened)
        assertEquals("Saved report.pdf, but no app could open it.", state.notice)
    }

    @Test fun cancellingNeverRunsTheOpenAction() = runBlocking {
        val state = RemoteSaveState()
        var opened = false
        val job = state.start(this, "report.pdf", save = { awaitCancellation() }, removePartial = { true },
            whenSaved = { opened = true; null })
        assertTrue(state.cancel())
        job.join()
        assertFalse(opened)
        assertEquals("Download cancelled", state.notice)
    }

    @Test fun successfulDownloadDoesNotRemoveItsFile() = runBlocking {
        val state = RemoteSaveState()
        val job = state.start(this, "report.pdf", save = { it(0L, 0L) }, removePartial = { error("Must retain completed file") })
        job.join()
        assertFalse(state.busy)
        assertEquals("Saved report.pdf", state.notice)
    }
}
