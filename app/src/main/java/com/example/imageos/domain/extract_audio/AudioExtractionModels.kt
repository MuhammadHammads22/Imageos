package com.example.imageos.domain.extract_audio

import android.net.Uri

enum class ExtractionEngineMode(val label: String) {
    COROUTINE("Coroutine (Fast)"),
    WORK_MANAGER("WorkManager (Background)"),
}

enum class AudioBitratePreset(val label: String, val bitrateKbps: Int?) {
    AUTO("Original", null),
    VOICE("64 kbps", 64),
    STANDARD("128 kbps", 128),
    HIGH("192 kbps", 192),
    STUDIO("256 kbps", 256),
    MAX("320 kbps", 320),
}

enum class AudioOutputFormat(
    val label: String,
    val extension: String,
    val mimeType: String,
    val description: String,
) {
    M4A(
        label = "M4A (AAC)",
        extension = "m4a",
        mimeType = "audio/mp4",
        description = "Universal high-quality format supported across Android & iOS",
    ),
}

data class VideoMetadataInfo(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudioTrack: Boolean,
    val mimeType: String,
    val audioCodecHint: String? = null,
) {
    val recommendedEngine: ExtractionEngineMode
        get() = AudioExtractionConfig.selectEngine(sizeBytes = sizeBytes, durationMs = durationMs)
}

data class ExtractedAudioResult(
    val tempFilePath: String,
    val outputFileName: String,
    val displayTitle: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val averageBitrateBps: Int,
    val engineUsed: ExtractionEngineMode,
    val sourceVideoName: String,
    val sourceVideoSizeBytes: Long,
    val savedUri: Uri? = null,
    val savedLocation: String? = null,
) {
    val isSaved: Boolean get() = savedUri != null
}

object AudioExtractionConfig {
    // Thresholds for switching from in-process Coroutine to background WorkManager
    const val LARGE_VIDEO_SIZE_BYTES: Long = 50L * 1024L * 1024L // 50 MB
    const val LARGE_VIDEO_DURATION_MS: Long = 3L * 60L * 1000L   // 3 minutes

    const val TEMP_AUDIO_DIR = "audio_previews"
    const val MEDIA_STORE_FOLDER_NAME = "ImageOS"

    fun selectEngine(sizeBytes: Long, durationMs: Long): ExtractionEngineMode {
        return if (sizeBytes >= LARGE_VIDEO_SIZE_BYTES || durationMs >= LARGE_VIDEO_DURATION_MS) {
            ExtractionEngineMode.WORK_MANAGER
        } else {
            ExtractionEngineMode.COROUTINE
        }
    }

    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }
}
