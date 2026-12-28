package com.example.imageos.presentation.tools.pdf_editor

import android.net.Uri
import com.example.imageos.domain.pdf.BlankPageStyle
import com.example.imageos.domain.pdf.EditablePdfPage
import com.example.imageos.domain.pdf.PdfDpiPreset
import com.example.imageos.domain.pdf.PdfPageNumberPosition
import com.example.imageos.domain.pdf.PdfPageNumberStyle
import com.example.imageos.domain.pdf.PdfRectOverlay
import com.example.imageos.domain.pdf.PdfResultSummary
import com.example.imageos.domain.pdf.PdfStroke
import com.example.imageos.domain.pdf.PdfTextOverlay
import com.example.imageos.domain.pdf.PdfWatermarkConfig
import com.example.imageos.presentation.common.model.ProcessingState

data class PdfEditorUiState(
    val sourceFileName: String = "",
    val outputFileName: String = "ImageOS_Edited",
    val originalSizeBytes: Long? = null,
    val pages: List<EditablePdfPage> = emptyList(),
    val undoStack: List<List<EditablePdfPage>> = emptyList(),
    val globalWatermark: PdfWatermarkConfig = PdfWatermarkConfig(),
    val pageNumberPosition: PdfPageNumberPosition = PdfPageNumberPosition.NONE,
    val pageNumberStyle: PdfPageNumberStyle = PdfPageNumberStyle.PAGE_OF_TOTAL,
    val pageNumberStart: Int = 1,
    val renderDpi: PdfDpiPreset = PdfDpiPreset.STANDARD,
    val jpegQuality: Int = 85,
    val splitSelectedOnly: Boolean = false,
    val editingPageId: String? = null,
    val isLoading: Boolean = false,
    val processing: ProcessingState = ProcessingState.Idle,
    val result: PdfResultSummary? = null,
    val isSaving: Boolean = false,
) {
    val activePages: List<EditablePdfPage> get() = pages.filterNot { it.isDeleted }
    val selectedExtractCount: Int get() = activePages.count { it.isSelectedForExtract }
    val deletedCount: Int get() = pages.count { it.isDeleted }
    val editingPage: EditablePdfPage? get() = editingPageId?.let { id -> pages.firstOrNull { it.id == id } }
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val exportPageCount: Int
        get() = if (splitSelectedOnly && selectedExtractCount > 0) selectedExtractCount else activePages.size
    val canExport: Boolean
        get() = exportPageCount > 0 && processing is ProcessingState.Idle && !isLoading && !isSaving
}

sealed interface PdfEditorAction {
    data class OpenPdf(val uri: Uri) : PdfEditorAction
    data class MergePdf(val uri: Uri) : PdfEditorAction
    data class InsertImages(val uris: List<Uri>) : PdfEditorAction
    data class InsertBlankPage(val style: BlankPageStyle) : PdfEditorAction
    data object Undo : PdfEditorAction
    data class MovePage(val fromIndex: Int, val toIndex: Int) : PdfEditorAction
    data class RotatePage(val id: String, val deltaDegrees: Int = 90) : PdfEditorAction
    data object RotateAllPages : PdfEditorAction
    data class DuplicatePage(val id: String) : PdfEditorAction
    data class ToggleDeletePage(val id: String) : PdfEditorAction
    data class ToggleSelectForExtract(val id: String) : PdfEditorAction
    data class ToggleSplitMode(val selectedOnly: Boolean) : PdfEditorAction
    data object ClearSelection : PdfEditorAction
    data class OpenPageEditor(val id: String) : PdfEditorAction
    data object ClosePageEditor : PdfEditorAction
    data class ApplyPageEdits(
        val id: String,
        val rotationDegrees: Int,
        val cropMarginPercent: Int,
        val textOverlays: List<PdfTextOverlay>,
        val rectOverlays: List<PdfRectOverlay>,
        val strokes: List<PdfStroke>,
    ) : PdfEditorAction
    data class UpdateWatermark(val config: PdfWatermarkConfig) : PdfEditorAction
    data class UpdatePageNumbers(
        val position: PdfPageNumberPosition,
        val style: PdfPageNumberStyle,
        val startNumber: Int,
    ) : PdfEditorAction
    data class UpdateExportSettings(
        val outputFileName: String,
        val dpi: PdfDpiPreset,
        val jpegQuality: Int,
    ) : PdfEditorAction
    data object ExportPdf : PdfEditorAction
    data object CancelProcessing : PdfEditorAction
    data object SaveToDocuments : PdfEditorAction
    data class SaveAs(val destUri: Uri) : PdfEditorAction
    data object DiscardResult : PdfEditorAction
    data object BackToEditor : PdfEditorAction
    data object ResetDocument : PdfEditorAction
}
