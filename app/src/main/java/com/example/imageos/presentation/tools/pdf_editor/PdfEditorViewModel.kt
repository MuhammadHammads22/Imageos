package com.example.imageos.presentation.tools.pdf_editor

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.imageos.core.share.SharedFileHandoff
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.BlankPageStyle
import com.example.imageos.domain.pdf.EditablePdfPage
import com.example.imageos.domain.pdf.PdfEditExportWorker
import com.example.imageos.domain.pdf.PdfPageSize
import com.example.imageos.domain.pdf.PdfPageSource
import com.example.imageos.domain.pdf.PdfResultSummary
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.domain.pdf.PdfWorkKeys
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class PdfEditorViewModel @Inject constructor(
    application: Application,
    sharedFileHandoff: SharedFileHandoff,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val workManager = WorkManager.getInstance(appContext)

    private val _uiState = MutableStateFlow(PdfEditorUiState())
    val uiState: StateFlow<PdfEditorUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val stagedFilesToCleanup = mutableSetOf<String>()
    private var activeWorkId: UUID? = null
    private var observerJob: Job? = null

    init {
        val pendingPdfs = sharedFileHandoff.consumePdfEditorPdfUris()
        val pendingImages = sharedFileHandoff.consumePdfEditorImageUris()
        if (pendingPdfs.isNotEmpty() || pendingImages.isNotEmpty()) {
            viewModelScope.launch {
                pendingPdfs.forEachIndexed { idx, uri ->
                    loadPdfInternal(uri, mergeIntoExisting = idx > 0)
                }
                if (pendingImages.isNotEmpty()) {
                    insertImagesInternal(pendingImages)
                }
            }
        }
    }

    fun onAction(action: PdfEditorAction) {
        when (action) {
            is PdfEditorAction.OpenPdf -> loadPdf(action.uri, mergeIntoExisting = false)
            is PdfEditorAction.MergePdf -> loadPdf(action.uri, mergeIntoExisting = true)
            is PdfEditorAction.InsertImages -> insertImages(action.uris)
            is PdfEditorAction.InsertBlankPage -> insertBlankPage(action.style)
            is PdfEditorAction.Undo -> undoLastChange()
            is PdfEditorAction.MovePage -> movePage(action.fromIndex, action.toIndex)
            is PdfEditorAction.RotatePage -> rotatePage(action.id, action.deltaDegrees)
            is PdfEditorAction.RotateAllPages -> rotateAllPages()
            is PdfEditorAction.DuplicatePage -> duplicatePage(action.id)
            is PdfEditorAction.ToggleDeletePage -> toggleDelete(action.id)
            is PdfEditorAction.ToggleSelectForExtract -> toggleSelect(action.id)
            is PdfEditorAction.ToggleSplitMode -> _uiState.update { it.copy(splitSelectedOnly = action.selectedOnly) }
            is PdfEditorAction.ClearSelection -> {
                _uiState.update { state ->
                    state.copy(
                        splitSelectedOnly = false,
                        pages = state.pages.map { it.copy(isSelectedForExtract = false) },
                    )
                }
            }
            is PdfEditorAction.OpenPageEditor -> _uiState.update { it.copy(editingPageId = action.id) }
            is PdfEditorAction.ClosePageEditor -> _uiState.update { it.copy(editingPageId = null) }
            is PdfEditorAction.ApplyPageEdits -> applyPageEdits(action)
            is PdfEditorAction.UpdateWatermark -> {
                _uiState.update { it.copy(globalWatermark = action.config) }
                sendSnackbar(if (action.config.enabled) "Watermark applied to all pages" else "Watermark turned off")
            }
            is PdfEditorAction.UpdatePageNumbers -> {
                _uiState.update {
                    it.copy(
                        pageNumberPosition = action.position,
                        pageNumberStyle = action.style,
                        pageNumberStart = action.startNumber.coerceAtLeast(1),
                    )
                }
            }
            is PdfEditorAction.UpdateExportSettings -> {
                _uiState.update {
                    it.copy(
                        outputFileName = action.outputFileName,
                        renderDpi = action.dpi,
                        jpegQuality = action.jpegQuality,
                    )
                }
            }
            is PdfEditorAction.ExportPdf -> startExport()
            is PdfEditorAction.CancelProcessing -> cancelProcessing()
            is PdfEditorAction.SaveToDocuments -> saveToDocuments()
            is PdfEditorAction.SaveAs -> saveAs(action.destUri)
            is PdfEditorAction.DiscardResult -> discardResult(showMessage = true)
            is PdfEditorAction.BackToEditor -> discardResult(showMessage = false)
            is PdfEditorAction.ResetDocument -> resetDocument()
        }
    }

    private fun pushUndoSnapshot(state: PdfEditorUiState): List<List<EditablePdfPage>> {
        return (state.undoStack + listOf(state.pages)).takeLast(20)
    }

    private fun loadPdf(uri: Uri, mergeIntoExisting: Boolean) {
        viewModelScope.launch {
            loadPdfInternal(uri, mergeIntoExisting)
        }
    }

    private suspend fun loadPdfInternal(uri: Uri, mergeIntoExisting: Boolean) {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val displayName = PdfStorageHelper.getDisplayNameFromUri(appContext, uri, "document.pdf")
                val staged = PdfStorageHelper.stagePdfToCache(appContext, uri, if (mergeIntoExisting) "merge" else "edit")
                val pageSizes = PdfStorageHelper.readAllPageSizes(staged.absolutePath)
                if (pageSizes.isEmpty()) {
                    staged.delete()
                    throw IllegalStateException("PDF has no readable pages")
                }

                stagedFilesToCleanup.add(staged.absolutePath)

                val newPages = pageSizes.mapIndexed { idx, (w, h) ->
                    EditablePdfPage(
                        id = "pdf_${UUID.randomUUID().toString().take(8)}_$idx",
                        source = PdfPageSource.FromPdf(
                            stagedPdfPath = staged.absolutePath,
                            sourcePageIndex = idx,
                            sourceDisplayName = displayName,
                            baseWidthPt = w,
                            baseHeightPt = h,
                        ),
                    )
                }

                if (mergeIntoExisting) {
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            undoStack = pushUndoSnapshot(state),
                            pages = state.pages + newPages,
                        )
                    }
                    sendSnackbar("Merged ${newPages.size} page(s) from $displayName")
                } else {
                    _uiState.update { state ->
                        PdfStorageHelper.deleteFileQuietly(state.result?.tempFilePath)
                        val baseOutName = "${PdfStorageHelper.sanitizeFileName(displayName, "document")}_edited"
                        state.copy(
                            isLoading = false,
                            sourceFileName = displayName,
                            outputFileName = baseOutName,
                            originalSizeBytes = staged.length(),
                            pages = newPages,
                            undoStack = emptyList(),
                            result = null,
                            splitSelectedOnly = false,
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false) }
                sendSnackbar(e.message ?: "Failed to load PDF")
            }
    }

    private fun insertImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            insertImagesInternal(uris)
        }
    }

    private suspend fun insertImagesInternal(uris: List<Uri>) {
            _uiState.update { it.copy(isLoading = true) }
            val inserted = mutableListOf<EditablePdfPage>()
            for ((idx, uri) in uris.withIndex()) {
                try {
                    val name = PdfStorageHelper.getDisplayNameFromUri(appContext, uri, "image_${idx + 1}.jpg")
                    val staged = ImageCompressor.stageSourceToCache(appContext, uri, "pdf_edit_img_$idx")
                    stagedFilesToCleanup.add(staged.absolutePath)
                    val dims = ImageCompressor.readImageDimensions(appContext, uri)
                    inserted.add(
                        EditablePdfPage(
                            id = "img_${UUID.randomUUID().toString().take(8)}",
                            source = PdfPageSource.FromImage(
                                stagedImagePath = staged.absolutePath,
                                displayName = name,
                                widthPx = dims?.first ?: 1000,
                                heightPx = dims?.second ?: 1000,
                            ),
                        ),
                    )
                } catch (_: Exception) {
                    // skip unreadable image
                }
            }
            if (inserted.isNotEmpty()) {
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        undoStack = pushUndoSnapshot(state),
                        pages = state.pages + inserted,
                    )
                }
                sendSnackbar("Added ${inserted.size} image page(s)")
            } else {
                _uiState.update { it.copy(isLoading = false) }
                sendSnackbar("Could not insert selected images")
            }
    }

    private fun insertBlankPage(style: BlankPageStyle) {
        _uiState.update { state ->
            val blankPage = EditablePdfPage(
                id = "blank_${UUID.randomUUID().toString().take(8)}",
                source = PdfPageSource.Blank(
                    style = style,
                    widthPt = PdfPageSize.A4.widthPt,
                    heightPt = PdfPageSize.A4.heightPt,
                ),
            )
            state.copy(
                undoStack = pushUndoSnapshot(state),
                pages = state.pages + blankPage,
                outputFileName = state.outputFileName.ifBlank { "ImageOS_Document" },
            )
        }
        sendSnackbar("Added ${style.label} page")
    }

    private fun undoLastChange() {
        _uiState.update { state ->
            if (state.undoStack.isEmpty()) return@update state
            val previous = state.undoStack.last()
            state.copy(
                pages = previous,
                undoStack = state.undoStack.dropLast(1),
            )
        }
    }

    private fun movePage(fromIndex: Int, toIndex: Int) {
        _uiState.update { state ->
            if (fromIndex !in state.pages.indices || toIndex !in state.pages.indices || fromIndex == toIndex) {
                return@update state
            }
            val list = state.pages.toMutableList()
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            state.copy(undoStack = pushUndoSnapshot(state), pages = list)
        }
    }

    private fun rotatePage(id: String, deltaDegrees: Int) {
        _uiState.update { state ->
            state.copy(
                undoStack = pushUndoSnapshot(state),
                pages = state.pages.map { page ->
                    if (page.id == id) {
                        val next = (((page.rotationDegrees + deltaDegrees) % 360) + 360) % 360
                        page.copy(rotationDegrees = next)
                    } else {
                        page
                    }
                },
            )
        }
    }

    private fun rotateAllPages() {
        _uiState.update { state ->
            state.copy(
                undoStack = pushUndoSnapshot(state),
                pages = state.pages.map { page ->
                    if (page.isDeleted) page else page.copy(rotationDegrees = (page.rotationDegrees + 90) % 360)
                },
            )
        }
        sendSnackbar("Rotated all pages 90°")
    }

    private fun duplicatePage(id: String) {
        _uiState.update { state ->
            val idx = state.pages.indexOfFirst { it.id == id }
            if (idx == -1) return@update state
            val copy = state.pages[idx].copy(id = "dup_${UUID.randomUUID().toString().take(8)}", isSelectedForExtract = false)
            val list = state.pages.toMutableList()
            list.add(idx + 1, copy)
            state.copy(undoStack = pushUndoSnapshot(state), pages = list)
        }
        sendSnackbar("Page duplicated")
    }

    private fun toggleDelete(id: String) {
        _uiState.update { state ->
            state.copy(
                undoStack = pushUndoSnapshot(state),
                pages = state.pages.map { page ->
                    if (page.id == id) page.copy(isDeleted = !page.isDeleted, isSelectedForExtract = false) else page
                },
            )
        }
    }

    private fun toggleSelect(id: String) {
        _uiState.update { state ->
            state.copy(
                pages = state.pages.map { page ->
                    if (page.id == id && !page.isDeleted) {
                        page.copy(isSelectedForExtract = !page.isSelectedForExtract)
                    } else {
                        page
                    }
                },
            )
        }
    }

    private fun applyPageEdits(action: PdfEditorAction.ApplyPageEdits) {
        _uiState.update { state ->
            state.copy(
                undoStack = pushUndoSnapshot(state),
                editingPageId = null,
                pages = state.pages.map { page ->
                    if (page.id == action.id) {
                        page.copy(
                            rotationDegrees = action.rotationDegrees,
                            cropMarginPercent = action.cropMarginPercent,
                            textOverlays = action.textOverlays,
                            rectOverlays = action.rectOverlays,
                            strokes = action.strokes,
                        )
                    } else {
                        page
                    }
                },
            )
        }
        sendSnackbar("Page edits applied")
    }

    private fun startExport() {
        val state = _uiState.value
        val pagesToExport = if (state.splitSelectedOnly && state.selectedExtractCount > 0) {
            state.activePages.filter { it.isSelectedForExtract }
        } else {
            state.activePages
        }
        if (pagesToExport.isEmpty() || state.processing is ProcessingState.Running) return

        PdfStorageHelper.deleteFileQuietly(state.result?.tempFilePath)
        val total = pagesToExport.size
        _uiState.update {
            it.copy(
                result = null,
                processing = ProcessingState.Running(0f, 1, total),
            )
        }

        val request = PdfEditExportWorker.enqueue(
            context = appContext,
            pages = pagesToExport,
            outputFileName = state.outputFileName.ifBlank { "ImageOS_Edited" },
            originalSizeBytes = state.originalSizeBytes,
            globalWatermark = state.globalWatermark,
            pageNumberPosition = state.pageNumberPosition,
            pageNumberStyle = state.pageNumberStyle,
            pageNumberStart = state.pageNumberStart,
            renderDpi = state.renderDpi.dpi,
            jpegQuality = state.jpegQuality,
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
                        val path = info.outputData.getString(PdfWorkKeys.KEY_OUTPUT_PDF_PATH)
                        val name = info.outputData.getString(PdfWorkKeys.KEY_OUTPUT_PDF_NAME) ?: "ImageOS_Edited.pdf"
                        val count = info.outputData.getInt(PdfWorkKeys.KEY_OUTPUT_PAGE_COUNT, 0)
                        val size = info.outputData.getLong(PdfWorkKeys.KEY_OUTPUT_SIZE_BYTES, 0L)
                        val orig = info.outputData.getLong(PdfWorkKeys.KEY_ORIGINAL_SIZE_BYTES, 0L).takeIf { it > 0L }

                        if (path != null) {
                            _uiState.update {
                                it.copy(
                                    processing = ProcessingState.Idle,
                                    result = PdfResultSummary(
                                        tempFilePath = path,
                                        outputFileName = name,
                                        pageCount = count,
                                        sizeBytes = size,
                                        originalSizeBytes = orig,
                                    ),
                                )
                            }
                            sendSnackbar("PDF ready! Review pages and choose Save or Discard.")
                        } else {
                            _uiState.update { it.copy(processing = ProcessingState.Idle) }
                            sendSnackbar("Export produced no PDF file")
                        }
                    }
                    WorkInfo.State.FAILED -> {
                        activeWorkId = null
                        observerJob = null
                        val err = info.outputData.getString(PdfWorkKeys.KEY_ERROR_MESSAGE) ?: "Export failed"
                        _uiState.update { it.copy(processing = ProcessingState.Idle) }
                        sendSnackbar(err)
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

    private fun cancelProcessing() {
        activeWorkId?.let { workManager.cancelWorkById(it) }
            ?: workManager.cancelUniqueWork(PdfWorkKeys.WORK_PDF_EDIT_EXPORT)
        activeWorkId = null
        observerJob?.cancel()
        observerJob = null
        _uiState.update { it.copy(processing = ProcessingState.Idle) }
        sendSnackbar("Export canceled")
    }

    private fun saveToDocuments() {
        val current = _uiState.value.result ?: return
        if (current.isSaved || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val uri = PdfStorageHelper.savePdfTempToDocuments(appContext, current.tempFilePath, current.outputFileName)
                val location = PdfStorageHelper.documentsDisplayPath()
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        result = current.copy(savedUri = uri, savedDisplayLocation = location),
                    )
                }
                sendSnackbar("Saved to $location")
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false) }
                sendSnackbar(e.message ?: "Failed to save PDF")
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
                sendSnackbar("PDF saved successfully")
            } catch (e: Exception) {
                _uiState.update { it.copy(isSaving = false) }
                sendSnackbar(e.message ?: "Failed to save PDF")
            }
        }
    }

    private fun discardResult(showMessage: Boolean) {
        val current = _uiState.value.result
        PdfStorageHelper.deleteFileQuietly(current?.tempFilePath)
        _uiState.update { it.copy(result = null) }
        if (showMessage && current != null && !current.isSaved) {
            sendSnackbar("Discarded — PDF not saved")
        }
    }

    private fun resetDocument() {
        cleanupAllFiles()
        _uiState.value = PdfEditorUiState()
    }

    private fun sendSnackbar(message: String) {
        viewModelScope.launch { _events.send(UiEvent.ShowSnackbar(message)) }
    }

    private fun cleanupAllFiles() {
        PdfStorageHelper.deleteFileQuietly(_uiState.value.result?.tempFilePath)
        stagedFilesToCleanup.forEach { PdfStorageHelper.deleteFileQuietly(it) }
        stagedFilesToCleanup.clear()
    }

    override fun onCleared() {
        super.onCleared()
        cleanupAllFiles()
    }
}
