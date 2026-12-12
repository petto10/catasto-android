package it.catastoitalia.report

import android.graphics.Bitmap
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToLong

private const val WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val PART_REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"
private const val PICTURE_NS = "http://schemas.openxmlformats.org/drawingml/2006/picture"
private const val WORD_DRAWING_NS = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
private const val DOCUMENT_WIDTH = 10_006
private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

internal fun writeDocx(output: OutputStream, produce: DocxPackage.() -> Unit) {
    // ZipOutputStream owns the deflater. The calling export owns the underlying stream.
    val destination = object : FilterOutputStream(output) {
        override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
        override fun close() = out.flush()
    }
    ZipOutputStream(destination).use { zip ->
        val document = DocxPackage(zip)
        document.produce()
        document.complete()
    }
}

/** Writes media directly into the ZIP and only retains the editable text and relationship XML. */
internal class DocxPackage(private val zip: ZipOutputStream) {
    private val body = StringBuilder()
    private val images = mutableListOf<String>()
    private var nextParagraphStartsPage = false

    fun text(value: String, style: String? = null) {
        if (value.isNotBlank()) body.paragraph(value, style, takePageBreak())
    }

    fun pageBreak() {
        nextParagraphStartsPage = true
    }

    private fun takePageBreak(): Boolean = nextParagraphStartsPage.also { nextParagraphStartsPage = false }

    /** A row moves as a unit so captions accompany their photographs after pagination in Word. */
    fun photoRow(columns: Int, cells: List<DocxPackage.() -> Unit>) {
        val width = DOCUMENT_WIDTH / columns
        body.append("""<w:tbl><w:tblPr><w:tblW w:w="$DOCUMENT_WIDTH" w:type="dxa"/><w:tblLayout w:type="fixed"/><w:tblCellMar><w:left w:w="60" w:type="dxa"/><w:right w:w="60" w:type="dxa"/></w:tblCellMar></w:tblPr><w:tblGrid>""")
        repeat(columns) { body.append("""<w:gridCol w:w="$width"/>""") }
        body.append("</w:tblGrid><w:tr><w:trPr><w:cantSplit/></w:trPr>")
        repeat(columns) { column ->
            body.append("""<w:tc><w:tcPr><w:tcW w:w="$width" w:type="dxa"/></w:tcPr>""")
            val contents = cells.getOrNull(column)
            if (contents == null) body.append("<w:p/>") else contents()
            body.append("</w:tc>")
        }
        body.append("</w:tr></w:tbl>")
    }

    fun table(headers: List<String>, rows: List<List<String>>, widths: List<Int>) {
        require(widths.size == headers.size && widths.sum() == DOCUMENT_WIDTH)
        require(rows.all { it.size == headers.size })
        body.append("<w:tbl><w:tblPr><w:tblW w:w=\"$DOCUMENT_WIDTH\" w:type=\"dxa\"/><w:tblBorders>")
        for (edge in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
            body.append("<w:$edge w:val=\"single\" w:sz=\"4\" w:color=\"C9D8D0\"/>")
        }
        body.append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/></w:tblPr><w:tblGrid>")
        widths.forEach { body.append("<w:gridCol w:w=\"$it\"/>") }
        body.append("</w:tblGrid>")
        row(headers, widths, header = true)
        rows.forEach { row(it, widths, header = false) }
        body.append("</w:tbl>")
    }

    private fun row(values: List<String>, widths: List<Int>, header: Boolean) {
        body.append("<w:tr>")
        if (header) body.append("<w:trPr><w:tblHeader/></w:trPr>")
        values.forEachIndexed { index, value ->
            body.append("<w:tc><w:tcPr><w:tcW w:w=\"${widths[index]}\" w:type=\"dxa\"/>")
            if (header) body.append("<w:shd w:val=\"clear\" w:fill=\"E6F1EA\"/>")
            body.append("</w:tcPr>").paragraph(value, if (header) "TableHeader" else "TableText")
            body.append("</w:tc>")
        }
        body.append("</w:tr>")
    }

    /** The caller transfers ownership of [pixels]. */
    fun image(
        pixels: Bitmap, label: String, widthPoints: Double, heightPoints: Double,
        jpeg: Boolean = false, keepWithNext: Boolean = false,
    ) {
        try {
            val extension = if (jpeg) "jpeg" else "png"
            val number = images.size + 1
            val file = "media/immagine-$number.$extension"
            part("word/$file") {
                val format = if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                check(pixels.compress(format, if (jpeg) 86 else 100, zip)) { "Scrittura dell’immagine Word non riuscita." }
            }
            images += file
            val emuPerPixel = minOf(widthPoints / pixels.width, heightPoints / pixels.height) * 12_700
            val width = (pixels.width * emuPerPixel).roundToLong().coerceAtLeast(1)
            val height = (pixels.height * emuPerPixel).roundToLong().coerceAtLeast(1)
            val alt = label.xmlText()
            val keep = if (keepWithNext) "<w:keepNext/>" else ""
            val page = if (takePageBreak()) "<w:pageBreakBefore/>" else ""
            body.append(
                """<w:p><w:pPr><w:pStyle w:val="Illustration"/>$keep$page</w:pPr><w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$width" cy="$height"/><wp:docPr id="$number" name="Immagine $number" descr="$alt"/><wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect="1"/></wp:cNvGraphicFramePr><a:graphic><a:graphicData uri="$PICTURE_NS"><pic:pic><pic:nvPicPr><pic:cNvPr id="$number" name="immagine-$number.$extension"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="rIdImage$number"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$width" cy="$height"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>""",
            )
        } finally {
            pixels.recycle()
        }
    }

    fun signature() {
        text("Firma", "Signature")
    }

    fun complete() {
        xmlPart("[Content_Types].xml", contentTypes)
        xmlPart("_rels/.rels", """<Relationships xmlns="$REL_NS"><Relationship Id="rIdDocument" Type="$PART_REL_NS/officeDocument" Target="word/document.xml"/></Relationships>""")
        xmlPart("word/styles.xml", styles)
        xmlPart("word/_rels/document.xml.rels", buildString {
            append("""<Relationships xmlns="$REL_NS"><Relationship Id="rIdStyles" Type="$PART_REL_NS/styles" Target="styles.xml"/>""")
            images.forEachIndexed { index, file ->
                append("""<Relationship Id="rIdImage${index + 1}" Type="$PART_REL_NS/image" Target="$file"/>""")
            }
            append("</Relationships>")
        })
        body.insert(0, """<w:document xmlns:w="$WORD_NS" xmlns:r="$PART_REL_NS" xmlns:a="$DRAWING_NS" xmlns:pic="$PICTURE_NS" xmlns:wp="$WORD_DRAWING_NS"><w:body>""")
        body.append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="950" w:right="950" w:bottom="950" w:left="950" w:header="400" w:footer="400" w:gutter="0"/></w:sectPr></w:body></w:document>""")
        xmlPart("word/document.xml", body.toString())
    }

    private fun xmlPart(path: String, xml: String) = part(path) {
        zip.write(XML.toByteArray(Charsets.UTF_8))
        zip.write(xml.toByteArray(Charsets.UTF_8))
    }

    private fun part(path: String, write: () -> Unit) {
        zip.putNextEntry(ZipEntry(path))
        try {
            write()
        } finally {
            zip.closeEntry()
        }
    }
}

private fun StringBuilder.paragraph(value: String, style: String?, pageBreak: Boolean = false) = apply {
    append("<w:p>")
    if (style != null || pageBreak) {
        append("<w:pPr>")
        if (style != null) append("<w:pStyle w:val=\"$style\"/>")
        if (pageBreak) append("<w:pageBreakBefore/>")
        append("</w:pPr>")
    }
    append("<w:r>")
    value.lineSequence().forEachIndexed { index, line ->
        if (index > 0) append("<w:br/>")
        append("<w:t xml:space=\"preserve\">").append(line.xmlText()).append("</w:t>")
    }
    append("</w:r></w:p>")
}

private fun String.xmlText(): String = buildString(length) {
    var index = 0
    while (index < this@xmlText.length) {
        val code = this@xmlText.codePointAt(index)
        when (code) {
            '&'.code -> append("&amp;")
            '<'.code -> append("&lt;")
            '>'.code -> append("&gt;")
            '"'.code -> append("&quot;")
            '\''.code -> append("&apos;")
            9, 10, 13, in 0x20..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF -> appendCodePoint(code)
        }
        index += Character.charCount(code)
    }
}

private val contentTypes = """
    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
        <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
        <Default Extension="xml" ContentType="application/xml"/>
        <Default Extension="png" ContentType="image/png"/>
        <Default Extension="jpeg" ContentType="image/jpeg"/>
        <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
        <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
    </Types>
""".trimIndent()

private val styles = """
    <w:styles xmlns:w="$WORD_NS">
        <w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:color w:val="1A2A26"/><w:sz w:val="22"/><w:lang w:val="it-IT"/></w:rPr></w:rPrDefault></w:docDefaults>
        <w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:pPr><w:spacing w:after="110" w:line="268" w:lineRule="auto"/></w:pPr></w:style>
        <w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:before="80" w:after="200"/></w:pPr><w:rPr><w:b/><w:color w:val="164133"/><w:sz w:val="48"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="280" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:color w:val="164133"/><w:sz w:val="30"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="200" w:after="110"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:color w:val="1D5642"/><w:sz w:val="25"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="Letterhead"><w:name w:val="Intestazione"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:after="60"/></w:pPr><w:rPr><w:b/><w:color w:val="1D5642"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="Caption"><w:name w:val="Caption"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:after="105"/></w:pPr><w:rPr><w:color w:val="415750"/><w:sz w:val="19"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="PhotoTitle"><w:name w:val="Numero foto"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:before="120" w:after="70"/></w:pPr><w:rPr><w:b/><w:color w:val="164133"/><w:sz w:val="22"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="PhotoCaption"><w:name w:val="Dettagli foto"/><w:basedOn w:val="Caption"/><w:pPr><w:keepNext/><w:spacing w:after="55"/></w:pPr></w:style>
        <w:style w:type="paragraph" w:styleId="Illustration"><w:name w:val="Illustrazione"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:after="120"/><w:jc w:val="center"/></w:pPr></w:style>
        <w:style w:type="paragraph" w:styleId="TableText"><w:name w:val="Cella"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:before="50" w:after="60"/></w:pPr><w:rPr><w:sz w:val="20"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="TableHeader"><w:name w:val="Intestazione tabella"/><w:basedOn w:val="TableText"/><w:rPr><w:b/><w:color w:val="164133"/></w:rPr></w:style>
        <w:style w:type="paragraph" w:styleId="Signature"><w:name w:val="Firma"/><w:basedOn w:val="Normal"/><w:pPr><w:pBdr><w:top w:val="single" w:sz="5" w:color="415750"/></w:pBdr><w:spacing w:before="820"/><w:ind w:right="5500"/></w:pPr><w:rPr><w:color w:val="415750"/><w:sz w:val="19"/></w:rPr></w:style>
    </w:styles>
""".trimIndent()
