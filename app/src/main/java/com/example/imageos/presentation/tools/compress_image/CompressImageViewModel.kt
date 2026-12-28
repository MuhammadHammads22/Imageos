package com.example.imageos.presentation.tools.compress_image

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.imageos.core.share.SharedFileHandoff
import com.example.imageos.domain.compress_image.ImageCompressionWorker
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class CompressImageViewModel @Inject constructor(
    application: Application,
    sharedFileHandoff: SharedFileHandoff,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val workManager = WorkManager.getInstance(appContext)

    private val _uiState = MutableStateFlow(CompressImageUiState())
    val uiState: StateFlow<CompressImageUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var activeWorkId: UUID? = null
    private var stagingJob: Job? = null
    private var workObserverJob: Job? = null

    init {
        val pendingUris = sharedFileHandoff.consumeCompressImageUris()
        if (pendingUris.isNotEmpty()) {
            viewModelScope.launch {
                val picked = withContext(Dispatchers.IO) {
                    pendingUris.mapIndexed { idx, uri ->
                        val name = PdfStorageHelper.getDisplayNameFromUri(appContext, uri, "image_${idx + 1}.jpg")
                        val size = ImageCompressor.resolveOriginalSizeBytes(appContext, uri, 0L)
                        val dims = ImageCompressor.readImageDimensions(appContext, uri)
                        PickedImage(
                            id = "${uri}_${System.nanoTime()}",
                            uri = uri,
                            name = name,
                            sizeBytes = size,
                            width = dims?.first ?: 0,
                            height = dims?.second ?: 0,
                        )
                    }
                }
                onAction(CompressImageAction.AddImages(picked))
            }
        }
    }

    fun onAction(action: CompressImageAction) {
        when (action) {
            is CompressImageAction.AddImages -> {
                _uiState.update { currentState ->
                    val existingUris = currentState.images.map { it.uri }.toSet()
                    val newUnique = action.images.filterNot { it.uri in existingUris }
                    val updatedImages = currentState.images + newUnique
                    val totalSize = updatedImages.sumOf { it.sizeBytes }
                    currentState.copy(
                        images = updatedImages,
                        originalSizeBytes = totalSize,
                        estimatedSizeBytes = estimateCompressedSize(
                            originalBytes = totalSize,
                            quality = currentState.quality,
                            format = currentState.outputFormat,
                            resizePercent = currentState.resizePercent,
                        ),
                    )
                }
            }

            is CompressImageAction.RemoveImage -> {
                _uiState.update { currentState ->
                    val updatedImages = currentState.images.filterNot { it.id == action.id }
                    val totalSize = updatedImages.sumOf { it.sizeBytes }
                    currentState.copy(
                        images = updatedImages,
                        originalSizeBytes = totalSize,
                        estimatedSizeBytes = estimateCompressedSize(
                            originalBytes = totalSize,
                            quality = currentState.quality,
                            format = currentState.outputFormat,
                            resizePercent = currentState.resizePercent,
                        ),
                    )
                }
            }

            is CompressImageAction.UpdateQuality -> {
                _uiState.update { currentState ->
                    currentState.copy(
                        quality = action.quality,
                        estimatedSizeBytes = estimateCompressedSize(
                            originalBytes = currentState.originalSizeBytes,
                            quality = action.quality,
                            format = currentState.outputFormat,
                            resizePercent = currentState.resizePercent,
                        ),
                    )
                }
            }

            is CompressImageAction.UpdateFormat -> {
                _uiState.update { currentState ->
                    currentState.copy(
                        outputFormat = action.format,
                        estimatedSizeBytes = estimateCompressedSize(
                            originalBytes = currentState.originalSizeBytes,
                            quality = currentState.quality,
                            format = action.format,
                            resizePercent = currentState.resizePercent,
                        ),
                    )
                }
            }

            is CompressImageAction.UpdateResize -> {
                _uiState.update { currentState ->
                    currentState.copy(
                        resizePercent = action.resizePercent,
                        estimatedSizeBytes = estimateCompressedSize(
                            originalBytes = currentState.originalSizeBytes,
                            quality = currentState.quality,
                            format = currentState.outputFormat,
                            resizePercent = action.resizePercent,
                        ),
                    )
                }
            }

            is CompressImageAction.Process -> startCompressionWithWorkManager()
            is CompressImageAction.CancelProcessing -> cancelCompression()
            is CompressImageAction.SelectResult -> {
                _uiState.update { state ->
                    val maxIndex = (state.activeResults.size - 1).coerceAtLeast(0)
                    state.copy(selectedResultIndex = action.index.coerceIn(0, maxIndex))
                }
            }

            is CompressImageAction.SaveResult -> saveSingleResult(action.id)
            is CompressImageAction.SaveAllUnsaved -> saveAllUnsavedResults()
            is CompressImageAction.DiscardResult -> discardSingleResult(action.id)
            is CompressImageAction.DiscardAllAndEdit -> discardUnsavedAndReturnToConfigure()
            is CompressImageAction.ReturnToConfigure -> returnToConfigureCleaningTemp()
        }
    }

    private fun startCompressionWithWorkManager() {
        val currentState = _uiState.value
        val imagesToCompress = currentState.images
        if (imagesToCompress.isEmpty() || currentState.processing is ProcessingState.Running) return

        // Clean up any previous preview temp files before starting a new compression pass
        cleanupAllPreviewTempFiles()

        val total = imagesToCompress.size
        _uiState.update {
            it.copy(
                results = emptyList(),
                selectedResultIndex = 0,
                activeFileName = imagesToCompress.firstOrNull()?.name,
                processing = ProcessingState.Running(
                    progress = 0f,
                    currentItem = 1,
                    totalItems = total,
                ),
            )
        }

        val quality = currentState.quality
        val format = currentState.outputFormat
        val resizePercent = currentState.resizePercent

        stagingJob?.cancel()
        stagingJob = viewModelScope.launch {
            val stagedPaths = mutableMapOf<String, String>()
            var enqueued = false
            try {
                for ((index, image) in imagesToCompress.withIndex()) {
                    try {
                        val staged = ImageCompressor.stageSourceToCache(
                            context = appContext,
                            uri = image.uri,
                            prefix = "src_$index",
                        )
                        stagedPaths[image.id] = staged.absolutePath
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Leave unstaged so the worker can attempt URI access or report a specific error
                    }
                }

                val workRequest = ImageCompressionWorker.enqueue(
                    context = appContext,
                    images = imagesToCompress,
                    stagedPathsById = stagedPaths,
                    quality = quality,
                    format = format,
                    resizePercent = resizePercent,
                )
                enqueued = true
                activeWorkId = workRequest.id

                workObserverJob?.cancel()
                workObserverJob = viewModelScope.launch {
                    workManager.getWorkInfoByIdFlow(workRequest.id).collect { workInfo ->
                        if (workInfo == null) return@collect
                        handleWorkInfoUpdate(workInfo, total)
                    }
                }
            } finally {
                if (!enqueued && stagedPaths.isNotEmpty()) {
                    val toDelete = stagedPaths.values.toList()
                    toDelete.forEach { ImageCompressor.deleteTempFile(it) }
                }
            }
        }
    }

    private suspend fun handleWorkInfoUpdate(workInfo: WorkInfo, totalItems: Int) {
        when (workInfo.state) {
            WorkInfo.State.ENQUEUED,
            WorkInfo.State.BLOCKED,
            -> {
                _uiState.update {
                    it.copy(
                        processing = ProcessingState.Running(
                            progress = null,
                            currentItem = 1,
                            totalItems = totalItems,
                        ),
                    )
                }
            }

            WorkInfo.State.RUNNING -> {
                val progress = workInfo.progress.getFloat(ImageCompressionWorker.KEY_PROGRESS, 0f)
                val currentItem = workInfo.progress.getInt(ImageCompressionWorker.KEY_CURRENT_ITEM, 1)
                val total = workInfo.progress.getInt(ImageCompressionWorker.KEY_TOTAL_ITEMS, totalItems)
                val fileName = workInfo.progress.getString(ImageCompressionWorker.KEY_CURRENT_FILE_NAME)

                _uiState.update {
                    it.copy(
                        activeFileName = fileName,
                        processing = ProcessingState.Running(
                            progress = progress.coerceIn(0f, 1f),
                            currentItem = currentItem,
                            totalItems = total,
                        ),
                    )
                }
            }

            WorkInfo.State.SUCCEEDED -> {
                val resultFilePath = workInfo.outputData.getString(ImageCompressionWorker.KEY_RESULT_FILE)
                val failedCount = workInfo.outputData.getInt(ImageCompressionWorker.KEY_FAILED_COUNT, 0)
                val results = withContext(Dispatchers.IO) {
                    if (resultFilePath != null) {
                        ImageCompressionWorker.readResultsFile(resultFilePath, deleteAfterRead = true)
                    } else {
                        emptyList()
                    }
                }

                activeWorkId = null
                workObserverJob = null

                if (results.isNotEmpty()) {
                    _uiState.update {
                        it.copy(
                            processing = ProcessingState.Idle,
                            activeFileName = null,
                            results = results,
                            selectedResultIndex = 0,
                        )
                    }
                    val message = if (failedCount > 0) {
                        "Compressed ${results.size} image(s) ($failedCount failed). Compare before saving."
                    } else {
                        "Ready to compare! Choose whether to save to ${ImageCompressor.galleryDisplayPath()}."
                    }
                    _events.send(UiEvent.ShowSnackbar(message))
                } else {
                    _uiState.update {
                        it.copy(
                            processing = ProcessingState.Idle,
                            activeFileName = null,
                        )
                    }
                    _events.send(UiEvent.ShowSnackbar("Failed to compress images"))
                }
            }

            WorkInfo.State.FAILED -> {
                val errorMessage = workInfo.outputData.getString(ImageCompressionWorker.KEY_ERROR_MESSAGE)
                    ?: "Compression failed"
                activeWorkId = null
                workObserverJob = null
                _uiState.update {
                    it.copy(
                        processing = ProcessingState.Idle,
                        activeFileName = null,
                    )
                }
                _events.send(UiEvent.ShowSnackbar(errorMessage))
            }

            WorkInfo.State.CANCELLED -> {
                activeWorkId = null
                workObserverJob = null
                _uiState.update {
                    it.copy(
                        processing = ProcessingState.Idle,
                        activeFileName = null,
                    )
                }
            }
        }
    }

    private fun cancelCompression() {
        stagingJob?.cancel()
        stagingJob = null
        val workId = activeWorkId
        if (workId != null) {
            workManager.cancelWorkById(workId)
        } else {
            workManager.cancelUniqueWork(ImageCompressionWorker.UNIQUE_WORK_NAME)
        }
        activeWorkId = null
        workObserverJob?.cancel()
        workObserverJob = null
        _uiState.update {
            it.copy(
                processing = ProcessingState.Idle,
                activeFileName = null,
            )
        }
        viewModelScope.launch {
            _events.send(UiEvent.ShowSnackbar("Compression canceled"))
        }
    }

    private fun saveSingleResult(id: String) {
        val target = _uiState.value.results.firstOrNull { it.id == id } ?: return
        if (target.isSaved || target.isDiscarded || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val savedUri = ImageCompressor.saveTempFileToGallery(appContext, target)
                ImageCompressor.deleteTempFile(target.tempFilePath)
                _uiState.update { state ->
                    state.copy(
                        isSaving = false,
                        results = state.results.map { item ->
                            if (item.id == id) item.copy(savedUri = savedUri) else item
                        },
                    )
                }
                _events.send(UiEvent.ShowSnackbar("Saved to ${ImageCompressor.galleryDisplayPath()}"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Failed to save image"))
            }
        }
    }

    private fun saveAllUnsavedResults() {
        val unsaved = _uiState.value.activeResults.filterNot { it.isSaved }
        if (unsaved.isEmpty() || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            val savedMap = mutableMapOf<String, android.net.Uri>()
            var failedCount = 0

            for (item in unsaved) {
                try {
                    val uri = ImageCompressor.saveTempFileToGallery(appContext, item)
                    ImageCompressor.deleteTempFile(item.tempFilePath)
                    savedMap[item.id] = uri
                } catch (_: Exception) {
                    failedCount++
                }
            }

            _uiState.update { state ->
                state.copy(
                    isSaving = false,
                    results = state.results.map { item ->
                        val savedUri = savedMap[item.id]
                        if (savedUri != null) item.copy(savedUri = savedUri) else item
                    },
                )
            }

            val message = when {
                savedMap.isEmpty() -> "Failed to save images to gallery"
                failedCount > 0 -> "Saved ${savedMap.size} image(s) to ${ImageCompressor.galleryDisplayPath()} ($failedCount failed)"
                else -> "Saved ${savedMap.size} image(s) to ${ImageCompressor.galleryDisplayPath()}"
            }
            _events.send(UiEvent.ShowSnackbar(message))
        }
    }

    private fun discardSingleResult(id: String) {
        val target = _uiState.value.results.firstOrNull { it.id == id } ?: return
        if (!target.isSaved) {
            viewModelScope.launch(Dispatchers.IO) {
                ImageCompressor.deleteTempFile(target.tempFilePath)
            }
        }

        _uiState.update { state ->
            val updated = state.results.map { item ->
                if (item.id == id) item.copy(isDiscarded = true) else item
            }
            val active = updated.filterNot { it.isDiscarded }
            val newIndex = if (active.isEmpty()) 0 else state.selectedResultIndex.coerceIn(0, active.lastIndex)
            state.copy(
                results = updated,
                selectedResultIndex = newIndex,
            )
        }

        viewModelScope.launch {
            _events.send(UiEvent.ShowSnackbar("Discarded — not saved to gallery"))
        }
    }

    private fun discardUnsavedAndReturnToConfigure() {
        val unsavedCount = _uiState.value.unsavedCount
        cleanupAllPreviewTempFiles()
        _uiState.update {
            it.copy(
                results = emptyList(),
                selectedResultIndex = 0,
                processing = ProcessingState.Idle,
            )
        }
        if (unsavedCount > 0) {
            viewModelScope.launch {
                _events.send(UiEvent.ShowSnackbar("Discarded $unsavedCount unsaved preview(s)"))
            }
        }
    }

    private fun returnToConfigureCleaningTemp() {
        cleanupAllPreviewTempFiles()
        _uiState.update {
            it.copy(
                results = emptyList(),
                selectedResultIndex = 0,
                processing = ProcessingState.Idle,
            )
        }
    }

    private fun cleanupAllPreviewTempFiles() {
        val paths = _uiState.value.results
            .filterNot { it.isSaved }
            .map { it.tempFilePath }
        if (paths.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                paths.forEach { ImageCompressor.deleteTempFile(it) }
            }
        }
    }

    private fun estimateCompressedSize(
        originalBytes: Long,
        quality: Int,
        format: ImageFormat,
        resizePercent: Int,
    ): Long {
        if (originalBytes <= 0L) return 0L
        val areaFactor = (resizePercent / 100f) * (resizePercent / 100f)
        val formatFactor = when (format) {
            ImageFormat.JPG -> (quality / 100f) * 0.75f
            ImageFormat.WEBP -> (quality / 100f) * 0.55f
            ImageFormat.PNG -> 1.0f
        }
        return (originalBytes * areaFactor * formatFactor).toLong().coerceAtLeast(1L)
    }

    override fun onCleared() {
        super.onCleared()
        // Remove any unsaved temporary cache previews if user leaves the screen.
        _uiState.value.results
            .filterNot { it.isSaved }
            .forEach { ImageCompressor.deleteTempFile(it.tempFilePath) }
    }
}
