package com.example.imageos.domain.compress_image

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.imageos.domain.compress_image.model.CompressedImageResult
import com.example.imageos.presentation.tools.compress_image.ImageFormat
import com.example.imageos.presentation.tools.compress_image.PickedImage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ImageCompressionWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val requestFilePath = inputData.getString(KEY_REQUEST_FILE)
            ?: return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Missing compression request"))
        val resultFilePath = inputData.getString(KEY_RESULT_FILE)
            ?: return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Missing result output path"))
        val quality = inputData.getInt(KEY_QUALITY, 80)
        val formatName = inputData.getString(KEY_FORMAT) ?: ImageFormat.JPG.name
        val format = runCatching { ImageFormat.valueOf(formatName) }.getOrDefault(ImageFormat.JPG)
        val resizePercent = inputData.getInt(KEY_RESIZE_PERCENT, 100)

        val requestFile = File(requestFilePath)
        if (!requestFile.exists()) {
            return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Compression request file not found"))
        }

        ImageCompressor.cleanupOldTempFiles(applicationContext)

        val requests = readRequestFile(requestFile)
        if (requests.isEmpty()) {
            requestFile.delete()
            return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "No images selected"))
        }

        val total = requests.size
        val results = mutableListOf<CompressedImageResult>()
        var lastError: String? = null

        for ((index, item) in requests.withIndex()) {
            if (isStopped) {
                results.forEach { ImageCompressor.deleteTempFile(it.tempFilePath) }
                requestFile.delete()
                return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Compression canceled"))
            }

            val currentItem = index + 1
            setProgress(
                workDataOf(
                    KEY_PROGRESS to (index.toFloat() / total.toFloat()),
                    KEY_CURRENT_ITEM to currentItem,
                    KEY_TOTAL_ITEMS to total,
                    KEY_CURRENT_FILE_NAME to item.name,
                ),
            )

            try {
                val compressed = ImageCompressor.compressToTempFile(
                    context = applicationContext,
                    id = item.id,
                    originalUri = item.uri,
                    originalName = item.name,
                    knownOriginalSizeBytes = item.sizeBytes,
                    quality = quality,
                    format = format,
                    resizePercent = resizePercent,
                    stagedSourcePath = item.stagedSourcePath,
                )
                results.add(compressed)
            } catch (e: Exception) {
                lastError = e.message ?: "Failed to compress ${item.name}"
            } finally {
                item.stagedSourcePath?.let { ImageCompressor.deleteTempFile(it) }
            }

            setProgress(
                workDataOf(
                    KEY_PROGRESS to (currentItem.toFloat() / total.toFloat()),
                    KEY_CURRENT_ITEM to currentItem,
                    KEY_TOTAL_ITEMS to total,
                    KEY_CURRENT_FILE_NAME to item.name,
                ),
            )
        }

        requestFile.delete()

        if (isStopped) {
            results.forEach { ImageCompressor.deleteTempFile(it.tempFilePath) }
            return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Compression canceled"))
        }

        if (results.isEmpty()) {
            return Result.failure(
                workDataOf(KEY_ERROR_MESSAGE to (lastError ?: "Failed to compress images")),
            )
        }

        val resultFile = File(resultFilePath)
        resultFile.parentFile?.mkdirs()
        writeResultsFile(resultFile, results)

        val failedCount = total - results.size
        return Result.success(
            workDataOf(
                KEY_RESULT_FILE to resultFile.absolutePath,
                KEY_SUCCEEDED_COUNT to results.size,
                KEY_FAILED_COUNT to failedCount,
            ),
        )
    }

    data class RequestItem(
        val id: String,
        val uri: Uri,
        val name: String,
        val sizeBytes: Long,
        val stagedSourcePath: String? = null,
    )

    companion object {
        const val UNIQUE_WORK_NAME = "image_compression_work"
        const val WORK_TAG = "image_compression"
        private const val WORK_DIR_NAME = "compression_work"

        const val KEY_REQUEST_FILE = "request_file"
        const val KEY_RESULT_FILE = "result_file"
        const val KEY_QUALITY = "quality"
        const val KEY_FORMAT = "format"
        const val KEY_RESIZE_PERCENT = "resize_percent"

        const val KEY_PROGRESS = "progress"
        const val KEY_CURRENT_ITEM = "current_item"
        const val KEY_TOTAL_ITEMS = "total_items"
        const val KEY_CURRENT_FILE_NAME = "current_file_name"
        const val KEY_SUCCEEDED_COUNT = "succeeded_count"
        const val KEY_FAILED_COUNT = "failed_count"
        const val KEY_ERROR_MESSAGE = "error_message"

        fun enqueue(
            context: Context,
            images: List<PickedImage>,
            stagedPathsById: Map<String, String> = emptyMap(),
            quality: Int,
            format: ImageFormat,
            resizePercent: Int,
        ): OneTimeWorkRequest {
            val workDir = File(context.cacheDir, WORK_DIR_NAME).apply { mkdirs() }
            val runId = UUID.randomUUID().toString()
            val requestFile = File(workDir, "${runId}_input.json")
            val resultFile = File(workDir, "${runId}_output.json")

            writeRequestFile(requestFile, images, stagedPathsById)

            val inputData = workDataOf(
                KEY_REQUEST_FILE to requestFile.absolutePath,
                KEY_RESULT_FILE to resultFile.absolutePath,
                KEY_QUALITY to quality,
                KEY_FORMAT to format.name,
                KEY_RESIZE_PERCENT to resizePercent,
            )

            val workRequest = OneTimeWorkRequestBuilder<ImageCompressionWorker>()
                .setInputData(inputData)
                .addTag(WORK_TAG)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                workRequest,
            )

            return workRequest
        }

        fun readResultsFile(filePath: String, deleteAfterRead: Boolean = true): List<CompressedImageResult> {
            val file = File(filePath)
            if (!file.exists()) return emptyList()
            return try {
                val jsonArray = JSONArray(file.readText())
                buildList {
                    for (i in 0 until jsonArray.length()) {
                        val obj = jsonArray.getJSONObject(i)
                        add(
                            CompressedImageResult(
                                id = obj.getString("id"),
                                originalUri = Uri.parse(obj.getString("originalUri")),
                                originalName = obj.getString("originalName"),
                                tempFilePath = obj.getString("tempFilePath"),
                                outputFileName = obj.getString("outputFileName"),
                                originalSizeBytes = obj.getLong("originalSizeBytes"),
                                compressedSizeBytes = obj.getLong("compressedSizeBytes"),
                                originalWidth = obj.getInt("originalWidth"),
                                originalHeight = obj.getInt("originalHeight"),
                                compressedWidth = obj.getInt("compressedWidth"),
                                compressedHeight = obj.getInt("compressedHeight"),
                                formatName = obj.getString("formatName"),
                                quality = obj.getInt("quality"),
                                mimeType = obj.getString("mimeType"),
                            ),
                        )
                    }
                }
            } finally {
                if (deleteAfterRead) {
                    runCatching { file.delete() }
                }
            }
        }

        private fun writeRequestFile(
            file: File,
            images: List<PickedImage>,
            stagedPathsById: Map<String, String>,
        ) {
            val jsonArray = JSONArray()
            images.forEach { image ->
                val obj = JSONObject().apply {
                    put("id", image.id)
                    put("uri", image.uri.toString())
                    put("name", image.name)
                    put("sizeBytes", image.sizeBytes)
                    stagedPathsById[image.id]?.let { put("stagedSourcePath", it) }
                }
                jsonArray.put(obj)
            }
            file.writeText(jsonArray.toString())
        }

        private fun readRequestFile(file: File): List<RequestItem> {
            val jsonArray = JSONArray(file.readText())
            return buildList {
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.getJSONObject(i)
                    val stagedPath = obj.optString("stagedSourcePath", "").ifEmpty { null }
                    add(
                        RequestItem(
                            id = obj.getString("id"),
                            uri = Uri.parse(obj.getString("uri")),
                            name = obj.getString("name"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            stagedSourcePath = stagedPath,
                        ),
                    )
                }
            }
        }

        private fun writeResultsFile(file: File, results: List<CompressedImageResult>) {
            val jsonArray = JSONArray()
            results.forEach { result ->
                val obj = JSONObject().apply {
                    put("id", result.id)
                    put("originalUri", result.originalUri.toString())
                    put("originalName", result.originalName)
                    put("tempFilePath", result.tempFilePath)
                    put("outputFileName", result.outputFileName)
                    put("originalSizeBytes", result.originalSizeBytes)
                    put("compressedSizeBytes", result.compressedSizeBytes)
                    put("originalWidth", result.originalWidth)
                    put("originalHeight", result.originalHeight)
                    put("compressedWidth", result.compressedWidth)
                    put("compressedHeight", result.compressedHeight)
                    put("formatName", result.formatName)
                    put("quality", result.quality)
                    put("mimeType", result.mimeType)
                }
                jsonArray.put(obj)
            }
            file.writeText(jsonArray.toString())
        }
    }
}
