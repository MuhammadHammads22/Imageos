package com.example.imageos.presentation.tools.compress_image

import android.net.Uri
import com.example.imageos.presentation.common.model.ProcessingState

enum class ImageFormat { JPG, PNG, WEBP }

data class PickedImage(
    val id: String,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
)

data class CompressImageUiState(
    val images: List<PickedImage> = emptyList(),
    val quality: Int = 80,
    val outputFormat: ImageFormat = ImageFormat.JPG,
    val originalSizeBytes: Long = 0,
    val estimatedSizeBytes: Long? = null,
    val processing: ProcessingState = ProcessingState.Idle,
) {
    val canProcess get() = images.isNotEmpty() && processing is ProcessingState.Idle
}

sealed interface CompressImageAction {
    data class AddImages(val images: List<PickedImage>) : CompressImageAction
    data class RemoveImage(val id: String) : CompressImageAction
    data class UpdateQuality(val quality: Int) : CompressImageAction
    data class UpdateFormat(val format: ImageFormat) : CompressImageAction
    data object Process : CompressImageAction
    data object CancelProcessing : CompressImageAction
}
