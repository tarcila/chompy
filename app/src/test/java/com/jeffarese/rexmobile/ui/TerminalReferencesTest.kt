package com.jeffarese.rexmobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalReferencesTest {
    @Test fun pathAndUrlAreDifferentDestinations() {
        val text = "See (https://example.com/a(b)?q=1#top), ./src/Main.kt:42 or file:///tmp/report%20one.pdf."
        val hits = terminalReferences(text)
        assertEquals(3, hits.size)
        assertEquals("https://example.com/a(b)?q=1#top", (hits[0].target as TerminalReference.Web).destination.url)
        assertEquals(TerminalReference.File("./src/Main.kt", 42), hits[1].target)
        assertEquals(TerminalReference.File("/tmp/report one.pdf"), hits[2].target)
        assertNull(terminalReferenceAt(text, 0))
        assertNull(terminalReferenceAt(text, text.indexOf(",")))
        assertEquals(hits[1].target, terminalReferenceAt(text, text.indexOf("Main")))
    }

    @Test fun programWrappedPathIsOneReferenceFromEitherHalf() {
        val head = " /home/user/Code/Chompy/chompy/app/build/outputs/"
        val tail = " apk/release/app-release.apk"
        val text = "$head\n$tail"
        val expected = TerminalReference.File("/home/user/Code/Chompy/chompy/app/build/outputs/apk/release/app-release.apk")
        assertEquals(listOf(expected), terminalReferences(text, columns = head.length).map { it.target })
        assertEquals(expected, terminalReferenceAt(text, text.indexOf("outputs"), head.length))
        assertEquals(expected, terminalReferenceAt(text, text.indexOf("app-release.apk"), head.length))
        assertNull(terminalReferenceAt(text, head.length + 1, head.length)) // Indent, not file text.
    }

    @Test fun unrelatedIndentedLinesAreNotAppended() {
        val head = " /home/user/Code/Chompy/chompy/app/build/outputs/"
        assertEquals(emptyList<TerminalReferenceHit>(), terminalReferences("$head\n Build successful", head.length))
        assertEquals(emptyList<TerminalReferenceHit>(), terminalReferences("$head\n release/build.apk", head.length + 24))
        assertEquals(listOf(TerminalReference.File("/other/report.txt")),
            terminalReferences("$head\n /other/report.txt", head.length).map { it.target })
    }

    @Test fun unsafeAndAmbiguousTextIsNotLinkified() {
        val text = "https://user@host/path.txt file://foreign-host/tmp/foo.txt config.json a/b /usr/bin/ 10/20"
        assertEquals(emptyList<TerminalReferenceHit>(), terminalReferences(text))
    }
}
