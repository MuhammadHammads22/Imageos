package com.example.imageos.presentation.incoming

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.example.imageos.core.share.IncomingFileItem
import com.example.imageos.core.share.IncomingFileKind
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.presentation.common.components.FilePickerCard
import com.example.imageos.presentation.common.components.PdfPageThumbBox
import com.example.imageos.presentation.common.model.UiEvent
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IncomingFileScreen(
    onNavigateBack: () -> Unit,
    onOpenCompressImage: () -> Unit,
    onOpenImagesToPdf: () -> Unit,
    onOpenPdfToImages: () -> Unit,
    onOpenPdfEditor: () -> Unit,
    onOpenExtractAudio: () -> Unit = {},
    viewModel: IncomingFileViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    val anyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.pickFiles(uris)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is UiEvent.ShowSnackbar -> snackbarHostState.showSnackbar(event.message)
                is UiEvent.NavigateToResult -> if (event.resultId == "open_pdf_editor") onOpenPdfEditor()
                else -> {}
            }
        }
    }

    val current = state.currentItem

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when {
                            current == null -> "Preview & Edit"
                            state.items.size > 1 -> "${state.items.size} Files"
                            else -> current.kind.label + " Preview"
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { anyFilePicker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Open file")
                    }
                    if (current != null) {
                        IconButton(onClick = { shareItem(context, current) }) {
                            Icon(Icons.Default.Share, contentDescription = "Share")
                        }
                        IconButton(onClick = { openExternally(context, current) }) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open with")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        when {
            state.isIngesting -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Opening file...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            current == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    FilePickerCard(
                        title = "Open Any File",
                        subtitle = "Preview & edit PDFs, images, text, JSON, CSV, video, or audio",
                        icon = Icons.Default.FolderOpen,
                        onClick = { anyFilePicker.launch(arrayOf("*/*")) },
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Multi-file selector strip
                    if (state.items.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(state.items, key = { _, item -> item.id }) { index, item ->
                                FilterChip(
                                    selected = index == state.selectedItemIndex,
                                    onClick = { viewModel.selectItem(index) },
                                    label = {
                                        Text(
                                            text = item.displayName,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.width(110.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }

                    // File info header card
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = when (current.kind) {
                                    IncomingFileKind.PDF -> Icons.Default.PictureAsPdf
                                    IncomingFileKind.IMAGE -> Icons.Default.Image
                                    IncomingFileKind.TEXT -> Icons.Default.Description
                                    IncomingFileKind.VIDEO -> Icons.Default.VideoFile
                                    IncomingFileKind.AUDIO -> Icons.Default.AudioFile
                                    IncomingFileKind.OTHER -> Icons.Default.InsertDriveFile
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = current.displayName,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = buildString {
                                    append(ImageCompressor.formatFileSize(current.sizeBytes))
                                    append(" • ")
                                    append(current.mimeType)
                                    if (current.kind == IncomingFileKind.PDF && current.pageCount > 0) {
                                        append(" • ${current.pageCount} pages")
                                    } else if (current.kind == IncomingFileKind.IMAGE && current.width > 0) {
                                        append(" • ${current.width}×${current.height}")
                                    }
                                }
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Format-specific inline preview
                    when (current.kind) {
                        IncomingFileKind.PDF -> PdfPreviewSection(
                            item = current,
                            pageIndex = state.selectedPdfPageIndex,
                            onSelectPage = viewModel::selectPdfPage,
                        )
                        IncomingFileKind.IMAGE -> ImagePreviewSection(item = current)
                        IncomingFileKind.TEXT -> TextPreviewSection(
                            text = state.textContent,
                            isTruncated = state.textTruncated,
                            isEditing = state.isEditingText,
                            onToggleEdit = viewModel::toggleEditText,
                            onTextChange = viewModel::updateTextContent,
                        )
                        IncomingFileKind.VIDEO,
                        IncomingFileKind.AUDIO,
                        IncomingFileKind.OTHER,
                        -> GenericFilePreviewSection(
                            item = current,
                            onOpenExternal = { openExternally(context, current) },
                        )
                    }

                    // Unified edit / process actions
                    Text(
                        text = "Edit & Process in ImageOS",
                        style = MaterialTheme.typography.titleMedium,
                    )

                    when (current.kind) {
                        IncomingFileKind.PDF -> {
                            Button(
                                onClick = {
                                    viewModel.openCurrentPdfInEditor()
                                    onOpenPdfEditor()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Edit PDF (Annotate, Merge, Split, Redact)")
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.openInPdfToImages()
                                    onOpenPdfToImages()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Extract Pages to Images (JPG / PNG)")
                            }
                            if (state.pdfItems.size > 1) {
                                OutlinedButton(
                                    onClick = {
                                        viewModel.mergeAllPdfsInEditor()
                                        onOpenPdfEditor()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                ) {
                                    Text("Merge All ${state.pdfItems.size} PDFs in Editor")
                                }
                            }
                        }

                        IncomingFileKind.IMAGE -> {
                            val countLabel = if (state.imageItems.size > 1) " (${state.imageItems.size})" else ""
                            Button(
                                onClick = {
                                    viewModel.openInCompressImage()
                                    onOpenCompressImage()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Default.Compress, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Compress Image$countLabel")
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.openInImagesToPdf()
                                    onOpenImagesToPdf()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Convert to PDF$countLabel")
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.insertImagesInPdfEditor()
                                    onOpenPdfEditor()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Open in PDF Editor (Annotate / Draw)")
                            }
                        }

                        IncomingFileKind.TEXT -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = viewModel::toggleEditText,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (state.isEditingText) "Preview" else "Edit Text")
                                }
                                Button(
                                    onClick = viewModel::saveEditedTextCopy,
                                    enabled = !state.isBusy,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                ) {
                                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Save Copy")
                                }
                            }
                            OutlinedButton(
                                onClick = viewModel::convertTextToPdfAndOpenEditor,
                                enabled = !state.isBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Convert to PDF & Edit")
                            }
                        }

                        IncomingFileKind.VIDEO,
                        IncomingFileKind.AUDIO,
                        IncomingFileKind.OTHER,
                        -> {
                            if (current.kind == IncomingFileKind.VIDEO) {
                                Button(
                                    onClick = {
                                        viewModel.openInExtractAudio()
                                        onOpenExtractAudio()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                ) {
                                    Icon(Icons.Default.Audiotrack, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Extract Audio (Media3)")
                                }
                            }
                            OutlinedButton(
                                onClick = { openExternally(context, current) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(
                                    imageVector = if (current.kind == IncomingFileKind.VIDEO || current.kind == IncomingFileKind.AUDIO) {
                                        Icons.Default.PlayArrow
                                    } else {
                                        Icons.AutoMirrored.Filled.OpenInNew
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (current.kind == IncomingFileKind.VIDEO || current.kind == IncomingFileKind.AUDIO) {
                                        "Play / Open with Player"
                                    } else {
                                        "Open with Another App"
                                    },
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun PdfPreviewSection(
    item: IncomingFileItem,
    pageIndex: Int,
    onSelectPage: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val ratio = if (item.width > 0 && item.height > 0) {
            (item.width.toFloat() / item.height.toFloat()).coerceIn(0.65f, 1.5f)
        } else {
            0.75f
        }
        PdfPageThumbBox(
            filePath = item.stagedPath,
            pageIndex = pageIndex,
            maxDimensionPx = 1100,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(ratio),
        )
        if (item.pageCount > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { onSelectPage(pageIndex - 1) },
                    enabled = pageIndex > 0,
                ) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous page")
                }
                Text(
                    text = "Page ${pageIndex + 1} of ${item.pageCount}",
                    style = MaterialTheme.typography.titleSmall,
                )
                IconButton(
                    onClick = { onSelectPage(pageIndex + 1) },
                    enabled = pageIndex < item.pageCount - 1,
                ) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Next page")
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed((0 until item.pageCount).toList()) { _, idx ->
                    val selected = idx == pageIndex
                    PdfPageThumbBox(
                        filePath = item.stagedPath,
                        pageIndex = idx,
                        maxDimensionPx = 220,
                        modifier = Modifier
                            .width(56.dp)
                            .aspectRatio(0.75f)
                            .clip(RoundedCornerShape(6.dp))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(6.dp),
                            )
                            .clickable { onSelectPage(idx) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImagePreviewSection(item: IncomingFileItem) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, item.stagedPath) {
        value = ImageCompressor.decodePreviewBitmap(item.stagedPath, 1280)?.asImageBitmap()
    }
    val ratio = if (item.width > 0 && item.height > 0) {
        (item.width.toFloat() / item.height.toFloat()).coerceIn(0.65f, 1.8f)
    } else {
        4f / 3f
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF1A1A1A)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!,
                contentDescription = item.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            CircularProgressIndicator(color = Color.White)
        }
    }
}

@Composable
private fun TextPreviewSection(
    text: String,
    isTruncated: Boolean,
    isEditing: Boolean,
    onToggleEdit: () -> Unit,
    onTextChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val lineCount = remember(text) { if (text.isEmpty()) 0 else text.lines().size }
        Text(
            text = "$lineCount lines • ${text.length} chars" + if (isTruncated) " (preview truncated at 150 KB)" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isEditing) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 420.dp),
            )
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 400.dp)
                    .clickable { onToggleEdit() },
            ) {
                Text(
                    text = text.ifBlank { "(empty file)" },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun GenericFilePreviewSection(
    item: IncomingFileItem,
    onOpenExternal: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .height(170.dp)
            .clickable { onOpenExternal() },
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = when (item.kind) {
                    IncomingFileKind.VIDEO -> Icons.Default.VideoFile
                    IncomingFileKind.AUDIO -> Icons.Default.AudioFile
                    else -> Icons.Default.InsertDriveFile
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Tap to preview with system app",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun shareItem(context: Context, item: IncomingFileItem) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = item.mimeType
        putExtra(Intent.EXTRA_STREAM, item.contentUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Share ${item.displayName}"))
    }
}

private fun openExternally(context: Context, item: IncomingFileItem) {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(item.contentUri, item.mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Open ${item.displayName}"))
    }
}
