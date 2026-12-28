package com.example.imageos.domain.extract_audio

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf

class AudioExtractionWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val videoUriString = inputData.getString(KEY_VIDEO_URI)
            ?: return Result.failure(workDataOf(KEY_ERROR_MESSAGE to "Missing video URI"))
        val sourceVideoName = inputData.getString(KEY_SOURCE_VIDEO_NAME) ?: "video.mp4"
        val sourceVideoSize = inputData.getLong(KEY_SOURCE_VIDEO_SIZE, 0L)
        val outputBaseName = inputData.getString(KEY_OUTPUT_BASE_NAME) ?: "extracted_audio"
        val formatName = inputData.getString(KEY_OUTPUT_FORMAT) ?: AudioOutputFormat.M4A.name
        val bitrateName = inputData.getString(KEY_BITRATE_PRESET) ?: AudioBitratePreset.AUTO.name
        val trimStartMs = inputData.getLong(KEY_TRIM_START_MS, 0L)
        val trimEndRaw = inputData.getLong(KEY_TRIM_END_MS, -1L)
        val trimEndMs = trimEndRaw.takeIf { it > 0L }

        val outputFormat = runCatching { AudioOutputFormat.valueOf(formatName) }
            .getOrDefault(AudioOutputFormat.M4A)
        val bitratePreset = runCatching { AudioBitratePreset.valueOf(bitrateName) }
            .getOrDefault(AudioBitratePreset.AUTO)

        return try {
            val result = Media3AudioExtractor.extractAudioToTempFile(
                context = applicationContext,
                videoUri = Uri.parse(videoUriString),
                sourceVideoName = sourceVideoName,
                sourceVideoSizeBytes = sourceVideoSize,
                outputBaseName = outputBaseName,
                outputFormat = outputFormat,
                bitratePreset = bitratePreset,
                trimStartMs = trimStartMs,
                trimEndMs = trimEndMs,
                engineUsed = ExtractionEngineMode.WORK_MANAGER,
                onProgress = { progress ->
                    setProgressAsync(
                        workDataOf(
                            KEY_PROGRESS to (progress ?: -1f),
                            KEY_CURRENT_LABEL to sourceVideoName,
                        ),
                    )
                },
            )

            Result.success(
                workDataOf(
                    KEY_RESULT_TEMP_PATH to result.tempFilePath,
                    KEY_RESULT_FILE_NAME to result.outputFileName,
                    KEY_RESULT_DISPLAY_TITLE to result.displayTitle,
                    KEY_RESULT_MIME_TYPE to result.mimeType,
                    KEY_RESULT_SIZE_BYTES to result.sizeBytes,
                    KEY_RESULT_DURATION_MS to result.durationMs,
                    KEY_RESULT_BITRATE_BPS to result.averageBitrateBps,
                    KEY_RESULT_SOURCE_NAME to result.sourceVideoName,
                    KEY_RESULT_SOURCE_SIZE to result.sourceVideoSizeBytes,
                ),
            )
        } catch (e: Exception) {
            Result.failure(
                workDataOf(KEY_ERROR_MESSAGE to (e.message ?: "Failed to extract audio")),
            )
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "extract_audio_large_video"
        const val WORK_TAG = "extract_audio"

        const val KEY_VIDEO_URI = "video_uri"
        const val KEY_SOURCE_VIDEO_NAME = "source_video_name"
        const val KEY_SOURCE_VIDEO_SIZE = "source_video_size"
        const val KEY_OUTPUT_BASE_NAME = "output_base_name"
        const val KEY_OUTPUT_FORMAT = "output_format"
        const val KEY_BITRATE_PRESET = "bitrate_preset"
        const val KEY_TRIM_START_MS = "trim_start_ms"
        const val KEY_TRIM_END_MS = "trim_end_ms"

        const val KEY_PROGRESS = "progress"
        const val KEY_CURRENT_LABEL = "current_label"
        const val KEY_ERROR_MESSAGE = "error_message"

        const val KEY_RESULT_TEMP_PATH = "result_temp_path"
        const val KEY_RESULT_FILE_NAME = "result_file_name"
        const val KEY_RESULT_DISPLAY_TITLE = "result_display_title"
        const val KEY_RESULT_MIME_TYPE = "result_mime_type"
        const val KEY_RESULT_SIZE_BYTES = "result_size_bytes"
        const val KEY_RESULT_DURATION_MS = "result_duration_ms"
        const val KEY_RESULT_BITRATE_BPS = "result_bitrate_bps"
        const val KEY_RESULT_SOURCE_NAME = "result_source_name"
        const val KEY_RESULT_SOURCE_SIZE = "result_source_size"

        fun enqueue(
            context: Context,
            videoUri: Uri,
            sourceVideoName: String,
            sourceVideoSizeBytes: Long,
            outputBaseName: String,
            outputFormat: AudioOutputFormat,
            bitratePreset: AudioBitratePreset,
            trimStartMs: Long,
            trimEndMs: Long?,
        ): OneTimeWorkRequest {
            val request = OneTimeWorkRequestBuilder<AudioExtractionWorker>()
                .addTag(WORK_TAG)
                .setInputData(
                    workDataOf(
                        KEY_VIDEO_URI to videoUri.toString(),
                        KEY_SOURCE_VIDEO_NAME to sourceVideoName,
                        KEY_SOURCE_VIDEO_SIZE to sourceVideoSizeBytes,
                        KEY_OUTPUT_BASE_NAME to outputBaseName,
                        KEY_OUTPUT_FORMAT to outputFormat.name,
                        KEY_BITRATE_PRESET to bitratePreset.name,
                        KEY_TRIM_START_MS to trimStartMs,
                        KEY_TRIM_END_MS to (trimEndMs ?: -1L),
                    ),
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
            return request
        }

        fun readResult(outputData: androidx.work.Data): ExtractedAudioResult? {
            val path = outputData.getString(KEY_RESULT_TEMP_PATH) ?: return null
            return ExtractedAudioResult(
                tempFilePath = path,
                outputFileName = outputData.getString(KEY_RESULT_FILE_NAME) ?: "extracted_audio.m4a",
                displayTitle = outputData.getString(KEY_RESULT_DISPLAY_TITLE) ?: "extracted_audio",
                mimeType = outputData.getString(KEY_RESULT_MIME_TYPE) ?: AudioOutputFormat.M4A.mimeType,
                sizeBytes = outputData.getLong(KEY_RESULT_SIZE_BYTES, 0L),
                durationMs = outputData.getLong(KEY_RESULT_DURATION_MS, 0L),
                averageBitrateBps = outputData.getInt(KEY_RESULT_BITRATE_BPS, 0),
                engineUsed = ExtractionEngineMode.WORK_MANAGER,
                sourceVideoName = outputData.getString(KEY_RESULT_SOURCE_NAME) ?: "video",
                sourceVideoSizeBytes = outputData.getLong(KEY_RESULT_SOURCE_SIZE, 0L),
            )
        }
    }
}
