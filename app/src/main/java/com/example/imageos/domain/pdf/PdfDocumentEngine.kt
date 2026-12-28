package com.example.imageos.domain.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.compress_image.model.CompressedImageResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object PdfDocumentEngine {

    private const val MAX_RENDER_PX = 2400

    data class ImagePageInput(
        val id: String,
        val stagedImagePath: String,
        val originalName: String,
        val rotationDegrees: Int = 0,
    )

    suspend fun createPdfFromImages(
        context: Context,
        images: List<ImagePageInput>,
        options: PdfCreateOptions,
        isStopped: () -> Boolean = { false },
        onProgress: suspend (current: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): PdfResultSummary = withContext(Dispatchers.IO) {
        if (images.isEmpty()) {
            throw IllegalStateException("No images selected to create PDF")
        }

        val pdfDocument = PdfDocument()
        val previewDir = File(context.cacheDir, PdfStorageHelper.PDF_PREVIEW_DIR).apply { mkdirs() }
        val fileName = PdfStorageHelper.ensurePdfExtension(PdfStorageHelper.sanitizeFileName(options.outputName))
        val outputFile = File(previewDir, "${fileName.substringBeforeLast(".")}_${System.currentTimeMillis()}.pdf")

        val totalPages = images.size
        var totalInputBytes = 0L

        try {
            images.forEachIndexed { index, imgInput ->
                if (isStopped()) {
                    throw InterruptedException("PDF creation canceled")
                }

                onProgress(index + 1, totalPages, imgInput.originalName)
                val srcFile = File(imgInput.stagedImagePath)
                totalInputBytes += srcFile.length().coerceAtLeast(0L)

                val decoded = ImageCompressor.decodePreviewBitmap(
                    filePath = imgInput.stagedImagePath,
                    maxDimensionPx = 2200,
                ) ?: throw IllegalStateException("Could not decode image: ${imgInput.originalName}")

                val rotated = rotateBitmapIfNeeded(decoded, imgInput.rotationDegrees)
                if (rotated !== decoded) decoded.recycle()

                val reencoded = reencodeJpegIfNeeded(rotated, options.imageQuality)
                if (reencoded !== rotated) rotated.recycle()

                val (pageW, pageH) = resolvePageDimensions(
                    options = options,
                    imgWidth = reencoded.width,
                    imgHeight = reencoded.height,
                )

                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, index + 1).create()
                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val marginPt = options.margin.points.toFloat().coerceAtMost(min(pageW, pageH) * 0.25f)
                val availableRect = RectF(
                    marginPt,
                    marginPt,
                    (pageW - marginPt).coerceAtLeast(marginPt + 1f),
                    (pageH - marginPt).coerceAtLeast(marginPt + 1f),
                )

                drawBitmapInRect(
                    canvas = canvas,
                    bitmap = reencoded,
                    targetRect = availableRect,
                    fitMode = options.fitMode,
                )

                if (options.watermark.enabled && options.watermark.text.isNotBlank()) {
                    drawWatermark(canvas, pageW.toFloat(), pageH.toFloat(), options.watermark)
                }

                if (options.pageNumberPosition != PdfPageNumberPosition.NONE) {
                    drawPageNumber(
                        canvas = canvas,
                        pageWidth = pageW.toFloat(),
                        pageHeight = pageH.toFloat(),
                        pageNumber = index + 1,
                        totalPages = totalPages,
                        position = options.pageNumberPosition,
                        style = options.pageNumberStyle,
                    )
                }

                pdfDocument.finishPage(page)
                reencoded.recycle()
            }

            FileOutputStream(outputFile).use { fos ->
                pdfDocument.writeTo(fos)
            }
        } catch (e: Exception) {
            runCatching { outputFile.delete() }
            throw e
        } finally {
            pdfDocument.close()
        }

        if (!outputFile.exists() || outputFile.length() == 0L) {
            outputFile.delete()
            throw IllegalStateException("Generated PDF is empty")
        }

        PdfResultSummary(
            tempFilePath = outputFile.absolutePath,
            outputFileName = fileName,
            pageCount = totalPages,
            sizeBytes = outputFile.length(),
            originalSizeBytes = totalInputBytes.takeIf { it > 0L },
        )
    }

    suspend fun extractPdfPagesToImages(
        context: Context,
        stagedPdfPath: String,
        originalPdfUriString: String,
        originalPdfName: String,
        pageIndices: List<Int>,
        dpi: Int,
        format: PdfImageExportFormat,
        quality: Int,
        isStopped: () -> Boolean = { false },
        onProgress: suspend (current: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
    ): List<CompressedImageResult> = withContext(Dispatchers.IO) {
        val pdfFile = File(stagedPdfPath)
        if (!pdfFile.exists()) {
            throw IllegalStateException("Source PDF file not found")
        }
        if (pageIndices.isEmpty()) {
            throw IllegalStateException("No pages selected for export")
        }

        val tempDir = File(context.cacheDir, ImageCompressor.TEMP_DIR_NAME).apply { mkdirs() }
        val baseName = PdfStorageHelper.sanitizeFileName(originalPdfName, "pdf")
        val results = mutableListOf<CompressedImageResult>()
        val compressFormat = if (format == PdfImageExportFormat.PNG) {
            Bitmap.CompressFormat.PNG
        } else {
            Bitmap.CompressFormat.JPEG
        }
        val safeQuality = quality.coerceIn(10, 100)
        val total = pageIndices.size

        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val validIndices = pageIndices.filter { it in 0 until renderer.pageCount }
                if (validIndices.isEmpty()) {
                    throw IllegalStateException("Selected pages are out of range")
                }

                validIndices.forEachIndexed { idx, pageIndex ->
                    if (isStopped()) {
                        results.forEach { ImageCompressor.deleteTempFile(it.tempFilePath) }
                        throw InterruptedException("Export canceled")
                    }

                    val pageLabel = "Page ${pageIndex + 1}"
                    onProgress(idx + 1, total, pageLabel)

                    renderer.openPage(pageIndex).use { page ->
                        val scaleFactor = dpi.toFloat() / 72f
                        var outW = (page.width * scaleFactor).roundToInt().coerceAtLeast(1)
                        var outH = (page.height * scaleFactor).roundToInt().coerceAtLeast(1)

                        val maxEdge = max(outW, outH)
                        if (maxEdge > MAX_RENDER_PX) {
                            val clampScale = MAX_RENDER_PX.toFloat() / maxEdge.toFloat()
                            outW = (outW * clampScale).roundToInt().coerceAtLeast(1)
                            outH = (outH * clampScale).roundToInt().coerceAtLeast(1)
                        }

                        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        // Fill white so JPG doesn't render transparent PDF pages as solid black
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                        val fileName = "${baseName}_page_${pageIndex + 1}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}.${format.extension}"
                        val outFile = File(tempDir, fileName)

                        try {
                            BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                                if (!bitmap.compress(compressFormat, safeQuality, bos)) {
                                    throw IllegalStateException("Failed to encode $pageLabel")
                                }
                                bos.flush()
                            }
                        } finally {
                            bitmap.recycle()
                        }

                        results.add(
                            CompressedImageResult(
                                id = "pdf_${pageIndex}_${UUID.randomUUID().toString().take(6)}",
                                originalUri = android.net.Uri.parse(originalPdfUriString),
                                originalName = "$baseName - $pageLabel",
                                tempFilePath = outFile.absolutePath,
                                outputFileName = fileName,
                                originalSizeBytes = pdfFile.length(),
                                compressedSizeBytes = outFile.length(),
                                originalWidth = outW,
                                originalHeight = outH,
                                compressedWidth = outW,
                                compressedHeight = outH,
                                formatName = format.label,
                                quality = safeQuality,
                                mimeType = format.mimeType,
                            ),
                        )
                    }
                }
            }
        }

        results
    }

    suspend fun buildEditedPdf(
        context: Context,
        pages: List<EditablePdfPage>,
        outputFileName: String,
        originalSizeBytes: Long?,
        globalWatermark: PdfWatermarkConfig,
        pageNumberPosition: PdfPageNumberPosition,
        pageNumberStyle: PdfPageNumberStyle,
        pageNumberStart: Int = 1,
        renderDpi: Int = 150,
        jpegQuality: Int = 85,
        isStopped: () -> Boolean = { false },
        onProgress: suspend (current: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
    ): PdfResultSummary = withContext(Dispatchers.IO) {
        val activePages = pages.filterNot { it.isDeleted }
        if (activePages.isEmpty()) {
            throw IllegalStateException("Cannot export an empty PDF. Restore or add at least one page.")
        }

        val pdfDocument = PdfDocument()
        val previewDir = File(context.cacheDir, PdfStorageHelper.PDF_PREVIEW_DIR).apply { mkdirs() }
        val safeFileName = PdfStorageHelper.ensurePdfExtension(PdfStorageHelper.sanitizeFileName(outputFileName))
        val outputFile = File(previewDir, "${safeFileName.substringBeforeLast(".")}_${System.currentTimeMillis()}.pdf")

        // Keep PdfRenderer handles open per source file for fast multi-page exports
        val openPfds = mutableMapOf<String, ParcelFileDescriptor>()
        val openRenderers = mutableMapOf<String, PdfRenderer>()

        fun getRenderer(path: String): PdfRenderer {
            openRenderers[path]?.let { return it }
            val file = File(path)
            if (!file.exists()) {
                throw IllegalStateException("Source PDF missing: ${file.name}")
            }
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            openPfds[path] = pfd
            openRenderers[path] = renderer
            return renderer
        }

        val total = activePages.size
        try {
            activePages.forEachIndexed { idx, editPage ->
                if (isStopped()) {
                    throw InterruptedException("PDF export canceled")
                }

                onProgress(idx + 1, total, "Page ${idx + 1}")

                val (pageW, pageH) = computeEditedPageSize(editPage)
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                val pdfPage = pdfDocument.startPage(pageInfo)
                val canvas = pdfPage.canvas
                canvas.drawColor(Color.WHITE)

                when (val src = editPage.source) {
                    is PdfPageSource.Blank -> {
                        drawBlankPageBackground(canvas, pageW.toFloat(), pageH.toFloat(), src.style)
                    }

                    is PdfPageSource.FromImage -> {
                        val decoded = ImageCompressor.decodePreviewBitmap(src.stagedImagePath, maxDimensionPx = 2200)
                        if (decoded != null) {
                            val rotated = rotateBitmapIfNeeded(decoded, editPage.rotationDegrees)
                            if (rotated !== decoded) decoded.recycle()
                            val reencoded = reencodeJpegIfNeeded(rotated, jpegQuality)
                            if (reencoded !== rotated) rotated.recycle()

                            val inset = (editPage.cropMarginPercent.coerceIn(0, 25) / 100f)
                            val rect = RectF(
                                pageW * inset,
                                pageH * inset,
                                pageW * (1f - inset),
                                pageH * (1f - inset),
                            )
                            drawBitmapInRect(canvas, reencoded, rect, PdfImageFit.FIT)
                            reencoded.recycle()
                        }
                    }

                    is PdfPageSource.FromPdf -> {
                        val renderer = getRenderer(src.stagedPdfPath)
                        if (src.sourcePageIndex in 0 until renderer.pageCount) {
                            renderer.openPage(src.sourcePageIndex).use { srcPage ->
                                val scale = renderDpi.toFloat() / 72f
                                var bmpW = (srcPage.width * scale).roundToInt().coerceAtLeast(1)
                                var bmpH = (srcPage.height * scale).roundToInt().coerceAtLeast(1)
                                val maxEdge = max(bmpW, bmpH)
                                if (maxEdge > MAX_RENDER_PX) {
                                    val clamp = MAX_RENDER_PX.toFloat() / maxEdge.toFloat()
                                    bmpW = (bmpW * clamp).roundToInt().coerceAtLeast(1)
                                    bmpH = (bmpH * clamp).roundToInt().coerceAtLeast(1)
                                }
                                val rawBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                Canvas(rawBmp).drawColor(Color.WHITE)
                                srcPage.render(rawBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                                val croppedBmp = applyCropPercent(rawBmp, editPage.cropMarginPercent)
                                if (croppedBmp !== rawBmp) rawBmp.recycle()

                                val rotatedBmp = rotateBitmapIfNeeded(croppedBmp, editPage.rotationDegrees)
                                if (rotatedBmp !== croppedBmp) croppedBmp.recycle()

                                val compressedBmp = reencodeJpegIfNeeded(rotatedBmp, jpegQuality)
                                if (compressedBmp !== rotatedBmp) rotatedBmp.recycle()

                                drawBitmapInRect(
                                    canvas = canvas,
                                    bitmap = compressedBmp,
                                    targetRect = RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()),
                                    fitMode = PdfImageFit.FIT,
                                )
                                compressedBmp.recycle()
                            }
                        }
                    }
                }

                // Draw highlight/redaction boxes
                drawRectOverlays(canvas, pageW.toFloat(), pageH.toFloat(), editPage.rectOverlays)

                // Draw freehand strokes / signatures
                drawStrokes(canvas, pageW.toFloat(), pageH.toFloat(), editPage.strokes)

                // Draw text overlays & stamps
                drawTextOverlays(canvas, pageW.toFloat(), pageH.toFloat(), editPage.textOverlays)

                // Draw watermark (page override takes precedence over global)
                val effectiveWatermark = editPage.watermarkOverride ?: globalWatermark
                if (effectiveWatermark.enabled && effectiveWatermark.text.isNotBlank()) {
                    drawWatermark(canvas, pageW.toFloat(), pageH.toFloat(), effectiveWatermark)
                }

                // Draw page number
                if (pageNumberPosition != PdfPageNumberPosition.NONE) {
                    drawPageNumber(
                        canvas = canvas,
                        pageWidth = pageW.toFloat(),
                        pageHeight = pageH.toFloat(),
                        pageNumber = pageNumberStart + idx,
                        totalPages = (pageNumberStart - 1) + total,
                        position = pageNumberPosition,
                        style = pageNumberStyle,
                    )
                }

                pdfDocument.finishPage(pdfPage)
            }

            FileOutputStream(outputFile).use { fos ->
                pdfDocument.writeTo(fos)
            }
        } catch (e: Exception) {
            runCatching { outputFile.delete() }
            throw e
        } finally {
            pdfDocument.close()
            openRenderers.values.forEach { runCatching { it.close() } }
            openPfds.values.forEach { runCatching { it.close() } }
        }

        PdfResultSummary(
            tempFilePath = outputFile.absolutePath,
            outputFileName = safeFileName,
            pageCount = total,
            sizeBytes = outputFile.length(),
            originalSizeBytes = originalSizeBytes,
        )
    }

    private fun resolvePageDimensions(
        options: PdfCreateOptions,
        imgWidth: Int,
        imgHeight: Int,
    ): Pair<Int, Int> {
        if (options.pageSize == PdfPageSize.FIT_IMAGE) {
            val maxPt = 1000f
            val scale = if (max(imgWidth, imgHeight) > maxPt) {
                maxPt / max(imgWidth, imgHeight).toFloat()
            } else {
                1f
            }
            val w = (imgWidth * scale).roundToInt().coerceAtLeast(100)
            val h = (imgHeight * scale).roundToInt().coerceAtLeast(100)
            return w to h
        }

        val baseW = options.pageSize.widthPt
        val baseH = options.pageSize.heightPt
        val isLandscape = when (options.orientation) {
            PdfOrientation.LANDSCAPE -> true
            PdfOrientation.PORTRAIT -> false
            PdfOrientation.AUTO -> imgWidth > imgHeight
        }
        return if (isLandscape) baseH to baseW else baseW to baseH
    }

    private fun computeEditedPageSize(page: EditablePdfPage): Pair<Int, Int> {
        val (baseW, baseH) = when (val src = page.source) {
            is PdfPageSource.FromPdf -> src.baseWidthPt.coerceAtLeast(100) to src.baseHeightPt.coerceAtLeast(100)
            is PdfPageSource.FromImage -> {
                if (src.widthPx > src.heightPx) {
                    PdfPageSize.A4.heightPt to PdfPageSize.A4.widthPt
                } else {
                    PdfPageSize.A4.widthPt to PdfPageSize.A4.heightPt
                }
            }
            is PdfPageSource.Blank -> src.widthPt.coerceAtLeast(100) to src.heightPt.coerceAtLeast(100)
        }
        val normalized = ((page.rotationDegrees % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) baseH to baseW else baseW to baseH
    }

    private fun applyCropPercent(bitmap: Bitmap, cropPercent: Int): Bitmap {
        val clamped = cropPercent.coerceIn(0, 25)
        if (clamped == 0) return bitmap
        val dx = (bitmap.width * (clamped / 100f)).roundToInt()
        val dy = (bitmap.height * (clamped / 100f)).roundToInt()
        val newW = (bitmap.width - dx * 2).coerceAtLeast(10)
        val newH = (bitmap.height - dy * 2).coerceAtLeast(10)
        return runCatching {
            Bitmap.createBitmap(bitmap, dx, dy, newW, newH)
        }.getOrDefault(bitmap)
    }

    private fun rotateBitmapIfNeeded(bitmap: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return bitmap
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun reencodeJpegIfNeeded(bitmap: Bitmap, quality: Int): Bitmap {
        val clamped = quality.coerceIn(10, 100)
        if (clamped >= 98) return bitmap
        return runCatching {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, clamped, out)
            val bytes = out.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: bitmap
        }.getOrDefault(bitmap)
    }

    private fun drawBitmapInRect(
        canvas: Canvas,
        bitmap: Bitmap,
        targetRect: RectF,
        fitMode: PdfImageFit,
    ) {
        val bmpRatio = bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)
        val rectW = targetRect.width().coerceAtLeast(1f)
        val rectH = targetRect.height().coerceAtLeast(1f)
        val rectRatio = rectW / rectH

        if (fitMode == PdfImageFit.FIT) {
            val drawW: Float
            val drawH: Float
            if (bmpRatio > rectRatio) {
                drawW = rectW
                drawH = rectW / bmpRatio
            } else {
                drawH = rectH
                drawW = rectH * bmpRatio
            }
            val left = targetRect.left + (rectW - drawW) / 2f
            val top = targetRect.top + (rectH - drawH) / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + drawW, top + drawH), paint)
        } else {
            // FILL (center crop)
            val srcW: Int
            val srcH: Int
            if (bmpRatio > rectRatio) {
                srcH = bitmap.height
                srcW = (bitmap.height * rectRatio).roundToInt().coerceIn(1, bitmap.width)
            } else {
                srcW = bitmap.width
                srcH = (bitmap.width / rectRatio).roundToInt().coerceIn(1, bitmap.height)
            }
            val srcLeft = (bitmap.width - srcW) / 2
            val srcTop = (bitmap.height - srcH) / 2
            val srcRect = Rect(srcLeft, srcTop, srcLeft + srcW, srcTop + srcH)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(bitmap, srcRect, targetRect, paint)
        }
    }

    private fun drawBlankPageBackground(
        canvas: Canvas,
        pageW: Float,
        pageH: Float,
        style: BlankPageStyle,
    ) {
        canvas.drawColor(Color.WHITE)
        if (style == BlankPageStyle.WHITE) return

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(218, 226, 240)
            strokeWidth = 0.8f
        }
        val step = 28f
        var y = step * 1.5f
        while (y < pageH - 20f) {
            canvas.drawLine(24f, y, pageW - 24f, y, linePaint)
            y += step
        }
        if (style == BlankPageStyle.GRID) {
            var x = 24f
            while (x < pageW - 20f) {
                canvas.drawLine(x, step * 1.5f, x, pageH - 20f, linePaint)
                x += step
            }
        }
    }

    private fun drawRectOverlays(
        canvas: Canvas,
        pageW: Float,
        pageH: Float,
        rects: List<PdfRectOverlay>,
    ) {
        rects.forEach { item ->
            val rect = RectF(
                item.left * pageW,
                item.top * pageH,
                item.right * pageW,
                item.bottom * pageH,
            )
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = item.colorArgb
                alpha = (item.alpha.coerceIn(0f, 1f) * 255).roundToInt()
                style = if (item.isFilled) Paint.Style.FILL else Paint.Style.STROKE
                strokeWidth = if (item.isFilled) 0f else 2.5f
            }
            canvas.drawRoundRect(rect, 3f, 3f, paint)
        }
    }

    private fun drawStrokes(
        canvas: Canvas,
        pageW: Float,
        pageH: Float,
        strokes: List<PdfStroke>,
    ) {
        strokes.forEach { stroke ->
            if (stroke.points.size < 2) return@forEach
            val path = Path()
            stroke.points.forEachIndexed { i, (nx, ny) ->
                val x = nx * pageW
                val y = ny * pageH
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = stroke.colorArgb
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = stroke.widthDp * (pageW / 320f).coerceAtLeast(1f)
            }
            canvas.drawPath(path, paint)
        }
    }

    private fun drawTextOverlays(
        canvas: Canvas,
        pageW: Float,
        pageH: Float,
        overlays: List<PdfTextOverlay>,
    ) {
        overlays.forEach { overlay ->
            if (overlay.text.isBlank()) return@forEach
            val scale = pageW / 360f
            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = overlay.colorArgb
                textSize = (overlay.textSizeSp * scale).coerceAtLeast(8f)
                typeface = if (overlay.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }

            val maxTextWidth = (pageW * 0.85f).roundToInt().coerceAtLeast(40)
            val layout = StaticLayout.Builder
                .obtain(overlay.text, 0, overlay.text.length, textPaint, maxTextWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()

            var actualMaxLineW = 0f
            for (line in 0 until layout.lineCount) {
                actualMaxLineW = max(actualMaxLineW, layout.getLineWidth(line))
            }
            val textW = actualMaxLineW.coerceAtLeast(1f)
            val textH = layout.height.toFloat().coerceAtLeast(1f)

            val cx = overlay.xFraction.coerceIn(0.05f, 0.95f) * pageW
            val cy = overlay.yFraction.coerceIn(0.05f, 0.95f) * pageH
            val drawX = (cx - textW / 2f).coerceIn(8f, (pageW - textW - 8f).coerceAtLeast(8f))
            val drawY = (cy - textH / 2f).coerceIn(8f, (pageH - textH - 8f).coerceAtLeast(8f))

            overlay.backgroundColorArgb?.let { bgColor ->
                val padX = 8f * scale
                val padY = 4f * scale
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = bgColor
                    style = Paint.Style.FILL
                }
                canvas.drawRoundRect(
                    RectF(drawX - padX, drawY - padY, drawX + textW + padX, drawY + textH + padY),
                    6f * scale,
                    6f * scale,
                    bgPaint,
                )
            }

            canvas.save()
            canvas.translate(drawX, drawY)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawWatermark(
        canvas: Canvas,
        pageW: Float,
        pageH: Float,
        config: PdfWatermarkConfig,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = config.colorArgb
            alpha = (config.opacity.coerceIn(0.05f, 0.9f) * 255).roundToInt()
            textSize = config.fontSizeSp * (pageW / 400f).coerceAtLeast(0.8f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        canvas.save()
        canvas.translate(pageW / 2f, pageH / 2f)
        canvas.rotate(config.angleDegrees)
        val yOffset = -(paint.descent() + paint.ascent()) / 2f
        canvas.drawText(config.text, 0f, yOffset, paint)
        canvas.restore()
    }

    private fun drawPageNumber(
        canvas: Canvas,
        pageWidth: Float,
        pageHeight: Float,
        pageNumber: Int,
        totalPages: Int,
        position: PdfPageNumberPosition,
        style: PdfPageNumberStyle,
    ) {
        val text = when (style) {
            PdfPageNumberStyle.NUMBER_ONLY -> "$pageNumber"
            PdfPageNumberStyle.PAGE_OF_TOTAL -> "$pageNumber / $totalPages"
            PdfPageNumberStyle.LABELED -> "Page $pageNumber of $totalPages"
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = (pageWidth / 54f).coerceIn(9f, 14f)
        }
        val margin = 20f
        val y = when (position) {
            PdfPageNumberPosition.TOP_CENTER, PdfPageNumberPosition.TOP_RIGHT -> margin
            else -> pageHeight - 12f
        }
        val x = when (position) {
            PdfPageNumberPosition.BOTTOM_LEFT -> {
                paint.textAlign = Paint.Align.LEFT
                margin
            }
            PdfPageNumberPosition.BOTTOM_RIGHT, PdfPageNumberPosition.TOP_RIGHT -> {
                paint.textAlign = Paint.Align.RIGHT
                pageWidth - margin
            }
            else -> {
                paint.textAlign = Paint.Align.CENTER
                pageWidth / 2f
            }
        }
        canvas.drawText(text, x, y, paint)
    }
}
