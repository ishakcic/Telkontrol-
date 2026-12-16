package com.droidlink.remote.service

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.URLConnection

object SharedFolder {
    private const val PREFS = "droidlink"
    private const val KEY = "shared_tree"

    class Entry(val docId: String, val name: String, val size: Long, val isLocalPath: Boolean = false)

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else false

    fun saved(ctx: Context): Uri? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.let { Uri.parse(it) }

    fun save(ctx: Context, uri: Uri) {
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, uri.toString()).apply()
    }

    fun folderName(uri: Uri): String = try {
        DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').ifEmpty { "Klasör" }
    } catch (_: Exception) {
        "Klasör"
    }

    fun list(ctx: Context, tree: Uri?): List<Entry> {
        if (hasAllFilesAccess() && tree == null) {
            val root = Environment.getExternalStorageDirectory()
            return (root.listFiles()?.toList() ?: emptyList())
                .filter { it.isFile }
                .take(150)
                .map { Entry(it.absolutePath, it.name, it.length(), isLocalPath = true) }
        }
        if (tree == null) return emptyList()
        val out = mutableListOf<Entry>()
        try {
            val parentId = DocumentsContract.getTreeDocumentId(tree)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val cols = arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_SIZE,
                Document.COLUMN_MIME_TYPE
            )
            ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext() && out.size < 150) {
                    val mime = c.getString(3) ?: ""
                    if (mime == Document.MIME_TYPE_DIR) continue
                    val name = c.getString(1) ?: continue
                    val size = if (c.isNull(2)) 0L else c.getLong(2)
                    out.add(Entry(c.getString(0), name, size, isLocalPath = false))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun open(ctx: Context, tree: Uri?, entry: Entry): InputStream? = try {
        if (entry.isLocalPath) {
            FileInputStream(File(entry.docId))
        } else if (tree != null) {
            ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, entry.docId))
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }

    fun rename(ctx: Context, tree: Uri?, entry: Entry, newName: String): Boolean {
        val clean = newName.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        if (clean.isEmpty()) return false
        return try {
            if (entry.isLocalPath) {
                val srcFile = File(entry.docId)
                val dstFile = File(srcFile.parentFile ?: return false, clean)
                srcFile.renameTo(dstFile)
            } else if (tree != null) {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.docId)
                DocumentsContract.renameDocument(ctx.contentResolver, docUri, clean) != null
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun delete(ctx: Context, tree: Uri?, entry: Entry): Boolean {
        return try {
            if (entry.isLocalPath) {
                File(entry.docId).delete()
            } else if (tree != null) {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.docId)
                DocumentsContract.deleteDocument(ctx.contentResolver, docUri)
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}

object FileSaver {
    fun save(ctx: Context, rawName: String, bytes: ByteArray): String? =
        saveStreaming(ctx, rawName) { out -> out.write(bytes) }

    fun saveFromChunks(ctx: Context, rawName: String, totalChunks: Int, chunkAt: (Int) -> ByteArray?): String? =
        saveStreaming(ctx, rawName) { out ->
            for (i in 0 until totalChunks) {
                val part = chunkAt(i) ?: throw IllegalStateException("Missing chunk $i")
                out.write(part)
            }
        }

    private fun saveStreaming(ctx: Context, rawName: String, writeBlock: (OutputStream) -> Unit): String? {
        val name = rawName.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "dosya" }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            var pendingUri: Uri? = null
            try {
                val mime = URLConnection.guessContentTypeFromName(name) ?: "application/octet-stream"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                pendingUri = uri
                val stream = resolver.openOutputStream(uri) ?: run {
                    resolver.delete(uri, null, null)
                    return null
                }
                stream.use(writeBlock)
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Download/$name"
            } catch (_: Exception) {
                pendingUri?.let { try { resolver.delete(it, null, null) } catch (_: Exception) {} }
                null
            }
        } else {
            try {
                val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
                val f = File(dir, name)
                f.outputStream().use(writeBlock)
                f.absolutePath
            } catch (_: Exception) {
                null
            }
        }
    }
}
