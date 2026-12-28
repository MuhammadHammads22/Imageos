package com.example.imageos.presentation.tools.pdf_editor

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.BrandingWatermark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.BlankPageStyle
import com.example.imageos.domain.pdf.EditablePdfPage
import com.example.imageos.domain.pdf.PdfDpiPreset
import com.example.imageos.domain.pdf.PdfPageNumberPosition
import com.example.imageos.domain.pdf.PdfPageNumberStyle
import com.example.imageos.domain.pdf.PdfPageSource
import com.example.imageos.domain.pdf.PdfWatermarkConfig
import com.example.imageos.presentation.common.components.FilePickerCard
import com.example.imageos.presentation.common.components.PdfPageThumbBox
import com.example.imageos.presentation.common.components.PdfResultBottomBar
import com.example.imageos.presentation.common.components.PdfResultPreviewContent
import com.example.imageos.presentation.common.components.ProcessingSheet
import com.example.imageos.presentation.common.components.QualitySlider
import com.example.imageos.presentation.common.model.ProcessingState
import com.example.imageos.presentation.common.model.UiEvent
import com.example.imageos.presentation.tools.images_to_pdf.ScrollableChipRow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfEditorScreen(
    onNavigateBack: () -> Unit,
    viewModel: PdfEditorViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showBlankDialog by remember { mutableStateOf(false) }
    var showWatermarkDialog by remember { mutableStateOf(false) }
    var showPageNumbersDialog by remember { mutableStateOf(false) }
    var showExportSettingsDialog by remember { mutableStateOf(false) }

    val openPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) viewModel.onAction(PdfEditorAction.OpenPdf(uri)) }

    val mergePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) viewModel.onAction(PdfEditorAction.MergePdf(uri)) }

    val insertImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris -> if (uris.isNotEmpty()) viewModel.onAction(PdfEditorAction.InsertImages(uris)) }

    val saveAsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri -> if (uri != null) viewModel.onAction(PdfEditorAction.SaveAs(uri)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) viewModel.onAction(PdfEditorAction.SaveToDocuments)
        else scope.launch { snackbarHostState.showSnackbar("Storage permission required to save PDF.") }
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
                title = {
                    Text(
                        when {
                            result != null -> "Preview & Save PDF"
                            state.pages.isEmpty() -> "Edit PDF"
                            else -> "Edit PDF (${state.activePages.size}p)"
                        },
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (result != null) viewModel.onAction(PdfEditorAction.BackToEditor)
                            else onNavigateBack()
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (result == null && state.pages.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.onAction(PdfEditorAction.Undo) },
                            enabled = state.canUndo,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                        }
                        IconButton(onClick = { showExportSettingsDialog = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "Export settings")
                        }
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
                        if (needsPerm) permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        else viewModel.onAction(PdfEditorAction.SaveToDocuments)
                    },
                    onSaveAs = { saveAsLauncher.launch(result.outputFileName) },
                    onDiscard = { viewModel.onAction(PdfEditorAction.DiscardResult) },
                )
            } else if (state.pages.isNotEmpty()) {
                Surface(shadowElevation = 6.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.selectedExtractCount > 0) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilterChip(
                                    selected = state.splitSelectedOnly,
                                    onClick = { viewModel.onAction(PdfEditorAction.ToggleSplitMode(!state.splitSelectedOnly)) },
                                    label = { Text("Export selected only (${state.selectedExtractCount})") },
                                )
                                TextButton(onClick = { viewModel.onAction(PdfEditorAction.ClearSelection) }) {
                                    Text("Clear")
                                }
                            }
                        }
                        Button(
                            onClick = { viewModel.onAction(PdfEditorAction.ExportPdf) },
                            enabled = state.canExport,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            val label = if (state.splitSelectedOnly && state.selectedExtractCount > 0) {
                                "Extract ${state.selectedExtractCount} Selected Page(s)"
                            } else {
                                "Export PDF (${state.exportPageCount} pages)"
                            }
                            Text(label)
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        if (result != null) {
            PdfResultPreviewContent(
                result = result,
                onContinueEditing = { viewModel.onAction(PdfEditorAction.BackToEditor) },
                modifier = Modifier.padding(innerPadding),
            )
        } else if (state.pages.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator()
                } else {
                    FilePickerCard(
                        title = "Select PDF to Edit",
                        subtitle = "Reorder, rotate, merge, split, annotate, draw, redact, watermark & compress",
                        icon = Icons.Default.PictureAsPdf,
                        onClick = { openPdfLauncher.launch(arrayOf("application/pdf")) },
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    TextButton(onClick = { showBlankDialog = true }) {
                        Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Or start from a Blank Page")
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Quick editing toolbar row
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AssistChip(
                            onClick = { mergePdfLauncher.launch(arrayOf("application/pdf")) },
                            label = { Text("Merge PDF") },
                            leadingIcon = { Icon(Icons.Default.MergeType, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                        AssistChip(
                            onClick = {
                                insertImagesLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            label = { Text("Add Images") },
                            leadingIcon = { Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                        AssistChip(
                            onClick = { showBlankDialog = true },
                            label = { Text("Blank Page") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                        AssistChip(
                            onClick = { showWatermarkDialog = true },
                            label = { Text(if (state.globalWatermark.enabled) "Watermark On" else "Watermark") },
                            leadingIcon = { Icon(Icons.Default.BrandingWatermark, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                        AssistChip(
                            onClick = { showPageNumbersDialog = true },
                            label = { Text(if (state.pageNumberPosition != PdfPageNumberPosition.NONE) "Numbers On" else "Page Numbers") },
                            leadingIcon = { Icon(Icons.Default.FormatListNumbered, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                        AssistChip(
                            onClick = { viewModel.onAction(PdfEditorAction.RotateAllPages) },
                            label = { Text("Rotate All") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                    }
                }

                // Info summary bar
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = buildString {
                            append("Tap any page to annotate/draw/redact/crop")
                            if (state.deletedCount > 0) append(" • ${state.deletedCount} deleted")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                itemsIndexed(state.pages, key = { _, page -> page.id }) { index, page ->
                    EditablePageGridCard(
                        page = page,
                        index = index,
                        total = state.pages.size,
                        onEdit = { viewModel.onAction(PdfEditorAction.OpenPageEditor(page.id)) },
                        onMoveLeft = { viewModel.onAction(PdfEditorAction.MovePage(index, index - 1)) },
                        onMoveRight = { viewModel.onAction(PdfEditorAction.MovePage(index, index + 1)) },
                        onRotate = { viewModel.onAction(PdfEditorAction.RotatePage(page.id, 90)) },
                        onDuplicate = { viewModel.onAction(PdfEditorAction.DuplicatePage(page.id)) },
                        onToggleDelete = { viewModel.onAction(PdfEditorAction.ToggleDeletePage(page.id)) },
                        onToggleSelect = { viewModel.onAction(PdfEditorAction.ToggleSelectForExtract(page.id)) },
                    )
                }
            }
        }

        val processing = state.processing
        if (processing is ProcessingState.Running) {
            ProcessingSheet(
                state = processing,
                onCancel = { viewModel.onAction(PdfEditorAction.CancelProcessing) },
            )
        }
    }

    // Per-page interactive editor modal
    state.editingPage?.let { editing ->
        val idx = state.pages.indexOfFirst { it.id == editing.id }
        PdfPageEditDialog(
            page = editing,
            pageNumberLabel = "Page ${idx + 1}",
            onDismiss = { viewModel.onAction(PdfEditorAction.ClosePageEditor) },
            onApply = { rot, crop, texts, rects, strokes ->
                viewModel.onAction(
                    PdfEditorAction.ApplyPageEdits(
                        id = editing.id,
                        rotationDegrees = rot,
                        cropMarginPercent = crop,
                        textOverlays = texts,
                        rectOverlays = rects,
                        strokes = strokes,
                    ),
                )
            },
        )
    }

    if (showBlankDialog) {
        AlertDialog(
            onDismissRequest = { showBlankDialog = false },
            title = { Text("Insert Blank Page") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BlankPageStyle.entries.forEach { style ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.onAction(PdfEditorAction.InsertBlankPage(style))
                                    showBlankDialog = false
                                },
                        ) {
                            Text(style.label, modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBlankDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showWatermarkDialog) {
        WatermarkDialog(
            initial = state.globalWatermark,
            onDismiss = { showWatermarkDialog = false },
            onApply = {
                viewModel.onAction(PdfEditorAction.UpdateWatermark(it))
                showWatermarkDialog = false
            },
        )
    }

    if (showPageNumbersDialog) {
        PageNumbersDialog(
            initialPos = state.pageNumberPosition,
            initialStyle = state.pageNumberStyle,
            initialStart = state.pageNumberStart,
            onDismiss = { showPageNumbersDialog = false },
            onApply = { pos, style, start ->
                viewModel.onAction(PdfEditorAction.UpdatePageNumbers(pos, style, start))
                showPageNumbersDialog = false
            },
        )
    }

    if (showExportSettingsDialog) {
        ExportSettingsDialog(
            initialName = state.outputFileName,
            initialDpi = state.renderDpi,
            initialQuality = state.jpegQuality,
            onDismiss = { showExportSettingsDialog = false },
            onApply = { name, dpi, quality ->
                viewModel.onAction(PdfEditorAction.UpdateExportSettings(name, dpi, quality))
                showExportSettingsDialog = false
            },
        )
    }
}

@Composable
private fun EditablePageGridCard(
    page: EditablePdfPage,
    index: Int,
    total: Int,
    onEdit: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onRotate: () -> Unit,
    onDuplicate: () -> Unit,
    onToggleDelete: () -> Unit,
    onToggleSelect: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (page.isDeleted) 0.45f else 1f),
        colors = CardDefaults.cardColors(
            containerColor = if (page.isSelectedForExtract) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            },
        ),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.75f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White)
                    .border(
                        width = if (page.isSelectedForExtract) 2.dp else 1.dp,
                        color = if (page.isSelectedForExtract) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .clickable(enabled = !page.isDeleted) { onEdit() },
            ) {
                when (val src = page.source) {
                    is PdfPageSource.FromPdf -> {
                        PdfPageThumbBox(
                            filePath = src.stagedPdfPath,
                            pageIndex = src.sourcePageIndex,
                            maxDimensionPx = 380,
                            modifier = Modifier
                                .fillMaxSize()
                                .rotate(page.rotationDegrees.toFloat()),
                        )
                    }
                    is PdfPageSource.FromImage -> {
                        val bmp by produceState<ImageBitmap?>(initialValue = null, src.stagedImagePath) {
                            value = ImageCompressor.decodePreviewBitmap(src.stagedImagePath, 380)?.asImageBitmap()
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp!!,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .rotate(page.rotationDegrees.toFloat()),
                            )
                        }
                    }
                    is PdfPageSource.Blank -> {
                        BlankPageCanvas(style = src.style, modifier = Modifier.fillMaxSize())
                    }
                }

                // Page number pill
                Surface(
                    color = Color.Black.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = "${index + 1}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }

                // Split/extract selection checkbox
                if (!page.isDeleted) {
                    Icon(
                        imageVector = if (page.isSelectedForExtract) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = "Select page",
                        tint = if (page.isSelectedForExtract) MaterialTheme.colorScheme.primary else Color.Gray,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(22.dp)
                            .background(Color.White.copy(alpha = 0.85f), CircleShape)
                            .clickable { onToggleSelect() },
                    )
                }

                // Status badge for edits / rotation / deleted
                val statusLabel = when {
                    page.isDeleted -> "Deleted"
                    page.overlayCount > 0 -> "${page.overlayCount} edit(s)"
                    page.cropMarginPercent > 0 -> "Crop ${page.cropMarginPercent}%"
                    page.rotationDegrees != 0 -> "${page.rotationDegrees}°"
                    page.source is PdfPageSource.FromImage -> "Image"
                    page.source is PdfPageSource.Blank -> "Blank"
                    else -> null
                }
                if (statusLabel != null) {
                    Surface(
                        color = if (page.isDeleted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    ) {
                        Text(
                            text = statusLabel,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Compact action buttons row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onMoveLeft, enabled = index > 0, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Move earlier", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onRotate, enabled = !page.isDeleted, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Rotate", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onEdit, enabled = !page.isDeleted, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Annotate", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDuplicate, enabled = !page.isDeleted, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onToggleDelete, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = if (page.isDeleted) Icons.Default.Restore else Icons.Default.Delete,
                        contentDescription = if (page.isDeleted) "Restore" else "Delete",
                        tint = if (page.isDeleted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(onClick = onMoveRight, enabled = index < total - 1, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Move later", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun WatermarkDialog(
    initial: PdfWatermarkConfig,
    onDismiss: () -> Unit,
    onApply: (PdfWatermarkConfig) -> Unit,
) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var text by remember { mutableStateOf(initial.text) }
    var opacity by remember { mutableFloatStateOf(initial.opacity) }
    var fontSize by remember { mutableFloatStateOf(initial.fontSizeSp) }
    var angle by remember { mutableFloatStateOf(initial.angleDegrees) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watermark (All Pages)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Enable Watermark")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Watermark text") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Opacity: ${(opacity * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0.08f..0.75f)
                Text("Font Size: ${fontSize.toInt()} sp", style = MaterialTheme.typography.bodySmall)
                Slider(value = fontSize, onValueChange = { fontSize = it }, valueRange = 18f..72f)
                Text("Angle: ${angle.toInt()}°", style = MaterialTheme.typography.bodySmall)
                Slider(value = angle, onValueChange = { angle = it }, valueRange = -60f..60f)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            Button(
                onClick = {
                    onApply(
                        initial.copy(
                            enabled = enabled,
                            text = text.ifBlank { "CONFIDENTIAL" },
                            opacity = opacity,
                            fontSizeSp = fontSize,
                            angleDegrees = angle,
                        ),
                    )
                },
            ) { Text("Apply") }
        },
    )
}

@Composable
private fun PageNumbersDialog(
    initialPos: PdfPageNumberPosition,
    initialStyle: PdfPageNumberStyle,
    initialStart: Int,
    onDismiss: () -> Unit,
    onApply: (PdfPageNumberPosition, PdfPageNumberStyle, Int) -> Unit,
) {
    var pos by remember { mutableStateOf(initialPos) }
    var style by remember { mutableStateOf(initialStyle) }
    var startText by remember { mutableStateOf(initialStart.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Page Numbers") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ScrollableChipRow(
                    title = "Position",
                    options = PdfPageNumberPosition.entries,
                    selected = pos,
                    label = { it.label },
                    onSelect = { pos = it },
                )
                if (pos != PdfPageNumberPosition.NONE) {
                    ScrollableChipRow(
                        title = "Format",
                        options = PdfPageNumberStyle.entries,
                        selected = style,
                        label = { it.label },
                        onSelect = { style = it },
                    )
                    OutlinedTextField(
                        value = startText,
                        onValueChange = { startText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Start numbering at") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            Button(
                onClick = { onApply(pos, style, startText.toIntOrNull()?.coerceAtLeast(1) ?: 1) },
            ) { Text("Apply") }
        },
    )
}

@Composable
private fun ExportSettingsDialog(
    initialName: String,
    initialDpi: PdfDpiPreset,
    initialQuality: Int,
    onDismiss: () -> Unit,
    onApply: (String, PdfDpiPreset, Int) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var dpi by remember { mutableStateOf(initialDpi) }
    var quality by remember { mutableStateOf(initialQuality) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export & Compression Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Output file name") },
                    suffix = { Text(".pdf") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ScrollableChipRow(
                    title = "Render DPI",
                    options = PdfDpiPreset.entries,
                    selected = dpi,
                    label = { it.label },
                    onSelect = { dpi = it },
                )
                QualitySlider(
                    quality = quality,
                    onQualityChange = { quality = it },
                )
                Text(
                    text = "Lower DPI and quality reduce PDF file size.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            Button(onClick = { onApply(name.ifBlank { "ImageOS_Edited" }, dpi, quality) }) {
                Text("Apply")
            }
        },
    )
}
