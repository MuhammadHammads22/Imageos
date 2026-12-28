package com.example.imageos.presentation.tools.pdf_to_images

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.imageos.core.share.SharedFileHandoff
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.domain.pdf.PdfToImagesWorker
import com.example.imageos.domain.pdf.PdfWorkKeys
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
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
class PdfToImagesViewModel @Inject constructor(
    application: Application,
    sharedFileHandoff: SharedFileHandoff,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val workManager = WorkManager.getInstance(appContext)

    private val _uiState = MutableStateFlow(PdfToImagesUiState())
    val uiState: StateFlow<PdfToImagesUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var activeWorkId: UUID? = null
    private var observerJob: Job? = null

    init {
        sharedFileHandoff.consumePdfToImagesUri()?.let { uri ->
            loadPdf(uri)
        }
    }

    fun onAction(action: PdfToImagesAction) {
        when (action) {
            is PdfToImagesAction.PdfPicked -> loadPdf(action.uri)
            is PdfToImagesAction.ClearPdf -> clearPdf()
            is PdfToImagesAction.TogglePage -> {
                _uiState.update { state ->
                    val updated = state.selectedPages.toMutableSet()
                    if (!updated.add(action.pageIndex)) updated.remove(action.pageIndex)
                    state.copy(selectedPages = updated)
                }
            }
            is PdfToImagesAction.SelectAllPages -> {
                _uiState.update { state ->
                    val count = state.pdf?.pageCount ?: 0
                    state.copy(selectedPages = (0 until count).toSet())
                }
            }
            is PdfToImagesAction.ClearPageSelection -> {
                _uiState.update { it.copy(selectedPages = emptySet()) }
            }
            is PdfToImagesAction.UpdateFormat -> _uiState.update { it.copy(format = action.format) }
            is PdfToImagesAction.UpdateDpi -> _uiState.update { it.copy(dpiPreset = action.preset) }
            is PdfToImagesAction.UpdateQuality -> _uiState.update { it.copy(quality = action.quality) }
            is PdfToImagesAction.ExportPages -> startExport()
            is PdfToImagesAction.CancelProcessing -> cancelExport()
            is PdfToImagesAction.SelectResult -> {
                _uiState.update { state ->
                    val maxIdx = (state.activeResults.size - 1).coerceAtLeast(0)
                    state.copy(selectedResultIndex = action.index.coerceIn(0, maxIdx))
                }
            }
            is PdfToImagesAction.SaveResult -> saveSingle(action.id)
            is PdfToImagesAction.SaveAllUnsaved -> saveAll()
            is PdfToImagesAction.DiscardResult -> discardSingle(action.id)
            is PdfToImagesAction.BackToPagePicker -> cleanupExportedAndReturn()
        }
    }

    private fun loadPdf(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPdf = true) }
            try {
                val oldPath = _uiState.value.pdf?.stagedPath
                val name = PdfStorageHelper.getDisplayNameFromUri(appContext, uri, "document.pdf")
                val staged = PdfStorageHelper.stagePdfToCache(appContext, uri, "pdf2img")
                val meta = PdfStorageHelper.readPdfMetadata(staged.absolutePath)
                PdfStorageHelper.deleteFileQuietly(oldPath)
                cleanupUnsavedExports()

                _uiState.update {
                    it.copy(
                        isLoadingPdf = false,
                        pdf = PickedPdfDocument(
                            uri = uri,
                            stagedPath = staged.absolutePath,
                            name = name,
                            pageCount = meta.pageCount,
                            sizeBytes = staged.length(),
                        ),
                        selectedPages = (0 until meta.pageCount).toSet(),
                        exportedImages = emptyList(),
                        selectedResultIndex = 0,
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoadingPdf = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Failed to open PDF"))
            }
        }
    }

    private fun clearPdf() {
        val oldPath = _uiState.value.pdf?.stagedPath
        cleanupUnsavedExports()
        PdfStorageHelper.deleteFileQuietly(oldPath)
        _uiState.value = PdfToImagesUiState()
    }

    private fun startExport() {
        val state = _uiState.value
        val pdf = state.pdf ?: return
        if (state.selectedPages.isEmpty() || state.processing is ProcessingState.Running) return

        cleanupUnsavedExports()
        val total = state.selectedPages.size
        _uiState.update {
            it.copy(
                exportedImages = emptyList(),
                selectedResultIndex = 0,
                processing = ProcessingState.Running(0f, 1, total),
            )
        }

        val request = PdfToImagesWorker.enqueue(
            context = appContext,
            stagedPdfPath = pdf.stagedPath,
            originalPdfUri = pdf.uri.toString(),
            originalPdfName = pdf.name,
            pageIndices = state.selectedPages.sorted(),
            dpi = state.dpiPreset.dpi,
            format = state.format,
            quality = state.quality,
        )
        activeWorkId = request.id

        observerJob?.cancel()
        observerJob = viewModelScope.launch {
            workManager.getWorkInfoByIdFlow(request.id).collect { info ->
                if (info == null) return@collect
                when (info.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                        _uiState.update { it.copy(processing = ProcessingState.Running(null, 1, total)) }
                    }
                    WorkInfo.State.RUNNING -> {
                        val p = info.progress.getFloat(PdfWorkKeys.KEY_PROGRESS, 0f)
                        val curr = info.progress.getInt(PdfWorkKeys.KEY_CURRENT_ITEM, 1)
                        val t = info.progress.getInt(PdfWorkKeys.KEY_TOTAL_ITEMS, total)
                        _uiState.update { it.copy(processing = ProcessingState.Running(p.coerceIn(0f, 1f), curr, t)) }
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        activeWorkId = null
                        observerJob = null
                        val resultFile = info.outputData.getString(PdfWorkKeys.KEY_RESULT_FILE)
                        val items = withContext(Dispatchers.IO) {
                            if (resultFile != null) PdfToImagesWorker.readResults(resultFile) else emptyList()
                        }
                        if (items.isNotEmpty()) {
                            _uiState.update {
                                it.copy(
                                    processing = ProcessingState.Idle,
                                    exportedImages = items,
                                    selectedResultIndex = 0,
                                )
                            }
                            _events.send(
                                UiEvent.ShowSnackbar(
                                    "Extracted ${items.size} page(s). Review and choose whether to save to ${ImageCompressor.galleryDisplayPath()}.",
                                ),
                            )
                        } else {
                            _uiState.update { it.copy(processing = ProcessingState.Idle) }
                            _events.send(UiEvent.ShowSnackbar("No pages were exported"))
                        }
                    }
                    WorkInfo.State.FAILED -> {
                        activeWorkId = null
                        observerJob = null
                        val err = info.outputData.getString(PdfWorkKeys.KEY_ERROR_MESSAGE) ?: "Export failed"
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
        }
    }

    private fun cancelExport() {
        activeWorkId?.let { workManager.cancelWorkById(it) }
            ?: workManager.cancelUniqueWork(PdfWorkKeys.WORK_PDF_TO_IMAGES)
        activeWorkId = null
        observerJob?.cancel()
        observerJob = null
        _uiState.update { it.copy(processing = ProcessingState.Idle) }
        viewModelScope.launch { _events.send(UiEvent.ShowSnackbar("Export canceled")) }
    }

    private fun saveSingle(id: String) {
        val target = _uiState.value.exportedImages.firstOrNull { it.id == id } ?: return
        if (target.isSaved || target.isDiscarded || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val uri = ImageCompressor.saveTempFileToGallery(appContext, target)
                ImageCompressor.deleteTempFile(target.tempFilePath)
                _uiState.update { state ->
                    state.copy(
                        isSaving = false,
                        exportedImages = state.exportedImages.map {
                            if (it.id == id) it.copy(savedUri = uri) else it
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

    private fun saveAll() {
        val unsaved = _uiState.value.activeResults.filterNot { it.isSaved }
        if (unsaved.isEmpty() || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            val savedMap = mutableMapOf<String, Uri>()
            var failed = 0
            for (item in unsaved) {
                try {
                    val uri = ImageCompressor.saveTempFileToGallery(appContext, item)
                    ImageCompressor.deleteTempFile(item.tempFilePath)
                    savedMap[item.id] = uri
                } catch (_: Exception) {
                    failed++
                }
            }
            _uiState.update { state ->
                state.copy(
                    isSaving = false,
                    exportedImages = state.exportedImages.map {
                        val saved = savedMap[it.id]
                        if (saved != null) it.copy(savedUri = saved) else it
                    },
                )
            }
            val msg = when {
                savedMap.isEmpty() -> "Failed to save images"
                failed > 0 -> "Saved ${savedMap.size} image(s) ($failed failed)"
                else -> "Saved ${savedMap.size} image(s) to ${ImageCompressor.galleryDisplayPath()}"
            }
            _events.send(UiEvent.ShowSnackbar(msg))
        }
    }

    private fun discardSingle(id: String) {
        val target = _uiState.value.exportedImages.firstOrNull { it.id == id } ?: return
        if (!target.isSaved) {
            ImageCompressor.deleteTempFile(target.tempFilePath)
        }
        _uiState.update { state ->
            val updated = state.exportedImages.map { if (it.id == id) it.copy(isDiscarded = true) else it }
            val active = updated.filterNot { it.isDiscarded }
            state.copy(
                exportedImages = updated,
                selectedResultIndex = if (active.isEmpty()) 0 else state.selectedResultIndex.coerceIn(0, active.lastIndex),
            )
        }
    }

    private fun cleanupExportedAndReturn() {
        cleanupUnsavedExports()
        _uiState.update { it.copy(exportedImages = emptyList(), selectedResultIndex = 0) }
    }

    private fun cleanupUnsavedExports() {
        _uiState.value.exportedImages
            .filterNot { it.isSaved }
            .forEach { ImageCompressor.deleteTempFile(it.tempFilePath) }
    }

    override fun onCleared() {
        super.onCleared()
        cleanupUnsavedExports()
        PdfStorageHelper.deleteFileQuietly(_uiState.value.pdf?.stagedPath)
    }
}
