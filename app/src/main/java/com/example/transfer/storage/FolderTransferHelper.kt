package com.example.transfer.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.example.transfer.model.OutgoingItem
import com.example.transfer.model.TransferItemKind
import java.io.File

/**
 * Recursive SAF (Storage Access Framework) folder enumerator and receiver path builder.
 *
 * Uses zero broad storage permissions (`READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`
 * are NOT required). Works identically across Android 5.0 (API 21) through Android 17 (API 37).
 */
object FolderTransferHelper {

    /**
     * Prevents directory-traversal attacks ("../../etc/passwd", leading slashes, null bytes,
     * Windows backslashes) when recreating sender-provided relative paths on the receiver.
     */
    fun sanitizeRelativePath(rawPath: String): String {
        val normalized = rawPath.replace('\\', '/').replace("\u0000", "")
        val safeSegments = normalized
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { segment ->
                segment.replace(Regex("[:*?\"<>|]"), "_")
            }
        return if (safeSegments.isEmpty()) "received_file" else safeSegments.joinToString("/")
    }

    /**
     * Recursively enumerates all files inside a SAF directory tree URI, preserving exact
     * relative paths under the selected root folder name.
     */
    fun enumerateFolderTree(context: Context, treeUri: Uri): List<OutgoingItem> {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        val rootName = sanitizeSegment(rootDoc.name ?: "SharedFolder")
        val items = mutableListOf<OutgoingItem>()
        walkDocument(rootDoc, rootName, items)
        return items
    }

    private fun walkDocument(
        doc: DocumentFile,
        currentPath: String,
        out: MutableList<OutgoingItem>,
    ) {
        if (doc.isDirectory) {
            val children = runCatching { doc.listFiles() }.getOrDefault(emptyArray())
            for (child in children) {
                val childName = sanitizeSegment(child.name ?: "item")
                walkDocument(child, "$currentPath/$childName", out)
            }
        } else if (doc.isFile) {
            val fileName = sanitizeSegment(doc.name ?: "file")
            val obbInfo = ObbTransferHelper.parseObbFileName(fileName)
            val kind = when {
                obbInfo != null -> TransferItemKind.OBB
                fileName.endsWith(".apk", ignoreCase = true) -> TransferItemKind.APK
                else -> TransferItemKind.FOLDER_FILE
            }
            out.add(
                OutgoingItem(
                    uri = doc.uri,
                    displayName = fileName,
                    relativePath = sanitizeRelativePath(currentPath),
                    sizeBytes = doc.length().coerceAtLeast(0L),
                    mimeType = doc.type ?: "application/octet-stream",
                    kind = kind,
                    obbPackageName = obbInfo?.packageName,
                    obbVersionCode = obbInfo?.versionCode,
                ),
            )
        }
    }

    /**
     * Resolves metadata for a single document URI chosen via OpenDocument / PickVisualMedia.
     */
    fun inspectDocumentUri(context: Context, uri: Uri): OutgoingItem? {
        val resolver = context.contentResolver
        var displayName = "file"
        var size = 0L
        val mime = resolver.getType(uri) ?: "application/octet-stream"

        runCatching {
            resolver.query(
                uri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        }

        val safeName = sanitizeSegment(displayName)
        val obbInfo = ObbTransferHelper.parseObbFileName(safeName)
        val kind = when {
            obbInfo != null -> TransferItemKind.OBB
            safeName.endsWith(".apk", ignoreCase = true) -> TransferItemKind.APK
            else -> TransferItemKind.FILE
        }

        return OutgoingItem(
            uri = uri,
            displayName = safeName,
            relativePath = safeName,
            sizeBytes = size,
            mimeType = mime,
            kind = kind,
            obbPackageName = obbInfo?.packageName,
            obbVersionCode = obbInfo?.versionCode,
        )
    }

    /**
     * Prepares the destination File under `context.filesDir/received/<sanitizedRelativePath>`,
     * creating missing parent directories and checking canonical path containment.
     */
    fun prepareReceiverFile(baseDir: File, rawRelativePath: String): File {
        val safePath = sanitizeRelativePath(rawRelativePath)
        val target = File(baseDir, safePath)
        val baseCanonical = baseDir.canonicalPath
        val targetCanonical = target.canonicalPath
        require(targetCanonical.startsWith(baseCanonical + File.separator) || targetCanonical == baseCanonical) {
            "Blocked unsafe relative path: $rawRelativePath"
        }
        target.parentFile?.mkdirs()
        return target
    }

    fun hasEnoughFreeSpace(targetDir: File, requiredBytes: Long): Boolean {
        targetDir.mkdirs()
        val usable = targetDir.usableSpace
        return usable <= 0L || usable > requiredBytes + (16L * 1024L * 1024L)
    }

    private fun sanitizeSegment(raw: String): String =
        raw.replace(Regex("[/\\\\:*?\"<>|\u0000]"), "_").trim().ifEmpty { "item" }
}
