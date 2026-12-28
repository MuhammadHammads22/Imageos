package com.example.imageos.presentation.tools.pdf_to_images

import android.net.Uri
import com.example.imageos.domain.compress_image.model.CompressedImageResult
import com.example.imageos.domain.pdf.PdfDpiPreset
import com.example.imageos.domain.pdf.PdfImageExportFormat
import com.example.imageos.presentation.common.model.ProcessingState

data class PickedPdfDocument(
    val uri: Uri,
    val stagedPath: String,
    val name: String,
    val pageCount: Int,
    val sizeBytes: Long,
)

data class PdfToImagesUiState(
    val pdf: PickedPdfDocument? = null,
    val selectedPages: Set<Int> = emptySet(),
    val format: PdfImageExportFormat = PdfImageExportFormat.JPG,
    val dpiPreset: PdfDpiPreset = PdfDpiPreset.STANDARD,
    val quality: Int = 90,
    val isLoadingPdf: Boolean = false,
    val processing: ProcessingState = ProcessingState.Idle,
    val exportedImages: List<CompressedImageResult> = emptyList(),
    val selectedResultIndex: Int = 0,
    val isSaving: Boolean = false,
) {
    val activeResults: List<CompressedImageResult>
        get() = exportedImages.filterNot { it.isDiscarded }

    val hasExportedResults: Boolean
        get() = activeResults.isNotEmpty()

    val currentResult: CompressedImageResult?
        get() {
            val list = activeResults
            if (list.isEmpty()) return null
            return list[selectedResultIndex.coerceIn(0, list.lastIndex)]
        }

    val unsavedCount: Int get() = activeResults.count { !it.isSaved }

    val canExport: Boolean
        get() = pdf != null && selectedPages.isNotEmpty() && processing is ProcessingState.Idle && !isLoadingPdf && !isSaving
}

sealed interface PdfToImagesAction {
    data class PdfPicked(val uri: Uri) : PdfToImagesAction
    data object ClearPdf : PdfToImagesAction
    data class TogglePage(val pageIndex: Int) : PdfToImagesAction
    data object SelectAllPages : PdfToImagesAction
    data object ClearPageSelection : PdfToImagesAction
    data class UpdateFormat(val format: PdfImageExportFormat) : PdfToImagesAction
    data class UpdateDpi(val preset: PdfDpiPreset) : PdfToImagesAction
    data class UpdateQuality(val quality: Int) : PdfToImagesAction
    data object ExportPages : PdfToImagesAction
    data object CancelProcessing : PdfToImagesAction
    data class SelectResult(val index: Int) : PdfToImagesAction
    data class SaveResult(val id: String) : PdfToImagesAction
    data object SaveAllUnsaved : PdfToImagesAction
    data class DiscardResult(val id: String) : PdfToImagesAction
    data object BackToPagePicker : PdfToImagesAction
}
