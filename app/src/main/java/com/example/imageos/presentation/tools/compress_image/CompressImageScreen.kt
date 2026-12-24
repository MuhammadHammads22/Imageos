package com.example.imageos.presentation.tools.compress_image

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.imageos.presentation.common.components.FilePickerCard
import com.example.imageos.presentation.common.components.OptionChips
import com.example.imageos.presentation.common.components.ProcessingSheet
import com.example.imageos.presentation.common.components.QualitySlider
import com.example.imageos.presentation.common.components.ToolScaffold
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import kotlinx.coroutines.flow.collectLatest

@Composable
fun CompressImageScreen(
    onNavigateBack: () -> Unit,
    onNavigateToResult: (String) -> Unit,
    viewModel: CompressImageViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            val pickedImages = uris.map { uri -> getPickedImageFromUri(context, uri) }
            viewModel.onAction(CompressImageAction.AddImages(pickedImages))
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is UiEvent.ShowSnackbar -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.NavigateToResult -> onNavigateToResult(event.resultId)
                else -> {}
            }
        }
    }

    CompressImageContent(
        state = state,
        onAction = viewModel::onAction,
        onSelectImagesClick = {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onNavigateBack = onNavigateBack,
        snackbarHostState = snackbarHostState,
    )
}

@Composable
fun CompressImageContent(
    state: CompressImageUiState,
    onAction: (CompressImageAction) -> Unit,
    onSelectImagesClick: () -> Unit,
    onNavigateBack: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    ToolScaffold(
        title = "Compress Image",
        onNavigateBack = onNavigateBack,
        actionButtonText = "Compress Images",
        actionButtonEnabled = state.canProcess,
        onActionButtonClick = { onAction(CompressImageAction.Process) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
        ) {
            SnackbarHost(hostState = snackbarHostState)

            FilePickerCard(
                title = "Select Images",
                subtitle = "Choose one or more images from gallery",
                icon = Icons.Default.Image,
                onClick = onSelectImagesClick,
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (state.images.isNotEmpty()) {
                QualitySlider(
                    quality = state.quality,
                    onQualityChange = { onAction(CompressImageAction.UpdateQuality(it)) },
                )

                Spacer(modifier = Modifier.height(16.dp))

                OptionChips(
                    title = "Output Format",
                    options = ImageFormat.entries,
                    selectedOption = state.outputFormat,
                    onOptionSelected = { onAction(CompressImageAction.UpdateFormat(it)) },
                    optionLabel = { it.name },
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Selected Images (${state.images.size})",
                    style = MaterialTheme.typography.titleMedium,
                )

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.weight(1f)) {
                    items(state.images) { img ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = img.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = "Original: ${(img.sizeBytes / 1024)} KB",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { onAction(CompressImageAction.RemoveImage(img.id)) }) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Remove",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val processingState = state.processing
            if (processingState is ProcessingState.Running) {
                ProcessingSheet(
                    state = processingState,
                    onCancel = { onAction(CompressImageAction.CancelProcessing) },
                )
            }
        }
    }
}

private fun getPickedImageFromUri(context: Context, uri: Uri): PickedImage {
    var name = "image_${System.currentTimeMillis()}.jpg"
    var size = 0L

    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (cursor.moveToFirst()) {
            if (nameIndex != -1) {
                val displayName = cursor.getString(nameIndex)
                if (!displayName.isNullOrEmpty()) {
                    name = displayName
                }
            }
            if (sizeIndex != -1) {
                size = cursor.getLong(sizeIndex)
            }
        }
    }

    if (size == 0L) {
        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                size = stream.available().toLong()
            }
        } catch (_: Exception) {}
    }

    return PickedImage(
        id = uri.toString() + "_" + System.currentTimeMillis(),
        uri = uri,
        name = name,
        sizeBytes = size,
    )
}
