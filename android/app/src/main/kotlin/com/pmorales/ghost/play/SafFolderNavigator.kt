package com.pmorales.ghost.play

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.util.Calendar

internal object SafFolderNavigator {
    private val fileNameDateRegex =
        Regex("(?:^|[^0-9])((?:19|20)\\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])(?:[^0-9]|$)")
    private val intermediateDirs = setOf("Android", "media", "com.whatsapp", "WhatsApp", "Media")

    fun resolvePersistedRootUri(context: Context, uriString: String): Uri? {
        val targetDecoded = Uri.decode(uriString)
        return context.contentResolver.persistedUriPermissions
            .find { Uri.decode(it.uri.toString()).contains(targetDecoded) }
            ?.uri
    }

    fun selectCandidateWeekFolders(
        weekFolders: List<Triple<String, String, Long>>,
        weeksToScan: Int,
        nowMs: Long,
        cutoffMs: Long
    ): List<Triple<String, String, Long>> {
        val candidatePool =
            weekFolders
                .filter { it.second.isNotEmpty() && it.second.all { ch -> ch.isDigit() } }
                .ifEmpty { weekFolders }

        val topByName = candidatePool.sortedByDescending { it.second }.take(weeksToScan)
        val recentlyModified = candidatePool.filter { it.third >= cutoffMs }

        val fallbackFolderNames = mutableSetOf<String>()
        val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
        val calCutoff = Calendar.getInstance().apply { timeInMillis = cutoffMs }
        if (calNow.get(Calendar.MONTH) == Calendar.DECEMBER) {
            fallbackFolderNames.add("${calNow.get(Calendar.YEAR)}01")
        }
        if (calNow.get(Calendar.YEAR) > calCutoff.get(Calendar.YEAR)) {
            fallbackFolderNames.add("${calCutoff.get(Calendar.YEAR)}01")
        }
        val yearBoundaryFallback = candidatePool.filter { it.second in fallbackFolderNames }

        val mergedByDocId = LinkedHashMap<String, Triple<String, String, Long>>()
        for (folder in topByName) mergedByDocId[folder.first] = folder
        if (recentlyModified.size <= weeksToScan + 4) {
            for (folder in recentlyModified) mergedByDocId[folder.first] = folder
        }
        for (folder in yearBoundaryFallback) mergedByDocId[folder.first] = folder

        return mergedByDocId.values.toList()
    }

    fun extractFileNameEndOfDayMs(fileName: String): Long? {
        val match = fileNameDateRegex.find(fileName) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        return try {
            val cal = Calendar.getInstance()
            cal.isLenient = false
            cal.set(year, month - 1, day, 23, 59, 59)
            cal.set(Calendar.MILLISECOND, 999)
            cal.timeInMillis
        } catch (_: Exception) {
            null
        }
    }

    fun isFileWithinCutoff(
        fileName: String,
        lastModified: Long,
        cutoffMs: Long
    ): Boolean {
        if (lastModified < cutoffMs) return false
        val fileNameEndOfDayMs = extractFileNameEndOfDayMs(fileName)
        return fileNameEndOfDayMs == null || fileNameEndOfDayMs >= cutoffMs
    }

    fun findWhatsAppSubfolderDocId(
        context: Context,
        rootUri: Uri,
        rootDocId: String,
        targetName: String
    ): String? {
        if (rootDocId.endsWith("/$targetName") || rootDocId.endsWith(":$targetName")) {
            return rootDocId
        }

        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(rootDocId to 0)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

        while (queue.isNotEmpty()) {
            val (currentDocId, depth) = queue.removeFirst()
            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(rootUri, currentDocId)

            context.contentResolver
                .query(childrenUri, projection, null, null, null)
                ?.use { cursor ->
                    val idIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx =
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)

                    while (cursor.moveToNext()) {
                        if (cursor.getString(mimeIdx) == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val name = cursor.getString(nameIdx) ?: ""
                            val docId = cursor.getString(idIdx)
                            if (name == targetName) {
                                return docId
                            }
                            if (depth < 5 &&
                                intermediateDirs.any { it.equals(name, ignoreCase = true) }
                            ) {
                                queue.add(docId to depth + 1)
                            }
                        }
                    }
                }
        }
        return null
    }
}
