package com.example.imageos.presentation.tools.compress_image

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.imageos.domain.compress_image.ImageCompressor
import com.example.imageos.domain.compress_image.model.CompressedImageResult
import kotlin.math.roundToInt

private enum class CompareMode { SLIDER, SIDE_BY_SIDE }

@Composable
fun ImageCompareView(
    result: CompressedImageResult,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var compareMode by remember { mutableStateOf(CompareMode.SLIDER) }
    var splitFraction by remember(result.id) { mutableFloatStateOf(0.5f) }

    val originalBitmap by produceState<ImageBitmap?>(initialValue = null, result.originalUri) {
        value = ImageCompressor.decodePreviewBitmap(context, result.originalUri, maxDimensionPx = 1280)
            ?.asImageBitmap()
    }

    val compressedBitmap by produceState<ImageBitmap?>(initialValue = null, result.tempFilePath, result.savedUri) {
        val fromTemp = ImageCompressor.decodePreviewBitmap(result.tempFilePath, maxDimensionPx = 1280)
        val bitmap: Bitmap? = fromTemp ?: result.savedUri?.let { uri ->
            ImageCompressor.decodePreviewBitmap(context, uri, maxDimensionPx = 1280)
        }
        value = bitmap?.asImageBitmap()
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = compareMode == CompareMode.SLIDER,
                onClick = { compareMode = CompareMode.SLIDER },
                label = { Text("Before / After") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Compare,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
            FilterChip(
                selected = compareMode == CompareMode.SIDE_BY_SIDE,
                onClick = { compareMode = CompareMode.SIDE_BY_SIDE },
                label = { Text("Side by Side") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.ViewColumn,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        val aspectRatio = remember(result.originalWidth, result.originalHeight) {
            if (result.originalWidth > 0 && result.originalHeight > 0) {
                (result.originalWidth.toFloat() / result.originalHeight.toFloat()).coerceIn(0.6f, 2.0f)
            } else {
                4f / 3f
            }
        }

        when (compareMode) {
            CompareMode.SLIDER -> {
                BeforeAfterSlider(
                    originalBitmap = originalBitmap,
                    compressedBitmap = compressedBitmap,
                    aspectRatio = aspectRatio,
                    splitFraction = splitFraction,
                    onSplitChange = { splitFraction = it.coerceIn(0.03f, 0.97f) },
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Drag the handle to compare Original (left) and Compressed (right)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            CompareMode.SIDE_BY_SIDE -> {
                SideBySideComparison(
                    result = result,
                    originalBitmap = originalBitmap,
                    compressedBitmap = compressedBitmap,
                    aspectRatio = aspectRatio,
                )
            }
        }
    }
}

@Composable
private fun BeforeAfterSlider(
    originalBitmap: ImageBitmap?,
    compressedBitmap: ImageBitmap?,
    aspectRatio: Float,
    splitFraction: Float,
    onSplitChange: (Float) -> Unit,
) {
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1A1A1A))
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) {
                        onSplitChange(offset.x / size.width.toFloat())
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) {
                        onSplitChange(change.position.x / size.width.toFloat())
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (originalBitmap == null || compressedBitmap == null) {
            CircularProgressIndicator(color = Color.White)
        } else {
            // Compressed image occupies the right side (full layer underneath)
            Image(
                bitmap = compressedBitmap,
                contentDescription = "Compressed image",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )

            // Original image is clipped to the left side of splitFraction
            Image(
                bitmap = originalBitmap,
                contentDescription = "Original image",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        clipRect(right = size.width * splitFraction) {
                            this@drawWithContent.drawContent()
                        }
                    },
            )

            // Divider line + drag handle
            val widthPx = with(density) { maxWidth.toPx() }
            val dividerX = (widthPx * splitFraction).roundToInt()

            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset(x = dividerX - 1, y = 0) }
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(Color.White),
            )

            val handleSize = 36.dp
            val handleHalfPx = with(density) { (handleSize / 2).toPx() }.roundToInt()
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset(x = dividerX - handleHalfPx, y = 0) }
                    .size(handleSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                    .border(2.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.UnfoldMore,
                    contentDescription = "Drag to compare",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(90f),
                )
            }

            // Corner labels
            CompareBadge(
                text = "Original",
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            )
            CompareBadge(
                text = "Compressed",
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
            )
        }
    }
}

@Composable
private fun SideBySideComparison(
    result: CompressedImageResult,
    originalBitmap: ImageBitmap?,
    compressedBitmap: ImageBitmap?,
    aspectRatio: Float,
) {
    val cardAspect = aspectRatio.coerceIn(0.75f, 1.5f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CompareImageCard(
            label = "Original",
            subtitle = "${ImageCompressor.formatFileSize(result.originalSizeBytes)} • ${result.originalWidth}×${result.originalHeight}",
            bitmap = originalBitmap,
            aspectRatio = cardAspect,
            modifier = Modifier.weight(1f),
        )
        CompareImageCard(
            label = "Compressed",
            subtitle = "${ImageCompressor.formatFileSize(result.compressedSizeBytes)} • ${result.compressedWidth}×${result.compressedHeight}",
            bitmap = compressedBitmap,
            aspectRatio = cardAspect,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CompareImageCard(
    label: String,
    subtitle: String,
    bitmap: ImageBitmap?,
    aspectRatio: Float,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF1A1A1A)),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap == null) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
            } else {
                Image(
                    bitmap = bitmap,
                    contentDescription = label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            CompareBadge(
                text = label,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CompareBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun ThumbnailImage(
    uri: Uri,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, uri) {
        value = ImageCompressor.decodePreviewBitmap(context, uri, maxDimensionPx = 256)
            ?.asImageBitmap()
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
