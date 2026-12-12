package it.catastoitalia.map

import java.io.File
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

data class MapPoint(val longitude: Double, val latitude: Double) {
    internal fun toJson() = jsonArray(longitude, latitude)
}

data class MapBounds(val west: Double, val south: Double, val east: Double, val north: Double) {
    val center: MapPoint
        get() = MapPoint((west + east) / 2.0, (south + north) / 2.0)

    internal fun intersects(other: MapBounds): Boolean =
        west <= other.east && east >= other.west && south <= other.north && north >= other.south

    internal fun contains(point: MapPoint): Boolean =
        point.longitude in west..east && point.latitude in south..north

    internal fun padded(): MapBounds {
        val x = (east - west) / 3.0
        val y = (north - south) / 3.0
        return MapBounds(west - x, south - y, east + x, north + y)
    }
}

data class MapCamera(
    val point: MapPoint,
    val zoom: Double,
    val bearing: Double? = null,
    val requestId: Long = 0,
)

data class MapPackage(val key: String, val file: File, val bounds: MapBounds? = null)
data class MapGps(val point: MapPoint, val accuracyMetres: Double)
data class MapPhoto(val id: String, val number: Int, val point: MapPoint, val estimated: Boolean)
enum class BaseMap { ROAD, SATELLITE, CADASTRAL }

internal const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""
private const val EARTH_RADIUS_METRES = 6_371_008.8

internal fun MapGps?.geoJson(): String {
    if (this == null) return EMPTY_COLLECTION
    val features = JSONArray().put(feature("Point", point.toJson(), "position"))
    if (accuracyMetres.isFinite() && accuracyMetres > 0) {
        val circle = JSONArray()
        repeat(64) { index ->
            val bearing = 2 * PI * index / 64
            circle.put(destination(point, accuracyMetres, bearing).toJson())
        }
        circle.put(circle.getJSONArray(0))
        features.put(feature("Polygon", jsonArray(circle), "accuracy"))
    }
    return featureCollection(features)
}

internal fun measurementGeoJson(points: List<MapPoint>, closed: Boolean): String {
    if (points.isEmpty()) return EMPTY_COLLECTION
    val features = JSONArray()
    val path = JSONArray()
    for (point in points) {
        val coordinates = point.toJson()
        path.put(coordinates)
        features.put(feature("Point", coordinates, "vertex"))
    }
    if (points.size >= 3 && closed) {
        path.put(points.first().toJson())
        features.put(feature("Polygon", jsonArray(path), "area"))
    }
    if (points.size >= 2) {
        features.put(feature("LineString", path, "length"))
    }
    return featureCollection(features)
}

internal data class PhotoMarker(val point: MapPoint, val photos: List<MapPhoto>) {
    val number = photos.first().number.toString() + if (photos.size > 1) "+" else ""
    val imageId = "inspection-photo-number-$number"
}

internal fun photoMarkers(photos: List<MapPhoto>): List<PhotoMarker> =
    photos.groupBy(MapPhoto::point).map { (point, atPoint) -> PhotoMarker(point, atPoint) }

internal fun photoGeoJson(markers: List<PhotoMarker>): String {
    if (markers.isEmpty()) return EMPTY_COLLECTION
    val features = JSONArray()
    for (marker in markers) {
        features.put(jsonObject(
            "type" to "Feature",
            "geometry" to jsonObject("type" to "Point", "coordinates" to marker.point.toJson()),
            "properties" to jsonObject("number" to marker.number, "number_image" to marker.imageId,
                "photos" to marker.photos.joinToString(",") { it.id }, "estimated" to marker.photos.all(MapPhoto::estimated)),
        ))
    }
    return featureCollection(features)
}

private fun destination(start: MapPoint, distance: Double, bearing: Double): MapPoint {
    val angularDistance = distance / EARTH_RADIUS_METRES
    val latitude = Math.toRadians(start.latitude)
    val longitude = Math.toRadians(start.longitude)
    val targetLatitude = asin(
        sin(latitude) * cos(angularDistance) +
            cos(latitude) * sin(angularDistance) * cos(bearing),
    )
    val targetLongitude = longitude + atan2(
        sin(bearing) * sin(angularDistance) * cos(latitude),
        cos(angularDistance) - sin(latitude) * sin(targetLatitude),
    )
    val longitudeDegrees = (Math.toDegrees(targetLongitude) + 540.0) % 360.0 - 180.0
    return MapPoint(longitudeDegrees, Math.toDegrees(targetLatitude))
}

private fun feature(type: String, coordinates: JSONArray, purpose: String) = jsonObject(
    "type" to "Feature",
    "geometry" to jsonObject("type" to type, "coordinates" to coordinates),
    "properties" to jsonObject("purpose" to purpose),
)

private fun featureCollection(features: JSONArray) =
    jsonObject("type" to "FeatureCollection", "features" to features).toString()

internal fun jsonArray(vararg values: Any): JSONArray = JSONArray().apply {
    values.forEach { put(it) }
}

internal fun jsonObject(vararg values: Pair<String, Any>): JSONObject = JSONObject().apply {
    values.forEach { (key, value) -> put(key, value) }
}
