package com.example.jarvisroamie

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.util.Locale

/**
 * File discovery without MANAGE_EXTERNAL_STORAGE. The user explicitly chooses a
 * tree with SAF; media libraries are searched only when their permission is granted.
 */
class FileFinder(private val context: Context) {
    private val memory = MemoryStore(context)

    fun hasStorageAccess(): Boolean {
        if (!memory.getSelectedFolder().isNullOrBlank()) return true
        return if (Build.VERSION.SDK_INT >= 33) {
            hasPermission(Manifest.permission.READ_MEDIA_IMAGES) ||
                hasPermission(Manifest.permission.READ_MEDIA_VIDEO) ||
                hasPermission(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun folderPickerIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)

    fun saveFolder(uri: Uri?) {
        memory.saveSelectedFolder(uri?.toString())
    }

    fun findAndOpenFile(rawQuery: String): String {
        val query = rawQuery.trim()
        if (query.isBlank()) return "Tell me the file name first."
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return "Tell me the file name first."

        val selectedFolder = memory.getSelectedFolder()
        if (!selectedFolder.isNullOrBlank()) {
            val found = findInTree(Uri.parse(selectedFolder), tokens)
            if (found != null) return open(found)
        }
        if (hasMediaPermission()) {
            val found = findInMediaStore(tokens)
            if (found != null) return open(found)
        }
        if (selectedFolder.isNullOrBlank() && !hasMediaPermission()) {
            return "Choose a folder in Files settings, or grant media permission, then try again."
        }
        return "No matching file was found in the accessible locations."
    }

    private data class FoundFile(val name: String, val uri: Uri, val mimeType: String)

    private fun findInTree(root: Uri, tokens: List<String>): FoundFile? {
        val resolver = context.contentResolver
        val best = mutableListOf<FoundFile>()
        var visited = 0
        fun visit(documentId: String, depth: Int) {
            if (visited >= 300 || depth > 4 || best.size >= 20) return
            visited++
            val children = try {
                DocumentsContract.buildChildDocumentsUriUsingTree(root, documentId)
            } catch (_: Exception) { return }
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val typeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext() && visited < 300) {
                    val childId = cursor.getString(idColumn) ?: continue
                    val name = cursor.getString(nameColumn) ?: continue
                    val type = cursor.getString(typeColumn) ?: "application/octet-stream"
                    if (type == DocumentsContract.Document.MIME_TYPE_DIR) {
                        visit(childId, depth + 1)
                    } else {
                        val score = score(name, tokens)
                        if (score > 0) {
                            val uri = try { DocumentsContract.buildDocumentUriUsingTree(root, childId) } catch (_: Exception) { continue }
                            best.add(FoundFile(name, uri, type))
                        }
                    }
                }
            }
        }
        try {
            visit(DocumentsContract.getTreeDocumentId(root), 0)
        } catch (_: Exception) {
            return null
        }
        return best.maxByOrNull { score(it.name, tokens) }
    }

    private fun findInMediaStore(tokens: List<String>): FoundFile? {
        val collections = mutableListOf<Uri>()
        collections.add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        collections.add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        collections.add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            collections.add(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
        }
        val best = mutableListOf<FoundFile>()
        for (collection in collections) {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE
            )
            try {
                context.contentResolver.query(
                    collection, projection, null, null,
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC LIMIT 250"
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val typeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameColumn) ?: continue
                        val score = score(name, tokens)
                        if (score > 0) {
                            val id = cursor.getLong(idColumn)
                            best.add(FoundFile(
                                name,
                                ContentUris.withAppendedId(collection, id),
                                cursor.getString(typeColumn) ?: "application/octet-stream"
                            ))
                        }
                    }
                }
            } catch (_: Exception) {
                // A denied collection should not prevent the others from being searched.
            }
        }
        return best.maxByOrNull { score(it.name, tokens) }
    }

    private fun open(file: FoundFile): String {
        return try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(file.uri, file.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${file.name}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            "Opening ${file.name}."
        } catch (_: Exception) {
            "I found ${file.name}, but no app can open it."
        }
    }

    private fun hasMediaPermission(): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        hasPermission(Manifest.permission.READ_MEDIA_IMAGES) ||
            hasPermission(Manifest.permission.READ_MEDIA_VIDEO) ||
            hasPermission(Manifest.permission.READ_MEDIA_AUDIO)
    } else {
        hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun hasPermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun tokenize(query: String): List<String> = query
        .lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9. ]"), " ")
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() && it !in setOf("file", "document", "doc", "open", "my", "the", "a", "find") }
        .take(4)

    private fun score(name: String, tokens: List<String>): Int {
        val normalized = name.lowercase(Locale.ROOT)
        val base = normalized.substringBeforeLast('.')
        var result = 0
        tokens.forEach { token ->
            when {
                normalized == token || base == token -> result += 5
                base.contains(token) -> result += 3
                normalized.contains(token) -> result += 1
            }
        }
        return result
    }
}
