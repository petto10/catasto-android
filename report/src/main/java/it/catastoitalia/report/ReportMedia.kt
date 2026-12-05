package it.catastoitalia.report

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import it.catastoitalia.cadastre.Coordinate
import java.io.IOException

internal fun decodeImage(image: ReportImage, maxDimension: Int): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        image.open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val dimension = maxOf(bounds.outWidth, bounds.outHeight)
        while (dimension / sample > maxDimension) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val matrix = image.orientation()
        val pixels = image.open().use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        if (matrix.isIdentity) return pixels
        try {
            Bitmap.createBitmap(pixels, 0, 0, pixels.width, pixels.height, matrix, true).also {
                if (it !== pixels) pixels.recycle()
            }
        } catch (_: IllegalArgumentException) {
            pixels
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun ReportImage.orientation(): Matrix {
    val exifOrientation = try {
        open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    return Matrix().apply {
        when (exifOrientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
        }
    }
}

internal fun Canvas.drawFitted(bitmap: Bitmap, bounds: RectF) {
    val ratio = minOf(bounds.width() / bitmap.width, bounds.height() / bitmap.height)
    val xInset = (bounds.width() - ratio * bitmap.width) / 2
    val yInset = (bounds.height() - ratio * bitmap.height) / 2
    val target = RectF(bounds).apply { inset(xInset, yInset) }
    drawBitmap(bitmap, null, target, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
}

internal fun Canvas.drawCoordinateQr(point: Coordinate, x: Float, y: Float, size: Float) {
    val matrix = QRCodeWriter().encode(
        "geo:${point.latitude},${point.longitude}",
        BarcodeFormat.QR_CODE,
        0,
        0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4),
    )
    drawRect(x, y, x + size, y + size, fill(Color.WHITE))
    val paint = Paint().apply { color = Color.BLACK }
    val step = size / matrix.width
    for (row in 0 until matrix.height) {
        for (column in 0 until matrix.width) {
            if (matrix[column, row]) {
                drawRect(x + column * step, y + row * step, x + (column + 1) * step, y + (row + 1) * step, paint)
            }
        }
    }
}
