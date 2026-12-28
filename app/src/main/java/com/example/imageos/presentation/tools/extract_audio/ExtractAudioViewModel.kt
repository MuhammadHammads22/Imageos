package com.example.imageos.presentation.tools.extract_audio

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.imageos.core.share.SharedFileHandoff
import com.example.imageos.domain.extract_audio.AudioExtractionWorker
import com.example.imageos.domain.extract_audio.ExtractionEngineMode
import com.example.imageos.domain.extract_audio.Media3AudioExtractor
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class ExtractAudioViewModel @Inject constructor(
    application: Application,
    sharedFileHandoff: SharedFileHandoff,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val workManager = WorkManager.getInstance(appContext)

    private val _uiState = MutableStateFlow(ExtractAudioUiState())
    val uiState: StateFlow<ExtractAudioUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var coroutineJob: Job? = null
    private var workObserverJob: Job? = null
    private var activeWorkId: UUID? = null

    init {
        val pendingVideoUri = sharedFileHandoff.consumeExtractAudioVideoUri()
        if (pendingVideoUri != null) {
            loadVideo(pendingVideoUri)
        } else {
            attachIfWorkAlreadyRunning()
        }
    }

    fun onAction(action: ExtractAudioAction) {
        when (action) {
            is ExtractAudioAction.VideoPicked -> loadVideo(action.uri)
            is ExtractAudioAction.ClearVideo -> clearVideo()
            is ExtractAudioAction.UpdateOutputName -> _uiState.update { it.copy(outputName = action.name) }
            is ExtractAudioAction.UpdateFormat -> _uiState.update { it.copy(format = action.format) }
            is ExtractAudioAction.UpdateBitrate -> _uiState.update { it.copy(bitratePreset = action.preset) }
            is ExtractAudioAction.UpdateTrimRange -> {
                val maxDur = _uiState.value.video?.durationMs ?: 0L
                val start = action.startMs.coerceIn(0L, maxDur)
                val end = action.endMs.coerceIn(start, maxDur)
                _uiState.update { it.copy(trimStartMs = start, trimEndMs = end) }
            }
            is ExtractAudioAction.ResetTrim -> {
                val maxDur = _uiState.value.video?.durationMs ?: 0L
                _uiState.update { it.copy(trimStartMs = 0L, trimEndMs = maxDur) }
            }
            is ExtractAudioAction.ExtractAudio -> startExtraction()
            is ExtractAudioAction.CancelExtraction -> cancelExtraction()
            is ExtractAudioAction.SaveToMediaStore -> saveToMediaStore()
            is ExtractAudioAction.DiscardResult -> discardResult(showMessage = true)
            is ExtractAudioAction.BackToConfigure -> discardResult(showMessage = false)
        }
    }

    private fun attachIfWorkAlreadyRunning() {
        viewModelScope.launch {
            val infos = runCatching {
                workManager.getWorkInfosForUniqueWorkFlow(AudioExtractionWorker.UNIQUE_WORK_NAME).firstOrNull()
            }.getOrNull().orEmpty()
            val running = infos.firstOrNull {
                it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED
            }
            if (running != null) {
                activeWorkId = running.id
                _uiState.update {
                    it.copy(
                        activeEngine = ExtractionEngineMode.WORK_MANAGER,
                        processing = ProcessingState.Running(progress = null, currentItem = 1, totalItems = 1),
                    )
                }
                observeWork(running.id)
            }
        }
    }

    private fun loadVideo(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingVideo = true) }
            try {
                val meta = Media3AudioExtractor.readVideoMetadata(appContext, uri)
                val defaultName = "${PdfStorageHelper.sanitizeFileName(meta.displayName, "video")}_audio"
                cleanupUnsavedTempResult()
                _uiState.update {
                    it.copy(
                        video = meta,
                        outputName = defaultName,
                        trimStartMs = 0L,
                        trimEndMs = meta.durationMs,
                        isLoadingVideo = false,
                        result = null,
                    )
                }
                if (!meta.hasAudioTrack) {
                    _events.send(UiEvent.ShowSnackbar("This video does not contain an audio track."))
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingVideo = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Could not read video details"))
            }
        }
    }

    private fun clearVideo() {
        cleanupUnsavedTempResult()
        _uiState.value = ExtractAudioUiState()
    }

    private fun startExtraction() {
        val state = _uiState.value
        val video = state.video ?: return
        if (!video.hasAudioTrack || state.processing is ProcessingState.Running) return

        cleanupUnsavedTempResult()

        val engineMode = video.recommendedEngine
        val trimStart = if (state.isTrimmed) state.trimStartMs else 0L
        val trimEnd = if (state.isTrimmed && state.trimEndMs > state.trimStartMs) state.trimEndMs else null
        val outputBaseName = state.outputName.ifBlank { "${PdfStorageHelper.sanitizeFileName(video.displayName)}_audio" }

        _uiState.update {
            it.copy(
                result = null,
                activeEngine = engineMode,
                processing = ProcessingState.Running(progress = null, currentItem = 1, totalItems = 1),
            )
        }

        when (engineMode) {
            ExtractionEngineMode.COROUTINE -> runWithCoroutine(
                videoUri = video.uri,
                sourceVideoName = video.displayName,
                sourceVideoSize = video.sizeBytes,
                outputBaseName = outputBaseName,
                trimStartMs = trimStart,
                trimEndMs = trimEnd,
            )

            ExtractionEngineMode.WORK_MANAGER -> runWithWorkManager(
                videoUri = video.uri,
                sourceVideoName = video.displayName,
                sourceVideoSize = video.sizeBytes,
                outputBaseName = outputBaseName,
                trimStartMs = trimStart,
                trimEndMs = trimEnd,
            )
        }
    }

    private fun runWithCoroutine(
        videoUri: Uri,
        sourceVideoName: String,
        sourceVideoSize: Long,
        outputBaseName: String,
        trimStartMs: Long,
        trimEndMs: Long?,
    ) {
        val state = _uiState.value
        coroutineJob?.cancel()
        coroutineJob = viewModelScope.launch {
            try {
                val extracted = Media3AudioExtractor.extractAudioToTempFile(
                    context = appContext,
                    videoUri = videoUri,
                    sourceVideoName = sourceVideoName,
                    sourceVideoSizeBytes = sourceVideoSize,
                    outputBaseName = outputBaseName,
                    outputFormat = state.format,
                    bitratePreset = state.bitratePreset,
                    trimStartMs = trimStartMs,
                    trimEndMs = trimEndMs,
                    engineUsed = ExtractionEngineMode.COROUTINE,
                    onProgress = { progress ->
                        _uiState.update {
                            if (it.processing is ProcessingState.Running) {
                                it.copy(processing = ProcessingState.Running(progress, 1, 1))
                            } else {
                                it
                            }
                        }
                    },
                )
                _uiState.update {
                    it.copy(
                        processing = ProcessingState.Idle,
                        activeEngine = null,
                        result = extracted,
                    )
                }
                _events.send(
                    UiEvent.ShowSnackbar(
                        "Audio extracted via Coroutine! Preview below before saving to ${Media3AudioExtractor.mediaStoreDisplayPath()}.",
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(processing = ProcessingState.Idle, activeEngine = null) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Audio extraction failed"))
            }
        }
    }

    private fun runWithWorkManager(
        videoUri: Uri,
        sourceVideoName: String,
        sourceVideoSize: Long,
        outputBaseName: String,
        trimStartMs: Long,
        trimEndMs: Long?,
    ) {
        val state = _uiState.value
        val request = AudioExtractionWorker.enqueue(
            context = appContext,
            videoUri = videoUri,
            sourceVideoName = sourceVideoName,
            sourceVideoSizeBytes = sourceVideoSize,
            outputBaseName = outputBaseName,
            outputFormat = state.format,
            bitratePreset = state.bitratePreset,
            trimStartMs = trimStartMs,
            trimEndMs = trimEndMs,
        )
        activeWorkId = request.id
        observeWork(request.id)
    }

    private fun observeWork(workId: UUID) {
        workObserverJob?.cancel()
        workObserverJob = viewModelScope.launch {
            workManager.getWorkInfoByIdFlow(workId).collect { info ->
                if (info == null) return@collect
                when (info.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                        _uiState.update {
                            it.copy(processing = ProcessingState.Running(progress = null, currentItem = 1, totalItems = 1))
                        }
                    }

                    WorkInfo.State.RUNNING -> {
                        val rawProgress = info.progress.getFloat(AudioExtractionWorker.KEY_PROGRESS, -1f)
                        val normalized = rawProgress.takeIf { it in 0f..1f }
                        _uiState.update {
                            it.copy(processing = ProcessingState.Running(normalized, 1, 1))
                        }
                    }

                    WorkInfo.State.SUCCEEDED -> {
                        activeWorkId = null
                        workObserverJob = null
                        val extracted = AudioExtractionWorker.readResult(info.outputData)
                        if (extracted != null) {
                            _uiState.update {
                                it.copy(
                                    processing = ProcessingState.Idle,
                                    activeEngine = null,
                                    result = extracted,
                                )
                            }
                            _events.send(
                                UiEvent.ShowSnackbar(
                                    "Audio extracted via WorkManager! Preview below before saving to ${Media3AudioExtractor.mediaStoreDisplayPath()}.",
                                ),
                            )
                        } else {
                            _uiState.update { it.copy(processing = ProcessingState.Idle, activeEngine = null) }
                            _events.send(UiEvent.ShowSnackbar("Failed to read extracted audio result"))
                        }
                    }

                    WorkInfo.State.FAILED -> {
                        activeWorkId = null
                        workObserverJob = null
                        val err = info.outputData.getString(AudioExtractionWorker.KEY_ERROR_MESSAGE)
                            ?: "Background audio extraction failed"
                        _uiState.update { it.copy(processing = ProcessingState.Idle, activeEngine = null) }
                        _events.send(UiEvent.ShowSnackbar(err))
                    }

                    WorkInfo.State.CANCELLED -> {
                        activeWorkId = null
                        workObserverJob = null
                        _uiState.update { it.copy(processing = ProcessingState.Idle, activeEngine = null) }
                    }
                }
            }
        }
    }

    private fun cancelExtraction() {
        coroutineJob?.cancel()
        coroutineJob = null

        val workId = activeWorkId
        if (workId != null) {
            workManager.cancelWorkById(workId)
        } else if (_uiState.value.activeEngine == ExtractionEngineMode.WORK_MANAGER) {
            workManager.cancelUniqueWork(AudioExtractionWorker.UNIQUE_WORK_NAME)
        }
        activeWorkId = null
        workObserverJob?.cancel()
        workObserverJob = null

        _uiState.update { it.copy(processing = ProcessingState.Idle, activeEngine = null) }
        viewModelScope.launch {
            _events.send(UiEvent.ShowSnackbar("Audio extraction canceled"))
        }
    }

    private fun saveToMediaStore() {
        val current = _uiState.value.result ?: return
        if (current.isSaved || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val savedUri = Media3AudioExtractor.saveAudioToMediaStore(appContext, current)
                val location = Media3AudioExtractor.mediaStoreDisplayPath()
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        result = current.copy(savedUri = savedUri, savedLocation = location),
                    )
                }
                _events.send(UiEvent.ShowSnackbar("Saved to MediaStore ($location) — accessible to other apps!"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Failed to save audio"))
            }
        }
    }

    private fun discardResult(showMessage: Boolean) {
        val current = _uiState.value.result
        if (current != null && !current.isSaved) {
            Media3AudioExtractor.deleteTempFile(current.tempFilePath)
        }
        _uiState.update { it.copy(result = null) }
        if (showMessage && current != null && !current.isSaved) {
            viewModelScope.launch {
                _events.send(UiEvent.ShowSnackbar("Discarded — audio not saved to MediaStore"))
            }
        }
    }

    private fun cleanupUnsavedTempResult() {
        val current = _uiState.value.result
        if (current != null && !current.isSaved) {
            Media3AudioExtractor.deleteTempFile(current.tempFilePath)
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Only remove unsaved temp files; leave active WorkManager jobs running in background.
        cleanupUnsavedTempResult()
    }
}
