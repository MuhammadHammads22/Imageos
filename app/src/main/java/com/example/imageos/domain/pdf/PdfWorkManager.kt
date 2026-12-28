package com.example.imageos.domain.pdf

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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object PdfWorkKeys {
    const val KEY_REQUEST_FILE = "pdf_request_file"
    const val KEY_RESULT_FILE = "pdf_result_file"
    const val KEY_PROGRESS = "pdf_progress"
    const val KEY_CURRENT_ITEM = "pdf_current_item"
    const val KEY_TOTAL_ITEMS = "pdf_total_items"
    const val KEY_CURRENT_LABEL = "pdf_current_label"
    const val KEY_ERROR_MESSAGE = "pdf_error_message"
    const val KEY_OUTPUT_PDF_PATH = "pdf_output_path"
    const val KEY_OUTPUT_PDF_NAME = "pdf_output_name"
    const val KEY_OUTPUT_PAGE_COUNT = "pdf_output_pages"
    const val KEY_OUTPUT_SIZE_BYTES = "pdf_output_size"
    const val KEY_ORIGINAL_SIZE_BYTES = "pdf_original_size"

    const val WORK_IMAGES_TO_PDF = "images_to_pdf_work"
    const val WORK_PDF_TO_IMAGES = "pdf_to_images_work"
    const val WORK_PDF_EDIT_EXPORT = "pdf_edit_export_work"
}

class ImagesToPdfWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val requestPath = inputData.getString(PdfWorkKeys.KEY_REQUEST_FILE)
            ?: return Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to "Missing PDF request"))
        val requestFile = File(requestPath)
        if (!requestFile.exists()) {
            return Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to "PDF request file not found"))
        }

        PdfStorageHelper.cleanupOldPdfTempFiles(applicationContext)

        return try {
            val root = JSONObject(requestFile.readText())
            val options = root.getJSONObject("options").toPdfCreateOptions()
            val imagesJson = root.getJSONArray("images")
            val inputs = buildList {
                for (i in 0 until imagesJson.length()) {
                    val obj = imagesJson.getJSONObject(i)
                    add(
                        PdfDocumentEngine.ImagePageInput(
                            id = obj.getString("id"),
                            stagedImagePath = obj.getString("stagedPath"),
                            originalName = obj.getString("name"),
                            rotationDegrees = obj.optInt("rotation", 0),
                        ),
                    )
                }
            }

            val summary = PdfDocumentEngine.createPdfFromImages(
                context = applicationContext,
                images = inputs,
                options = options,
                isStopped = { isStopped },
                onProgress = { current, total, name ->
                    setProgress(
                        workDataOf(
                            PdfWorkKeys.KEY_PROGRESS to ((current - 1).toFloat() / total.coerceAtLeast(1)),
                            PdfWorkKeys.KEY_CURRENT_ITEM to current,
                            PdfWorkKeys.KEY_TOTAL_ITEMS to total,
                            PdfWorkKeys.KEY_CURRENT_LABEL to name,
                        ),
                    )
                },
            )

            inputs.forEach { PdfStorageHelper.deleteFileQuietly(it.stagedImagePath) }
            requestFile.delete()

            Result.success(
                workDataOf(
                    PdfWorkKeys.KEY_OUTPUT_PDF_PATH to summary.tempFilePath,
                    PdfWorkKeys.KEY_OUTPUT_PDF_NAME to summary.outputFileName,
                    PdfWorkKeys.KEY_OUTPUT_PAGE_COUNT to summary.pageCount,
                    PdfWorkKeys.KEY_OUTPUT_SIZE_BYTES to summary.sizeBytes,
                    PdfWorkKeys.KEY_ORIGINAL_SIZE_BYTES to (summary.originalSizeBytes ?: 0L),
                ),
            )
        } catch (e: Exception) {
            requestFile.delete()
            Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to (e.message ?: "Failed to create PDF")))
        }
    }

    companion object {
        fun enqueue(
            context: Context,
            images: List<PdfDocumentEngine.ImagePageInput>,
            options: PdfCreateOptions,
        ): OneTimeWorkRequest {
            val workDir = File(context.cacheDir, PdfStorageHelper.PDF_WORK_DIR).apply { mkdirs() }
            val requestFile = File(workDir, "img2pdf_${UUID.randomUUID()}.json")

            val imagesArr = JSONArray()
            images.forEach { item ->
                imagesArr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("stagedPath", item.stagedImagePath)
                        put("name", item.originalName)
                        put("rotation", item.rotationDegrees)
                    },
                )
            }
            val root = JSONObject().apply {
                put("options", options.toJson())
                put("images", imagesArr)
            }
            requestFile.writeText(root.toString())

            val request = OneTimeWorkRequestBuilder<ImagesToPdfWorker>()
                .setInputData(workDataOf(PdfWorkKeys.KEY_REQUEST_FILE to requestFile.absolutePath))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                PdfWorkKeys.WORK_IMAGES_TO_PDF,
                ExistingWorkPolicy.REPLACE,
                request,
            )
            return request
        }
    }
}

class PdfToImagesWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val requestPath = inputData.getString(PdfWorkKeys.KEY_REQUEST_FILE)
            ?: return Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to "Missing export request"))
        val requestFile = File(requestPath)
        if (!requestFile.exists()) {
            return Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to "Export request not found"))
        }

        val resultFile = File(
            File(applicationContext.cacheDir, PdfStorageHelper.PDF_WORK_DIR).apply { mkdirs() },
            "pdf2img_out_${UUID.randomUUID()}.json",
        )

        return try {
            val root = JSONObject(requestFile.readText())
            val stagedPdfPath = root.getString("stagedPdfPath")
            val originalPdfUri = root.getString("originalPdfUri")
            val originalPdfName = root.getString("originalPdfName")
            val dpi = root.optInt("dpi", 150)
            val quality = root.optInt("quality", 90)
            val format = runCatching {
                PdfImageExportFormat.valueOf(root.getString("format"))
            }.getOrDefault(PdfImageExportFormat.JPG)
            val pagesArr = root.getJSONArray("pageIndices")
            val pageIndices = buildList {
                for (i in 0 until pagesArr.length()) add(pagesArr.getInt(i))
            }

            val results = PdfDocumentEngine.extractPdfPagesToImages(
                context = applicationContext,
                stagedPdfPath = stagedPdfPath,
                originalPdfUriString = originalPdfUri,
                originalPdfName = originalPdfName,
                pageIndices = pageIndices,
                dpi = dpi,
                format = format,
                quality = quality,
                isStopped = { isStopped },
                onProgress = { current, total, label ->
                    setProgress(
                        workDataOf(
                            PdfWorkKeys.KEY_PROGRESS to ((current - 1).toFloat() / total.coerceAtLeast(1)),
                            PdfWorkKeys.KEY_CURRENT_ITEM to current,
                            PdfWorkKeys.KEY_TOTAL_ITEMS to total,
                            PdfWorkKeys.KEY_CURRENT_LABEL to label,
                        ),
                    )
                },
            )

            writeResults(resultFile, results)
            requestFile.delete()

            Result.success(workDataOf(PdfWorkKeys.KEY_RESULT_FILE to resultFile.absolutePath))
        } catch (e: Exception) {
            requestFile.delete()
            Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to (e.message ?: "Failed to export PDF pages")))
        }
    }

    companion object {
        fun enqueue(
            context: Context,
            stagedPdfPath: String,
            originalPdfUri: String,
            originalPdfName: String,
            pageIndices: List<Int>,
            dpi: Int,
            format: PdfImageExportFormat,
            quality: Int,
        ): OneTimeWorkRequest {
            val workDir = File(context.cacheDir, PdfStorageHelper.PDF_WORK_DIR).apply { mkdirs() }
            val requestFile = File(workDir, "pdf2img_${UUID.randomUUID()}.json")
            val pagesArr = JSONArray().apply { pageIndices.sorted().forEach { put(it) } }
            val root = JSONObject().apply {
                put("stagedPdfPath", stagedPdfPath)
                put("originalPdfUri", originalPdfUri)
                put("originalPdfName", originalPdfName)
                put("dpi", dpi)
                put("format", format.name)
                put("quality", quality)
                put("pageIndices", pagesArr)
            }
            requestFile.writeText(root.toString())

            val request = OneTimeWorkRequestBuilder<PdfToImagesWorker>()
                .setInputData(workDataOf(PdfWorkKeys.KEY_REQUEST_FILE to requestFile.absolutePath))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                PdfWorkKeys.WORK_PDF_TO_IMAGES,
                ExistingWorkPolicy.REPLACE,
                request,
            )
            return request
        }

        private fun writeResults(file: File, results: List<CompressedImageResult>) {
            val arr = JSONArray()
            results.forEach { r ->
                arr.put(
                    JSONObject().apply {
                        put("id", r.id)
                        put("originalUri", r.originalUri.toString())
                        put("originalName", r.originalName)
                        put("tempFilePath", r.tempFilePath)
                        put("outputFileName", r.outputFileName)
                        put("originalSizeBytes", r.originalSizeBytes)
                        put("compressedSizeBytes", r.compressedSizeBytes)
                        put("originalWidth", r.originalWidth)
                        put("originalHeight", r.originalHeight)
                        put("compressedWidth", r.compressedWidth)
                        put("compressedHeight", r.compressedHeight)
                        put("formatName", r.formatName)
                        put("quality", r.quality)
                        put("mimeType", r.mimeType)
                    },
                )
            }
            file.writeText(arr.toString())
        }

        fun readResults(path: String): List<CompressedImageResult> {
            val file = File(path)
            if (!file.exists()) return emptyList()
            return try {
                val arr = JSONArray(file.readText())
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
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
                runCatching { file.delete() }
            }
        }
    }
}

class PdfEditExportWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val requestPath = inputData.getString(PdfWorkKeys.KEY_REQUEST_FILE)
            ?: return Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to "Missing PDF edit request"))
        val requestFile = File(requestPath)
        if (!requestFile.exists()) {
            return Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to "PDF edit request not found"))
        }

        PdfStorageHelper.cleanupOldPdfTempFiles(applicationContext)

        return try {
            val root = JSONObject(requestFile.readText())
            val outputFileName = root.getString("outputFileName")
            val originalSizeBytes = root.optLong("originalSizeBytes", 0L).takeIf { it > 0L }
            val globalWatermark = root.getJSONObject("globalWatermark").toWatermarkConfig()
            val pageNumberPosition = runCatching {
                PdfPageNumberPosition.valueOf(root.getString("pageNumberPosition"))
            }.getOrDefault(PdfPageNumberPosition.NONE)
            val pageNumberStyle = runCatching {
                PdfPageNumberStyle.valueOf(root.getString("pageNumberStyle"))
            }.getOrDefault(PdfPageNumberStyle.PAGE_OF_TOTAL)
            val pageNumberStart = root.optInt("pageNumberStart", 1)
            val renderDpi = root.optInt("renderDpi", 150)
            val jpegQuality = root.optInt("jpegQuality", 85)
            val pagesArr = root.getJSONArray("pages")
            val pages = buildList {
                for (i in 0 until pagesArr.length()) {
                    add(pagesArr.getJSONObject(i).toEditablePdfPage())
                }
            }

            val summary = PdfDocumentEngine.buildEditedPdf(
                context = applicationContext,
                pages = pages,
                outputFileName = outputFileName,
                originalSizeBytes = originalSizeBytes,
                globalWatermark = globalWatermark,
                pageNumberPosition = pageNumberPosition,
                pageNumberStyle = pageNumberStyle,
                pageNumberStart = pageNumberStart,
                renderDpi = renderDpi,
                jpegQuality = jpegQuality,
                isStopped = { isStopped },
                onProgress = { current, total, label ->
                    setProgress(
                        workDataOf(
                            PdfWorkKeys.KEY_PROGRESS to ((current - 1).toFloat() / total.coerceAtLeast(1)),
                            PdfWorkKeys.KEY_CURRENT_ITEM to current,
                            PdfWorkKeys.KEY_TOTAL_ITEMS to total,
                            PdfWorkKeys.KEY_CURRENT_LABEL to label,
                        ),
                    )
                },
            )

            requestFile.delete()
            Result.success(
                workDataOf(
                    PdfWorkKeys.KEY_OUTPUT_PDF_PATH to summary.tempFilePath,
                    PdfWorkKeys.KEY_OUTPUT_PDF_NAME to summary.outputFileName,
                    PdfWorkKeys.KEY_OUTPUT_PAGE_COUNT to summary.pageCount,
                    PdfWorkKeys.KEY_OUTPUT_SIZE_BYTES to summary.sizeBytes,
                    PdfWorkKeys.KEY_ORIGINAL_SIZE_BYTES to (summary.originalSizeBytes ?: 0L),
                ),
            )
        } catch (e: Exception) {
            requestFile.delete()
            Result.failure(workDataOf(PdfWorkKeys.KEY_ERROR_MESSAGE to (e.message ?: "Failed to export edited PDF")))
        }
    }

    companion object {
        fun enqueue(
            context: Context,
            pages: List<EditablePdfPage>,
            outputFileName: String,
            originalSizeBytes: Long?,
            globalWatermark: PdfWatermarkConfig,
            pageNumberPosition: PdfPageNumberPosition,
            pageNumberStyle: PdfPageNumberStyle,
            pageNumberStart: Int,
            renderDpi: Int,
            jpegQuality: Int,
        ): OneTimeWorkRequest {
            val workDir = File(context.cacheDir, PdfStorageHelper.PDF_WORK_DIR).apply { mkdirs() }
            val requestFile = File(workDir, "pdfedit_${UUID.randomUUID()}.json")

            val pagesArr = JSONArray().apply {
                pages.forEach { put(it.toJson()) }
            }
            val root = JSONObject().apply {
                put("outputFileName", outputFileName)
                put("originalSizeBytes", originalSizeBytes ?: 0L)
                put("globalWatermark", globalWatermark.toJson())
                put("pageNumberPosition", pageNumberPosition.name)
                put("pageNumberStyle", pageNumberStyle.name)
                put("pageNumberStart", pageNumberStart)
                put("renderDpi", renderDpi)
                put("jpegQuality", jpegQuality)
                put("pages", pagesArr)
            }
            requestFile.writeText(root.toString())

            val request = OneTimeWorkRequestBuilder<PdfEditExportWorker>()
                .setInputData(workDataOf(PdfWorkKeys.KEY_REQUEST_FILE to requestFile.absolutePath))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                PdfWorkKeys.WORK_PDF_EDIT_EXPORT,
                ExistingWorkPolicy.REPLACE,
                request,
            )
            return request
        }
    }
}

private fun PdfWatermarkConfig.toJson(): JSONObject = JSONObject().apply {
    put("enabled", enabled)
    put("text", text)
    put("opacity", opacity.toDouble())
    put("fontSizeSp", fontSizeSp.toDouble())
    put("angleDegrees", angleDegrees.toDouble())
    put("colorArgb", colorArgb)
}

private fun JSONObject.toWatermarkConfig(): PdfWatermarkConfig = PdfWatermarkConfig(
    enabled = optBoolean("enabled", false),
    text = optString("text", "CONFIDENTIAL"),
    opacity = optDouble("opacity", 0.2).toFloat(),
    fontSizeSp = optDouble("fontSizeSp", 42.0).toFloat(),
    angleDegrees = optDouble("angleDegrees", -35.0).toFloat(),
    colorArgb = optInt("colorArgb", 0xFF666666.toInt()),
)

private fun PdfCreateOptions.toJson(): JSONObject = JSONObject().apply {
    put("outputName", outputName)
    put("pageSize", pageSize.name)
    put("orientation", orientation.name)
    put("margin", margin.name)
    put("fitMode", fitMode.name)
    put("imageQuality", imageQuality)
    put("watermark", watermark.toJson())
    put("pageNumberPosition", pageNumberPosition.name)
    put("pageNumberStyle", pageNumberStyle.name)
}

private fun JSONObject.toPdfCreateOptions(): PdfCreateOptions = PdfCreateOptions(
    outputName = optString("outputName", "ImageOS_Document"),
    pageSize = runCatching { PdfPageSize.valueOf(optString("pageSize")) }.getOrDefault(PdfPageSize.A4),
    orientation = runCatching { PdfOrientation.valueOf(optString("orientation")) }.getOrDefault(PdfOrientation.AUTO),
    margin = runCatching { PdfMargin.valueOf(optString("margin")) }.getOrDefault(PdfMargin.SMALL),
    fitMode = runCatching { PdfImageFit.valueOf(optString("fitMode")) }.getOrDefault(PdfImageFit.FIT),
    imageQuality = optInt("imageQuality", 85),
    watermark = optJSONObject("watermark")?.toWatermarkConfig() ?: PdfWatermarkConfig(),
    pageNumberPosition = runCatching { PdfPageNumberPosition.valueOf(optString("pageNumberPosition")) }
        .getOrDefault(PdfPageNumberPosition.NONE),
    pageNumberStyle = runCatching { PdfPageNumberStyle.valueOf(optString("pageNumberStyle")) }
        .getOrDefault(PdfPageNumberStyle.PAGE_OF_TOTAL),
)

private fun EditablePdfPage.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("rotationDegrees", rotationDegrees)
    put("cropMarginPercent", cropMarginPercent)
    put("isDeleted", isDeleted)
    watermarkOverride?.let { put("watermarkOverride", it.toJson()) }

    val sourceObj = JSONObject()
    when (val src = source) {
        is PdfPageSource.FromPdf -> {
            sourceObj.put("type", "pdf")
            sourceObj.put("stagedPdfPath", src.stagedPdfPath)
            sourceObj.put("sourcePageIndex", src.sourcePageIndex)
            sourceObj.put("sourceDisplayName", src.sourceDisplayName)
            sourceObj.put("baseWidthPt", src.baseWidthPt)
            sourceObj.put("baseHeightPt", src.baseHeightPt)
        }
        is PdfPageSource.FromImage -> {
            sourceObj.put("type", "image")
            sourceObj.put("stagedImagePath", src.stagedImagePath)
            sourceObj.put("displayName", src.displayName)
            sourceObj.put("widthPx", src.widthPx)
            sourceObj.put("heightPx", src.heightPx)
        }
        is PdfPageSource.Blank -> {
            sourceObj.put("type", "blank")
            sourceObj.put("style", src.style.name)
            sourceObj.put("widthPt", src.widthPt)
            sourceObj.put("heightPt", src.heightPt)
        }
    }
    put("source", sourceObj)

    put(
        "textOverlays",
        JSONArray().apply {
            textOverlays.forEach { t ->
                put(
                    JSONObject().apply {
                        put("id", t.id)
                        put("text", t.text)
                        put("x", t.xFraction.toDouble())
                        put("y", t.yFraction.toDouble())
                        put("size", t.textSizeSp.toDouble())
                        put("color", t.colorArgb)
                        put("bold", t.bold)
                        if (t.backgroundColorArgb != null) put("bg", t.backgroundColorArgb)
                    },
                )
            }
        },
    )

    put(
        "rectOverlays",
        JSONArray().apply {
            rectOverlays.forEach { r ->
                put(
                    JSONObject().apply {
                        put("id", r.id)
                        put("left", r.left.toDouble())
                        put("top", r.top.toDouble())
                        put("right", r.right.toDouble())
                        put("bottom", r.bottom.toDouble())
                        put("color", r.colorArgb)
                        put("isFilled", r.isFilled)
                        put("alpha", r.alpha.toDouble())
                    },
                )
            }
        },
    )

    put(
        "strokes",
        JSONArray().apply {
            strokes.forEach { s ->
                val pts = JSONArray()
                s.points.forEach { (x, y) ->
                    pts.put(JSONArray().put(x.toDouble()).put(y.toDouble()))
                }
                put(
                    JSONObject().apply {
                        put("id", s.id)
                        put("color", s.colorArgb)
                        put("width", s.widthDp.toDouble())
                        put("points", pts)
                    },
                )
            }
        },
    )
}

private fun JSONObject.toEditablePdfPage(): EditablePdfPage {
    val srcObj = getJSONObject("source")
    val source: PdfPageSource = when (srcObj.getString("type")) {
        "pdf" -> PdfPageSource.FromPdf(
            stagedPdfPath = srcObj.getString("stagedPdfPath"),
            sourcePageIndex = srcObj.getInt("sourcePageIndex"),
            sourceDisplayName = srcObj.optString("sourceDisplayName", "document.pdf"),
            baseWidthPt = srcObj.optInt("baseWidthPt", PdfPageSize.A4.widthPt),
            baseHeightPt = srcObj.optInt("baseHeightPt", PdfPageSize.A4.heightPt),
        )
        "image" -> PdfPageSource.FromImage(
            stagedImagePath = srcObj.getString("stagedImagePath"),
            displayName = srcObj.optString("displayName", "image.jpg"),
            widthPx = srcObj.optInt("widthPx", 1000),
            heightPx = srcObj.optInt("heightPx", 1000),
        )
        else -> PdfPageSource.Blank(
            style = runCatching { BlankPageStyle.valueOf(srcObj.optString("style")) }.getOrDefault(BlankPageStyle.WHITE),
            widthPt = srcObj.optInt("widthPt", PdfPageSize.A4.widthPt),
            heightPt = srcObj.optInt("heightPt", PdfPageSize.A4.heightPt),
        )
    }

    val texts = optJSONArray("textOverlays")?.let { arr ->
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    PdfTextOverlay(
                        id = o.getString("id"),
                        text = o.getString("text"),
                        xFraction = o.optDouble("x", 0.5).toFloat(),
                        yFraction = o.optDouble("y", 0.5).toFloat(),
                        textSizeSp = o.optDouble("size", 18.0).toFloat(),
                        colorArgb = o.optInt("color", 0xFF111111.toInt()),
                        bold = o.optBoolean("bold", false),
                        backgroundColorArgb = if (o.has("bg")) o.optInt("bg") else null,
                    ),
                )
            }
        }
    } ?: emptyList()

    val rects = optJSONArray("rectOverlays")?.let { arr ->
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    PdfRectOverlay(
                        id = o.getString("id"),
                        left = o.optDouble("left", 0.1).toFloat(),
                        top = o.optDouble("top", 0.1).toFloat(),
                        right = o.optDouble("right", 0.5).toFloat(),
                        bottom = o.optDouble("bottom", 0.2).toFloat(),
                        colorArgb = o.optInt("color", 0xFFFFFF00.toInt()),
                        isFilled = o.optBoolean("isFilled", true),
                        alpha = o.optDouble("alpha", 1.0).toFloat(),
                    ),
                )
            }
        }
    } ?: emptyList()

    val strokes = optJSONArray("strokes")?.let { arr ->
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val ptsArr = o.optJSONArray("points") ?: JSONArray()
                val pts = buildList {
                    for (j in 0 until ptsArr.length()) {
                        val p = ptsArr.getJSONArray(j)
                        add(p.getDouble(0).toFloat() to p.getDouble(1).toFloat())
                    }
                }
                add(
                    PdfStroke(
                        id = o.getString("id"),
                        points = pts,
                        colorArgb = o.optInt("color", 0xFF1E40AF.toInt()),
                        widthDp = o.optDouble("width", 3.0).toFloat(),
                    ),
                )
            }
        }
    } ?: emptyList()

    return EditablePdfPage(
        id = getString("id"),
        source = source,
        rotationDegrees = optInt("rotationDegrees", 0),
        cropMarginPercent = optInt("cropMarginPercent", 0),
        isDeleted = optBoolean("isDeleted", false),
        textOverlays = texts,
        rectOverlays = rects,
        strokes = strokes,
        watermarkOverride = optJSONObject("watermarkOverride")?.toWatermarkConfig(),
    )
}
