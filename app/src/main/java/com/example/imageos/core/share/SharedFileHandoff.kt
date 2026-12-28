package com.example.imageos.core.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.PdfStorageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

enum class IncomingFileKind(val label: String) {
    IMAGE("Image"),
    PDF("PDF"),
    TEXT("Text / Document"),
    VIDEO("Video"),
    AUDIO("Audio"),
    OTHER("File"),
}

data class IncomingFileItem(
    val id: String,
    val stagedPath: String,
    val contentUri: Uri,
    val fileUri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val kind: IncomingFileKind,
    val width: Int = 0,
    val height: Int = 0,
    val pageCount: Int = 0,
)

data class IncomingPayload(
    val id: String = UUID.randomUUID().toString(),
    val items: List<IncomingFileItem>,
    val sourceAction: String,
    val consumedByHub: Boolean = false,
)

@Singleton
class SharedFileHandoff @Inject constructor() {

    private val _incomingPayload = MutableStateFlow<IncomingPayload?>(null)
    val incomingPayload: StateFlow<IncomingPayload?> = _incomingPayload.asStateFlow()

    private val _pendingNavTrigger = MutableStateFlow<String?>(null)
    val pendingNavTrigger: StateFlow<String?> = _pendingNavTrigger.asStateFlow()

    private val _isIngesting = MutableStateFlow(false)
    val isIngesting: StateFlow<Boolean> = _isIngesting.asStateFlow()

    private var pendingCompressImages: List<Uri> = emptyList()
    private var pendingImagesToPdf: List<Uri> = emptyList()
    private var pendingPdfToImages: Uri? = null
    private var pendingPdfEditorPdfUris: List<Uri> = emptyList()
    private var pendingPdfEditorImageUris: List<Uri> = emptyList()
    private var pendingExtractAudioVideoUri: Uri? = null

    fun isSupportedIncomingIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data != null
            Intent.ACTION_SEND -> extractSendUris(intent).isNotEmpty()
            Intent.ACTION_SEND_MULTIPLE -> extractSendMultipleUris(intent).isNotEmpty()
            else -> false
        }
    }

    suspend fun ingestIntent(context: Context, intent: Intent): Boolean {
        val rawUris = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> extractSendUris(intent)
            Intent.ACTION_SEND_MULTIPLE -> extractSendMultipleUris(intent)
            else -> emptyList()
        }.distinct()

        if (rawUris.isEmpty()) return false
        return ingestUris(
            context = context,
            uris = rawUris,
            fallbackMime = intent.type,
            sourceAction = intent.action ?: Intent.ACTION_VIEW,
        )
    }

    suspend fun ingestUris(
        context: Context,
        uris: List<Uri>,
        fallbackMime: String? = null,
        sourceAction: String = "picker",
    ): Boolean = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext false
        _isIngesting.value = true
        cleanupOldInboxFiles(context)

        try {
            val items = uris.mapIndexedNotNull { idx, uri ->
                runCatching {
                    stageIncomingUri(context, uri, fallbackMime, idx)
                }.getOrNull()
            }

            if (items.isNotEmpty()) {
                val payload = IncomingPayload(
                    id = UUID.randomUUID().toString(),
                    items = items,
                    sourceAction = sourceAction,
                )
                _incomingPayload.value = payload
                _pendingNavTrigger.value = payload.id
                true
            } else {
                false
            }
        } finally {
            _isIngesting.value = false
        }
    }

    fun markNavTriggerConsumed(triggerId: String) {
        if (_pendingNavTrigger.value == triggerId) {
            _pendingNavTrigger.value = null
        }
    }

    fun clearIncomingPayload() {
        _incomingPayload.value = null
        _pendingNavTrigger.value = null
    }

    // --- One-shot tool handoffs ---

    fun queueForCompressImage(uris: List<Uri>) {
        pendingCompressImages = uris
    }

    fun consumeCompressImageUris(): List<Uri> {
        val list = pendingCompressImages
        pendingCompressImages = emptyList()
        return list
    }

    fun queueForImagesToPdf(uris: List<Uri>) {
        pendingImagesToPdf = uris
    }

    fun consumeImagesToPdfUris(): List<Uri> {
        val list = pendingImagesToPdf
        pendingImagesToPdf = emptyList()
        return list
    }

    fun queueForPdfToImages(uri: Uri) {
        pendingPdfToImages = uri
    }

    fun consumePdfToImagesUri(): Uri? {
        val uri = pendingPdfToImages
        pendingPdfToImages = null
        return uri
    }

    fun queueForPdfEditorPdfs(uris: List<Uri>) {
        pendingPdfEditorPdfUris = uris
    }

    fun consumePdfEditorPdfUris(): List<Uri> {
        val list = pendingPdfEditorPdfUris
        pendingPdfEditorPdfUris = emptyList()
        return list
    }

    fun queueForPdfEditorImages(uris: List<Uri>) {
        pendingPdfEditorImageUris = uris
    }

    fun consumePdfEditorImageUris(): List<Uri> {
        val list = pendingPdfEditorImageUris
        pendingPdfEditorImageUris = emptyList()
        return list
    }

    fun queueForExtractAudio(uri: Uri) {
        pendingExtractAudioVideoUri = uri
    }

    fun consumeExtractAudioVideoUri(): Uri? {
        val uri = pendingExtractAudioVideoUri
        pendingExtractAudioVideoUri = null
        return uri
    }

    private suspend fun stageIncomingUri(
        context: Context,
        uri: Uri,
        fallbackMime: String?,
        index: Int,
    ): IncomingFileItem {
        val resolver = context.contentResolver
        val rawDisplayName = PdfStorageHelper.getDisplayNameFromUri(
            context = context,
            uri = uri,
            fallback = "shared_file_${index + 1}",
        )
        val detectedMime = resolver.getType(uri)
            ?: fallbackMime?.takeUnless { it == "*/*" || it.isBlank() }
            ?: guessMimeFromName(rawDisplayName)
            ?: "application/octet-stream"

        val kind = classifyMimeAndName(detectedMime, rawDisplayName)
        val ext = rawDisplayName.substringAfterLast(".", "").takeIf { it.length in 1..6 }
            ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(detectedMime)
            ?: when (kind) {
                IncomingFileKind.PDF -> "pdf"
                IncomingFileKind.IMAGE -> "jpg"
                IncomingFileKind.TEXT -> "txt"
                else -> "bin"
            }
        val safeDisplayName = if (rawDisplayName.contains(".")) rawDisplayName else "$rawDisplayName.$ext"

        val inboxDir = File(context.cacheDir, INBOX_DIR_NAME).apply { mkdirs() }
        val baseSafe = PdfStorageHelper.sanitizeFileName(safeDisplayName, "shared_$index")
        val destFile = File(inboxDir, "${baseSafe}_${UUID.randomUUID().toString().take(6)}.$ext")

        val copied = resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output -> input.copyTo(output) }
        } ?: resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { input ->
                FileOutputStream(destFile).use { output -> input.copyTo(output) }
            }
        } ?: throw IllegalStateException("Cannot read shared file URI")

        if (copied <= 0L || !destFile.exists() || destFile.length() == 0L) {
            destFile.delete()
            throw IllegalStateException("Shared file is empty")
        }

        val fileUri = Uri.fromFile(destFile)
        val shareableUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destFile,
        )

        var width = 0
        var height = 0
        var pageCount = 0

        when (kind) {
            IncomingFileKind.IMAGE -> {
                val dims = ImageCompressor.readImageDimensions(context, fileUri)
                width = dims?.first ?: 0
                height = dims?.second ?: 0
            }
            IncomingFileKind.PDF -> {
                val meta = runCatching { PdfStorageHelper.readPdfMetadata(destFile.absolutePath) }.getOrNull()
                pageCount = meta?.pageCount ?: 0
                width = meta?.firstPageWidthPt ?: 0
                height = meta?.firstPageHeightPt ?: 0
            }
            else -> {}
        }

        return IncomingFileItem(
            id = UUID.randomUUID().toString(),
            stagedPath = destFile.absolutePath,
            contentUri = shareableUri,
            fileUri = fileUri,
            displayName = safeDisplayName,
            mimeType = detectedMime,
            sizeBytes = destFile.length(),
            kind = kind,
            width = width,
            height = height,
            pageCount = pageCount,
        )
    }

    private fun extractSendUris(intent: Intent): List<Uri> {
        val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (streamUri != null) return listOf(streamUri)

        val clipData = intent.clipData ?: return emptyList()
        return buildList {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i).uri?.let { add(it) }
            }
        }
    }

    private fun extractSendMultipleUris(intent: Intent): List<Uri> {
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        }
        if (!list.isNullOrEmpty()) return list

        val clipData = intent.clipData ?: return emptyList()
        return buildList {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i).uri?.let { add(it) }
            }
        }
    }

    private fun classifyMimeAndName(mime: String, name: String): IncomingFileKind {
        val lowerMime = mime.lowercase()
        val ext = name.substringAfterLast(".", "").lowercase()
        return when {
            lowerMime == "application/pdf" || ext == "pdf" -> IncomingFileKind.PDF
            lowerMime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif", "avif") -> IncomingFileKind.IMAGE
            lowerMime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp") -> IncomingFileKind.VIDEO
            lowerMime.startsWith("audio/") || ext in setOf("mp3", "m4a", "wav", "ogg", "flac", "aac") -> IncomingFileKind.AUDIO
            lowerMime.startsWith("text/") ||
                lowerMime in setOf("application/json", "application/xml", "application/javascript") ||
                ext in setOf("txt", "md", "csv", "json", "xml", "log", "kt", "java", "py", "html", "yml", "yaml") -> IncomingFileKind.TEXT
            else -> IncomingFileKind.OTHER
        }
    }

    private fun guessMimeFromName(name: String): String? {
        val ext = name.substringAfterLast(".", "").lowercase()
        if (ext.isBlank()) return null
        return when (ext) {
            "md" -> "text/markdown"
            "csv" -> "text/csv"
            "json" -> "application/json"
            "log" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }
    }

    private fun cleanupOldInboxFiles(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, INBOX_DIR_NAME)
            if (!dir.exists()) return
            val cutoff = System.currentTimeMillis() - MAX_INBOX_AGE_MS
            dir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) file.delete()
            }
        }
    }

    companion object {
        const val INBOX_DIR_NAME = "shared_inbox"
        private const val MAX_INBOX_AGE_MS = 24L * 60L * 60L * 1000L
    }
}
