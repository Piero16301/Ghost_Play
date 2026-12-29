package com.pmorales.ghost.play

import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private val CHANNEL = "ghostplay/storage"

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "getRecentAudios" ->
                        handleWeeklyMedia(
                            call = call,
                            result = result,
                            targetFolderName = "WhatsApp Voice Notes",
                            fileExtension = ".opus",
                            includeIsVideoFlag = false
                        )
                    "getRecentVideos" ->
                        handleWeeklyMedia(
                            call = call,
                            result = result,
                            targetFolderName = "WhatsApp Video Notes",
                            fileExtension = ".mp4",
                            includeIsVideoFlag = true
                        )
                    "getRecentStates" -> handleRecentStates(call, result)
                    "getThumbnailBytes" -> handleThumbnailBytes(call, result)
                    "cacheFile" -> handleCacheFile(call, result)
                    else -> result.notImplemented()
                }
            }
    }

    private fun handleWeeklyMedia(
        call: MethodCall,
        result: MethodChannel.Result,
        targetFolderName: String,
        fileExtension: String,
        includeIsVideoFlag: Boolean
    ) {
        val uriString = call.argument<String>("uri")
        val weeksToScan = call.argument<Int>("weeks") ?: 2
        if (uriString == null) {
            result.error("INVALID_URI", "URI is null", null)
            return
        }

        Thread {
            try {
                val rootUri =
                    SafFolderNavigator.resolvePersistedRootUri(applicationContext, uriString)
                if (rootUri == null) {
                    runOnUiThread {
                        result.error("INVALID_URI", "No persisted permission for: $uriString", null)
                    }
                    return@Thread
                }

                val resultList =
                    WhatsAppMediaScanner.getRecentWeeklyMedia(
                        context = applicationContext,
                        rootUri = rootUri,
                        weeksToScan = weeksToScan,
                        targetFolderName = targetFolderName,
                        fileExtension = fileExtension,
                        includeIsVideoFlag = includeIsVideoFlag
                    )
                runOnUiThread { result.success(resultList) }
            } catch (e: Exception) {
                runOnUiThread { result.error("READ_ERROR", e.message, null) }
            }
        }.start()
    }

    private fun handleRecentStates(call: MethodCall, result: MethodChannel.Result) {
        val uriString = call.argument<String>("uri")
        if (uriString == null) {
            result.error("INVALID_URI", "URI is null", null)
            return
        }

        Thread {
            try {
                val rootUri =
                    SafFolderNavigator.resolvePersistedRootUri(applicationContext, uriString)
                if (rootUri == null) {
                    runOnUiThread {
                        result.error("INVALID_URI", "No persisted permission for: $uriString", null)
                    }
                    return@Thread
                }

                val sortedFiles = WhatsAppMediaScanner.getRecentStates(applicationContext, rootUri)
                runOnUiThread { result.success(sortedFiles) }
            } catch (e: Exception) {
                runOnUiThread { result.error("READ_ERROR", e.message, null) }
            }
        }.start()
    }

    private fun handleThumbnailBytes(call: MethodCall, result: MethodChannel.Result) {
        val uriString = call.argument<String>("uri")
        val isVideo = call.argument<Boolean>("isVideo") ?: false
        if (uriString == null) {
            result.error("INVALID_URI", "URI is null", null)
            return
        }

        Thread {
            try {
                val bytes =
                    MediaMetadataHelper.getThumbnailBytes(applicationContext, uriString, isVideo)
                runOnUiThread {
                    if (bytes != null) {
                        result.success(bytes)
                    } else {
                        result.error("THUMBNAIL_ERROR", "Could not generate thumbnail", null)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { result.error("THUMBNAIL_ERROR", e.message, null) }
            }
        }.start()
    }

    private fun handleCacheFile(call: MethodCall, result: MethodChannel.Result) {
        val uriString = call.argument<String>("uri")
        val fileName = call.argument<String>("fileName") ?: "temp_file"
        if (uriString == null) {
            result.error("INVALID_URI", "URI is null", null)
            return
        }

        Thread {
            try {
                val path = MediaMetadataHelper.cacheFile(applicationContext, uriString, fileName)
                runOnUiThread {
                    if (path != null) {
                        result.success(path)
                    } else {
                        result.error("CACHE_ERROR", "InputStream is null", null)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { result.error("CACHE_ERROR", e.message, null) }
            }
        }.start()
    }
}
