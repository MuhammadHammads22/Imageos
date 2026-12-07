package com.example.imageos.domain.repository

import com.example.imageos.core.util.Resource
import com.example.imageos.domain.model.ImageItem
import kotlinx.coroutines.flow.Flow

interface ImageRepository {
    fun getImages(): Flow<Resource<List<ImageItem>>>
}
