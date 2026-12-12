package it.catastoitalia.report

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.floor

internal const val PAGE_WIDTH = 595
internal const val PAGE_HEIGHT = 842
internal const val MARGIN = 40f
internal const val CONTENT_WIDTH = PAGE_WIDTH - MARGIN * 2
private const val CONTENT_TOP = 116f
private const val CONTENT_BOTTOM = 768f

internal object Ink {
    val text = Color.rgb(26, 42, 38)
    val muted = Color.rgb(65, 87, 80)
    val green = Color.rgb(29, 86, 66)
    val deep = Color.rgb(22, 65, 51)
    val rule = Color.rgb(201, 216, 208)
    val paper = Color.WHITE
    val soft = Color.rgb(238, 245, 240)
    val mapGround = Color.rgb(243, 246, 239)
    val blue = Color.rgb(19, 98, 171)
}

internal fun fill(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

internal fun stroke(color: Int, width: Float): Paint = fill(color).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeJoin = Paint.Join.ROUND
    strokeCap = Paint.Cap.ROUND
}

internal fun textLayout(
    text: String,
    width: Float,
    size: Float,
    color: Int = Ink.text,
    bold: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
): StaticLayout {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, floor(width).toInt().coerceAtLeast(1))
        .setIncludePad(false)
        .setLineSpacing(2f, 1f)
        .setAlignment(alignment)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END.takeIf { maxLines != Int.MAX_VALUE })
        .build()
}

internal fun Canvas.putText(
    text: String,
    x: Float,
    top: Float,
    width: Float,
    size: Float,
    color: Int = Ink.text,
    bold: Boolean = false,
    maxLines: Int = 1,
    right: Boolean = false,
) {
    val alignment = if (right) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
    drawLayout(textLayout(text, width, size, color, bold, maxLines, alignment), x, top)
}

internal fun Canvas.drawLayout(layout: StaticLayout, x: Float, y: Float) {
    val state = save()
    translate(x, y)
    layout.draw(this)
    restoreToCount(state)
}

internal fun Canvas.card(rect: RectF, background: Int = Ink.soft, radius: Float = 8f) {
    drawRoundRect(rect, radius, radius, fill(background))
    drawRoundRect(rect, radius, radius, stroke(Ink.rule, 0.6f))
}

internal class ReportPages {
    class Page(val label: String, val blocks: MutableList<(Canvas) -> Unit> = mutableListOf())

    val pages = mutableListOf<Page>()
    private lateinit var page: Page
    private var cursor = CONTENT_TOP

    fun begin(label: String) {
        page = Page(label)
        pages.add(page)
        cursor = CONTENT_TOP
    }

    fun beginNewPage() {
        if (page.blocks.isNotEmpty()) begin(page.label)
    }

    fun reserveRestOfPage() {
        cursor = CONTENT_BOTTOM
    }

    fun block(height: Float, draw: (Canvas, Float) -> Unit) {
        ensure(height)
        val top = cursor
        page.blocks.add { canvas -> draw(canvas, top) }
        cursor += height
    }

    fun heading(title: String) {
        ensure(44f)
        block(24f) { canvas, top ->
            canvas.putText(title, MARGIN, top + 2, CONTENT_WIDTH, 13f, Ink.deep, bold = true)
        }
    }

    fun text(value: String, size: Float = 10.5f, color: Int = Ink.text) {
        if (value.isBlank()) return
        val layout = textLayout(value, CONTENT_WIDTH, size, color)
        var firstLine = 0
        while (firstLine < layout.lineCount) {
            val base = layout.getLineTop(firstLine)
            ensure((layout.getLineTop(firstLine + 1) - base + 5).toFloat())
            var nextLine = firstLine + 1
            while (nextLine < layout.lineCount && cursor + layout.getLineTop(nextLine + 1) - base + 5 <= CONTENT_BOTTOM) {
                nextLine++
            }
            val height = (layout.getLineTop(nextLine) - base).toFloat()
            block(height + 5) { canvas, top ->
                val save = canvas.save()
                canvas.clipRect(MARGIN, top, PAGE_WIDTH - MARGIN, top + height)
                canvas.drawLayout(layout, MARGIN, top - base)
                canvas.restoreToCount(save)
            }
            firstLine = nextLine
        }
    }

    private fun ensure(height: Float) {
        require(height <= CONTENT_BOTTOM - CONTENT_TOP)
        if (cursor + height > CONTENT_BOTTOM) begin(page.label)
    }
}
