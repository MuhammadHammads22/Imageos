package com.example.imageos.data.model

import com.example.imageos.domain.model.ImageItem

data class ImageDto(
    val id: String,
    val title: String,
    val description: String,
    val imageUrl: String,
)

fun ImageDto.toDomainModel(): ImageItem {
    return ImageItem(
        id = id,
        title = title,
        description = description,
        imageUrl = imageUrl
    )
}
