package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.catastoitalia.app.decodeArchivedGeometry
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.Polygon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.cos

@Composable
internal fun ArchivedParcelPreview(geoJson: String?, parcel: ParcelInfo, fix: RecordedFix?) {
    val preview by produceState<ParcelPreview?>(null, geoJson, fix) {
        value = geoJson?.let { raw ->
            withContext(Dispatchers.Default) { runCatching { parcelPreview(decodeArchivedGeometry(JSONObject(raw)), fix) }.getOrNull() }
        }
    }
    val image = preview
    if (image != null) {
        val background = MaterialTheme.colorScheme.surfaceContainerHighest
        val fill = MaterialTheme.colorScheme.primaryContainer
        val stroke = MaterialTheme.colorScheme.primary
        val gps = MaterialTheme.colorScheme.tertiary
        Box(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(10.dp))
            .testTag("archived-parcel-preview-${parcel.id}")
            .semantics { contentDescription = "Estratto cartografico della particella ${parcel.parcel}" }
            .drawWithCache {
                val inset = 14.dp.toPx()
                val scale = minOf(
                    (size.width - 2 * inset).coerceAtLeast(1f) / image.width,
                    (size.height - 2 * inset).coerceAtLeast(1f) / image.height,
                )
                fun display(point: Offset) = Offset(
                    size.width / 2 + (point.x - image.centre.x) * scale,
                    size.height / 2 - (point.y - image.centre.y) * scale,
                )
                val paths = image.polygons.map { polygon ->
                    Path().apply {
                        fillType = PathFillType.EvenOdd
                        polygon.forEach { ring ->
                            ring.forEachIndexed { index, point ->
                                val screen = display(point)
                                if (index == 0) moveTo(screen.x, screen.y) else lineTo(screen.x, screen.y)
                            }
                            if (ring.isNotEmpty()) close()
                        }
                    }
                }
                val position = image.fix?.let(::display)
                val outlineWidth = 2.dp.toPx()
                val dotRadius = 4.dp.toPx()
                onDrawBehind {
                    drawRect(background)
                    for (path in paths) {
                        drawPath(path, fill)
                        drawPath(path, stroke, style = Stroke(outlineWidth))
                    }
                    if (position != null) {
                        drawCircle(background, dotRadius + outlineWidth, position)
                        drawCircle(gps, dotRadius, position)
                    }
                }
            })
        Text("Cartografia catastale · Agenzia delle Entrate, CC BY 4.0", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else if (geoJson.isNullOrBlank()) {
        Text("Geometria archiviata non disponibile", style = MaterialTheme.typography.bodySmall)
    }
}

private data class ParcelPreview(
    val polygons: List<List<List<Offset>>>,
    val centre: Offset,
    val width: Float,
    val height: Float,
    val fix: Offset?,
)

private fun parcelPreview(polygons: List<Polygon>, fix: RecordedFix?): ParcelPreview? {
    val origin = polygons.firstNotNullOfOrNull { it.shell.firstOrNull() } ?: return null
    val longitudeFactor = cos(Math.toRadians(origin.latitude)).coerceAtLeast(0.01)
    fun map(point: Coordinate) = Offset(
        (((point.longitude - origin.longitude + 540.0) % 360.0 - 180.0) * longitudeFactor).toFloat(),
        (point.latitude - origin.latitude).toFloat(),
    )
    val rings = polygons.map { polygon -> (listOf(polygon.shell) + polygon.holes).map { ring -> ring.map(::map) } }
    val points = rings.asSequence().mapNotNull { it.firstOrNull() }.flatten().toList()
    val west = points.minOf { it.x }
    val east = points.maxOf { it.x }
    val south = points.minOf { it.y }
    val north = points.maxOf { it.y }
    val width = (east - west).coerceAtLeast(0.00002f)
    val height = (north - south).coerceAtLeast(0.00002f)
    val position = fix?.let { map(Coordinate(it.longitude, it.latitude)) }
        ?.takeIf { it.x in west..east && it.y in south..north }
    return ParcelPreview(rings, Offset((west + east) / 2, (south + north) / 2), width, height, position)
}
