package com.example.imageos.data.repository

import com.example.imageos.core.util.Resource
import com.example.imageos.data.model.ImageDto
import com.example.imageos.data.model.toDomainModel
import com.example.imageos.domain.model.ImageItem
import com.example.imageos.domain.repository.ImageRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class ImageRepositoryImpl : ImageRepository {
    override fun getImages(): Flow<Resource<List<ImageItem>>> = flow {
        emit(Resource.Loading())
        try {
            // Simulated delay for network/database operation
            delay(1000)
            val mockDtos = listOf(
                ImageDto(
                    id = "1",
                    title = "Mountain View",
                    description = "A serene view of snow-capped mountains.",
                    imageUrl = "https://example.com/mountain.jpg",
                ),
                ImageDto(
                    id = "2",
                    title = "Ocean Waves",
                    description = "Calm waves washing ashore on a sandy beach.",
                    imageUrl = "https://example.com/ocean.jpg",
                ),
                ImageDto(
                    id = "3",
                    title = "Forest Path",
                    description = "A quiet path winding through lush green trees.",
                    imageUrl = "https://example.com/forest.jpg",
                ),
            )
            val images = mockDtos.map { it.toDomainModel() }
            emit(Resource.Success(images))
        } catch (e: Exception) {
            emit(Resource.Error(e.localizedMessage ?: "An unexpected error occurred"))
        }
    }
}
