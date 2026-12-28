package com.example.imageos.domain.extract_audio

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.example.imageos.domain.pdf.PdfStorageHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object Media3AudioExtractor {

    private const val PROGRESS_POLL_INTERVAL_MS = 250L
    private const val MAX_TEMP_AGE_MS = 24L * 60L * 60L * 1000L

    fun mediaStoreDisplayPath(): String {
        return "${Environment.DIRECTORY_MUSIC}/${AudioExtractionConfig.MEDIA_STORE_FOLDER_NAME}"
    }

    suspend fun readVideoMetadata(context: Context, uri: Uri): VideoMetadataInfo = withContext(Dispatchers.IO) {
        val displayName = PdfStorageHelper.getDisplayNameFromUri(
            context = context,
            uri = uri,
            fallback = "video_${System.currentTimeMillis()}.mp4",
        )
        val sizeBytes = PdfStorageHelper.resolveFileSize(context, uri)
        val mimeType = context.contentResolver.getType(uri) ?: "video/mp4"

        var durationMs = 0L
        var width = 0
        var height = 0
        var retrieverHasAudio: Boolean? = null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val hasAudioRaw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
            retrieverHasAudio = when {
                hasAudioRaw.equals("yes", ignoreCase = true) -> true
                hasAudioRaw.equals("no", ignoreCase = true) -> false
                else -> null
            }
        } catch (_: Exception) {
            // Fall through to MediaExtractor scan below
        } finally {
            runCatching { retriever.release() }
        }

        // Inspect tracks via MediaExtractor to confirm audio presence and codec hint
        var extractorHasAudio = false
        var audioCodecHint: String? = null
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val trackMime = trackFormat.getString(MediaFormat.KEY_MIME) ?: continue
                if (trackMime.startsWith("audio/")) {
                    extractorHasAudio = true
                    audioCodecHint = humanReadableAudioCodec(trackMime)
                    if (durationMs <= 0L && trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = (trackFormat.getLong(MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(0L)
                    }
                    break
                }
            }
        } catch (_: Exception) {
            // Keep retrieverHasAudio fallback
        } finally {
            runCatching { extractor.release() }
        }

        val hasAudio = extractorHasAudio || (retrieverHasAudio == true)

        VideoMetadataInfo(
            uri = uri,
            displayName = displayName,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
            width = width,
            height = height,
            hasAudioTrack = hasAudio,
            mimeType = mimeType,
            audioCodecHint = audioCodecHint,
        )
    }

    suspend fun extractVideoThumbnail(
        context: Context,
        uri: Uri,
        frameTimeUs: Long = 500_000L,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    frameTimeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    480,
                    270,
                )
            } else {
                retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    @OptIn(UnstableApi::class)
    suspend fun extractAudioToTempFile(
        context: Context,
        videoUri: Uri,
        sourceVideoName: String,
        sourceVideoSizeBytes: Long,
        outputBaseName: String,
        outputFormat: AudioOutputFormat,
        bitratePreset: AudioBitratePreset,
        trimStartMs: Long = 0L,
        trimEndMs: Long? = null,
        engineUsed: ExtractionEngineMode,
        onProgress: (Float?) -> Unit = {},
    ): ExtractedAudioResult {
        val appContext = context.applicationContext
        cleanupOldTempFiles(appContext)

        val tempDir = File(appContext.cacheDir, AudioExtractionConfig.TEMP_AUDIO_DIR).apply { mkdirs() }
        val cleanBase = PdfStorageHelper.sanitizeFileName(outputBaseName, "extracted_audio")
        val shortId = UUID.randomUUID().toString().take(6)
        val outputFileName = "${cleanBase}_${System.currentTimeMillis()}_$shortId.${outputFormat.extension}"
        val tempFile = File(tempDir, outputFileName)

        // Media3 Transformer must be created, started, queried, and canceled on a single Looper thread.
        val exportOutcome = withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine<ExportOutcome> { continuation ->
                val mainHandler = Handler(Looper.getMainLooper())
                var pollRunnable: Runnable? = null

                val mediaItemBuilder = MediaItem.Builder().setUri(videoUri)
                val validStart = trimStartMs.coerceAtLeast(0L)
                val validEnd = trimEndMs?.takeIf { it > validStart }
                if (validStart > 0L || validEnd != null) {
                    val clipBuilder = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(validStart)
                    if (validEnd != null) {
                        clipBuilder.setEndPositionMs(validEnd)
                    }
                    mediaItemBuilder.setClippingConfiguration(clipBuilder.build())
                }

                val editedMediaItem = EditedMediaItem.Builder(mediaItemBuilder.build())
                    .setRemoveVideo(true)
                    .build()

                val transformerBuilder = Transformer.Builder(appContext)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)

                bitratePreset.bitrateKbps?.let { kbps ->
                    val encoderFactory = DefaultEncoderFactory.Builder(appContext)
                        .setRequestedAudioEncoderSettings(
                            AudioEncoderSettings.Builder()
                                .setBitrate(kbps * 1000)
                                .build(),
                        )
                        .build()
                    transformerBuilder.setEncoderFactory(encoderFactory)
                }

                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        pollRunnable?.let { mainHandler.removeCallbacks(it) }
                        if (!continuation.isActive) {
                            runCatching { tempFile.delete() }
                            return
                        }
                        onProgress(1f)
                        val duration = if (exportResult.durationMs != C.TIME_UNSET && exportResult.durationMs > 0L) {
                            exportResult.durationMs
                        } else {
                            0L
                        }
                        val avgBitrate = if (exportResult.averageAudioBitrate > 0) {
                            exportResult.averageAudioBitrate
                        } else {
                            0
                        }
                        continuation.resume(
                            ExportOutcome(
                                durationMs = duration,
                                averageBitrateBps = avgBitrate,
                            ),
                        )
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        pollRunnable?.let { mainHandler.removeCallbacks(it) }
                        runCatching { tempFile.delete() }
                        if (continuation.isActive) {
                            continuation.resumeWithException(
                                IllegalStateException(
                                    mapExportErrorMessage(exportException),
                                    exportException,
                                ),
                            )
                        }
                    }
                }

                val transformer = transformerBuilder
                    .addListener(listener)
                    .build()

                val progressHolder = ProgressHolder()
                val runnable = object : Runnable {
                    override fun run() {
                        if (!continuation.isActive) return
                        val state = transformer.getProgress(progressHolder)
                        when (state) {
                            Transformer.PROGRESS_STATE_AVAILABLE -> {
                                onProgress((progressHolder.progress / 100f).coerceIn(0f, 0.99f))
                            }
                            Transformer.PROGRESS_STATE_UNAVAILABLE -> {
                                onProgress(null)
                            }
                            Transformer.PROGRESS_STATE_WAITING_FOR_AVAILABILITY -> {
                                onProgress(null)
                            }
                            else -> {}
                        }
                        if (state != Transformer.PROGRESS_STATE_NOT_STARTED && continuation.isActive) {
                            mainHandler.postDelayed(this, PROGRESS_POLL_INTERVAL_MS)
                        }
                    }
                }
                pollRunnable = runnable

                continuation.invokeOnCancellation {
                    mainHandler.post {
                        mainHandler.removeCallbacks(runnable)
                        runCatching { transformer.cancel() }
                        runCatching { tempFile.delete() }
                    }
                }

                try {
                    transformer.start(editedMediaItem, tempFile.absolutePath)
                    mainHandler.postDelayed(runnable, PROGRESS_POLL_INTERVAL_MS)
                } catch (e: Exception) {
                    mainHandler.removeCallbacks(runnable)
                    runCatching { tempFile.delete() }
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            IllegalStateException(e.message ?: "Failed to start Media3 extraction", e),
                        )
                    }
                }
            }
        }

        if (!tempFile.exists() || tempFile.length() == 0L) {
            tempFile.delete()
            throw IllegalStateException("Extracted audio file is empty. Ensure the video has an audio track.")
        }

        val resolvedDurationMs = if (exportOutcome.durationMs > 0L) {
            exportOutcome.durationMs
        } else {
            readAudioDurationMs(tempFile.absolutePath)
        }

        val resolvedBitrateBps = if (exportOutcome.averageBitrateBps > 0) {
            exportOutcome.averageBitrateBps
        } else if (resolvedDurationMs > 0L) {
            ((tempFile.length() * 8L * 1000L) / resolvedDurationMs).toInt()
        } else {
            (bitratePreset.bitrateKbps ?: 0) * 1000
        }

        return ExtractedAudioResult(
            tempFilePath = tempFile.absolutePath,
            outputFileName = outputFileName,
            displayTitle = cleanBase,
            mimeType = outputFormat.mimeType,
            sizeBytes = tempFile.length(),
            durationMs = resolvedDurationMs,
            averageBitrateBps = resolvedBitrateBps,
            engineUsed = engineUsed,
            sourceVideoName = sourceVideoName,
            sourceVideoSizeBytes = sourceVideoSizeBytes,
        )
    }

    /**
     * Saves the extracted audio temp file into the public MediaStore Audio collection
     * (Music/ImageOS) so other apps (Music players, Files, WhatsApp, etc.) can discover and play it.
     */
    suspend fun saveAudioToMediaStore(
        context: Context,
        result: ExtractedAudioResult,
    ): Uri = withContext(Dispatchers.IO) {
        val tempFile = File(result.tempFilePath)
        if (!tempFile.exists() || tempFile.length() == 0L) {
            throw IllegalStateException("Extracted audio preview file is missing. Please extract again.")
        }

        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val nowSec = System.currentTimeMillis() / 1000L
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, result.outputFileName)
                put(MediaStore.Audio.Media.TITLE, result.displayTitle)
                put(MediaStore.Audio.Media.MIME_TYPE, result.mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, mediaStoreDisplayPath())
                put(MediaStore.Audio.Media.DATE_ADDED, nowSec)
                put(MediaStore.Audio.Media.DATE_MODIFIED, nowSec)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                if (result.durationMs > 0L) {
                    put(MediaStore.Audio.Media.DURATION, result.durationMs)
                }
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }

            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Failed to create MediaStore Audio entry")

            try {
                resolver.openOutputStream(uri)?.use { outStream ->
                    FileInputStream(tempFile).use { inStream ->
                        inStream.copyTo(outStream)
                    }
                } ?: throw IllegalStateException("Failed to open output stream for MediaStore audio")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                uri
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            val appDir = File(musicDir, AudioExtractionConfig.MEDIA_STORE_FOLDER_NAME)
            if (!appDir.exists() && !appDir.mkdirs()) {
                throw IllegalStateException("Failed to create folder: ${appDir.absolutePath}")
            }
            val destFile = File(appDir, result.outputFileName)
            FileInputStream(tempFile).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }

            val scannedUri = suspendCancellableCoroutine<Uri?> { cont ->
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destFile.absolutePath),
                    arrayOf(result.mimeType),
                ) { _, uri ->
                    if (cont.isActive) cont.resume(uri)
                }
            }
            scannedUri ?: Uri.fromFile(destFile)
        }
    }

    fun getShareableUri(context: Context, result: ExtractedAudioResult): Uri {
        result.savedUri?.let { return it }
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            File(result.tempFilePath),
        )
    }

    fun deleteTempFile(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching {
            val file = File(path)
            if (file.exists()) file.delete()
        }
    }

    fun cleanupOldTempFiles(context: Context, maxAgeMs: Long = MAX_TEMP_AGE_MS) {
        runCatching {
            val dir = File(context.cacheDir, AudioExtractionConfig.TEMP_AUDIO_DIR)
            if (!dir.exists()) return
            val cutoff = System.currentTimeMillis() - maxAgeMs
            dir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) file.delete()
            }
        }
    }

    private fun readAudioDurationMs(filePath: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(filePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun humanReadableAudioCodec(mime: String): String {
        return when (mime.lowercase()) {
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_AMR_NB -> "AMR-NB"
            MimeTypes.AUDIO_AMR_WB -> "AMR-WB"
            MimeTypes.AUDIO_RAW -> "PCM"
            MimeTypes.AUDIO_AC3 -> "AC-3"
            MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
            else -> mime.substringAfter("/").uppercase()
        }
    }

    private fun mapExportErrorMessage(exception: ExportException): String {
        val raw = exception.message.orEmpty()
        return when {
            exception.errorCode == ExportException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                "Could not access the selected video file."
            exception.errorCode == ExportException.ERROR_CODE_IO_NO_PERMISSION ->
                "Permission denied while reading the video. Please select it again."
            exception.errorCode == ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                "This video's audio codec is not supported on this device."
            exception.errorCode == ExportException.ERROR_CODE_MUXING_FAILED ->
                "Could not mux audio track. Make sure the video contains valid audio."
            raw.isNotBlank() -> raw
            else -> "Audio extraction failed (error ${exception.errorCode})"
        }
    }

    private data class ExportOutcome(
        val durationMs: Long,
        val averageBitrateBps: Int,
    )
}
