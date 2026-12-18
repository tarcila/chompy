package com.jeffarese.rexmobile.ui

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns

internal data class SavedDocumentName(val uri: Uri, val name: String, val misplacedCounter: Boolean = false)

private val duplicateCounter = Regex(""" \([1-9][0-9]*\)""")

/** Only normalize the provider's misplaced numeric suffix; preserve any other chosen name. */
internal fun correctDuplicateDocumentName(
    uri: Uri,
    requested: String,
    displayName: (Uri) -> String?,
    rename: (Uri, String) -> Uri?,
): SavedDocumentName {
    val actual = displayName(uri) ?: requested
    val dot = requested.lastIndexOf('.')
    if (dot <= 0 || dot == requested.lastIndex || !actual.startsWith(requested)) return SavedDocumentName(uri, actual)
    val suffix = actual.substring(requested.length)
    if (!duplicateCounter.matches(suffix)) return SavedDocumentName(uri, actual)

    val extension = requested.substring(dot)
    val corrected = requested.substring(0, dot) + suffix + extension
    // Rename only the document returned by Create Document. The provider owns collision handling.
    val renamed = rename(uri, corrected) ?: return SavedDocumentName(uri, actual, misplacedCounter = true)
    val renamedName = displayName(renamed) ?: corrected
    return SavedDocumentName(renamed, renamedName, misplacedCounter = !renamedName.endsWith(extension, ignoreCase = true))
}

/** Query and rename through SAF, so no parent-folder access or filesystem paths are needed. */
internal fun prepareSavedDocument(resolver: ContentResolver, uri: Uri, requested: String): SavedDocumentName =
    correctDuplicateDocumentName(uri, requested, displayName = { candidate ->
        runCatching {
            resolver.query(candidate, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
    }, rename = { candidate, name ->
        runCatching {
            val supportsRename = resolver.query(candidate, arrayOf(Document.COLUMN_FLAGS), null, null, null)
                ?.use { cursor -> cursor.moveToFirst() && cursor.getInt(0) and Document.FLAG_SUPPORTS_RENAME != 0 } == true
            if (supportsRename) DocumentsContract.renameDocument(resolver, candidate, name) else null
        }.getOrNull()
    })
