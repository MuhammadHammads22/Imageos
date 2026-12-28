package com.example.imageos.presentation.tools.pdf_to_images

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Save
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.PdfDpiPreset
import com.example.imageos.domain.pdf.PdfImageExportFormat
import com.example.imageos.presentation.common.components.FilePickerCard
import com.example.imageos.presentation.common.components.PdfPageThumbBox
import com.example.imageos.presentation.common.components.ProcessingSheet
import com.example.imageos.presentation.common.components.QualitySlider
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import com.example.imageos.presentation.tools.images_to_pdf.ScrollableChipRow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfToImagesScreen(
    onNavigateBack: () -> Unit,
    viewModel: PdfToImagesViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingSaveAction by remember { mutableStateOf<PdfToImagesAction?>(null) }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.onAction(PdfToImagesAction.PdfPicked(uri))
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingSaveAction
        pendingSaveAction = null
        if (granted && action != null) {
            viewModel.onAction(action)
        } else if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar("Storage permission is required to save images.")
            }
        }
    }

    val dispatchSave: (PdfToImagesAction) -> Unit = { action ->
        val needsPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPerm) {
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
                else -> {}
            }
        }
    }

    val showingResults = state.hasExportedResults

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (showingResults) "Review & Save Images" else "PDF to Images") },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (showingResults) {
                                viewModel.onAction(PdfToImagesAction.BackToPagePicker)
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
            if (showingResults) {
                val current = state.currentResult
                if (current != null) {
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
                                    onClick = { viewModel.onAction(PdfToImagesAction.DiscardResult(current.id)) },
                                    enabled = !state.isSaving,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (current.isSaved) "Remove" else "Discard")
                                }
                                Button(
                                    onClick = { dispatchSave(PdfToImagesAction.SaveResult(current.id)) },
                                    enabled = !current.isSaved && !state.isSaving,
                                    modifier = Modifier
                                        .weight(1.3f)
                                        .height(48.dp),
                                ) {
                                    Icon(
                                        if (current.isSaved) Icons.Default.CheckCircle else Icons.Default.Save,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (current.isSaved) "Saved" else "Save to Gallery")
                                }
                            }
                            if (state.activeResults.size > 1 && state.unsavedCount >= 1 && (state.unsavedCount > 1 || current.isSaved)) {
                                OutlinedButton(
                                    onClick = { dispatchSave(PdfToImagesAction.SaveAllUnsaved) },
                                    enabled = !state.isSaving,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp),
                                ) {
                                    Text("Save All Unsaved (${state.unsavedCount})")
                                }
                            }
                        }
                    }
                }
            } else {
                Surface(shadowElevation = 4.dp) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Button(
                            onClick = { viewModel.onAction(PdfToImagesAction.ExportPages) },
                            enabled = state.canExport,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (state.selectedPages.isEmpty()) {
                                    "Select Pages to Export"
                                } else {
                                    "Extract ${state.selectedPages.size} Page${if (state.selectedPages.size == 1) "" else "s"}"
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        if (showingResults) {
            PdfToImagesReviewContent(
                state = state,
                onAction = viewModel::onAction,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            val pdf = state.pdf
            if (pdf == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (state.isLoadingPdf) {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        FilePickerCard(
                            title = "Select PDF File",
                            subtitle = "Choose a PDF to preview pages and export as JPG/PNG",
                            icon = Icons.Default.PictureAsPdf,
                            onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pdf.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${pdf.pageCount} pages • ${ImageCompressor.formatFileSize(pdf.sizeBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) }) {
                                    Text("Change")
                                }
                            }
                        }
                    }

                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ScrollableChipRow(
                                    title = "Output Format",
                                    options = PdfImageExportFormat.entries,
                                    selected = state.format,
                                    label = { it.label },
                                    onSelect = { viewModel.onAction(PdfToImagesAction.UpdateFormat(it)) },
                                )
                                ScrollableChipRow(
                                    title = "Resolution (DPI)",
                                    options = PdfDpiPreset.entries,
                                    selected = state.dpiPreset,
                                    label = { it.label },
                                    onSelect = { viewModel.onAction(PdfToImagesAction.UpdateDpi(it)) },
                                )
                                if (state.format == PdfImageExportFormat.JPG) {
                                    QualitySlider(
                                        quality = state.quality,
                                        onQualityChange = { viewModel.onAction(PdfToImagesAction.UpdateQuality(it)) },
                                    )
                                } else {
                                    Text(
                                        text = "PNG exports lossless images. Adjust DPI to control size.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Selected: ${state.selectedPages.size} / ${pdf.pageCount}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Row {
                                TextButton(onClick = { viewModel.onAction(PdfToImagesAction.SelectAllPages) }) {
                                    Text("All")
                                }
                                TextButton(onClick = { viewModel.onAction(PdfToImagesAction.ClearPageSelection) }) {
                                    Text("None")
                                }
                            }
                        }
                    }

                    items((0 until pdf.pageCount).toList(), key = { it }) { pageIndex ->
                        val isSelected = pageIndex in state.selectedPages
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.75f)
                                .clip(RoundedCornerShape(10.dp))
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable { viewModel.onAction(PdfToImagesAction.TogglePage(pageIndex)) },
                        ) {
                            PdfPageThumbBox(
                                filePath = pdf.stagedPath,
                                pageIndex = pageIndex,
                                maxDimensionPx = 380,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Icon(
                                imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (isSelected) MaterialTheme.colorScheme.primary else Color.Gray,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(20.dp)
                                    .background(Color.White.copy(alpha = 0.85f), CircleShape),
                            )
                            Surface(
                                color = Color.Black.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(4.dp),
                            ) {
                                Text(
                                    text = "${pageIndex + 1}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        val processing = state.processing
        if (processing is ProcessingState.Running) {
            ProcessingSheet(
                state = processing,
                onCancel = { viewModel.onAction(PdfToImagesAction.CancelProcessing) },
            )
        }
    }
}

@Composable
private fun PdfToImagesReviewContent(
    state: PdfToImagesUiState,
    onAction: (PdfToImagesAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = state.activeResults
    val current = state.currentResult ?: return
    val context = LocalContext.current

    val previewBitmap by produceState<ImageBitmap?>(initialValue = null, current.tempFilePath, current.savedUri) {
        val fromTemp = ImageCompressor.decodePreviewBitmap(current.tempFilePath, maxDimensionPx = 1280)
        val bmp = fromTemp ?: current.savedUri?.let {
            ImageCompressor.decodePreviewBitmap(context, it, maxDimensionPx = 1280)
        }
        value = bmp?.asImageBitmap()
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Surface(
            color = if (current.isSaved) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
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
                    tint = if (current.isSaved) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (current.isSaved) {
                        "Saved to ${ImageCompressor.galleryDisplayPath()}"
                    } else {
                        "Not saved yet — review extracted image before saving"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (current.isSaved) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }

        if (active.size > 1) {
            Spacer(modifier = Modifier.height(12.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(active, key = { _, item -> item.id }) { idx, item ->
                    val selected = idx == state.selectedResultIndex
                    val thumb by produceState<ImageBitmap?>(initialValue = null, item.tempFilePath, item.savedUri) {
                        val b = ImageCompressor.decodePreviewBitmap(item.tempFilePath, 180)
                            ?: item.savedUri?.let { ImageCompressor.decodePreviewBitmap(context, it, 180) }
                        value = b?.asImageBitmap()
                    }
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(8.dp),
                            )
                            .clickable { onAction(PdfToImagesAction.SelectResult(idx)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (thumb != null) {
                            Image(
                                bitmap = thumb!!,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (item.isSaved) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(2.dp)
                                    .size(16.dp)
                                    .background(Color.White, CircleShape),
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio((current.compressedWidth.toFloat() / current.compressedHeight.coerceAtLeast(1)).coerceIn(0.65f, 1.8f))
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1E1E1E)),
            contentAlignment = Alignment.Center,
        ) {
            if (previewBitmap != null) {
                Image(
                    bitmap = previewBitmap!!,
                    contentDescription = current.originalName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                CircularProgressIndicator(color = Color.White)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(current.originalName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${current.formatName} • ${current.compressedWidth} × ${current.compressedHeight} px • ${ImageCompressor.formatFileSize(current.compressedSizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        TextButton(
            onClick = { onAction(PdfToImagesAction.BackToPagePicker) },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text("Back to Page Selection")
        }
    }
}
