package com.example.imageos.domain.compress_image

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.imageos.presentation.common.model.OutputFile
import com.example.imageos.presentation.tools.compress_image.ImageFormat
import com.example.imageos.presentation.tools.compress_image.PickedImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

object ImageCompressor {

    suspend fun compressAndSave(
        context: Context,
        image: PickedImage,
        quality: Int,
        format: ImageFormat,
    ): OutputFile = withContext(Dispatchers.IO) {
        val originalBitmap = decodeBitmapFromUri(context, image.uri)
            ?: throw IllegalStateException("Could not decode image from URI: ${image.uri}")

        val compressFormat = when (format) {
            ImageFormat.JPG -> Bitmap.CompressFormat.JPEG
            ImageFormat.PNG -> Bitmap.CompressFormat.PNG
            ImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
        }

        val outputStream = ByteArrayOutputStream()
        originalBitmap.compress(compressFormat, quality.coerceIn(0, 100), outputStream)
        val compressedBytes = outputStream.toByteArray()
        originalBitmap.recycle()

        val fileExtension = format.name.lowercase()
        val baseName = image.name.substringBeforeLast(".")
        val outputFileName = "compressed_${baseName}_${System.currentTimeMillis()}.$fileExtension"
        val mimeType = "image/$fileExtension"

        val savedUri = saveToPicturesDirectory(
            context = context,
            fileName = outputFileName,
            mimeType = mimeType,
            bytes = compressedBytes,
        )

        OutputFile(
            uri = savedUri,
            name = outputFileName,
            sizeBytes = compressedBytes.size.toLong(),
            mime = mimeType,
        )
    }

    private fun decodeBitmapFromUri(context: Context, uri: Uri): Bitmap? {
        val contentResolver = context.contentResolver

        val inputStream: InputStream = contentResolver.openInputStream(uri) ?: return null
        val bitmap = BitmapFactory.decodeStream(inputStream)
        inputStream.close()
        if (bitmap == null) return null

        val orientationStream = contentResolver.openInputStream(uri)
        val rotationDegrees = orientationStream?.use { stream ->
            try {
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } catch (e: Exception) {
                0
            }
        } ?: 0

        return if (rotationDegrees != 0) {
            val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            val rotatedBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            bitmap.recycle()
            rotatedBitmap
        } else {
            bitmap
        }
    }

    private fun saveToPicturesDirectory(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
    ): Uri {
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ImageOS")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                ?: throw IllegalStateException("Failed to create MediaStore entry")

            resolver.openOutputStream(uri)?.use { os ->
                os.write(bytes)
            }

            contentValues.clear()
            contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, contentValues, null, null)

            return uri
        } else {
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val imageOsDir = File(picturesDir, "ImageOS")
            if (!imageOsDir.exists()) {
                imageOsDir.mkdirs()
            }
            val file = File(imageOsDir, fileName)
            FileOutputStream(file).use { os ->
                os.write(bytes)
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DATA, file.absolutePath)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            }
            return resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: Uri.fromFile(file)
        }
    }
}
