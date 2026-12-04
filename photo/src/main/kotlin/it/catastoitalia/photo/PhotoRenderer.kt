package it.catastoitalia.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StyleSpan
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val STAMPED_MAX_DIMENSION = 2560
private const val MAX_DECODED_PIXELS = 8_000_000L

suspend fun decodePhotoThumbnail(file: File, maxDimension: Int = 420): Bitmap? =
    withContext(Dispatchers.IO) {
        require(maxDimension in 64..1280)
        try {
            val orientation = ExifInterface(file).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            )
            val source = decodeBounded(file, maxDimension)
            try {
                orientedBitmap(source, orientation, maxDimension)
            } finally {
                source.recycle()
            }
        } catch (_: IOException) {
            null
        }
    }

internal fun writeStampedJpeg(
    original: File,
    exif: ExifInterface,
    stamped: File,
    stamp: PhotoStamp,
    capturedAt: Long,
) {
    val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    val source = decodeBounded(original, STAMPED_MAX_DIMENSION)
    val output = try {
        orientedBitmap(source, orientation, STAMPED_MAX_DIMENSION)
    } finally {
        source.recycle()
    }
    try {
        drawStamp(Canvas(output), stampLines(stamp, capturedAt))
        FileOutputStream(stamped).use { stream ->
            if (!output.compress(Bitmap.CompressFormat.JPEG, 92, stream)) {
                throw IOException("Impossibile scrivere il JPEG con stampa catastale.")
            }
            stream.fd.sync()
        }
    } finally {
        output.recycle()
    }
}

private fun decodeBounded(file: File, maxDimension: Int): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0) throw IOException("Immagine della fotocamera illeggibile.")

    var sample = 1
    while (
        width.toLong() / sample * (height / sample) > MAX_DECODED_PIXELS ||
        maxOf(width, height) / sample > maxDimension * 2
    ) {
        sample *= 2
    }
    options.inSampleSize = sample
    options.inPreferredConfig = Bitmap.Config.ARGB_8888
    options.inJustDecodeBounds = false
    return BitmapFactory.decodeFile(file.path, options) ?: throw IOException("Immagine della fotocamera illeggibile.")
}

private fun orientedBitmap(source: Bitmap, orientation: Int, maxDimension: Int): Bitmap {
    val transform = Matrix().apply {
        when (orientation) {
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
    val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
    transform.mapRect(bounds)
    val scale = (maxDimension.toFloat() / maxOf(bounds.width(), bounds.height())).coerceAtMost(1f)
    transform.postTranslate(-bounds.left, -bounds.top)
    transform.postScale(scale, scale)
    return Bitmap.createBitmap(
        (bounds.width() * scale).roundToInt().coerceAtLeast(1),
        (bounds.height() * scale).roundToInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    ).apply {
        Canvas(this).drawBitmap(source, transform, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
}

private fun drawStamp(canvas: Canvas, lines: List<String>) {
    val shortSide = minOf(canvas.width, canvas.height)
    val margin = (shortSide * 0.025f).coerceIn(2f, 48f)
    val body = SpannableString(lines.joinToString("\n")).apply {
        setSpan(StyleSpan(Typeface.BOLD), 0, lines.first().length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = (shortSide * 0.032f).coerceIn(8f, 58f)
        color = Color.WHITE
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    var padding = paint.textSize * 0.75f
    var layout = stampLayout(body, lines, paint, canvas.width - 2 * margin - 2 * padding)
    // Keep every stamp line inside the photo even in a very narrow portrait.
    val maxLayoutHeight = (canvas.height - 2 * margin).coerceAtLeast(1f)
    while (layout.height + 2 * padding > maxLayoutHeight && paint.textSize > 3f) {
        paint.textSize *= 0.87f
        padding = paint.textSize * 0.75f
        layout = stampLayout(body, lines, paint, canvas.width - 2 * margin - 2 * padding)
    }

    val panelBottom = canvas.height - margin
    val panelTop = panelBottom - layout.height - 2 * padding
    val panel = RectF(margin, panelTop, margin + layout.width + 2 * padding, panelBottom)
    val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(187, 16, 29, 29) }
    canvas.drawRoundRect(panel, padding * 0.55f, padding * 0.55f, background)
    canvas.save()
    canvas.translate(panel.left + padding, panel.top + padding)
    layout.draw(canvas)
    canvas.restore()
}

private fun stampLayout(
    text: SpannableString,
    lines: List<String>,
    paint: TextPaint,
    availableWidth: Float,
): StaticLayout {
    val maxLine = lines.maxOf(paint::measureText) * 1.07f
    val width = ceil(minOf(maxLine, availableWidth)).toInt().coerceAtLeast(1)
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setIncludePad(false)
        .setLineSpacing(paint.textSize * 0.17f, 1f)
        .build()
}
