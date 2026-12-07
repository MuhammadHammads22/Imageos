package com.example.imageos.domain.usecase

import com.example.imageos.core.util.Resource
import com.example.imageos.domain.model.ImageItem
import com.example.imageos.domain.repository.ImageRepository
import kotlinx.coroutines.flow.Flow

class GetImagesUseCase(
    private val repository: ImageRepository,
) {
    operator fun invoke(): Flow<Resource<List<ImageItem>>> {
        return repository.getImages()
    }
}
