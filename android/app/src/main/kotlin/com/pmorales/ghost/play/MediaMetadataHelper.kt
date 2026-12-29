package com.pmorales.ghost.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal object MediaMetadataHelper {
    private const val DURATION_CACHE_PREFS = "media_duration_cache"

    fun resolveDurationsParallel(
        context: Context,
        items: List<Triple<Uri, Long, Long>>
    ): Map<String, Long> {
        if (items.isEmpty()) return emptyMap()

        val prefs = context.getSharedPreferences(DURATION_CACHE_PREFS, Context.MODE_PRIVATE)
        val results = ConcurrentHashMap<String, Long>(items.size)
        val uncached = mutableListOf<Triple<Uri, Long, Long>>()

        for (item in items) {
            val key = "${item.first}|${item.second}|${item.third}"
            val cached = prefs.getLong(key, -1L)
            if (cached >= 0L) {
                results[item.first.toString()] = cached
            } else {
                uncached.add(item)
            }
        }

        if (uncached.isEmpty()) return results

        val workerCount = minOf(6, uncached.size)
        val chunkSize = (uncached.size + workerCount - 1) / workerCount
        val chunks = uncached.chunked(chunkSize)
        val executor = Executors.newFixedThreadPool(workerCount)
        val newEntries = ConcurrentHashMap<String, Long>(uncached.size)

        try {
            val tasks =
                chunks.map { chunk ->
                    Callable {
                        val retriever = MediaMetadataRetriever()
                        try {
                            for ((uri, lastModified, size) in chunk) {
                                var durationMs = 0L
                                try {
                                    retriever.setDataSource(context, uri)
                                    durationMs =
                                        retriever
                                            .extractMetadata(
                                                MediaMetadataRetriever.METADATA_KEY_DURATION
                                            )
                                            ?.toLongOrNull()
                                            ?: 0L
                                } catch (_: Exception) {}
                                results[uri.toString()] = durationMs
                                newEntries["$uri|$lastModified|$size"] = durationMs
                            }
                        } finally {
                            try {
                                retriever.release()
                            } catch (_: Exception) {}
                        }
                    }
                }
            executor.invokeAll(tasks)
        } finally {
            executor.shutdown()
        }

        if (newEntries.isNotEmpty()) {
            val editor = prefs.edit()
            for ((k, v) in newEntries) {
                editor.putLong(k, v)
            }
            editor.apply()
        }

        return results
    }

    fun getThumbnailBytes(context: Context, uriString: String, isVideo: Boolean): ByteArray? {
        val uri = Uri.parse(uriString)
        var bitmap: Bitmap? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                bitmap = context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
            } catch (_: Exception) {}
        }

        if (bitmap == null) {
            if (isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    bitmap = retriever.getFrameAtTime(0)
                } catch (_: Exception) {} finally {
                    retriever.release()
                }
            } else {
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                    bitmap = BitmapFactory.decodeStream(inputStream, null, options)
                }
            }
        }

        return bitmap?.let {
            val stream = ByteArrayOutputStream()
            it.compress(Bitmap.CompressFormat.JPEG, 80, stream)
            stream.toByteArray()
        }
    }

    fun cacheFile(context: Context, uriString: String, fileName: String): String? {
        val uri = Uri.parse(uriString)
        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        val tempFile = File(context.cacheDir, fileName)
        inputStream.use { input ->
            FileOutputStream(tempFile).use { output ->
                val buffer = ByteArray(4096)
                var bytesRead: Int
                while (input.read(buffer).also { bytesRead = it } != -1) {
                    output.write(buffer, 0, bytesRead)
                }
                output.flush()
            }
        }
        return tempFile.absolutePath
    }
}
