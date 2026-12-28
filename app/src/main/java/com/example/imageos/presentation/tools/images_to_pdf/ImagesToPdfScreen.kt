package com.example.imageos.presentation.tools.images_to_pdf

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.PdfImageFit
import com.example.imageos.domain.pdf.PdfMargin
import com.example.imageos.domain.pdf.PdfOrientation
import com.example.imageos.domain.pdf.PdfPageNumberPosition
import com.example.imageos.domain.pdf.PdfPageNumberStyle
import com.example.imageos.domain.pdf.PdfPageSize
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.presentation.common.components.FilePickerCard
import com.example.imageos.presentation.common.components.PdfResultBottomBar
import com.example.imageos.presentation.common.components.PdfResultPreviewContent
import com.example.imageos.presentation.common.components.ProcessingSheet
import com.example.imageos.presentation.common.components.QualitySlider
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import com.example.imageos.presentation.tools.compress_image.ThumbnailImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImagesToPdfScreen(
    onNavigateBack: () -> Unit,
    viewModel: ImagesToPdfViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val picked = withContext(Dispatchers.IO) {
                    uris.mapIndexed { idx, uri ->
                        val name = PdfStorageHelper.getDisplayNameFromUri(context, uri, "image_${idx + 1}.jpg")
                        val size = PdfStorageHelper.resolveFileSize(context, uri)
                        val dims = ImageCompressor.readImageDimensions(context, uri)
                        PdfSourceImageItem(
                            id = "${uri}_${System.nanoTime()}",
                            uri = uri,
                            name = name,
                            sizeBytes = size,
                            width = dims?.first ?: 0,
                            height = dims?.second ?: 0,
                        )
                    }
                }
                viewModel.onAction(ImagesToPdfAction.AddImages(picked))
            }
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri != null) {
            viewModel.onAction(ImagesToPdfAction.SaveAs(uri))
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.onAction(ImagesToPdfAction.SaveToDocuments)
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Storage permission required to save PDF.")
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is UiEvent.ShowSnackbar -> snackbarHostState.showSnackbar(event.message)
                else -> {}
            }
        }
    }

    val result = state.result

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (result != null) "Preview & Save PDF" else "Images to PDF") },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (result != null) {
                                viewModel.onAction(ImagesToPdfAction.BackToConfigure)
                            } else {
                                onNavigateBack()
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (result != null) {
                PdfResultBottomBar(
                    result = result,
                    isSaving = state.isSaving,
                    onSaveToDocuments = {
                        val needsPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            ) != PackageManager.PERMISSION_GRANTED
                        if (needsPerm) {
                            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            viewModel.onAction(ImagesToPdfAction.SaveToDocuments)
                        }
                    },
                    onSaveAs = { saveAsLauncher.launch(result.outputFileName) },
                    onDiscard = { viewModel.onAction(ImagesToPdfAction.DiscardResult) },
                )
            } else {
                Surface(shadowElevation = 4.dp) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Button(
                            onClick = { viewModel.onAction(ImagesToPdfAction.CreatePdf) },
                            enabled = state.canCreate,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (state.images.size > 1) "Create PDF (${state.images.size} pages)" else "Create PDF",
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        if (result != null) {
            PdfResultPreviewContent(
                result = result,
                onContinueEditing = { viewModel.onAction(ImagesToPdfAction.BackToConfigure) },
                modifier = Modifier.padding(innerPadding),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    FilePickerCard(
                        title = if (state.images.isEmpty()) "Select Images" else "Add More Images",
                        subtitle = "Choose photos to arrange into a PDF document",
                        icon = Icons.Default.AddPhotoAlternate,
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    )
                }

                if (state.images.isNotEmpty()) {
                    item {
                        PdfOptionsCard(
                            state = state,
                            onAction = viewModel::onAction,
                        )
                    }

                    item {
                        Text(
                            text = "Pages (${state.images.size}) — reorder or rotate",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }

                    itemsIndexed(state.images, key = { _, item -> item.id }) { index, item ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.width(22.dp),
                                )
                                ThumbnailImage(
                                    uri = item.uri,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .rotate(item.rotationDegrees.toFloat()),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val dimLabel = if (item.width > 0 && item.height > 0) " • ${item.width}×${item.height}" else ""
                                    Text(
                                        text = "${ImageCompressor.formatFileSize(item.sizeBytes)}$dimLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Column {
                                    Row {
                                        IconButton(
                                            onClick = { viewModel.onAction(ImagesToPdfAction.MoveImageUp(index)) },
                                            enabled = index > 0,
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(Icons.Default.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(
                                            onClick = { viewModel.onAction(ImagesToPdfAction.MoveImageDown(index)) },
                                            enabled = index < state.images.lastIndex,
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(Icons.Default.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Row {
                                        IconButton(
                                            onClick = { viewModel.onAction(ImagesToPdfAction.RotateImage(item.id)) },
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Rotate", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(
                                            onClick = { viewModel.onAction(ImagesToPdfAction.RemoveImage(item.id)) },
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Remove",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item { Spacer(modifier = Modifier.height(12.dp)) }
                }
            }
        }

        val processing = state.processing
        if (processing is ProcessingState.Running) {
            ProcessingSheet(
                state = processing,
                onCancel = { viewModel.onAction(ImagesToPdfAction.CancelProcessing) },
            )
        }
    }
}

@Composable
private fun PdfOptionsCard(
    state: ImagesToPdfUiState,
    onAction: (ImagesToPdfAction) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAction(ImagesToPdfAction.ToggleOptionsExpanded) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "PDF Settings",
                    style = MaterialTheme.typography.titleMedium,
                )
                Icon(
                    imageVector = if (state.showOptionsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                )
            }

            AnimatedVisibility(visible = state.showOptionsExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = state.options.outputName,
                        onValueChange = { onAction(ImagesToPdfAction.UpdateOutputName(it)) },
                        label = { Text("Output file name") },
                        suffix = { Text(".pdf") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    ScrollableChipRow(
                        title = "Page Size",
                        options = PdfPageSize.entries,
                        selected = state.options.pageSize,
                        label = { it.label },
                        onSelect = { onAction(ImagesToPdfAction.UpdatePageSize(it)) },
                    )

                    if (state.options.pageSize != PdfPageSize.FIT_IMAGE) {
                        ScrollableChipRow(
                            title = "Orientation",
                            options = PdfOrientation.entries,
                            selected = state.options.orientation,
                            label = { it.label },
                            onSelect = { onAction(ImagesToPdfAction.UpdateOrientation(it)) },
                        )
                    }

                    ScrollableChipRow(
                        title = "Margins",
                        options = PdfMargin.entries,
                        selected = state.options.margin,
                        label = { it.label },
                        onSelect = { onAction(ImagesToPdfAction.UpdateMargin(it)) },
                    )

                    ScrollableChipRow(
                        title = "Image Fit",
                        options = PdfImageFit.entries,
                        selected = state.options.fitMode,
                        label = { it.label },
                        onSelect = { onAction(ImagesToPdfAction.UpdateFitMode(it)) },
                    )

                    QualitySlider(
                        quality = state.options.imageQuality,
                        onQualityChange = { onAction(ImagesToPdfAction.UpdateQuality(it)) },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Watermark", style = MaterialTheme.typography.titleSmall)
                        Switch(
                            checked = state.options.watermark.enabled,
                            onCheckedChange = { onAction(ImagesToPdfAction.ToggleWatermark(it)) },
                        )
                    }
                    if (state.options.watermark.enabled) {
                        OutlinedTextField(
                            value = state.options.watermark.text,
                            onValueChange = { onAction(ImagesToPdfAction.UpdateWatermarkText(it)) },
                            label = { Text("Watermark text") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    ScrollableChipRow(
                        title = "Page Numbers",
                        options = PdfPageNumberPosition.entries,
                        selected = state.options.pageNumberPosition,
                        label = { it.label },
                        onSelect = { onAction(ImagesToPdfAction.UpdatePageNumberPosition(it)) },
                    )

                    if (state.options.pageNumberPosition != PdfPageNumberPosition.NONE) {
                        ScrollableChipRow(
                            title = "Number Style",
                            options = PdfPageNumberStyle.entries,
                            selected = state.options.pageNumberStyle,
                            label = { it.label },
                            onSelect = { onAction(ImagesToPdfAction.UpdatePageNumberStyle(it)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun <T> ScrollableChipRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = title, style = MaterialTheme.typography.titleSmall)
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    label = { Text(label(option)) },
                )
            }
        }
    }
}
