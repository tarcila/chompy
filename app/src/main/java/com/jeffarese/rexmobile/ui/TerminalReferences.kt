package com.jeffarese.rexmobile.ui

import com.jeffarese.rexmobile.rex.WebDestination
import com.jeffarese.rexmobile.terminal.emulator.TerminalEmulator
import com.jeffarese.rexmobile.terminal.emulator.TerminalRow
import java.net.URI

internal sealed interface TerminalReference {
    data class Web(val destination: WebDestination) : TerminalReference
    data class File(val path: String, val line: Int? = null) : TerminalReference
}

internal fun TerminalReference.label(): String = when (this) {
    is TerminalReference.Web -> destination.url
    is TerminalReference.File -> path + (line?.let { ":$it" } ?: "")
}

internal data class TerminalReferenceHit(
    val range: IntRange,
    val target: TerminalReference,
    val gaps: List<IntRange> = emptyList(),
) {
    fun contains(offset: Int): Boolean = offset in range && gaps.none { offset in it }
}

// Consume complete URLs first, including unsupported ones, so their paths aren't offered as files.
private val reference = Regex("""(?i)(?<![\p{L}\p{N}_@/:.~])(?:[a-z][a-z0-9+.-]*://[^\s<>"'`─-╿]+|(?:\.\.?/|/)[\p{L}\p{N}_.@+~/%-]+(?::[0-9]+)?)""")
private val lineSuffix = Regex(":([0-9]+)$")

internal fun terminalReferences(text: String, columns: Int = 0): List<TerminalReferenceHit> {
    val continued = if (columns >= 8) programWrappedPaths(text, columns) else emptyList()
    val plain = plainTerminalReferences(text)
    if (continued.isEmpty()) return plain
    return (plain.filterNot { hit -> continued.any { it.contains(hit.range.first) } } + continued)
        .sortedBy { it.range.first }
}

private fun plainTerminalReferences(text: String): List<TerminalReferenceHit> = reference.findAll(text).mapNotNull { match ->
    val value = trimReference(match.value)
    val target = when {
        value.startsWith("file://", ignoreCase = true) -> {
            val uri = runCatching { URI(value) }.getOrNull() ?: return@mapNotNull null
            if (uri.rawAuthority != null || uri.rawQuery != null || uri.rawFragment != null) return@mapNotNull null
            val path = uri.path?.takeIf { it.startsWith('/') && !it.endsWith('/') && it.none(Char::isISOControl) }
                ?: return@mapNotNull null
            TerminalReference.File(path)
        }
        "://" in value -> WebDestination.parse(value)?.let(TerminalReference::Web) ?: return@mapNotNull null
        else -> {
            val suffix = lineSuffix.find(value)
            val path = suffix?.let { value.substring(0, it.range.first) } ?: value
            if (path.endsWith('/') || path == "/" || path.endsWith("/.") || path.endsWith("/..")) return@mapNotNull null
            TerminalReference.File(path, suffix?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 })
        }
    }
    TerminalReferenceHit(match.range.first until (match.range.first + value.length), target)
}.toList()

internal fun terminalReferenceAt(text: String, offset: Int, columns: Int = 0): TerminalReference? =
    terminalReferences(text, columns).firstOrNull { it.contains(offset) }?.target

private val pathStartAtEdge = Regex("""(?<![\p{L}\p{N}_@/:.~])(?:\.\.?/|/)[\p{L}\p{N}_.@+~/%-]*[/]$""")
private val pathContinuation = Regex("""[\p{L}\p{N}_.@+~%-]+(?:/[\p{L}\p{N}_.@+~%-]+)*/?(?::[0-9]+)?""")

/** Programs sometimes print the line break themselves. Only join a directory tail at the edge
 * to an indented, path-shaped continuation. Never guess mid-component breaks or join prose. */
private fun programWrappedPaths(text: String, columns: Int): List<TerminalReferenceHit> {
    fun nearEdge(length: Int): Boolean = length >= columns - 4 && (length % columns == 0 || length % columns >= columns - 4)
    val lines = text.split('\n')
    var nextOffset = 0
    val offsets = lines.map { line -> nextOffset.also { nextOffset += line.length + 1 } }
    return buildList {
        for (row in 0 until lines.lastIndex) {
            val head = lines[row].trimEnd()
            if (!head.endsWith('/') || !nearEdge(head.length)) continue
            val start = pathStartAtEdge.find(head) ?: continue
            val joined = StringBuilder(start.value)
            val gaps = mutableListOf<IntRange>()
            var end = offsets[row] + head.length
            for (i in row + 1..minOf(lines.lastIndex, row + 12)) {
                val line = lines[i].trimEnd()
                val rest = line.trimStart(' ', '\t', '│', '⎿')
                val indent = line.length - rest.length
                val part = trimReference(rest)
                if (indent == 0 || part.startsWith("./") || part.startsWith("../") || !pathContinuation.matches(part)) break
                gaps += end until (offsets[i] + indent)
                end = offsets[i] + indent + part.length
                joined.append(part)
                if (part.endsWith('/')) {
                    if (!nearEdge(line.length)) break
                    continue
                }
                if ('/' in part || '.' in part || ':' in part) {
                    val file = plainTerminalReferences(joined.toString()).singleOrNull()?.target as? TerminalReference.File
                    if (file != null) add(TerminalReferenceHit((offsets[row] + start.range.first) until end, file, gaps))
                }
                break
            }
        }
    }
}

/** Map the tapped cell to a character offset, including genuine soft wraps and wide cells. */
internal fun terminalReferenceAt(emulator: TerminalEmulator, column: Int, row: Int): TerminalReference? {
    val screen = emulator.screen
    return terminalReferenceAtCell(column, row, -screen.activeTranscriptRows, emulator.mRows - 1,
        emulator.mColumns, screen::getLineWrap, screen::allocateFullLineIfNecessary)
}

internal fun terminalReferenceAtCell(
    column: Int, row: Int, oldest: Int, newest: Int, columns: Int,
    wraps: (Int) -> Boolean, read: (Int) -> TerminalRow,
): TerminalReference? {
    if (column !in 0 until columns || row !in oldest..newest) return null
    // Look on either side of the tap for printed continuations as well as true terminal wraps.
    val start = maxOf(oldest, row - 12)
    val end = minOf(newest, row + 12)
    val text = StringBuilder()
    var offset = -1
    for (index in start..end) {
        val line = read(index)
        val softWrap = wraps(index)
        var length = line.spaceUsed
        if (!softWrap) while (length > 0 && line.mText[length - 1] == ' ') length--
        if (index == row) {
            val cell = line.findStartOfColumn(column)
            if (line.getWidth(column) == 0 || cell >= length) return null
            offset = text.length + cell
        }
        text.append(line.mText, 0, length)
        if (!softWrap) text.append('\n')
    }
    return terminalReferenceAt(text.toString(), offset, columns)
}

private fun trimReference(value: String): String {
    var trimmed = value.trimEnd('.', ',', ';', ':', '!', '?')
    // These closers can surround a URL in prose but can also belong to it.
    for ((open, close) in listOf('(' to ')', '[' to ']', '{' to '}')) {
        while (trimmed.endsWith(close) && trimmed.count { it == close } > trimmed.count { it == open }) {
            trimmed = trimmed.dropLast(1)
        }
    }
    return trimmed
}
