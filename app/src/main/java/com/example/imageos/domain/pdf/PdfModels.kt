package com.example.imageos.domain.pdf

import android.net.Uri

enum class PdfPageSize(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    LETTER("Letter", 612, 792),
    LEGAL("Legal", 612, 1008),
    FIT_IMAGE("Fit Image", 0, 0),
}

enum class PdfOrientation(val label: String) {
    AUTO("Auto"),
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape"),
}

enum class PdfMargin(val label: String, val points: Int) {
    NONE("None", 0),
    SMALL("Small", 20),
    MEDIUM("Medium", 40),
    LARGE("Large", 60),
}

enum class PdfImageFit(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
}

enum class PdfImageExportFormat(val label: String, val extension: String, val mimeType: String) {
    JPG("JPG", "jpg", "image/jpeg"),
    PNG("PNG", "png", "image/png"),
}

enum class PdfDpiPreset(val label: String, val dpi: Int) {
    DRAFT("100 DPI", 100),
    STANDARD("150 DPI", 150),
    HIGH("220 DPI", 220),
    PRINT("300 DPI", 300),
}

enum class PdfPageNumberPosition(val label: String) {
    NONE("Off"),
    BOTTOM_CENTER("Bottom Center"),
    BOTTOM_RIGHT("Bottom Right"),
    BOTTOM_LEFT("Bottom Left"),
    TOP_CENTER("Top Center"),
    TOP_RIGHT("Top Right"),
}

enum class PdfPageNumberStyle(val label: String) {
    NUMBER_ONLY("1"),
    PAGE_OF_TOTAL("1 / N"),
    LABELED("Page 1 of N"),
}

enum class BlankPageStyle(val label: String) {
    WHITE("Blank White"),
    LINED("Lined Paper"),
    GRID("Grid Paper"),
}

data class PdfWatermarkConfig(
    val enabled: Boolean = false,
    val text: String = "CONFIDENTIAL",
    val opacity: Float = 0.2f,
    val fontSizeSp: Float = 42f,
    val angleDegrees: Float = -35f,
    val colorArgb: Int = 0xFF666666.toInt(),
)

data class PdfTextOverlay(
    val id: String,
    val text: String,
    val xFraction: Float = 0.5f,
    val yFraction: Float = 0.5f,
    val textSizeSp: Float = 18f,
    val colorArgb: Int = 0xFF111111.toInt(),
    val bold: Boolean = false,
    val backgroundColorArgb: Int? = null,
)

data class PdfRectOverlay(
    val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val colorArgb: Int,
    val isFilled: Boolean = true,
    val alpha: Float = 1f,
)

data class PdfStroke(
    val id: String,
    val points: List<Pair<Float, Float>>,
    val colorArgb: Int = 0xFF1E40AF.toInt(),
    val widthDp: Float = 3f,
)

data class PdfCreateOptions(
    val outputName: String = "ImageOS_${System.currentTimeMillis()}",
    val pageSize: PdfPageSize = PdfPageSize.A4,
    val orientation: PdfOrientation = PdfOrientation.AUTO,
    val margin: PdfMargin = PdfMargin.SMALL,
    val fitMode: PdfImageFit = PdfImageFit.FIT,
    val imageQuality: Int = 85,
    val watermark: PdfWatermarkConfig = PdfWatermarkConfig(),
    val pageNumberPosition: PdfPageNumberPosition = PdfPageNumberPosition.NONE,
    val pageNumberStyle: PdfPageNumberStyle = PdfPageNumberStyle.PAGE_OF_TOTAL,
)

sealed interface PdfPageSource {
    data class FromPdf(
        val stagedPdfPath: String,
        val sourcePageIndex: Int,
        val sourceDisplayName: String,
        val baseWidthPt: Int,
        val baseHeightPt: Int,
    ) : PdfPageSource

    data class FromImage(
        val stagedImagePath: String,
        val displayName: String,
        val widthPx: Int,
        val heightPx: Int,
    ) : PdfPageSource

    data class Blank(
        val style: BlankPageStyle = BlankPageStyle.WHITE,
        val widthPt: Int = PdfPageSize.A4.widthPt,
        val heightPt: Int = PdfPageSize.A4.heightPt,
    ) : PdfPageSource
}

data class EditablePdfPage(
    val id: String,
    val source: PdfPageSource,
    val rotationDegrees: Int = 0,
    val cropMarginPercent: Int = 0,
    val isDeleted: Boolean = false,
    val isSelectedForExtract: Boolean = false,
    val textOverlays: List<PdfTextOverlay> = emptyList(),
    val rectOverlays: List<PdfRectOverlay> = emptyList(),
    val strokes: List<PdfStroke> = emptyList(),
    val watermarkOverride: PdfWatermarkConfig? = null,
) {
    val overlayCount: Int
        get() = textOverlays.size + rectOverlays.size + strokes.size + (if (watermarkOverride?.enabled == true) 1 else 0)
}

data class PdfMetadata(
    val pageCount: Int,
    val firstPageWidthPt: Int,
    val firstPageHeightPt: Int,
)

data class PdfResultSummary(
    val tempFilePath: String,
    val outputFileName: String,
    val pageCount: Int,
    val sizeBytes: Long,
    val originalSizeBytes: Long? = null,
    val savedUri: Uri? = null,
    val savedDisplayLocation: String? = null,
) {
    val isSaved: Boolean get() = savedUri != null
}
