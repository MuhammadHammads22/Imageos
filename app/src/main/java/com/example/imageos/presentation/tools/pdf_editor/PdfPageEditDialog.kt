package com.example.imageos.presentation.tools.pdf_editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Approval
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.pdf.BlankPageStyle
import com.example.imageos.domain.pdf.EditablePdfPage
import com.example.imageos.domain.pdf.PdfPageSource
import com.example.imageos.domain.pdf.PdfRectOverlay
import com.example.imageos.domain.pdf.PdfStorageHelper
import com.example.imageos.domain.pdf.PdfStroke
import com.example.imageos.domain.pdf.PdfTextOverlay
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

private enum class PageEditTool { TEXT, DRAW, BOX, STAMP, ADJUST }

private val colorPalette = listOf(
    0xFF111111.toInt(),
    0xFFDC2626.toInt(),
    0xFF1D4ED8.toInt(),
    0xFF15803D.toInt(),
    0xFFEA580C.toInt(),
    0xFF7E22CE.toInt(),
)

private val stampOptions = listOf(
    "APPROVED" to 0xFF15803D.toInt(),
    "CONFIDENTIAL" to 0xFFDC2626.toInt(),
    "DRAFT" to 0xFF4B5563.toInt(),
    "PAID" to 0xFF1D4ED8.toInt(),
    "FINAL" to 0xFF7E22CE.toInt(),
    "VOID" to 0xFFB91C1C.toInt(),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfPageEditDialog(
    page: EditablePdfPage,
    pageNumberLabel: String,
    onDismiss: () -> Unit,
    onApply: (
        rotationDegrees: Int,
        cropMarginPercent: Int,
        textOverlays: List<PdfTextOverlay>,
        rectOverlays: List<PdfRectOverlay>,
        strokes: List<PdfStroke>,
    ) -> Unit,
) {
    var activeTool by remember { mutableStateOf(PageEditTool.TEXT) }
    var rotation by remember(page.id) { mutableIntStateOf(page.rotationDegrees) }
    var cropPercent by remember(page.id) { mutableIntStateOf(page.cropMarginPercent) }
    val textOverlays = remember(page.id) { mutableStateListOf<PdfTextOverlay>().apply { addAll(page.textOverlays) } }
    val rectOverlays = remember(page.id) { mutableStateListOf<PdfRectOverlay>().apply { addAll(page.rectOverlays) } }
    val strokes = remember(page.id) { mutableStateListOf<PdfStroke>().apply { addAll(page.strokes) } }

    // Text tool state
    var pendingText by remember { mutableStateOf("") }
    var pendingTextSize by remember { mutableFloatStateOf(18f) }
    var pendingTextColor by remember { mutableIntStateOf(colorPalette.first()) }
    var pendingTextBold by remember { mutableStateOf(false) }
    var pendingTextBg by remember { mutableStateOf(false) }

    // Draw tool state
    var drawColor by remember { mutableIntStateOf(0xFF1D4ED8.toInt()) }
    var drawWidth by remember { mutableFloatStateOf(3f) }
    var activeStrokePoints by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }

    // Box tool state (Highlight / Redact)
    var isHighlightMode by remember { mutableStateOf(true) }
    var dragStart by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var dragCurrent by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    val pageBitmap by produceState<ImageBitmap?>(initialValue = null, page.id, page.source) {
        val bmp: Bitmap? = when (val src = page.source) {
            is PdfPageSource.FromPdf -> PdfStorageHelper.renderPdfPageBitmap(src.stagedPdfPath, src.sourcePageIndex, 960)
            is PdfPageSource.FromImage -> ImageCompressor.decodePreviewBitmap(src.stagedImagePath, 960)
            is PdfPageSource.Blank -> null
        }
        value = bmp?.asImageBitmap()
    }

    val baseAspect = remember(page.source, rotation) {
        val (w, h) = when (val src = page.source) {
            is PdfPageSource.FromPdf -> src.baseWidthPt to src.baseHeightPt
            is PdfPageSource.FromImage -> src.widthPx to src.heightPx
            is PdfPageSource.Blank -> src.widthPt to src.heightPt
        }
        val norm = ((rotation % 360) + 360) % 360
        val effW = if (norm == 90 || norm == 270) h else w
        val effH = if (norm == 90 || norm == 270) w else h
        (effW.toFloat() / effH.coerceAtLeast(1).toFloat()).coerceIn(0.6f, 1.6f)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Edit $pageNumberLabel") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel")
                        }
                    },
                    actions = {
                        Button(
                            onClick = {
                                onApply(
                                    rotation,
                                    cropPercent,
                                    textOverlays.toList(),
                                    rectOverlays.toList(),
                                    strokes.toList(),
                                )
                            },
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text("Apply")
                        }
                    },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                // Tool selector bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = activeTool == PageEditTool.TEXT,
                        onClick = { activeTool = PageEditTool.TEXT },
                        label = { Text("Text") },
                        leadingIcon = { Icon(Icons.Default.TextFields, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                    FilterChip(
                        selected = activeTool == PageEditTool.DRAW,
                        onClick = { activeTool = PageEditTool.DRAW },
                        label = { Text("Draw / Sign") },
                        leadingIcon = { Icon(Icons.Default.Draw, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                    FilterChip(
                        selected = activeTool == PageEditTool.BOX,
                        onClick = { activeTool = PageEditTool.BOX },
                        label = { Text("Highlight / Redact") },
                        leadingIcon = { Icon(Icons.Default.Highlight, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                    FilterChip(
                        selected = activeTool == PageEditTool.STAMP,
                        onClick = { activeTool = PageEditTool.STAMP },
                        label = { Text("Stamp") },
                        leadingIcon = { Icon(Icons.Default.Approval, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                    FilterChip(
                        selected = activeTool == PageEditTool.ADJUST,
                        onClick = { activeTool = PageEditTool.ADJUST },
                        label = { Text("Rotate & Crop") },
                        leadingIcon = { Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Interactive Page Preview Canvas
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(baseAspect)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                        .pointerInput(activeTool, pendingText, pendingTextSize, pendingTextColor, pendingTextBold, pendingTextBg) {
                            if (activeTool == PageEditTool.TEXT) {
                                detectTapGestures { offset ->
                                    if (pendingText.isNotBlank() && size.width > 0 && size.height > 0) {
                                        val nx = (offset.x / size.width.toFloat()).coerceIn(0.08f, 0.92f)
                                        val ny = (offset.y / size.height.toFloat()).coerceIn(0.08f, 0.92f)
                                        textOverlays.add(
                                            PdfTextOverlay(
                                                id = UUID.randomUUID().toString().take(8),
                                                text = pendingText.trim(),
                                                xFraction = nx,
                                                yFraction = ny,
                                                textSizeSp = pendingTextSize,
                                                colorArgb = pendingTextColor,
                                                bold = pendingTextBold,
                                                backgroundColorArgb = if (pendingTextBg) 0xE6FFFFFF.toInt() else null,
                                            ),
                                        )
                                        pendingText = ""
                                    }
                                }
                            }
                        }
                        .pointerInput(activeTool, drawColor, drawWidth, isHighlightMode) {
                            if (activeTool == PageEditTool.DRAW) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        if (size.width > 0 && size.height > 0) {
                                            activeStrokePoints = listOf(
                                                (start.x / size.width.toFloat()).coerceIn(0f, 1f) to
                                                    (start.y / size.height.toFloat()).coerceIn(0f, 1f),
                                            )
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        if (size.width > 0 && size.height > 0) {
                                            activeStrokePoints = activeStrokePoints + (
                                                (change.position.x / size.width.toFloat()).coerceIn(0f, 1f) to
                                                    (change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                                                )
                                        }
                                    },
                                    onDragEnd = {
                                        if (activeStrokePoints.size >= 2) {
                                            strokes.add(
                                                PdfStroke(
                                                    id = UUID.randomUUID().toString().take(8),
                                                    points = activeStrokePoints,
                                                    colorArgb = drawColor,
                                                    widthDp = drawWidth,
                                                ),
                                            )
                                        }
                                        activeStrokePoints = emptyList()
                                    },
                                    onDragCancel = { activeStrokePoints = emptyList() },
                                )
                            } else if (activeTool == PageEditTool.BOX) {
                                detectDragGestures(
                                    onDragStart = { start ->
                                        if (size.width > 0 && size.height > 0) {
                                            val pt = (start.x / size.width.toFloat()).coerceIn(0f, 1f) to
                                                (start.y / size.height.toFloat()).coerceIn(0f, 1f)
                                            dragStart = pt
                                            dragCurrent = pt
                                        }
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        if (size.width > 0 && size.height > 0) {
                                            dragCurrent = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f) to
                                                (change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                                        }
                                    },
                                    onDragEnd = {
                                        val s = dragStart
                                        val e = dragCurrent
                                        if (s != null && e != null) {
                                            val left = min(s.first, e.first)
                                            val right = max(s.first, e.first)
                                            val top = min(s.second, e.second)
                                            val bottom = max(s.second, e.second)
                                            if ((right - left) > 0.02f && (bottom - top) > 0.01f) {
                                                rectOverlays.add(
                                                    PdfRectOverlay(
                                                        id = UUID.randomUUID().toString().take(8),
                                                        left = left,
                                                        top = top,
                                                        right = right,
                                                        bottom = bottom,
                                                        colorArgb = if (isHighlightMode) 0xFFFFEB3B.toInt() else 0xFF000000.toInt(),
                                                        isFilled = true,
                                                        alpha = if (isHighlightMode) 0.42f else 1f,
                                                    ),
                                                )
                                            }
                                        }
                                        dragStart = null
                                        dragCurrent = null
                                    },
                                    onDragCancel = {
                                        dragStart = null
                                        dragCurrent = null
                                    },
                                )
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val padFactor = cropPercent / 100f
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding((padFactor * 48).dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (val src = page.source) {
                            is PdfPageSource.Blank -> {
                                BlankPageCanvas(style = src.style, modifier = Modifier.fillMaxSize())
                            }
                            else -> {
                                if (pageBitmap != null) {
                                    Image(
                                        bitmap = pageBitmap!!,
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .rotate(rotation.toFloat()),
                                    )
                                } else {
                                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                }
                            }
                        }
                    }

                    // Overlay preview: boxes + strokes
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        rectOverlays.forEach { r ->
                            drawRoundRect(
                                color = Color(r.colorArgb).copy(alpha = r.alpha),
                                topLeft = Offset(r.left * size.width, r.top * size.height),
                                size = Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.height),
                                cornerRadius = CornerRadius(4f, 4f),
                            )
                        }

                        val s = dragStart
                        val e = dragCurrent
                        if (s != null && e != null) {
                            val left = min(s.first, e.first)
                            val right = max(s.first, e.first)
                            val top = min(s.second, e.second)
                            val bottom = max(s.second, e.second)
                            drawRect(
                                color = if (isHighlightMode) Color(0x66FFEB3B) else Color.Black.copy(alpha = 0.85f),
                                topLeft = Offset(left * size.width, top * size.height),
                                size = Size((right - left) * size.width, (bottom - top) * size.height),
                            )
                        }

                        fun drawStrokePath(points: List<Pair<Float, Float>>, colorArgb: Int, widthDp: Float) {
                            if (points.size < 2) return
                            val path = Path()
                            points.forEachIndexed { idx, (nx, ny) ->
                                if (idx == 0) path.moveTo(nx * size.width, ny * size.height)
                                else path.lineTo(nx * size.width, ny * size.height)
                            }
                            drawPath(
                                path = path,
                                color = Color(colorArgb),
                                style = Stroke(
                                    width = widthDp * (size.width / 320f).coerceAtLeast(1f),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }

                        strokes.forEach { st -> drawStrokePath(st.points, st.colorArgb, st.widthDp) }
                        if (activeStrokePoints.size >= 2) {
                            drawStrokePath(activeStrokePoints, drawColor, drawWidth)
                        }
                    }

                    // Overlay preview: text labels positioned proportionally
                    val boxW = maxWidth
                    val boxH = maxHeight
                    textOverlays.forEach { t ->
                        Surface(
                            color = t.backgroundColorArgb?.let { Color(it) } ?: Color.Transparent,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(
                                    start = ((boxW * t.xFraction) - 36.dp).coerceAtLeast(4.dp),
                                    top = ((boxH * t.yFraction) - 10.dp).coerceAtLeast(4.dp),
                                ),
                        ) {
                            Text(
                                text = t.text,
                                color = Color(t.colorArgb),
                                fontSize = (t.textSizeSp * 0.7f).coerceIn(9f, 22f).sp,
                                fontWeight = if (t.bold) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Active tool controls
                when (activeTool) {
                    PageEditTool.TEXT -> {
                        OutlinedTextField(
                            value = pendingText,
                            onValueChange = { pendingText = it },
                            label = { Text("Enter text, then tap page to place") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ColorSwatchRow(selectedColor = pendingTextColor, onSelect = { pendingTextColor = it })
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Text size: ${pendingTextSize.toInt()} sp", style = MaterialTheme.typography.bodySmall)
                        Slider(value = pendingTextSize, onValueChange = { pendingTextSize = it }, valueRange = 10f..42f)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(checked = pendingTextBold, onCheckedChange = { pendingTextBold = it })
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Bold", style = MaterialTheme.typography.bodySmall)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(checked = pendingTextBg, onCheckedChange = { pendingTextBg = it })
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("White badge", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (pendingText.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    textOverlays.add(
                                        PdfTextOverlay(
                                            id = UUID.randomUUID().toString().take(8),
                                            text = pendingText.trim(),
                                            xFraction = 0.5f,
                                            yFraction = 0.5f,
                                            textSizeSp = pendingTextSize,
                                            colorArgb = pendingTextColor,
                                            bold = pendingTextBold,
                                            backgroundColorArgb = if (pendingTextBg) 0xE6FFFFFF.toInt() else null,
                                        ),
                                    )
                                    pendingText = ""
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Place at Center")
                            }
                        }
                    }

                    PageEditTool.DRAW -> {
                        Text("Draw or sign directly on the page above", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        ColorSwatchRow(selectedColor = drawColor, onSelect = { drawColor = it })
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Brush width: ${drawWidth.toInt()} px", style = MaterialTheme.typography.bodySmall)
                        Slider(value = drawWidth, onValueChange = { drawWidth = it }, valueRange = 1.5f..10f)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) },
                                enabled = strokes.isNotEmpty(),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Undo Stroke")
                            }
                            TextButton(
                                onClick = { strokes.clear() },
                                enabled = strokes.isNotEmpty(),
                            ) {
                                Text("Clear All")
                            }
                        }
                    }

                    PageEditTool.BOX -> {
                        Text("Drag across the page above to add a Highlight or Redaction box.", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = isHighlightMode,
                                onClick = { isHighlightMode = true },
                                label = { Text("Yellow Highlight") },
                            )
                            FilterChip(
                                selected = !isHighlightMode,
                                onClick = { isHighlightMode = false },
                                label = { Text("Black Redact") },
                            )
                        }
                        if (rectOverlays.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            TextButton(onClick = { rectOverlays.removeAt(rectOverlays.lastIndex) }) {
                                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Undo Last Box (${rectOverlays.size})")
                            }
                        }
                    }

                    PageEditTool.STAMP -> {
                        Text("Tap a stamp to add it to this page", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            stampOptions.forEach { (label, color) ->
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        textOverlays.add(
                                            PdfTextOverlay(
                                                id = UUID.randomUUID().toString().take(8),
                                                text = label,
                                                xFraction = 0.5f,
                                                yFraction = 0.2f + (textOverlays.size % 4) * 0.14f,
                                                textSizeSp = 24f,
                                                colorArgb = color,
                                                bold = true,
                                                backgroundColorArgb = 0xE6FFFFFF.toInt(),
                                            ),
                                        )
                                    },
                                    label = { Text(label, color = Color(color), fontWeight = FontWeight.Bold) },
                                )
                            }
                        }
                    }

                    PageEditTool.ADJUST -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { rotation = (((rotation - 90) % 360) + 360) % 360 },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.RotateLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("-90°")
                            }
                            OutlinedButton(
                                onClick = { rotation = (rotation + 90) % 360 },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("+90°")
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Crop / Trim Margin: $cropPercent%", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = cropPercent.toFloat(),
                            onValueChange = { cropPercent = it.toInt() },
                            valueRange = 0f..25f,
                        )
                    }
                }

                // Existing added items list for quick deletion
                if (textOverlays.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Added Text & Stamps (${textOverlays.size})", style = MaterialTheme.typography.titleSmall)
                    textOverlays.forEach { t ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(t.text, modifier = Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { textOverlays.remove(t) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchRow(
    selectedColor: Int,
    onSelect: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        colorPalette.forEach { argb ->
            val selected = argb == selectedColor
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        width = if (selected) 3.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.LightGray,
                        shape = CircleShape,
                    )
                    .clickable { onSelect(argb) },
            )
        }
    }
}

@Composable
fun BlankPageCanvas(
    style: BlankPageStyle,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.background(Color.White),
    ) {
        if (style == BlankPageStyle.WHITE) return@Canvas
        val step = (size.height / 16f).coerceAtLeast(12f)
        val lineColor = Color(0xFFDCE4F2)
        var y = step
        while (y < size.height - 4f) {
            drawLine(lineColor, Offset(8f, y), Offset(size.width - 8f, y), strokeWidth = 1f)
            y += step
        }
        if (style == BlankPageStyle.GRID) {
            var x = step
            while (x < size.width - 4f) {
                drawLine(lineColor, Offset(x, 8f), Offset(x, size.height - 8f), strokeWidth = 1f)
                x += step
            }
        }
    }
}
