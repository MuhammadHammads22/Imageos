package com.example.imageos.domain.pdf

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

object PdfStorageHelper {

    const val PDF_FOLDER_NAME = "ImageOS"
    const val PDF_SOURCE_DIR = "pdf_sources"
    const val PDF_PREVIEW_DIR = "pdf_previews"
    const val PDF_WORK_DIR = "pdf_work"
    private const val MAX_AGE_MS = 24L * 60L * 60L * 1000L

    private val fileMutexMap = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(path: String): Mutex = fileMutexMap.getOrPut(path) { Mutex() }

    fun documentsDisplayPath(): String = "${Environment.DIRECTORY_DOCUMENTS}/$PDF_FOLDER_NAME"

    suspend fun stagePdfToCache(
        context: Context,
        uri: Uri,
        prefix: String = "pdf",
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, PDF_SOURCE_DIR).apply { mkdirs() }
        val destFile = File(dir, "${prefix}_${UUID.randomUUID().toString().take(8)}.pdf")

        try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output -> input.copyTo(output) }
            } ?: context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { input ->
                    FileOutputStream(destFile).use { output -> input.copyTo(output) }
                }
            } ?: throw IllegalStateException("Cannot open selected PDF file")

            if (copied <= 0L || !destFile.exists() || destFile.length() <= 0L) {
                destFile.delete()
                throw IllegalStateException("Selected PDF file is empty or unreadable")
            }

            destFile
        } catch (e: Exception) {
            runCatching { destFile.delete() }
            throw e
        }
    }

    suspend fun readPdfMetadata(filePath: String): PdfMetadata = withContext(Dispatchers.IO) {
        mutexFor(filePath).withLock {
            val file = File(filePath)
            if (!file.exists()) {
                throw IllegalStateException("PDF file no longer exists")
            }
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                PdfRenderer(pfd).use { renderer ->
                    if (renderer.pageCount <= 0) {
                        throw IllegalStateException("PDF contains no pages")
                    }
                    renderer.openPage(0).use { firstPage ->
                        PdfMetadata(
                            pageCount = renderer.pageCount,
                            firstPageWidthPt = firstPage.width,
                            firstPageHeightPt = firstPage.height,
                        )
                    }
                }
            } catch (e: SecurityException) {
                throw IllegalStateException("Password-protected PDFs are not supported yet.", e)
            } finally {
                runCatching { pfd.close() }
            }
        }
    }

    suspend fun renderPdfPageBitmap(
        filePath: String,
        pageIndex: Int,
        maxDimensionPx: Int = 420,
        forPrint: Boolean = false,
    ): Bitmap? = withContext(Dispatchers.IO) {
        mutexFor(filePath).withLock {
            runCatching {
                val file = File(filePath)
                if (!file.exists()) return@runCatching null
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@runCatching null
                        renderer.openPage(pageIndex).use { page ->
                            val maxPt = max(page.width, page.height).coerceAtLeast(1)
                            val scale = maxDimensionPx.toFloat() / maxPt.toFloat()
                            val targetW = (page.width * scale).roundToInt().coerceAtLeast(1)
                            val targetH = (page.height * scale).roundToInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            Canvas(bitmap).drawColor(Color.WHITE)
                            val mode = if (forPrint) {
                                PdfRenderer.Page.RENDER_MODE_FOR_PRINT
                            } else {
                                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                            }
                            page.render(bitmap, null, null, mode)
                            bitmap
                        }
                    }
                }
            }.getOrNull()
        }
    }

    suspend fun readAllPageSizes(filePath: String): List<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        mutexFor(filePath).withLock {
            val file = File(filePath)
            if (!file.exists()) return@withLock emptyList()
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    buildList {
                        for (i in 0 until renderer.pageCount) {
                            renderer.openPage(i).use { page ->
                                add(page.width to page.height)
                            }
                        }
                    }
                }
            }
        }
    }

    suspend fun savePdfTempToDocuments(
        context: Context,
        tempFilePath: String,
        outputFileName: String,
    ): Uri = withContext(Dispatchers.IO) {
        val tempFile = File(tempFilePath)
        if (!tempFile.exists() || tempFile.length() == 0L) {
            throw IllegalStateException("Generated PDF file is missing. Please create it again.")
        }

        val safeName = ensurePdfExtension(outputFileName)
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val nowSec = System.currentTimeMillis() / 1000L
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, documentsDisplayPath())
                put(MediaStore.MediaColumns.DATE_ADDED, nowSec)
                put(MediaStore.MediaColumns.DATE_MODIFIED, nowSec)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Failed to create PDF entry in Documents")

            try {
                resolver.openOutputStream(uri)?.use { outStream ->
                    FileInputStream(tempFile).use { inStream ->
                        inStream.copyTo(outStream)
                    }
                } ?: throw IllegalStateException("Failed to open output stream for PDF")

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                uri
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            val appDir = File(docsDir, PDF_FOLDER_NAME)
            if (!appDir.exists() && !appDir.mkdirs()) {
                throw IllegalStateException("Failed to create folder: ${appDir.absolutePath}")
            }
            val destFile = File(appDir, safeName)
            FileInputStream(tempFile).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            val scanned = suspendCancellableCoroutine<Uri?> { cont ->
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destFile.absolutePath),
                    arrayOf("application/pdf"),
                ) { _, uri ->
                    if (cont.isActive) cont.resume(uri)
                }
            }
            scanned ?: Uri.fromFile(destFile)
        }
    }

    suspend fun copyTempFileToUri(
        context: Context,
        tempFilePath: String,
        destUri: Uri,
    ) = withContext(Dispatchers.IO) {
        val tempFile = File(tempFilePath)
        if (!tempFile.exists()) {
            throw IllegalStateException("Generated PDF file is missing.")
        }
        context.contentResolver.openOutputStream(destUri)?.use { outStream ->
            FileInputStream(tempFile).use { inStream ->
                inStream.copyTo(outStream)
            }
        } ?: throw IllegalStateException("Could not write to selected location")
    }

    fun getDisplayNameFromUri(context: Context, uri: Uri, fallback: String = "document.pdf"): String {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && idx != -1) {
                    cursor.getString(idx)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        }.getOrNull() ?: fallback
    }

    fun resolveFileSize(context: Context, uri: Uri): Long {
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst() && idx != -1 && !cursor.isNull(idx)) {
                    val value = cursor.getLong(idx)
                    if (value > 0L) return value
                }
            }
        }
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) afd.length else 0L
            } ?: 0L
        }.getOrDefault(0L)
    }

    fun sanitizeFileName(raw: String, fallback: String = "ImageOS_Document"): String {
        val base = raw.substringBeforeLast(".").trim().ifBlank { fallback }
        return base.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().ifBlank { fallback }
    }

    fun ensurePdfExtension(name: String): String {
        val trimmed = name.trim().ifBlank { "ImageOS_${System.currentTimeMillis()}" }
        return if (trimmed.lowercase().endsWith(".pdf")) trimmed else "$trimmed.pdf"
    }

    fun deleteFileQuietly(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val file = File(path)
            if (file.exists()) file.delete()
        }
    }

    fun cleanupOldPdfTempFiles(context: Context, maxAgeMs: Long = MAX_AGE_MS) {
        listOf(PDF_PREVIEW_DIR, PDF_WORK_DIR).forEach { dirName ->
            runCatching {
                val dir = File(context.cacheDir, dirName)
                if (!dir.exists()) return@forEach
                val cutoff = System.currentTimeMillis() - maxAgeMs
                dir.listFiles()?.forEach { file ->
                    if (file.lastModified() < cutoff) file.delete()
                }
            }
        }
    }
}
