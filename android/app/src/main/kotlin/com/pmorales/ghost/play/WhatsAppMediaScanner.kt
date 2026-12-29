package com.pmorales.ghost.play

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import java.util.concurrent.TimeUnit

internal object WhatsAppMediaScanner {
    private data class FileInfo(
        val uri: Uri,
        val name: String,
        val lastModified: Long,
        val size: Long
    )

    private val documentProjection =
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )

    fun getRecentWeeklyMedia(
        context: Context,
        rootUri: Uri,
        weeksToScan: Int,
        targetFolderName: String,
        fileExtension: String,
        includeIsVideoFlag: Boolean
    ): List<Map<String, Any>> {
        val rootDocId = DocumentsContract.getTreeDocumentId(rootUri)
        val targetDocId =
            SafFolderNavigator.findWhatsAppSubfolderDocId(
                context,
                rootUri,
                rootDocId,
                targetFolderName
            )
                ?: return emptyList()

        val weekFolders = collectWeekFolders(context, rootUri, targetDocId)
        val safeWeeks = weeksToScan.coerceAtLeast(1)
        val nowMs = System.currentTimeMillis()
        val cutoffMs = nowMs - TimeUnit.DAYS.toMillis(safeWeeks * 7L)
        val foldersToScan =
            SafFolderNavigator.selectCandidateWeekFolders(
                weekFolders = weekFolders,
                weeksToScan = safeWeeks,
                nowMs = nowMs,
                cutoffMs = cutoffMs
            )

        val matchedFiles = mutableListOf<FileInfo>()
        for (folder in foldersToScan) {
            val folderChildrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(rootUri, folder.first)
            context.contentResolver
                .query(folderChildrenUri, documentProjection, null, null, null)
                ?.use { cursor ->
                    val idIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val dateIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    val sizeIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)

                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameIdx) ?: ""
                        if (name.endsWith(fileExtension)) {
                            val date = cursor.getLong(dateIdx)
                            if (SafFolderNavigator.isFileWithinCutoff(name, date, cutoffMs)) {
                                val docId = cursor.getString(idIdx)
                                val size = cursor.getLong(sizeIdx)
                                val fileUri =
                                    DocumentsContract.buildDocumentUriUsingTree(rootUri, docId)
                                matchedFiles.add(FileInfo(fileUri, name, date, size))
                            }
                        }
                    }
                }
        }

        val topFiles = matchedFiles.sortedByDescending { it.lastModified }
        val durations =
            MediaMetadataHelper.resolveDurationsParallel(
                context,
                topFiles.map { Triple(it.uri, it.lastModified, it.size) }
            )

        return topFiles.map { file ->
            val item =
                mutableMapOf<String, Any>(
                    "uri" to file.uri.toString(),
                    "name" to file.name,
                    "date" to file.lastModified,
                    "size" to file.size,
                    "duration" to (durations[file.uri.toString()] ?: 0L)
                )
            if (includeIsVideoFlag) {
                item["is_video"] = true
            }
            item
        }
    }

    fun getRecentStates(context: Context, rootUri: Uri): List<Map<String, Any>> {
        val rootDocId = DocumentsContract.getTreeDocumentId(rootUri)
        val statusesDocId =
            SafFolderNavigator.findWhatsAppSubfolderDocId(
                context,
                rootUri,
                rootDocId,
                ".Statuses"
            )
                ?: return emptyList()

        val statusesChildrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(rootUri, statusesDocId)
        val allStatusFiles = mutableListOf<Map<String, Any>>()
        val retriever = MediaMetadataRetriever()

        try {
            context.contentResolver
                .query(statusesChildrenUri, documentProjection, null, null, null)
                ?.use { cursor ->
                    val idIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val dateIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    val sizeIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)

                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameIdx) ?: ""
                        val mime = cursor.getString(mimeIdx) ?: ""

                        if (name.endsWith(".jpg") || name.endsWith(".mp4")) {
                            val docId = cursor.getString(idIdx)
                            val date = cursor.getLong(dateIdx)
                            val size = cursor.getLong(sizeIdx)
                            val fileUri =
                                DocumentsContract.buildDocumentUriUsingTree(rootUri, docId)
                            val isVideo = name.endsWith(".mp4") || mime.startsWith("video/")
                            var durationMs = 0L

                            if (isVideo) {
                                try {
                                    retriever.setDataSource(context, fileUri)
                                    durationMs =
                                        retriever
                                            .extractMetadata(
                                                MediaMetadataRetriever.METADATA_KEY_DURATION
                                            )
                                            ?.toLongOrNull()
                                            ?: 0L
                                } catch (_: Exception) {}
                            }

                            allStatusFiles.add(
                                mapOf(
                                    "uri" to fileUri.toString(),
                                    "name" to name,
                                    "date" to date,
                                    "size" to size,
                                    "is_video" to isVideo,
                                    "duration" to durationMs
                                )
                            )
                        }
                    }
                }
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {}
        }

        return allStatusFiles.sortedByDescending { it["date"] as Long }
    }

    private fun collectWeekFolders(
        context: Context,
        rootUri: Uri,
        parentDocId: String
    ): List<Triple<String, String, Long>> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(rootUri, parentDocId)
        val weekFolders = mutableListOf<Triple<String, String, Long>>()

        context.contentResolver
            .query(childrenUri, documentProjection, null, null, null)
            ?.use { cursor ->
                val idIdx =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val dateIdx =
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    if (cursor.getString(mimeIdx) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        weekFolders.add(
                            Triple(
                                cursor.getString(idIdx),
                                cursor.getString(nameIdx) ?: "",
                                cursor.getLong(dateIdx)
                            )
                        )
                    }
                }
            }

        return weekFolders
    }
}
