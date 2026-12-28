package com.example.imageos.presentation.tools.compress_image

import android.net.Uri
import com.example.imageos.domain.compress_image.model.CompressedImageResult
import com.example.imageos.presentation.common.model.ProcessingState

enum class ImageFormat { JPG, PNG, WEBP }

val RESIZE_PERCENT_OPTIONS = listOf(100, 75, 50, 25)

data class PickedImage(
    val id: String,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val width: Int = 0,
    val height: Int = 0,
)

data class CompressImageUiState(
    val images: List<PickedImage> = emptyList(),
    val quality: Int = 80,
    val outputFormat: ImageFormat = ImageFormat.JPG,
    val resizePercent: Int = 100,
    val originalSizeBytes: Long = 0,
    val estimatedSizeBytes: Long? = null,
    val processing: ProcessingState = ProcessingState.Idle,
    val activeFileName: String? = null,
    val results: List<CompressedImageResult> = emptyList(),
    val selectedResultIndex: Int = 0,
    val isSaving: Boolean = false,
) {
    val activeResults: List<CompressedImageResult>
        get() = results.filterNot { it.isDiscarded }

    val hasResultsToCompare: Boolean
        get() = activeResults.isNotEmpty()

    val currentResult: CompressedImageResult?
        get() {
            val list = activeResults
            if (list.isEmpty()) return null
            return list[selectedResultIndex.coerceIn(0, list.lastIndex)]
        }

    val unsavedCount: Int
        get() = activeResults.count { !it.isSaved }

    val savedCount: Int
        get() = activeResults.count { it.isSaved }

    val canProcess: Boolean
        get() = images.isNotEmpty() && processing is ProcessingState.Idle && !isSaving
}

sealed interface CompressImageAction {
    data class AddImages(val images: List<PickedImage>) : CompressImageAction
    data class RemoveImage(val id: String) : CompressImageAction
    data class UpdateQuality(val quality: Int) : CompressImageAction
    data class UpdateFormat(val format: ImageFormat) : CompressImageAction
    data class UpdateResize(val resizePercent: Int) : CompressImageAction
    data object Process : CompressImageAction
    data object CancelProcessing : CompressImageAction
    data class SelectResult(val index: Int) : CompressImageAction
    data class SaveResult(val id: String) : CompressImageAction
    data object SaveAllUnsaved : CompressImageAction
    data class DiscardResult(val id: String) : CompressImageAction
    data object DiscardAllAndEdit : CompressImageAction
    data object ReturnToConfigure : CompressImageAction
}
