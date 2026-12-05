package it.catastoitalia.app

import android.util.Xml
import it.catastoitalia.app.ui.ExportFormat
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.Parcel
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlSerializer
import java.io.OutputStream

internal const val CADASTRE_ATTRIBUTION =
    "Cartografia catastale © Agenzia delle Entrate, CC BY 4.0. Elaborazione catasto-data."
private const val LICENSE = "https://creativecommons.org/licenses/by/4.0/"
private const val KML = "http://www.opengis.net/kml/2.2"
private const val GPX = "http://www.topografix.com/GPX/1/1"

internal fun Parcel.export(format: ExportFormat, output: OutputStream) {
    when (format) {
        ExportFormat.GEOJSON -> output.writer(Charsets.UTF_8).apply {
            write(geoJson().toString(2))
            flush()
        }
        ExportFormat.KML -> writeXml(output, KML, "kml") {
            element(KML, "Document") {
                element(KML, "Placemark") {
                    value(KML, "name", title())
                    value(KML, "description", "$CADASTRE_ATTRIBUTION $LICENSE")
                    element(KML, "MultiGeometry") {
                        geometry.forEach { polygon ->
                            element(KML, "Polygon") {
                                ring("outerBoundaryIs", polygon.shell.oriented(counterClockwise = true))
                                polygon.holes.forEach { ring("innerBoundaryIs", it.oriented(counterClockwise = false)) }
                            }
                        }
                    }
                }
            }
        }
        ExportFormat.GPX -> writeXml(output, GPX, "gpx", mapOf("version" to "1.1", "creator" to "Catasto Italia")) {
            element(GPX, "metadata") {
                value(GPX, "name", title())
                value(GPX, "desc", CADASTRE_ATTRIBUTION)
                element(GPX, "link") { attribute(null, "href", LICENSE) }
            }
            element(GPX, "wpt") {
                coordinates(coordinate)
                value(GPX, "name", title())
            }
            geometry.forEachIndexed { index, polygon ->
                track("${title()} · contorno ${index + 1}", polygon.shell)
                polygon.holes.forEachIndexed { hole, points ->
                    track("${title()} · contorno ${index + 1}, foro ${hole + 1}", points)
                }
            }
        }
    }
}

internal fun Parcel.geoJson(): JSONObject = JSONObject()
    .put("type", "Feature")
    .put("properties", JSONObject()
        .put("riferimento", reference)
        .put("comune_catastale", key.municipalityCode)
        .put("versione_pacchetto", key.version)
        .put("fid", key.fid)
        .put("sezione", section)
        .put("foglio", sheet ?: JSONObject.NULL)
        .put("particella", number)
        .put("allegato", annex)
        .put("sviluppo", development)
        .put("superficie_geometrica_m2", areaSquareMeters ?: JSONObject.NULL)
        .put("perimetro_m", perimeterMeters ?: JSONObject.NULL)
        .put("geometria_riparata_in_memoria", repaired)
        .put("attribuzione", CADASTRE_ATTRIBUTION)
        .put("licenza", LICENSE))
    .put("geometry", JSONObject().put("type", "MultiPolygon").put(
        "coordinates",
        JSONArray(geometry.map { polygon ->
            val exterior = polygon.shell.oriented(counterClockwise = true)
            val holes = polygon.holes.map { it.oriented(counterClockwise = false) }
            JSONArray((listOf(exterior) + holes).map { ring ->
                JSONArray(ring.map { point -> JSONArray(listOf(point.longitude, point.latitude)) })
            })
        }),
    ))

private fun Parcel.title(): String =
    "$reference · ${key.municipalityCode} · Foglio ${sheet ?: "–"} · Particella $number"

private fun writeXml(
    output: OutputStream,
    namespace: String,
    root: String,
    attributes: Map<String, String> = emptyMap(),
    body: XmlSerializer.() -> Unit,
) {
    val writer = Xml.newSerializer()
    writer.setOutput(output, "UTF-8")
    writer.startDocument("UTF-8", true)
    writer.setPrefix("", namespace)
    writer.element(namespace, root) {
        attributes.forEach { (name, value) -> attribute(null, name, value) }
        body()
    }
    writer.endDocument()
    writer.flush()
}

private inline fun XmlSerializer.element(namespace: String, name: String, body: XmlSerializer.() -> Unit) {
    startTag(namespace, name)
    body()
    endTag(namespace, name)
}

private fun XmlSerializer.value(namespace: String, name: String, value: String) =
    element(namespace, name) { text(value) }

private fun XmlSerializer.ring(name: String, points: List<Coordinate>) = element(KML, name) {
    element(KML, "LinearRing") {
        value(KML, "coordinates", points.joinToString(" ") { "${it.longitude},${it.latitude}" })
    }
}

private fun XmlSerializer.track(name: String, points: List<Coordinate>) = element(GPX, "trk") {
    value(GPX, "name", name)
    element(GPX, "trkseg") {
        points.forEach { point -> element(GPX, "trkpt") { coordinates(point) } }
    }
}

private fun XmlSerializer.coordinates(point: Coordinate) {
    attribute(null, "lat", point.latitude.toString())
    attribute(null, "lon", point.longitude.toString())
}

private fun List<Coordinate>.oriented(counterClockwise: Boolean): List<Coordinate> {
    val origin = firstOrNull() ?: return this
    val area = zipWithNext().sumOf { (a, b) ->
        (a.longitude - origin.longitude) * (b.latitude - origin.latitude) -
            (b.longitude - origin.longitude) * (a.latitude - origin.latitude)
    }
    return if ((area >= 0.0) == counterClockwise) this else asReversed()
}
