package com.example.imageos.domain.compress_image

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.example.imageos.domain.compress_image.model.CompressedImageResult
import com.example.imageos.presentation.tools.compress_image.ImageFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

object ImageCompressor {

    const val GALLERY_FOLDER_NAME = "ImageOS"
    const val TEMP_DIR_NAME = "compressed_previews"
    const val SOURCE_STAGE_DIR_NAME = "compression_sources"
    private const val MAX_DECODE_DIMENSION = 4096
    private const val TEMP_FILE_MAX_AGE_MS = 24L * 60L * 60L * 1000L

    fun galleryDisplayPath(): String = "${Environment.DIRECTORY_PICTURES}/$GALLERY_FOLDER_NAME"

    /**
     * Copies a content:// URI into a local seekable file so WorkManager can reliably read
     * dimensions, EXIF orientation, and pixels even if the temporary picker URI grant expires
     * or the provider returns a non-seekable InputStream.
     */
    suspend fun stageSourceToCache(
        context: Context,
        uri: Uri,
        prefix: String,
    ): File = withContext(Dispatchers.IO) {
        val stageDir = File(context.cacheDir, SOURCE_STAGE_DIR_NAME).apply { mkdirs() }
        val destFile = File(stageDir, "${prefix}_${UUID.randomUUID().toString().take(8)}")

        try {
            val copiedBytes = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                }
            } ?: throw IllegalStateException("Cannot open image stream from URI")

            if (copiedBytes <= 0L || !destFile.exists() || destFile.length() <= 0L) {
                destFile.delete()
                throw IllegalStateException("Selected image file is empty or unreadable")
            }

            destFile
        } catch (e: Exception) {
            runCatching { destFile.delete() }
            throw e
        }
    }

    suspend fun compressToTempFile(
        context: Context,
        id: String,
        originalUri: Uri,
        originalName: String,
        knownOriginalSizeBytes: Long,
        quality: Int,
        format: ImageFormat,
        resizePercent: Int = 100,
        stagedSourcePath: String? = null,
    ): CompressedImageResult = withContext(Dispatchers.IO) {
        val providedSourceFile = stagedSourcePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val selfStagedFile = if (providedSourceFile == null) {
            stageSourceToCache(context, originalUri, "src")
        } else {
            null
        }
        val sourceFile = providedSourceFile ?: selfStagedFile!!

        try {
            val originalSizeBytes = if (knownOriginalSizeBytes > 0L) {
                knownOriginalSizeBytes
            } else {
                sourceFile.length().takeIf { it > 0L }
                    ?: resolveOriginalSizeBytes(context, originalUri, 0L)
            }

            val clampedResize = resizePercent.coerceIn(10, 100)
            val decoded = decodeSourceForCompression(
                sourceFile = sourceFile,
                originalName = originalName,
                resizePercent = clampedResize,
            )
            val scaledBitmap = decoded.bitmap
            val orientedOriginalWidth = decoded.originalWidth
            val orientedOriginalHeight = decoded.originalHeight

            val finalBitmap = if (format == ImageFormat.JPG && scaledBitmap.hasAlpha()) {
                // Composite alpha onto white background so JPEG doesn't turn transparency black
                val opaque = Bitmap.createBitmap(
                    scaledBitmap.width,
                    scaledBitmap.height,
                    Bitmap.Config.ARGB_8888,
                )
                val canvas = Canvas(opaque)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(scaledBitmap, 0f, 0f, null)
                scaledBitmap.recycle()
                opaque
            } else {
                scaledBitmap
            }

            val compressFormat = when (format) {
                ImageFormat.JPG -> Bitmap.CompressFormat.JPEG
                ImageFormat.PNG -> Bitmap.CompressFormat.PNG
                ImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }

            val fileExtension = when (format) {
                ImageFormat.JPG -> "jpg"
                ImageFormat.PNG -> "png"
                ImageFormat.WEBP -> "webp"
            }
            val mimeType = when (format) {
                ImageFormat.JPG -> "image/jpeg"
                ImageFormat.PNG -> "image/png"
                ImageFormat.WEBP -> "image/webp"
            }

            val baseName = originalName.substringBeforeLast(".").ifBlank { "image" }
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val shortToken = UUID.randomUUID().toString().take(8)
            val outputFileName = "compressed_${baseName}_${System.currentTimeMillis()}_$shortToken.$fileExtension"

            val tempDir = File(context.cacheDir, TEMP_DIR_NAME).apply { mkdirs() }
            val tempFile = File(tempDir, outputFileName)

            val compressedWidth = finalBitmap.width
            val compressedHeight = finalBitmap.height
            val safeQuality = quality.coerceIn(1, 100)

            try {
                BufferedOutputStream(FileOutputStream(tempFile)).use { bos ->
                    val ok = finalBitmap.compress(compressFormat, safeQuality, bos)
                    if (!ok) {
                        throw IllegalStateException("Bitmap compression failed for $originalName")
                    }
                    bos.flush()
                }
            } finally {
                finalBitmap.recycle()
            }

            if (!tempFile.exists() || tempFile.length() == 0L) {
                tempFile.delete()
                throw IllegalStateException("Compressed output file is empty for $originalName")
            }

            CompressedImageResult(
                id = id,
                originalUri = originalUri,
                originalName = originalName,
                tempFilePath = tempFile.absolutePath,
                outputFileName = outputFileName,
                originalSizeBytes = originalSizeBytes,
                compressedSizeBytes = tempFile.length(),
                originalWidth = orientedOriginalWidth,
                originalHeight = orientedOriginalHeight,
                compressedWidth = compressedWidth,
                compressedHeight = compressedHeight,
                formatName = format.name,
                quality = safeQuality,
                mimeType = mimeType,
            )
        } finally {
            selfStagedFile?.let { runCatching { it.delete() } }
        }
    }

    private data class DecodedImage(
        val bitmap: Bitmap,
        val originalWidth: Int,
        val originalHeight: Int,
    )

    private fun decodeSourceForCompression(
        sourceFile: File,
        originalName: String,
        resizePercent: Int,
    ): DecodedImage {
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, boundsOptions)

        if (boundsOptions.outWidth > 0 && boundsOptions.outHeight > 0) {
            val rawWidth = boundsOptions.outWidth
            val rawHeight = boundsOptions.outHeight
            val exifOrientation = readExifOrientationFromFile(sourceFile.absolutePath)
            val swapsDimensions = isDimensionSwappingOrientation(exifOrientation)

            val orientedOriginalWidth = if (swapsDimensions) rawHeight else rawWidth
            val orientedOriginalHeight = if (swapsDimensions) rawWidth else rawHeight
            val (targetWidth, targetHeight) = computeTargetDimensions(
                orientedOriginalWidth,
                orientedOriginalHeight,
                resizePercent,
            )

            val desiredRawWidth = if (swapsDimensions) targetHeight else targetWidth
            val desiredRawHeight = if (swapsDimensions) targetWidth else targetHeight
            val sampleSize = calculateInSampleSize(rawWidth, rawHeight, desiredRawWidth, desiredRawHeight)

            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decodedBitmap = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOptions)
            if (decodedBitmap != null) {
                val orientedBitmap = applyExifOrientation(decodedBitmap, exifOrientation)
                if (orientedBitmap !== decodedBitmap) {
                    decodedBitmap.recycle()
                }
                val scaledBitmap = if (orientedBitmap.width != targetWidth || orientedBitmap.height != targetHeight) {
                    val resized = Bitmap.createScaledBitmap(orientedBitmap, targetWidth, targetHeight, true)
                    if (resized !== orientedBitmap) {
                        orientedBitmap.recycle()
                    }
                    resized
                } else {
                    orientedBitmap
                }
                return DecodedImage(
                    bitmap = scaledBitmap,
                    originalWidth = orientedOriginalWidth,
                    originalHeight = orientedOriginalHeight,
                )
            }
        }

        // Fallback to ImageDecoder (API 28+): natively supports HEIC/HEIF/AVIF and applies EXIF orientation automatically
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return decodeFileWithImageDecoder(sourceFile, resizePercent)
        }

        val mimeHint = boundsOptions.outMimeType?.let { " ($it)" } ?: ""
        throw IllegalStateException(
            "Could not decode '$originalName'$mimeHint (${formatFileSize(sourceFile.length())}). Unsupported or corrupted image format.",
        )
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeFileWithImageDecoder(
        sourceFile: File,
        resizePercent: Int,
    ): DecodedImage {
        var originalWidth = 0
        var originalHeight = 0
        val source = ImageDecoder.createSource(sourceFile)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.isMutableRequired = true
            originalWidth = info.size.width
            originalHeight = info.size.height
            val (targetWidth, targetHeight) = computeTargetDimensions(
                originalWidth,
                originalHeight,
                resizePercent,
            )
            decoder.setTargetSize(targetWidth, targetHeight)
        }
        return DecodedImage(
            bitmap = bitmap,
            originalWidth = originalWidth.coerceAtLeast(bitmap.width),
            originalHeight = originalHeight.coerceAtLeast(bitmap.height),
        )
    }

    private fun computeTargetDimensions(
        originalWidth: Int,
        originalHeight: Int,
        resizePercent: Int,
    ): Pair<Int, Int> {
        val clampedResize = resizePercent.coerceIn(10, 100)
        var targetWidth = (originalWidth * (clampedResize / 100f)).roundToInt().coerceAtLeast(1)
        var targetHeight = (originalHeight * (clampedResize / 100f)).roundToInt().coerceAtLeast(1)

        val maxTargetEdge = max(targetWidth, targetHeight)
        if (maxTargetEdge > MAX_DECODE_DIMENSION) {
            val scale = MAX_DECODE_DIMENSION.toFloat() / maxTargetEdge.toFloat()
            targetWidth = (targetWidth * scale).roundToInt().coerceAtLeast(1)
            targetHeight = (targetHeight * scale).roundToInt().coerceAtLeast(1)
        }
        return targetWidth to targetHeight
    }

    suspend fun saveTempFileToGallery(
        context: Context,
        result: CompressedImageResult,
    ): Uri = withContext(Dispatchers.IO) {
        val tempFile = File(result.tempFilePath)
        if (!tempFile.exists()) {
            throw IllegalStateException("Compressed preview file is missing. Please compress again.")
        }

        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val nowSec = System.currentTimeMillis() / 1000L
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, result.outputFileName)
                put(MediaStore.Images.Media.MIME_TYPE, result.mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, galleryDisplayPath())
                put(MediaStore.Images.Media.DATE_ADDED, nowSec)
                put(MediaStore.Images.Media.DATE_MODIFIED, nowSec)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, contentValues)
                ?: throw IllegalStateException("Failed to create MediaStore entry")

            try {
                resolver.openOutputStream(uri)?.use { outStream ->
                    FileInputStream(tempFile).use { inStream ->
                        inStream.copyTo(outStream)
                    }
                } ?: throw IllegalStateException("Failed to open output stream for gallery")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                uri
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val appDir = File(picturesDir, GALLERY_FOLDER_NAME)
            if (!appDir.exists() && !appDir.mkdirs()) {
                throw IllegalStateException("Failed to create gallery folder: ${appDir.absolutePath}")
            }
            val destFile = File(appDir, result.outputFileName)
            FileInputStream(tempFile).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }

            val scannedUri = scanMediaFile(context, destFile.absolutePath, result.mimeType)
            scannedUri ?: Uri.fromFile(destFile)
        }
    }

    private suspend fun scanMediaFile(
        context: Context,
        path: String,
        mimeType: String,
    ): Uri? = suspendCancellableCoroutine { continuation ->
        MediaScannerConnection.scanFile(
            context,
            arrayOf(path),
            arrayOf(mimeType),
        ) { _, uri ->
            if (continuation.isActive) {
                continuation.resume(uri)
            }
        }
    }

    fun deleteTempFile(path: String) {
        runCatching {
            val file = File(path)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    fun cleanupOldTempFiles(context: Context, maxAgeMs: Long = TEMP_FILE_MAX_AGE_MS) {
        listOf(TEMP_DIR_NAME, SOURCE_STAGE_DIR_NAME).forEach { dirName ->
            runCatching {
                val dir = File(context.cacheDir, dirName)
                if (!dir.exists()) return@forEach
                val cutoff = System.currentTimeMillis() - maxAgeMs
                dir.listFiles()?.forEach { file ->
                    if (file.lastModified() < cutoff) {
                        file.delete()
                    }
                }
            }
        }
    }

    suspend fun readImageDimensions(context: Context, uri: Uri): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        // Prefer file descriptor (seekable, avoids BitmapFactory.decodeStream mark/reset bugs)
        val fdBounds = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, options)
                if (options.outWidth > 0 && options.outHeight > 0) {
                    options.outWidth to options.outHeight
                } else {
                    null
                }
            }
        }.getOrNull()

        if (fdBounds != null) {
            val orientation = readExifOrientationFromUri(context, uri)
            return@withContext if (isDimensionSwappingOrientation(orientation)) {
                fdBounds.second to fdBounds.first
            } else {
                fdBounds
            }
        }

        // Fallback via ImageDecoder (API 28+) for HEIC/HEIF/AVIF
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return@withContext runCatching {
                var w = 0
                var h = 0
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                val tiny = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    w = info.size.width
                    h = info.size.height
                    decoder.setTargetSize(1, 1)
                }
                tiny.recycle()
                if (w > 0 && h > 0) w to h else null
            }.getOrNull()
        }

        null
    }

    suspend fun decodePreviewBitmap(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = 1280,
    ): Bitmap? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val maxEdge = max(w, h)
                    if (maxEdge > maxDimensionPx) {
                        val scale = maxDimensionPx.toFloat() / maxEdge.toFloat()
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return@withContext decoded
        }

        runCatching {
            val bounds = decodeImageBoundsFromFd(context, uri) ?: return@runCatching null
            val sampleSize = calculateInSampleSize(bounds.first, bounds.second, maxDimensionPx, maxDimensionPx)
            val bitmap = decodeSampledBitmapFromFd(context, uri, sampleSize) ?: return@runCatching null
            val orientation = readExifOrientationFromUri(context, uri)
            val oriented = applyExifOrientation(bitmap, orientation)
            if (oriented !== bitmap) bitmap.recycle()
            oriented
        }.getOrNull()
    }

    suspend fun decodePreviewBitmap(
        filePath: String,
        maxDimensionPx: Int = 1280,
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(filePath)
            if (!file.exists()) return@runCatching null

            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(filePath, boundsOptions)
            if (boundsOptions.outWidth <= 0 || boundsOptions.outHeight <= 0) {
                return@runCatching if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    decodeFileWithImageDecoder(file, 100).bitmap
                } else {
                    null
                }
            }

            val sampleSize = calculateInSampleSize(
                boundsOptions.outWidth,
                boundsOptions.outHeight,
                maxDimensionPx,
                maxDimensionPx,
            )
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(filePath, options)
        }.getOrNull()
    }

    fun resolveOriginalSizeBytes(context: Context, uri: Uri, knownSizeBytes: Long): Long {
        if (knownSizeBytes > 0L) return knownSizeBytes
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) return afd.length
            }
        }
        return runCatching {
            var total = 0L
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = stream.read(buffer)
                    if (read == -1) break
                    total += read
                }
            }
            total
        }.getOrDefault(0L)
    }

    fun formatFileSize(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        return when {
            safeBytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", safeBytes / (1024.0 * 1024.0))
            safeBytes >= 1024L -> String.format(Locale.US, "%.1f KB", safeBytes / 1024.0)
            else -> "$safeBytes B"
        }
    }

    private fun decodeImageBoundsFromFd(context: Context, uri: Uri): Pair<Int, Int>? {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, options)
            if (options.outWidth > 0 && options.outHeight > 0) {
                return options.outWidth to options.outHeight
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        } ?: return null
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        return options.outWidth to options.outHeight
    }

    private fun decodeSampledBitmapFromFd(context: Context, uri: Uri, sampleSize: Int): Bitmap? {
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize.coerceAtLeast(1)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val bmp = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, options)
            if (bmp != null) return bmp
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, options)
        }
    }

    private fun readExifOrientationFromFile(filePath: String): Int {
        return runCatching {
            ExifInterface(filePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun readExifOrientationFromUri(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun isDimensionSwappingOrientation(orientation: Int): Boolean {
        return orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun calculateInSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        reqWidth: Int,
        reqHeight: Int,
    ): Int {
        var inSampleSize = 1
        if (rawHeight > reqHeight || rawWidth > reqWidth) {
            val halfHeight = rawHeight / 2
            val halfWidth = rawWidth / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}
