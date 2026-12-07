package com.example.imageos.presentation.image_list

import com.example.imageos.domain.model.ImageItem

data class ImageUiState(
    val isLoading: Boolean = false,
    val images: List<ImageItem> = emptyList(),
    val error: String? = null
)
