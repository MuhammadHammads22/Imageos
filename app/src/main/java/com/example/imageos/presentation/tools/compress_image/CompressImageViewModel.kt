package com.example.imageos.presentation.tools.compress_image

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.presentation.common.model.OutputFile
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CompressImageViewModel @Inject constructor(
    application: Application,
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(CompressImageUiState())
    val uiState: StateFlow<CompressImageUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>()
    val events = _events.receiveAsFlow()

    private var processingJob: Job? = null

    fun onAction(action: CompressImageAction) {
        when (action) {
            is CompressImageAction.AddImages -> {
                _uiState.update { currentState ->
                    val updatedImages = currentState.images + action.images
                    val totalSize = updatedImages.sumOf { it.sizeBytes }
                    currentState.copy(
                        images = updatedImages,
                        originalSizeBytes = totalSize,
                        estimatedSizeBytes = (totalSize * (currentState.quality / 100f)).toLong(),
                    )
                }
            }

            is CompressImageAction.RemoveImage -> {
                _uiState.update { currentState ->
                    val updatedImages = currentState.images.filterNot { it.id == action.id }
                    val totalSize = updatedImages.sumOf { it.sizeBytes }
                    currentState.copy(
                        images = updatedImages,
                        originalSizeBytes = totalSize,
                        estimatedSizeBytes = (totalSize * (currentState.quality / 100f)).toLong(),
                    )
                }
            }

            is CompressImageAction.UpdateQuality -> {
                _uiState.update { currentState ->
                    currentState.copy(
                        quality = action.quality,
                        estimatedSizeBytes = (currentState.originalSizeBytes * (action.quality / 100f)).toLong(),
                    )
                }
            }

            is CompressImageAction.UpdateFormat -> {
                _uiState.update { currentState ->
                    currentState.copy(outputFormat = action.format)
                }
            }

            is CompressImageAction.Process -> startCompression()
            is CompressImageAction.CancelProcessing -> cancelCompression()
        }
    }

    private fun startCompression() {
        val imagesToCompress = _uiState.value.images
        if (imagesToCompress.isEmpty()) return

        processingJob = viewModelScope.launch {
            val total = imagesToCompress.size
            val outputs = mutableListOf<OutputFile>()
            val context = getApplication<Application>().applicationContext

            for ((index, img) in imagesToCompress.withIndex()) {
                val currentItem = index + 1
                _uiState.update {
                    it.copy(
                        processing = ProcessingState.Running(
                            progress = index.toFloat() / total,
                            currentItem = currentItem,
                            totalItems = total,
                        ),
                    )
                }

                try {
                    val outputFile = ImageCompressor.compressAndSave(
                        context = context,
                        image = img,
                        quality = _uiState.value.quality,
                        format = _uiState.value.outputFormat,
                    )
                    outputs.add(outputFile)
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                _uiState.update {
                    it.copy(
                        processing = ProcessingState.Running(
                            progress = currentItem.toFloat() / total,
                            currentItem = currentItem,
                            totalItems = total,
                        ),
                    )
                }
            }

            if (outputs.isNotEmpty()) {
                _uiState.update {
                    it.copy(processing = ProcessingState.Success(outputs))
                }
                _events.send(UiEvent.NavigateToResult("Compress Image"))
            } else {
                _uiState.update { it.copy(processing = ProcessingState.Idle) }
                _events.send(UiEvent.ShowSnackbar("Failed to compress images"))
            }
        }
    }

    private fun cancelCompression() {
        processingJob?.cancel()
        _uiState.update { it.copy(processing = ProcessingState.Idle) }
        viewModelScope.launch {
            _events.send(UiEvent.ShowSnackbar("Compression canceled"))
        }
    }
}
