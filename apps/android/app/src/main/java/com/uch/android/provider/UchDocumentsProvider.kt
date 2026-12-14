package com.uch.android.provider

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import com.uch.android.UchApplication
import java.io.FileNotFoundException

/**
 * Exposes ready private Library files in Android's system file picker (UX-11).
 * Respects vault lock state: returns empty root when vault is locked.
 */
class UchDocumentsProvider : DocumentsProvider() {
    private val defaultRootProjection = arrayOf(
        Root.COLUMN_ROOT_ID,
        Root.COLUMN_MIME_TYPES,
        Root.COLUMN_FLAGS,
        Root.COLUMN_ICON,
        Root.COLUMN_TITLE,
        Root.COLUMN_SUMMARY,
        Root.COLUMN_DOCUMENT_ID,
    )

    private val defaultDocProjection = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_LAST_MODIFIED,
        Document.COLUMN_FLAGS,
        Document.COLUMN_SIZE,
    )

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cols = projection ?: defaultRootProjection
        val result = MatrixCursor(cols)
        val app = context?.applicationContext as? UchApplication
        result.newRow().apply {
            add(Root.COLUMN_ROOT_ID, "uch_root")
            add(Root.COLUMN_DOCUMENT_ID, "root")
            add(Root.COLUMN_TITLE, "Universal Content Hub")
            add(Root.COLUMN_SUMMARY, if (app?.vault?.isVaultLocked == true) "Vault Locked" else "Private Library")
            add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH)
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_ICON, com.uch.android.R.mipmap.ic_launcher)
        }
        return result
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cols = projection ?: defaultDocProjection
        val result = MatrixCursor(cols)
        if (documentId == "root") {
            result.newRow().apply {
                add(Document.COLUMN_DOCUMENT_ID, "root")
                add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
                add(Document.COLUMN_DISPLAY_NAME, "UCH Library")
                add(Document.COLUMN_FLAGS, 0)
                add(Document.COLUMN_SIZE, 0L)
            }
            return result
        }
        val app = context?.applicationContext as? UchApplication ?: return result
        if (app.vault.isVaultLocked) return result
        val item = app.vault.listItems(includeTrashed = false).find { it.id == documentId } ?: return result
        val ver = item.activeVersion ?: return result
        result.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, item.id)
            add(Document.COLUMN_MIME_TYPE, ver.mime)
            add(Document.COLUMN_DISPLAY_NAME, item.title)
            add(Document.COLUMN_SIZE, ver.bytes)
            add(Document.COLUMN_FLAGS, 0)
            add(Document.COLUMN_LAST_MODIFIED, System.currentTimeMillis())
        }
        return result
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val cols = projection ?: defaultDocProjection
        val result = MatrixCursor(cols)
        val app = context?.applicationContext as? UchApplication ?: return result
        if (parentDocumentId != "root" || app.vault.isVaultLocked) return result

        for (item in app.vault.listItems(includeTrashed = false)) {
            if (item.state != "ready") continue
            val ver = item.activeVersion ?: continue
            result.newRow().apply {
                add(Document.COLUMN_DOCUMENT_ID, item.id)
                add(Document.COLUMN_MIME_TYPE, ver.mime)
                add(Document.COLUMN_DISPLAY_NAME, item.title)
                add(Document.COLUMN_SIZE, ver.bytes)
                add(Document.COLUMN_FLAGS, 0)
                add(Document.COLUMN_LAST_MODIFIED, System.currentTimeMillis())
            }
        }
        return result
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        val app = context?.applicationContext as? UchApplication ?: throw FileNotFoundException("App unavailable")
        if (app.vault.isVaultLocked) throw FileNotFoundException("UCH Vault is locked")
        val item = app.vault.listItems(includeTrashed = false).find { it.id == documentId }
            ?: throw FileNotFoundException("Document not found")
        val ver = item.activeVersion ?: throw FileNotFoundException("Version missing")
        val file = app.vault.getBlobFile(ver)
        if (!file.exists()) throw FileNotFoundException("Blob file missing")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
}
