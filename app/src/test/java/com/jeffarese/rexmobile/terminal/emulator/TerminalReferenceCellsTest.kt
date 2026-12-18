package com.jeffarese.rexmobile.terminal.emulator

import com.jeffarese.rexmobile.ui.TerminalReference
import com.jeffarese.rexmobile.ui.terminalReferenceAtCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalReferenceCellsTest {
    @Test fun scrolledSoftWrappedUrlUsesTerminalCellOffsets() {
        // First cell is a wide glyph. Its right cell occupies a column, not a text position.
        val top = row("漢 http://ex", intArrayOf(0, 1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11), wraps = true)
        val continuation = row("ample.test  ", IntArray(13) { it }, wraps = false)
        val rows = mapOf(-2 to top, -1 to continuation)
        fun hit(column: Int, row: Int) = terminalReferenceAtCell(column, row, -2, -1, 12, { it == -2 }, rows::getValue)
        for ((column, line) in listOf(3 to -2, 11 to -2, 0 to -1, 8 to -1)) {
            assertEquals("http://example.test", (hit(column, line) as TerminalReference.Web).destination.url)
        }
        assertNull(hit(1, -2)) // Wide-glyph continuation, not the URL.
        assertNull(hit(10, -1)) // The blank cell after the link.
        assertNull(hit(0, -3)) // Outside the retained scrollback.
    }

    @Test fun programWrappedFileRespondsOnBothRows() {
        val head = " /home/user/projects/chompy/app/build/outputs/"
        val tail = " apk/release/app-release.apk"
        val width = head.length
        val rows = listOf(head, tail).map { part ->
            TerminalRow(width, 0).apply {
                fill(part.padEnd(width).toCharArray(), IntArray(width + 1) { it }, LongArray(width), booleanArrayOf(false), 0)
            }
        }
        val expected = TerminalReference.File("/home/user/projects/chompy/app/build/outputs/apk/release/app-release.apk")
        fun hit(column: Int, line: Int) = terminalReferenceAtCell(column, line, 0, 1, width, { false }, rows::get)
        assertEquals(expected, hit(head.indexOf("outputs"), 0))
        assertEquals(expected, hit(tail.indexOf("release"), 1))
        assertNull(hit(0, 1))
        assertNull(hit(tail.length, 1))
    }

    private fun row(value: String, starts: IntArray, wraps: Boolean) = TerminalRow(12, 0).apply {
        fill(value.toCharArray(), starts, LongArray(12), booleanArrayOf(wraps), 0)
    }
}
