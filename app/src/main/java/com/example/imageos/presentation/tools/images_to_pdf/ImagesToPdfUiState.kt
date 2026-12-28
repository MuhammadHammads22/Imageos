package com.example.imageos.presentation.tools.images_to_pdf

import android.net.Uri
import com.example.imageos.domain.pdf.PdfCreateOptions
import com.example.imageos.domain.pdf.PdfImageFit
import com.example.imageos.domain.pdf.PdfMargin
import com.example.imageos.domain.pdf.PdfOrientation
import com.example.imageos.domain.pdf.PdfPageNumberPosition
import com.example.imageos.domain.pdf.PdfPageNumberStyle
import com.example.imageos.domain.pdf.PdfPageSize
import com.example.imageos.domain.pdf.PdfResultSummary
import com.example.imageos.presentation.common.model.ProcessingState

data class PdfSourceImageItem(
    val id: String,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
)

data class ImagesToPdfUiState(
    val images: List<PdfSourceImageItem> = emptyList(),
    val options: PdfCreateOptions = PdfCreateOptions(
        outputName = "ImageOS_PDF",
    ),
    val showOptionsExpanded: Boolean = true,
    val processing: ProcessingState = ProcessingState.Idle,
    val result: PdfResultSummary? = null,
    val isSaving: Boolean = false,
) {
    val canCreate: Boolean
        get() = images.isNotEmpty() && processing is ProcessingState.Idle && !isSaving
}

sealed interface ImagesToPdfAction {
    data class AddImages(val images: List<PdfSourceImageItem>) : ImagesToPdfAction
    data class RemoveImage(val id: String) : ImagesToPdfAction
    data class RotateImage(val id: String) : ImagesToPdfAction
    data class MoveImageUp(val index: Int) : ImagesToPdfAction
    data class MoveImageDown(val index: Int) : ImagesToPdfAction
    data class UpdateOutputName(val name: String) : ImagesToPdfAction
    data class UpdatePageSize(val pageSize: PdfPageSize) : ImagesToPdfAction
    data class UpdateOrientation(val orientation: PdfOrientation) : ImagesToPdfAction
    data class UpdateMargin(val margin: PdfMargin) : ImagesToPdfAction
    data class UpdateFitMode(val fitMode: PdfImageFit) : ImagesToPdfAction
    data class UpdateQuality(val quality: Int) : ImagesToPdfAction
    data class ToggleWatermark(val enabled: Boolean) : ImagesToPdfAction
    data class UpdateWatermarkText(val text: String) : ImagesToPdfAction
    data class UpdatePageNumberPosition(val position: PdfPageNumberPosition) : ImagesToPdfAction
    data class UpdatePageNumberStyle(val style: PdfPageNumberStyle) : ImagesToPdfAction
    data object ToggleOptionsExpanded : ImagesToPdfAction
    data object CreatePdf : ImagesToPdfAction
    data object CancelProcessing : ImagesToPdfAction
    data object SaveToDocuments : ImagesToPdfAction
    data class SaveAs(val destUri: Uri) : ImagesToPdfAction
    data object DiscardResult : ImagesToPdfAction
    data object BackToConfigure : ImagesToPdfAction
}
