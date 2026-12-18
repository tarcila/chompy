package com.jeffarese.rexmobile.ui

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract.Document
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedDocumentNameTest {
    private val initial = Uri.parse("content://example/document/created")
    private val changed = Uri.parse("content://example/document/renamed")

    @Test fun androidProviderReceivesTheRenameAndReturnsTheWritableUri() {
        var newName: String? = null
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = "application/vnd.android.package-archive"
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
                val columns = checkNotNull(projection).toList().toTypedArray()
                return MatrixCursor(columns).apply {
                    addRow(columns.map {
                        when (it) {
                            Document.COLUMN_DISPLAY_NAME -> if (uri == changed) newName else "app-release.apk (1)"
                            Document.COLUMN_FLAGS -> Document.FLAG_SUPPORTS_RENAME
                            else -> error("unexpected projection $it")
                        }
                    })
                }
            }
            override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert")
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = error("Unexpected update")
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = error("Unexpected deletion")
            @Suppress("DEPRECATION")
            override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
                assertEquals("android:renameDocument", method)
                assertEquals(initial, extras?.getParcelable<Uri>("uri"))
                newName = extras?.getString(Document.COLUMN_DISPLAY_NAME)
                return Bundle().apply { putParcelable("uri", changed) }
            }
        }
        val context = ApplicationProvider.getApplicationContext<Application>()
        provider.attachInfo(context, ProviderInfo().apply { authority = "example"; packageName = context.packageName })
        ShadowContentResolver.registerProviderInternal("example", provider)
        val resolver = context.contentResolver
        resolver.query(initial, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS), null, null, null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals("app-release.apk (1)", it.getString(0))
            assertEquals(Document.FLAG_SUPPORTS_RENAME, it.getInt(1))
        }
        val saved = prepareSavedDocument(resolver, initial, "app-release.apk")
        assertEquals("app-release (1).apk", newName)
        assertEquals(changed, saved.uri)
        assertFalse(saved.misplacedCounter)
    }

    @Test fun misplacedDuplicateSuffixIsMovedBeforeExtensionAndReturnedUriIsUsed() {
        val attempts = mutableListOf<Pair<Uri, String>>()
        val saved = correctDuplicateDocumentName(initial, "app-release.apk", displayName = {
            when (it) {
                initial -> "app-release.apk (1)"
                changed -> "app-release (1).apk"
                else -> error("unexpected URI")
            }
        }, rename = { uri, name -> attempts += uri to name; changed })
        assertEquals(listOf(initial to "app-release (1).apk"), attempts)
        assertEquals(changed, saved.uri)
        assertEquals("app-release (1).apk", saved.name)
        assertFalse(saved.misplacedCounter)
    }

    @Test fun alreadyCorrectAndUserChosenNamesAreNotChanged() {
        for (name in listOf("app-release.apk", "app-release (2).apk", "renamed.apk (1)", "app-release.apk (draft)")) {
            val saved = correctDuplicateDocumentName(initial, "app-release.apk", { name }) { _, _ ->
                error("Must not rename $name")
            }
            assertEquals(name, saved.name)
            assertEquals(initial, saved.uri)
            assertFalse(saved.misplacedCounter)
        }
    }

    @Test fun unsupportedRenameKeepsDocumentAndReportsTheActualName() {
        val saved = correctDuplicateDocumentName(initial, "app-release.apk", { "app-release.apk (12)" }) { _, _ -> null }
        assertEquals(initial, saved.uri)
        assertEquals("app-release.apk (12)", saved.name)
        assertTrue(saved.misplacedCounter)
    }
}
