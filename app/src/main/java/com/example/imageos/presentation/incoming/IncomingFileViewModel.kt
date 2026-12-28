package com.example.imageos.presentation.incoming

import android.app.Application
import android.content.ContentValues
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.imageos.core.share.IncomingFileItem
import com.example.imageos.core.share.IncomingFileKind
import com.example.imageos.core.share.SharedFileHandoff
import com.example.imageos.domain.pdf.PdfPageSize
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.presentation.common.model.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject

data class IncomingFileUiState(
    val items: List<IncomingFileItem> = emptyList(),
    val selectedItemIndex: Int = 0,
    val selectedPdfPageIndex: Int = 0,
    val isIngesting: Boolean = false,
    val textContent: String = "",
    val textTruncated: Boolean = false,
    val isEditingText: Boolean = false,
    val isBusy: Boolean = false,
) {
    val currentItem: IncomingFileItem?
        get() = items.getOrNull(selectedItemIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))

    val imageItems: List<IncomingFileItem>
        get() = items.filter { it.kind == IncomingFileKind.IMAGE }

    val pdfItems: List<IncomingFileItem>
        get() = items.filter { it.kind == IncomingFileKind.PDF }
}

@HiltViewModel
class IncomingFileViewModel @Inject constructor(
    application: Application,
    private val sharedFileHandoff: SharedFileHandoff,
) : AndroidViewModel(application) {

    private val appContext = application.applicationContext

    private val _uiState = MutableStateFlow(IncomingFileUiState())
    val uiState: StateFlow<IncomingFileUiState> = _uiState.asStateFlow()

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        viewModelScope.launch {
            sharedFileHandoff.isIngesting.collect { loading ->
                _uiState.update { it.copy(isIngesting = loading) }
            }
        }
        viewModelScope.launch {
            sharedFileHandoff.incomingPayload.collect { payload ->
                if (payload != null && payload.items.isNotEmpty()) {
                    _uiState.update {
                        it.copy(
                            items = payload.items,
                            selectedItemIndex = 0,
                            selectedPdfPageIndex = 0,
                            isEditingText = false,
                            textContent = "",
                            textTruncated = false,
                        )
                    }
                    loadTextIfNeeded(payload.items.first())
                }
            }
        }
    }

    fun pickFiles(uris: List<Uri>) {
        viewModelScope.launch {
            val ok = sharedFileHandoff.ingestUris(appContext, uris, sourceAction = "picker")
            if (!ok) {
                _events.send(UiEvent.ShowSnackbar("Could not read selected file(s)"))
            }
        }
    }

    fun selectItem(index: Int) {
        val list = _uiState.value.items
        if (index !in list.indices) return
        val item = list[index]
        _uiState.update {
            it.copy(
                selectedItemIndex = index,
                selectedPdfPageIndex = 0,
                isEditingText = false,
                textContent = "",
                textTruncated = false,
            )
        }
        loadTextIfNeeded(item)
    }

    fun selectPdfPage(pageIndex: Int) {
        val item = _uiState.value.currentItem ?: return
        if (item.pageCount <= 0) return
        _uiState.update { it.copy(selectedPdfPageIndex = pageIndex.coerceIn(0, item.pageCount - 1)) }
    }

    fun toggleEditText() {
        _uiState.update { it.copy(isEditingText = !it.isEditingText) }
    }

    fun updateTextContent(newText: String) {
        _uiState.update { it.copy(textContent = newText) }
    }

    fun saveEditedTextCopy() {
        val item = _uiState.value.currentItem ?: return
        val text = _uiState.value.textContent
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                val baseName = PdfStorageHelper.sanitizeFileName(item.displayName, "document")
                val ext = item.displayName.substringAfterLast(".", "txt").takeIf { it.length in 1..6 } ?: "txt"
                val fileName = "${baseName}_edited_${System.currentTimeMillis()}.$ext"
                saveTextToDocuments(fileName, text, item.mimeType)
                _uiState.update { it.copy(isBusy = false, isEditingText = false) }
                _events.send(UiEvent.ShowSnackbar("Saved to ${PdfStorageHelper.documentsDisplayPath()}/$fileName"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Failed to save text copy"))
            }
        }
    }

    fun convertTextToPdfAndOpenEditor() {
        val item = _uiState.value.currentItem ?: return
        val text = _uiState.value.textContent
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            try {
                val tempPdfFile = withContext(Dispatchers.IO) {
                    renderTextToPdf(item.displayName, text)
                }
                sharedFileHandoff.queueForPdfEditorPdfs(listOf(Uri.fromFile(tempPdfFile)))
                _uiState.update { it.copy(isBusy = false) }
                _events.send(UiEvent.NavigateToResult("open_pdf_editor"))
            } catch (e: Exception) {
                _uiState.update { it.copy(isBusy = false) }
                _events.send(UiEvent.ShowSnackbar(e.message ?: "Failed to convert text to PDF"))
            }
        }
    }

    // --- Handoffs to ImageOS tools ---

    fun openInCompressImage() {
        val images = _uiState.value.imageItems
        if (images.isEmpty()) return
        sharedFileHandoff.queueForCompressImage(images.map { it.fileUri })
    }

    fun openInImagesToPdf() {
        val images = _uiState.value.imageItems
        if (images.isEmpty()) return
        sharedFileHandoff.queueForImagesToPdf(images.map { it.fileUri })
    }

    fun openInPdfToImages() {
        val current = _uiState.value.currentItem?.takeIf { it.kind == IncomingFileKind.PDF }
            ?: _uiState.value.pdfItems.firstOrNull()
            ?: return
        sharedFileHandoff.queueForPdfToImages(current.fileUri)
    }

    fun openCurrentPdfInEditor() {
        val current = _uiState.value.currentItem?.takeIf { it.kind == IncomingFileKind.PDF }
            ?: _uiState.value.pdfItems.firstOrNull()
            ?: return
        sharedFileHandoff.queueForPdfEditorPdfs(listOf(current.fileUri))
    }

    fun mergeAllPdfsInEditor() {
        val pdfs = _uiState.value.pdfItems
        if (pdfs.isEmpty()) return
        sharedFileHandoff.queueForPdfEditorPdfs(pdfs.map { it.fileUri })
    }

    fun insertImagesInPdfEditor() {
        val images = _uiState.value.imageItems
        if (images.isEmpty()) return
        sharedFileHandoff.queueForPdfEditorImages(images.map { it.fileUri })
    }

    fun openInExtractAudio() {
        val current = _uiState.value.currentItem?.takeIf { it.kind == IncomingFileKind.VIDEO }
            ?: _uiState.value.items.firstOrNull { it.kind == IncomingFileKind.VIDEO }
            ?: return
        sharedFileHandoff.queueForExtractAudio(current.fileUri)
    }

    private fun loadTextIfNeeded(item: IncomingFileItem) {
        if (item.kind != IncomingFileKind.TEXT) return
        viewModelScope.launch {
            val (content, truncated) = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(item.stagedPath)
                    val maxBytes = 150 * 1024
                    val totalLen = file.length()
                    val text = if (totalLen > maxBytes) {
                        file.inputStream().use { ins ->
                            val buf = ByteArray(maxBytes)
                            val read = ins.read(buf)
                            String(buf, 0, read.coerceAtLeast(0), Charsets.UTF_8)
                        }
                    } else {
                        file.readText(Charsets.UTF_8)
                    }
                    text to (totalLen > maxBytes)
                }.getOrDefault("" to false)
            }
            _uiState.update { it.copy(textContent = content, textTruncated = truncated) }
        }
    }

    private suspend fun saveTextToDocuments(fileName: String, content: String, mimeType: String) =
        withContext(Dispatchers.IO) {
            val bytes = content.toByteArray(Charsets.UTF_8)
            val safeMime = mimeType.takeIf { it.startsWith("text/") || it == "application/json" || it == "application/xml" }
                ?: "text/plain"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, safeMime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, PdfStorageHelper.documentsDisplayPath())
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = appContext.contentResolver.insert(collection, values)
                    ?: throw IllegalStateException("Failed to create file in Documents")
                appContext.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                appContext.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null,
                )
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), PdfStorageHelper.PDF_FOLDER_NAME)
                dir.mkdirs()
                File(dir, fileName).writeBytes(bytes)
            }
        }

    private fun renderTextToPdf(title: String, text: String): File {
        val pageW = PdfPageSize.A4.widthPt
        val pageH = PdfPageSize.A4.heightPt
        val margin = 42f
        val contentWidth = (pageW - margin * 2).toInt()
        val contentHeight = (pageH - margin * 2).toInt()

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
        }
        val body = text.ifBlank { "(empty document)" }
        val layout = StaticLayout.Builder
            .obtain(body, 0, body.length, textPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.15f)
            .build()

        val pdfDocument = PdfDocument()
        var currentLine = 0
        var pageNum = 1
        while (currentLine < layout.lineCount) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)

            val startY = layout.getLineTop(currentLine)
            var endLine = currentLine
            while (endLine < layout.lineCount && (layout.getLineBottom(endLine) - startY) <= contentHeight) {
                endLine++
            }
            if (endLine == currentLine) endLine++

            canvas.save()
            canvas.translate(margin, margin - startY)
            canvas.clipRect(0, startY, contentWidth, layout.getLineBottom(endLine - 1))
            layout.draw(canvas)
            canvas.restore()

            pdfDocument.finishPage(page)
            currentLine = endLine
            pageNum++
        }

        val dir = File(appContext.cacheDir, PdfStorageHelper.PDF_SOURCE_DIR).apply { mkdirs() }
        val base = PdfStorageHelper.sanitizeFileName(title, "text_document")
        val outFile = File(dir, "${base}_${System.currentTimeMillis()}.pdf")
        FileOutputStream(outFile).use { pdfDocument.writeTo(it) }
        pdfDocument.close()
        return outFile
    }
}
