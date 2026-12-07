package com.example.imageos.presentation.tools.compress_image
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.imageos.presentation.common.model.OutputFile
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CompressImageViewModel : ViewModel() {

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
        if (_uiState.value.images.isEmpty()) return

        processingJob = viewModelScope.launch {
            val total = _uiState.value.images.size
            for (i in 1..total) {
                _uiState.update {
                    it.copy(
                        processing = ProcessingState.Running(
                            progress = i.toFloat() / total,
                            currentItem = i,
                            totalItems = total,
                        ),
                    )
                }
                delay(800) // Simulated compression work
            }

            val mockOutputs = _uiState.value.images.map { img ->
                OutputFile(
                    uri = img.uri,
                    name = "compressed_${img.name}",
                    sizeBytes = (_uiState.value.estimatedSizeBytes ?: img.sizeBytes),
                    mime = "image/${_uiState.value.outputFormat.name.lowercase()}",
                )
            }

            _uiState.update {
                it.copy(processing = ProcessingState.Success(mockOutputs))
            }
            _events.send(UiEvent.NavigateToResult("Compress Image"))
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
