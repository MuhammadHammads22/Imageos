package com.example.imageos.domain.compress_image.model

import android.net.Uri

data class CompressedImageResult(
    val id: String,
    val originalUri: Uri,
    val originalName: String,
    val tempFilePath: String,
    val outputFileName: String,
    val originalSizeBytes: Long,
    val compressedSizeBytes: Long,
    val originalWidth: Int,
    val originalHeight: Int,
    val compressedWidth: Int,
    val compressedHeight: Int,
    val formatName: String,
    val quality: Int,
    val mimeType: String,
    val savedUri: Uri? = null,
    val isDiscarded: Boolean = false,
) {
    val sizeDiffBytes: Long get() = originalSizeBytes - compressedSizeBytes

    val savedBytes: Long get() = sizeDiffBytes.coerceAtLeast(0L)

    val isLargerThanOriginal: Boolean get() = compressedSizeBytes > originalSizeBytes

    val savedPercentage: Int
        get() = if (originalSizeBytes > 0L) {
            ((sizeDiffBytes.toDouble() / originalSizeBytes.toDouble()) * 100.0).toInt()
        } else {
            0
        }

    val isSaved: Boolean get() = savedUri != null
}
