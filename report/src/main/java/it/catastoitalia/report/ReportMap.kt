package it.catastoitalia.report

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.Polygon
import java.io.OutputStream
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

internal const val MAP_BLOCK_HEIGHT = 260f
private const val MAP_HEIGHT = 220f
private val parcelMapFill = Color.rgb(138, 202, 165)
private val exifPin = Color.rgb(155, 44, 37)
private val estimatedPin = Color.rgb(133, 87, 11)

/** Local cartographic extract reused by editable reports and survey archives. */
object ReportCartography {
    fun writePng(output: OutputStream, parcel: ReportParcel, includeGps: Boolean, firstPhotoNumber: Int = 1) {
        writeMap(output, bitmap(parcel, includeGps, parcel.photos.numbered(firstPhotoNumber).takeIf { includeGps }.orEmpty()))
    }

    fun writeOverviewPng(output: OutputStream, parcels: List<ReportParcel>) {
        writeMap(output, overviewBitmap(parcels))
    }

    private fun writeMap(output: OutputStream, image: Bitmap) {
        try {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Scrittura dell’estratto non riuscita." }
        } finally {
            image.recycle()
        }
    }

    internal fun bitmap(
        parcel: ReportParcel,
        includeGps: Boolean,
        photos: List<NumberedReportPhoto> = emptyList(),
    ): Bitmap = mapBitmap { drawReportMap(parcel, parcel.gps.takeIf { includeGps }, 0f, photos) }

    internal fun overviewBitmap(parcels: List<ReportParcel>): Bitmap = mapBitmap { drawReportOverview(parcels, 0f) }

    private fun mapBitmap(draw: Canvas.() -> Unit): Bitmap =
        Bitmap.createBitmap((CONTENT_WIDTH * 2).toInt(), ((MAP_BLOCK_HEIGHT + 12) * 2).toInt(), Bitmap.Config.ARGB_8888)
            .apply {
                try {
                    Canvas(this).apply {
                        drawColor(Ink.paper)
                        scale(2f, 2f)
                        translate(-MARGIN, 0f)
                        draw()
                        putText(CADASTRAL_CREDIT, MARGIN, MAP_BLOCK_HEIGHT, CONTENT_WIDTH, 8f, Ink.muted)
                    }
                } catch (error: Exception) {
                    recycle()
                    throw error
                }
            }
}

internal fun Canvas.drawReportMap(
    item: ReportParcel,
    gps: ReportGps?,
    top: Float,
    photos: List<NumberedReportPhoto> = emptyList(),
) {
    val frame = RectF(MARGIN, top, PAGE_WIDTH - MARGIN, top + MAP_HEIGHT)
    card(frame, Ink.mapGround)
    val vertices = item.parcel.geometry.flatMap(Polygon::shell)
    if (vertices.isEmpty()) {
        putText("Geometria della particella non disponibile.", MARGIN + 15, top + 18, CONTENT_WIDTH - 30, 11f)
        return
    }

    val coordinates = LocalMapCoordinates(item.parcel.coordinate)
    val points = vertices.map(coordinates::get)
    val bounds = PointBounds(points)
    val gpsPoint = gps?.coordinate?.let(coordinates::get)
    val includeGps = gpsPoint != null && bounds.near(gpsPoint)
    if (includeGps) bounds.include(requireNotNull(gpsPoint))
    val photoPoints = photos.mapNotNull { photo -> photo.location?.let { photo.number to it } }
    photoPoints.forEach { (_, location) -> bounds.include(coordinates.get(location.coordinate)) }
    val map = MapProjection(frame, bounds, coordinates)
    val state = save()
    clipRect(RectF(frame).apply { inset(0.9f, 0.9f) })
    val contextLine = stroke(Color.rgb(118, 144, 128), 0.6f)
    item.nearbyBoundaries.forEach { polygon -> drawPath(map.path(polygon), contextLine) }
    val selectionFill = fill(parcelMapFill)
    val selectionOutline = stroke(Ink.deep, 1.7f)
    item.parcel.geometry.forEach { polygon ->
        val outline = map.path(polygon)
        drawPath(outline, selectionFill)
        drawPath(outline, selectionOutline)
    }
    if (includeGps) {
        val point = map.projected(requireNotNull(gpsPoint))
        val radius = gps?.accuracyMeters?.let { (it * map.unitsPerMetre).toFloat() }
        if (radius != null && radius.isFinite() && radius > 0) {
            drawCircle(point.x, point.y, radius, fill(Color.argb(44, 32, 126, 202)))
            drawCircle(point.x, point.y, radius, stroke(Ink.blue, 0.6f))
        }
        drawCircle(point.x, point.y, 3.8f, fill(Ink.paper))
        drawCircle(point.x, point.y, 2.8f, fill(Ink.blue))
    }
    drawNumberedPoints(frame, photoPoints.map { (number, location) ->
        val color = if (location.source == PhotoLocationSource.EXIF) exifPin else estimatedPin
        MapLabel(number, map.projected(coordinates.get(location.coordinate)), color)
    })
    restoreToCount(state)
    drawNorth(frame.right - 28, frame.top + 10)
    drawScale(frame.left + 12, frame.bottom - 12, map.unitsPerMetre)

    drawRect(frame.left, frame.bottom + 10, frame.left + 11, frame.bottom + 17, selectionFill)
    drawRect(frame.left, frame.bottom + 10, frame.left + 11, frame.bottom + 17, selectionOutline)
    putText("Particella", frame.left + 17, frame.bottom + 9, 60f, 8.5f, Ink.muted)
    if (item.nearbyBoundaries.isNotEmpty()) {
        drawLine(frame.left + 81, frame.bottom + 14, frame.left + 92, frame.bottom + 14, contextLine)
        putText("Confini circostanti", frame.left + 98, frame.bottom + 9, 100f, 8.5f, Ink.muted)
    }
    if (gps != null) {
        drawCircle(frame.right - 131, frame.bottom + 14, 2.4f, fill(Ink.blue))
        val text = when {
            !includeGps -> "GPS fuori inquadratura"
            gps.accuracyMeters == null -> "Punto GPS"
            else -> "GPS e precisione stimata"
        }
        putText(text, frame.right - 123, frame.bottom + 9, 123f, 8.5f, Ink.muted)
    }
    if (photos.isNotEmpty()) {
        val omitted = photos.size - photoPoints.size
        val missing = if (omitted == 0) "" else " · ${reportNumber(omitted.toDouble(), 0)} senza coordinate di scatto"
        putText("Foto numerate: rosso GPS EXIF · ocra GNSS approssimativo$missing",
            frame.left, frame.bottom + 24, frame.width(), 8.5f, Ink.muted)
    }
}

internal fun Canvas.drawReportOverview(parcels: List<ReportParcel>, top: Float) {
    val frame = RectF(MARGIN, top, PAGE_WIDTH - MARGIN, top + MAP_HEIGHT)
    card(frame, Ink.mapGround)
    val outlines = parcels.withIndex().filter { (_, item) -> item.parcel.geometry.any { it.shell.isNotEmpty() } }
    if (outlines.isEmpty()) {
        putText("Geometrie catastali non disponibili.", frame.left + 15, top + 18, frame.width() - 30, 11f)
        return
    }
    val coordinates = LocalMapCoordinates(outlines.first().value.parcel.coordinate)
    val vertices = outlines.flatMap { (_, item) -> item.parcel.geometry.flatMap(Polygon::shell) }.map(coordinates::get)
    val map = MapProjection(frame, PointBounds(vertices), coordinates)
    val state = save()
    clipRect(RectF(frame).apply { inset(0.9f, 0.9f) })
    val highlight = fill(parcelMapFill)
    val border = stroke(Ink.deep, 1.4f)
    for ((_, item) in outlines) {
        item.parcel.geometry.forEach { geometry ->
            val path = map.path(geometry)
            drawPath(path, highlight)
            drawPath(path, border)
        }
    }
    drawNumberedPoints(frame, outlines.map { (index, item) ->
        MapLabel(index + 1, map.projected(coordinates.get(item.parcel.coordinate)), Ink.deep)
    })
    restoreToCount(state)
    drawNorth(frame.right - 28, frame.top + 10)
    drawScale(frame.left + 12, frame.bottom - 12, map.unitsPerMetre)
    val missing = parcels.size - outlines.size
    val legend = if (missing == 0) "Numeri corrispondenti all’elenco dei mappali"
        else "Numeri corrispondenti all’elenco dei mappali · $missing senza geometria"
    putText(legend, frame.left, frame.bottom + 9, frame.width(), 8.5f, Ink.muted)
}

private data class MapLabel(val number: Int, val point: PointF, val color: Int)

private fun Canvas.drawNumberedPoints(frame: RectF, points: List<MapLabel>) {
    val occupied = mutableListOf<RectF>()
    val anchors = listOf(1 to -1, -1 to -1, 1 to 1, -1 to 1, 0 to -1, 0 to 1, -1 to 0, 1 to 0)
    for ((number, point, color) in points) {
        val label = number.toString()
        val labelWidth = (7 + label.length * 5).toFloat()
        val offset = sequenceOf(9f, 18f, 30f, 45f, 63f, 82f).flatMap { delta ->
            anchors.asSequence().map { (dx, dy) ->
                val left = (point.x + dx * (delta + labelWidth / 2) - labelWidth / 2)
                    .coerceIn(frame.left + 4, frame.right - labelWidth - 4)
                val top = (point.y + dy * (delta + 7) - 7).coerceIn(frame.top + 4, frame.bottom - 18)
                RectF(left, top, left + labelWidth, top + 14)
            }
        }
        val labelBox = offset.firstOrNull { candidate -> occupied.none { RectF.intersects(candidate, it) } } ?: offset.first()
        occupied += RectF(labelBox).apply { inset(-2f, -2f) }
        drawLine(point.x, point.y, labelBox.centerX(), labelBox.centerY(), stroke(color, 0.7f))
        drawCircle(point.x, point.y, 3.2f, fill(Ink.paper))
        drawCircle(point.x, point.y, 2.2f, fill(color))
        drawRoundRect(labelBox, 3f, 3f, fill(color))
        putText(label, labelBox.left + 3.5f, labelBox.top + 1.5f, labelBox.width() - 5f, 8f, Ink.paper, bold = true)
    }
}

private fun Canvas.drawNorth(x: Float, y: Float) {
    drawRoundRect(x - 9, y - 3, x + 17, y + 34, 4f, 4f, fill(Ink.paper))
    putText("N", x + 0.5f, y, 14f, 10f, Ink.deep, bold = true)
    val arrow = Path().apply {
        moveTo(x + 4f, y + 12)
        lineTo(x + 0f, y + 27)
        lineTo(x + 4f, y + 24)
        lineTo(x + 8f, y + 27)
        close()
    }
    drawPath(arrow, fill(Ink.deep))
}

private fun Canvas.drawScale(x: Float, y: Float, unitsPerMetre: Float) {
    val availableMetres = 86.0 / unitsPerMetre
    val magnitude = 10.0.pow(floor(log10(availableMetres)))
    val metres = listOf(5, 2, 1).first { it * magnitude <= availableMetres } * magnitude
    val width = (metres * unitsPerMetre).toFloat()
    drawRoundRect(x - 4, y - 17, x + maxOf(width, 35f) + 8, y + 5, 3f, 3f, fill(Ink.paper))
    val ink = stroke(Ink.deep, 0.85f)
    drawLine(x, y, x + width, y, ink)
    drawLine(x, y - 3, x, y, ink)
    drawLine(x + width, y - 3, x + width, y, ink)
    val label = when {
        metres >= 1_000 -> "${reportNumber(metres / 1_000, 1)} km"
        else -> "${reportNumber(metres, 1)} m"
    }
    putText(label, x, y - 14, 76f, 8f, Ink.deep, bold = true)
}

private class LocalMapCoordinates(private val origin: Coordinate) {
    private val metresPerDegreeX = 111_319.5 * cos(Math.toRadians(origin.latitude)).coerceAtLeast(0.01)
    private val metresPerDegreeY = 111_132.0

    fun get(point: Coordinate): PointF {
        val longitude = (point.longitude - origin.longitude + 540.0) % 360.0 - 180.0
        return PointF((longitude * metresPerDegreeX).toFloat(), ((point.latitude - origin.latitude) * metresPerDegreeY).toFloat())
    }
}

private class PointBounds(points: List<PointF>) {
    private var west = points.minOf(PointF::x)
    private var east = points.maxOf(PointF::x)
    private var south = points.minOf(PointF::y)
    private var north = points.maxOf(PointF::y)
    val width: Float get() = (east - west).coerceAtLeast(5f)
    val height: Float get() = (north - south).coerceAtLeast(5f)
    val centerX: Float get() = (west + east) / 2
    val centerY: Float get() = (south + north) / 2

    fun near(point: PointF): Boolean {
        val padding = maxOf(width, height, 30f)
        return point.x >= west - padding && point.x <= east + padding &&
            point.y >= south - padding && point.y <= north + padding
    }

    fun include(point: PointF) {
        west = minOf(west, point.x)
        east = maxOf(east, point.x)
        south = minOf(south, point.y)
        north = maxOf(north, point.y)
    }
}

private class MapProjection(
    private val frame: RectF,
    private val bounds: PointBounds,
    private val coordinates: LocalMapCoordinates,
) {
    val unitsPerMetre = minOf((frame.width() - 112) / bounds.width, (frame.height() - 55) / bounds.height)

    fun projected(point: PointF): PointF = PointF(
        frame.centerX() + (point.x - bounds.centerX) * unitsPerMetre,
        frame.centerY() - (point.y - bounds.centerY) * unitsPerMetre,
    )

    fun path(polygon: Polygon): Path = Path().apply {
        fillType = Path.FillType.EVEN_ODD
        for (ring in listOf(polygon.shell) + polygon.holes) {
            ring.forEachIndexed { index, vertex ->
                val point = projected(coordinates.get(vertex))
                if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
            }
            if (ring.isNotEmpty()) close()
        }
    }
}
