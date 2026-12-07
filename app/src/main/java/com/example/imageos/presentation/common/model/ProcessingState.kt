package com.example.imageos.presentation.common.model

import android.net.Uri

sealed interface ProcessingState {
    data object Idle : ProcessingState
    data class Running(
        val progress: Float? = null, // null = indeterminate
        val currentItem: Int = 1,
        val totalItems: Int = 1,
    ) : ProcessingState

    data class Success(val outputs: List<OutputFile>) : ProcessingState
    data class Failed(val error: UiError) : ProcessingState
}

data class OutputFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val mime: String,
)

sealed interface UiError {
    data object FileUnreadable : UiError
    data object PasswordProtected : UiError
    data object OutOfMemory : UiError
    data object StorageFull : UiError
    data class Unknown(val message: String?) : UiError
}

sealed interface UiEvent {
    data class ShowSnackbar(val message: String) : UiEvent
    data class NavigateToResult(val resultId: String) : UiEvent
    data class Share(val uri: Uri) : UiEvent
    data object RequestNotificationPermission : UiEvent
}
