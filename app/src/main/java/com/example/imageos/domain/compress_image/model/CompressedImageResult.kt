package com.example.imageos.domain.compress_image.model

import android.net.Uri

data class CompressedImageResult(
    val originalUri: Uri,
    val outputUri: Uri,
    val outputFileName: String,
    val originalSizeBytes: Long,
    val compressedSizeBytes: Long,
    val mimeType: String,
    val durationMs: Long = 0L,
) {
    val savedBytes: Long get() = (originalSizeBytes - compressedSizeBytes).coerceAtLeast(0)
    val savedPercentage: Int
        get() = if (originalSizeBytes > 0) {
            ((savedBytes.toFloat() / originalSizeBytes) * 100).toInt().coerceIn(0, 100)
        } else 0
}
