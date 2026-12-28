package com.example.imageos.presentation.tools.extract_audio

import android.net.Uri
import com.example.imageos.domain.extract_audio.AudioBitratePreset
import com.example.imageos.domain.extract_audio.AudioOutputFormat
import com.example.imageos.domain.extract_audio.ExtractedAudioResult
import com.example.imageos.domain.extract_audio.ExtractionEngineMode
import com.example.imageos.domain.extract_audio.VideoMetadataInfo
import com.example.imageos.presentation.common.model.ProcessingState

data class ExtractAudioUiState(
    val video: VideoMetadataInfo? = null,
    val outputName: String = "",
    val format: AudioOutputFormat = AudioOutputFormat.M4A,
    val bitratePreset: AudioBitratePreset = AudioBitratePreset.AUTO,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val isLoadingVideo: Boolean = false,
    val processing: ProcessingState = ProcessingState.Idle,
    val activeEngine: ExtractionEngineMode? = null,
    val result: ExtractedAudioResult? = null,
    val isSaving: Boolean = false,
) {
    val effectiveTrimDurationMs: Long
        get() {
            val videoDur = video?.durationMs ?: 0L
            if (videoDur <= 0L) return 0L
            val end = if (trimEndMs > trimStartMs) trimEndMs.coerceAtMost(videoDur) else videoDur
            return (end - trimStartMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        }

    val isTrimmed: Boolean
        get() {
            val videoDur = video?.durationMs ?: 0L
            if (videoDur <= 0L) return false
            return trimStartMs > 250L || (trimEndMs in 1L until (videoDur - 250L))
        }

    val plannedEngine: ExtractionEngineMode
        get() {
            val v = video ?: return ExtractionEngineMode.COROUTINE
            return v.recommendedEngine
        }

    val canExtract: Boolean
        get() = video != null &&
            video.hasAudioTrack &&
            processing is ProcessingState.Idle &&
            !isLoadingVideo &&
            !isSaving
}

sealed interface ExtractAudioAction {
    data class VideoPicked(val uri: Uri) : ExtractAudioAction
    data object ClearVideo : ExtractAudioAction
    data class UpdateOutputName(val name: String) : ExtractAudioAction
    data class UpdateFormat(val format: AudioOutputFormat) : ExtractAudioAction
    data class UpdateBitrate(val preset: AudioBitratePreset) : ExtractAudioAction
    data class UpdateTrimRange(val startMs: Long, val endMs: Long) : ExtractAudioAction
    data object ResetTrim : ExtractAudioAction
    data object ExtractAudio : ExtractAudioAction
    data object CancelExtraction : ExtractAudioAction
    data object SaveToMediaStore : ExtractAudioAction
    data object DiscardResult : ExtractAudioAction
    data object BackToConfigure : ExtractAudioAction
}
