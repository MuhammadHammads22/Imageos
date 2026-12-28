package com.example.imageos.presentation.tools.compress_image

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.compress_image.model.CompressedImageResult
import com.example.imageos.presentation.common.components.FilePickerCard
import com.example.imageos.presentation.common.components.OptionChips
import com.example.imageos.presentation.common.components.ProcessingSheet
import com.example.imageos.presentation.common.components.QualitySlider
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CompressImageScreen(
    onNavigateBack: () -> Unit,
    onNavigateToResult: (String) -> Unit = {},
    viewModel: CompressImageViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingSaveAction by remember { mutableStateOf<CompressImageAction?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val actionToRun = pendingSaveAction
        pendingSaveAction = null
        if (granted && actionToRun != null) {
            viewModel.onAction(actionToRun)
        } else if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar("Storage permission is required to save to gallery.")
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val pickedImages = withContext(Dispatchers.IO) {
                    uris.map { uri -> getPickedImageFromUri(context, uri) }
                }
                viewModel.onAction(CompressImageAction.AddImages(pickedImages))
            }
        }
    }

    val dispatchWithSavePermissionCheck: (CompressImageAction) -> Unit = { action ->
        val needsPermission = (action is CompressImageAction.SaveResult || action is CompressImageAction.SaveAllUnsaved) &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED

        if (needsPermission) {
            pendingSaveAction = action
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            viewModel.onAction(action)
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
        onAction = dispatchWithSavePermissionCheck,
        onSelectImagesClick = {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onNavigateBack = onNavigateBack,
        snackbarHostState = snackbarHostState,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompressImageContent(
    state: CompressImageUiState,
    onAction: (CompressImageAction) -> Unit,
    onSelectImagesClick: () -> Unit,
    onNavigateBack: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val isComparing = state.hasResultsToCompare

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (isComparing) "Compare & Save" else "Compress Image")
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isComparing) {
                                onAction(CompressImageAction.ReturnToConfigure)
                            } else {
                                onNavigateBack()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    if (isComparing) {
                        TextButton(
                            onClick = { onAction(CompressImageAction.ReturnToConfigure) },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Adjust")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (!isComparing) {
                Surface(shadowElevation = 4.dp) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Button(
                            onClick = { onAction(CompressImageAction.Process) },
                            enabled = state.canProcess,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) {
                            val label = when {
                                state.images.size > 1 -> "Compress ${state.images.size} Images"
                                else -> "Compress Image"
                            }
                            Text(label)
                        }
                    }
                }
            } else {
                val current = state.currentResult
                if (current != null) {
                    CompareBottomBar(
                        current = current,
                        unsavedCount = state.unsavedCount,
                        totalActiveCount = state.activeResults.size,
                        isSaving = state.isSaving,
                        onSaveCurrent = { onAction(CompressImageAction.SaveResult(current.id)) },
                        onDiscardCurrent = { onAction(CompressImageAction.DiscardResult(current.id)) },
                        onSaveAll = { onAction(CompressImageAction.SaveAllUnsaved) },
                    )
                }
            }
        },
    ) { innerPadding ->
        if (isComparing) {
            CompareModeContent(
                state = state,
                onAction = onAction,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            ConfigureModeContent(
                state = state,
                onAction = onAction,
                onSelectImagesClick = onSelectImagesClick,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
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

@Composable
private fun ConfigureModeContent(
    state: CompressImageUiState,
    onAction: (CompressImageAction) -> Unit,
    onSelectImagesClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(16.dp),
    ) {
        FilePickerCard(
            title = if (state.images.isEmpty()) "Select Images" else "Add More Images",
            subtitle = "Compressed in background • Review before saving",
            icon = Icons.Default.Image,
            onClick = onSelectImagesClick,
        )

        Spacer(modifier = Modifier.height(16.dp))

        if (state.images.isNotEmpty()) {
            QualitySlider(
                quality = state.quality,
                onQualityChange = { onAction(CompressImageAction.UpdateQuality(it)) },
            )

            if (state.outputFormat == ImageFormat.PNG) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "PNG is lossless; use Resize or JPG/WEBP to reduce file size.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OptionChips(
                title = "Output Format",
                options = ImageFormat.entries,
                selectedOption = state.outputFormat,
                onOptionSelected = { onAction(CompressImageAction.UpdateFormat(it)) },
                optionLabel = { it.name },
            )

            Spacer(modifier = Modifier.height(12.dp))

            OptionChips(
                title = "Resize Scale",
                options = RESIZE_PERCENT_OPTIONS,
                selectedOption = state.resizePercent,
                onOptionSelected = { onAction(CompressImageAction.UpdateResize(it)) },
                optionLabel = { if (it == 100) "Original" else "$it%" },
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Selected Images (${state.images.size})",
                style = MaterialTheme.typography.titleMedium,
            )

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(state.images, key = { it.id }) { img ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThumbnailImage(
                                uri = img.uri,
                                modifier = Modifier.size(48.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = img.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val dimLabel = if (img.width > 0 && img.height > 0) {
                                    " • ${img.width}×${img.height}"
                                } else {
                                    ""
                                }
                                Text(
                                    text = "${ImageCompressor.formatFileSize(img.sizeBytes)}$dimLabel",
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
    }
}

@Composable
private fun CompareModeContent(
    state: CompressImageUiState,
    onAction: (CompressImageAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeResults = state.activeResults
    val current = state.currentResult ?: return

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        // Explicit consent / saved status banner
        Surface(
            color = if (current.isSaved) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (current.isSaved) Icons.Default.CheckCircle else Icons.Default.Info,
                    contentDescription = null,
                    tint = if (current.isSaved) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (current.isSaved) {
                        "Saved to ${ImageCompressor.galleryDisplayPath()}"
                    } else {
                        "Not saved yet — compare below and choose Save or Discard"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (current.isSaved) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                )
            }
        }

        // Batch thumbnail selector when multiple images were compressed
        if (activeResults.size > 1) {
            Spacer(modifier = Modifier.height(12.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(activeResults, key = { _, item -> item.id }) { index, item ->
                    val selected = index == state.selectedResultIndex
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable { onAction(CompressImageAction.SelectResult(index)) },
                    ) {
                        ThumbnailImage(
                            uri = item.originalUri,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (item.isSaved) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Saved",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(2.dp)
                                    .size(16.dp)
                                    .background(MaterialTheme.colorScheme.surface, CircleShape),
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = current.originalName,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(8.dp))

        ImageCompareView(result = current)

        Spacer(modifier = Modifier.height(16.dp))

        CompressionStatsCard(result = current)

        Spacer(modifier = Modifier.height(12.dp))

        TextButton(
            onClick = { onAction(CompressImageAction.DiscardAllAndEdit) },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text(
                text = if (state.unsavedCount > 0) {
                    "Discard Unsaved & Compress Again"
                } else {
                    "Compress Again"
                },
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun CompressionStatsCard(result: CompressedImageResult) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Compression Result",
                    style = MaterialTheme.typography.titleMedium,
                )
                val badgeColor = if (result.isLargerThanOriginal) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
                val badgeTextColor = if (result.isLargerThanOriginal) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                }
                val badgeText = if (result.isLargerThanOriginal) {
                    "+${kotlin.math.abs(result.savedPercentage)}% larger"
                } else {
                    "-${result.savedPercentage}% smaller"
                }
                Surface(
                    color = badgeColor,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = badgeTextColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                StatColumn(
                    label = "Original",
                    value = ImageCompressor.formatFileSize(result.originalSizeBytes),
                    detail = "${result.originalWidth} × ${result.originalHeight}",
                )
                StatColumn(
                    label = "Compressed (${result.formatName})",
                    value = ImageCompressor.formatFileSize(result.compressedSizeBytes),
                    detail = "${result.compressedWidth} × ${result.compressedHeight}",
                    horizontalAlignment = Alignment.End,
                )
            }

            if (result.isLargerThanOriginal) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Tip: This result is larger than the original. Tap Adjust to lower quality, resize, or switch to JPG/WEBP.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Space saved: ${ImageCompressor.formatFileSize(result.savedBytes)} • Folder: ${ImageCompressor.galleryDisplayPath()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatColumn(
    label: String,
    value: String,
    detail: String,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
) {
    Column(horizontalAlignment = horizontalAlignment) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CompareBottomBar(
    current: CompressedImageResult,
    unsavedCount: Int,
    totalActiveCount: Int,
    isSaving: Boolean,
    onSaveCurrent: () -> Unit,
    onDiscardCurrent: () -> Unit,
    onSaveAll: () -> Unit,
) {
    Surface(shadowElevation = 6.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDiscardCurrent,
                    enabled = !isSaving,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (current.isSaved) "Remove" else "Discard")
                }

                Button(
                    onClick = onSaveCurrent,
                    enabled = !current.isSaved && !isSaving,
                    modifier = Modifier
                        .weight(1.3f)
                        .height(48.dp),
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = if (current.isSaved) Icons.Default.CheckCircle else Icons.Default.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (current.isSaved) "Saved" else "Save to Gallery")
                    }
                }
            }

            if (totalActiveCount > 1 && unsavedCount >= 1 && (unsavedCount > 1 || current.isSaved)) {
                OutlinedButton(
                    onClick = onSaveAll,
                    enabled = !isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                ) {
                    Text("Save All Unsaved ($unsavedCount)")
                }
            }
        }
    }
}

private suspend fun getPickedImageFromUri(context: Context, uri: Uri): PickedImage {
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
            if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) {
                size = cursor.getLong(sizeIndex)
            }
        }
    }

    val resolvedSize = ImageCompressor.resolveOriginalSizeBytes(context, uri, size)
    val dimensions = ImageCompressor.readImageDimensions(context, uri)

    return PickedImage(
        id = "${uri}_${System.nanoTime()}",
        uri = uri,
        name = name,
        sizeBytes = resolvedSize,
        width = dimensions?.first ?: 0,
        height = dimensions?.second ?: 0,
    )
}
