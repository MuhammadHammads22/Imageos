package com.example.imageos.presentation.tools.images_to_pdf

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.imageos.core.share.SharedFileHandoff
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.ImagesToPdfWorker
import com.example.imageos.domain.pdf.PdfDocumentEngine
import com.example.imageos.domain.pdf.PdfResultSummary
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.domain.pdf.PdfWorkKeys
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
class ImagesToPdfViewModel @Inject constructor(
    application: Application,
    sharedFileHandoff: SharedFileHandoff,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val workManager = WorkManager.getInstance(appContext)

    private val _uiState = MutableStateFlow(ImagesToPdfUiState())
    val uiState: StateFlow<ImagesToPdfUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var activeWorkId: UUID? = null
    private var stagingJob: Job? = null
    private var observerJob: Job? = null

    init {
        val pendingUris = sharedFileHandoff.consumeImagesToPdfUris()
        if (pendingUris.isNotEmpty()) {
            viewModelScope.launch {
                val picked = withContext(Dispatchers.IO) {
                    pendingUris.mapIndexed { idx, uri ->
                        val name = PdfStorageHelper.getDisplayNameFromUri(appContext, uri, "image_${idx + 1}.jpg")
                        val size = PdfStorageHelper.resolveFileSize(appContext, uri)
                        val dims = ImageCompressor.readImageDimensions(appContext, uri)
                        PdfSourceImageItem(
                            id = "${uri}_${System.nanoTime()}",
                            uri = uri,
                            name = name,
                            sizeBytes = size,
                            width = dims?.first ?: 0,
                            height = dims?.second ?: 0,
                        )
                    }
                }
                onAction(ImagesToPdfAction.AddImages(picked))
            }
        }
    }

    fun onAction(action: ImagesToPdfAction) {
        when (action) {
            is ImagesToPdfAction.AddImages -> {
                _uiState.update { state ->
                    val existing = state.images.map { it.uri }.toSet()
                    val added = action.images.filterNot { it.uri in existing }
                    state.copy(images = state.images + added)
                }
            }

            is ImagesToPdfAction.RemoveImage -> {
                _uiState.update { state ->
                    state.copy(images = state.images.filterNot { it.id == action.id })
                }
            }

            is ImagesToPdfAction.RotateImage -> {
                _uiState.update { state ->
                    state.copy(
                        images = state.images.map { item ->
                            if (item.id == action.id) {
                                item.copy(rotationDegrees = (item.rotationDegrees + 90) % 360)
                            } else {
                                item
                            }
                        },
                    )
                }
            }

            is ImagesToPdfAction.MoveImageUp -> {
                _uiState.update { state ->
                    if (action.index <= 0 || action.index > state.images.lastIndex) return@update state
                    val mutable = state.images.toMutableList()
                    val item = mutable.removeAt(action.index)
                    mutable.add(action.index - 1, item)
                    state.copy(images = mutable)
                }
            }

            is ImagesToPdfAction.MoveImageDown -> {
                _uiState.update { state ->
                    if (action.index < 0 || action.index >= state.images.lastIndex) return@update state
                    val mutable = state.images.toMutableList()
                    val item = mutable.removeAt(action.index)
                    mutable.add(action.index + 1, item)
                    state.copy(images = mutable)
                }
            }

            is ImagesToPdfAction.UpdateOutputName -> {
                _uiState.update { it.copy(options = it.options.copy(outputName = action.name)) }
            }

            is ImagesToPdfAction.UpdatePageSize -> {
                _uiState.update { it.copy(options = it.options.copy(pageSize = action.pageSize)) }
            }

            is ImagesToPdfAction.UpdateOrientation -> {
                _uiState.update { it.copy(options = it.options.copy(orientation = action.orientation)) }
            }

            is ImagesToPdfAction.UpdateMargin -> {
                _uiState.update { it.copy(options = it.options.copy(margin = action.margin)) }
            }

            is ImagesToPdfAction.UpdateFitMode -> {
                _uiState.update { it.copy(options = it.options.copy(fitMode = action.fitMode)) }
            }

            is ImagesToPdfAction.UpdateQuality -> {
                _uiState.update { it.copy(options = it.options.copy(imageQuality = action.quality)) }
            }

            is ImagesToPdfAction.ToggleWatermark -> {
                _uiState.update {
                    it.copy(options = it.options.copy(watermark = it.options.watermark.copy(enabled = action.enabled)))
                }
            }

            is ImagesToPdfAction.UpdateWatermarkText -> {
                _uiState.update {
                    it.copy(options = it.options.copy(watermark = it.options.watermark.copy(text = action.text)))
                }
            }

            is ImagesToPdfAction.UpdatePageNumberPosition -> {
                _uiState.update { it.copy(options = it.options.copy(pageNumberPosition = action.position)) }
            }

            is ImagesToPdfAction.UpdatePageNumberStyle -> {
                _uiState.update { it.copy(options = it.options.copy(pageNumberStyle = action.style)) }
            }

            is ImagesToPdfAction.ToggleOptionsExpanded -> {
                _uiState.update { it.copy(showOptionsExpanded = !it.showOptionsExpanded) }
            }

            is ImagesToPdfAction.CreatePdf -> startCreatePdf()
            is ImagesToPdfAction.CancelProcessing -> cancelProcessing()
            is ImagesToPdfAction.SaveToDocuments -> saveToDocuments()
            is ImagesToPdfAction.SaveAs -> saveAs(action.destUri)
            is ImagesToPdfAction.DiscardResult -> discardResult(showMessage = true)
            is ImagesToPdfAction.BackToConfigure -> discardResult(showMessage = false)
        }
    }

    private fun startCreatePdf() {
        val state = _uiState.value
        if (state.images.isEmpty() || state.processing is ProcessingState.Running) return

        state.result?.let { PdfStorageHelper.deleteFileQuietly(it.tempFilePath) }
        val total = state.images.size
        val imagesSnapshot = state.images
        val optionsSnapshot = state.options

        _uiState.update {
            it.copy(
                result = null,
                processing = ProcessingState.Running(progress = 0f, currentItem = 1, totalItems = total),
            )
        }

        stagingJob?.cancel()
        stagingJob = viewModelScope.launch {
            val stagedInputs = mutableListOf<PdfDocumentEngine.ImagePageInput>()
            var enqueued = false
            try {
                imagesSnapshot.forEachIndexed { idx, img ->
                    val stagedFile = ImageCompressor.stageSourceToCache(appContext, img.uri, "pdfimg_$idx")
                    stagedInputs.add(
                        PdfDocumentEngine.ImagePageInput(
                            id = img.id,
                            stagedImagePath = stagedFile.absolutePath,
                            originalName = img.name,
                            rotationDegrees = img.rotationDegrees,
                        ),
                    )
                }

                val request = ImagesToPdfWorker.enqueue(
                    context = appContext,
                    images = stagedInputs,
                    options = optionsSnapshot,
                )
                enqueued = true
                activeWorkId = request.id

                observerJob?.cancel()
                observerJob = viewModelScope.launch {
                    workManager.getWorkInfoByIdFlow(request.id).collect { info ->
                        if (info == null) return@collect
                        handleWorkInfo(info, total)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(processing = ProcessingState.Idle) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Could not prepare images"))
            } finally {
                if (!enqueued) {
                    stagedInputs.forEach { PdfStorageHelper.deleteFileQuietly(it.stagedImagePath) }
                }
            }
        }
    }

    private suspend fun handleWorkInfo(info: WorkInfo, totalItems: Int) {
        when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                _uiState.update {
                    it.copy(processing = ProcessingState.Running(null, 1, totalItems))
                }
            }
            WorkInfo.State.RUNNING -> {
                val p = info.progress.getFloat(PdfWorkKeys.KEY_PROGRESS, 0f)
                val curr = info.progress.getInt(PdfWorkKeys.KEY_CURRENT_ITEM, 1)
                val total = info.progress.getInt(PdfWorkKeys.KEY_TOTAL_ITEMS, totalItems)
                _uiState.update {
                    it.copy(processing = ProcessingState.Running(p.coerceIn(0f, 1f), curr, total))
                }
            }
            WorkInfo.State.SUCCEEDED -> {
                activeWorkId = null
                observerJob = null
                val path = info.outputData.getString(PdfWorkKeys.KEY_OUTPUT_PDF_PATH)
                val name = info.outputData.getString(PdfWorkKeys.KEY_OUTPUT_PDF_NAME) ?: "ImageOS.pdf"
                val pages = info.outputData.getInt(PdfWorkKeys.KEY_OUTPUT_PAGE_COUNT, 0)
                val size = info.outputData.getLong(PdfWorkKeys.KEY_OUTPUT_SIZE_BYTES, 0L)
                val origSize = info.outputData.getLong(PdfWorkKeys.KEY_ORIGINAL_SIZE_BYTES, 0L).takeIf { it > 0L }

                if (path != null) {
                    _uiState.update {
                        it.copy(
                            processing = ProcessingState.Idle,
                            result = PdfResultSummary(
                                tempFilePath = path,
                                outputFileName = name,
                                pageCount = pages,
                                sizeBytes = size,
                                originalSizeBytes = origSize,
                            ),
                        )
                    }
                    _events.send(UiEvent.ShowSnackbar("PDF created! Review preview before saving."))
                } else {
                    _uiState.update { it.copy(processing = ProcessingState.Idle) }
                    _events.send(UiEvent.ShowSnackbar("Failed to generate PDF"))
                }
            }
            WorkInfo.State.FAILED -> {
                activeWorkId = null
                observerJob = null
                val err = info.outputData.getString(PdfWorkKeys.KEY_ERROR_MESSAGE) ?: "PDF creation failed"
                _uiState.update { it.copy(processing = ProcessingState.Idle) }
                _events.send(UiEvent.ShowSnackbar(err))
            }
            WorkInfo.State.CANCELLED -> {
                activeWorkId = null
                observerJob = null
                _uiState.update { it.copy(processing = ProcessingState.Idle) }
            }
        }
    }

    private fun cancelProcessing() {
        stagingJob?.cancel()
        stagingJob = null
        activeWorkId?.let { workManager.cancelWorkById(it) }
            ?: workManager.cancelUniqueWork(PdfWorkKeys.WORK_IMAGES_TO_PDF)
        activeWorkId = null
        observerJob?.cancel()
        observerJob = null
        _uiState.update { it.copy(processing = ProcessingState.Idle) }
        viewModelScope.launch { _events.send(UiEvent.ShowSnackbar("PDF creation canceled")) }
    }

    private fun saveToDocuments() {
        val current = _uiState.value.result ?: return
        if (current.isSaved || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val uri = PdfStorageHelper.savePdfTempToDocuments(
                    context = appContext,
                    tempFilePath = current.tempFilePath,
                    outputFileName = current.outputFileName,
                )
                val location = PdfStorageHelper.documentsDisplayPath()
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        result = current.copy(savedUri = uri, savedDisplayLocation = location),
                    )
                }
                _events.send(UiEvent.ShowSnackbar("Saved PDF to $location"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Failed to save PDF"))
            }
        }
    }

    private fun saveAs(destUri: Uri) {
        val current = _uiState.value.result ?: return
        if (_uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                PdfStorageHelper.copyTempFileToUri(appContext, current.tempFilePath, destUri)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        result = current.copy(savedUri = destUri, savedDisplayLocation = "chosen location"),
                    )
                }
                _events.send(UiEvent.ShowSnackbar("PDF saved successfully"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Failed to save PDF"))
            }
        }
    }

    private fun discardResult(showMessage: Boolean) {
        val current = _uiState.value.result
        PdfStorageHelper.deleteFileQuietly(current?.tempFilePath)
        _uiState.update { it.copy(result = null) }
        if (showMessage && current != null && !current.isSaved) {
            viewModelScope.launch { _events.send(UiEvent.ShowSnackbar("Discarded — PDF not saved")) }
        }
    }

    override fun onCleared() {
        super.onCleared()
        PdfStorageHelper.deleteFileQuietly(_uiState.value.result?.tempFilePath)
    }
}
