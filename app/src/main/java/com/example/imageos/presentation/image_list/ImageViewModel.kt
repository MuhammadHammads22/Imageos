package com.example.imageos.presentation.image_list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.imageos.core.util.Resource
import com.example.imageos.domain.usecase.GetImagesUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject

@HiltViewModel
class ImageViewModel @Inject constructor(
    private val getImagesUseCase: GetImagesUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ImageUiState())
    val uiState: StateFlow<ImageUiState> = _uiState.asStateFlow()

    init {
        loadImages()
    }

    fun loadImages() {
        getImagesUseCase().onEach { result ->
            when (result) {
                is Resource.Loading -> {
                    _uiState.value = ImageUiState(isLoading = true)
                }
                is Resource.Success -> {
                    _uiState.value = ImageUiState(
                        isLoading = false,
                        images = result.data ?: emptyList()
                    )
                }
                is Resource.Error -> {
                    _uiState.value = ImageUiState(
                        isLoading = false,
                        error = result.message ?: "An unexpected error occurred"
                    )
                }
            }
        }.launchIn(viewModelScope)
    }
}
