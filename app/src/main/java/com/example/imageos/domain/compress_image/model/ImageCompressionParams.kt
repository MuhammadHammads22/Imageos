package com.example.imageos.domain.compress_image.model

enum class ImageCompressFormat {
    JPEG,
    PNG,
    WEBP,
}

sealed interface ResizeMode {
    data object None : ResizeMode
    data class ScalePercent(val percent: Int) : ResizeMode
    data class ExactDimensions(val width: Int, val height: Int, val keepAspectRatio: Boolean = true) : ResizeMode
}

data class ImageCompressionParams(
    val quality: Int = 80,
    val format: ImageCompressFormat = ImageCompressFormat.JPEG,
    val resizeMode: ResizeMode = ResizeMode.None,
    val targetSizeKb: Int? = null,
)
