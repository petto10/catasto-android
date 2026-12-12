package it.catastoitalia.map

import android.net.Uri
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal const val OPENFREEMAP_TILE_JSON = "https://tiles.openfreemap.org/planet"
internal const val ROAD_ATTRIBUTION =
    """<a href="https://openfreemap.org">OpenFreeMap</a> · © <a href="https://openmaptiles.org">OpenMapTiles</a> · © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>"""
private const val FONT = "Noto Sans Regular"

internal const val SELECTION_SOURCE = "selected-parcel"
internal const val GPS_SOURCE = "gps"
internal const val MEASUREMENT_SOURCE = "measurement"
internal const val PHOTO_SOURCE = "inspection-photos"
internal const val PHOTO_POINTS_LAYER = "inspection-photo-points"

internal data class MapStyle(
    val baseMap: BaseMap,
    val online: Boolean,
    val offlineRoad: File?,
    val offlineRoadTimestamp: Long,
    val dark: Boolean,
) {
    fun json(): String {
        val sources = JSONObject()
        val layers = JSONArray()
        val background = when {
            baseMap == BaseMap.SATELLITE -> "#17252c"
            dark -> "#18272b"
            else -> "#ecf1ee"
        }
        layers.put(layer("background", "background", paint = jsonObject("background-color" to background)))

        if (baseMap == BaseMap.ROAD) {
            val roadUrl = if (online) OPENFREEMAP_TILE_JSON else offlineRoad?.pmtilesUri()
            roadUrl?.let {
                sources.put("roads", vectorSource(it, ROAD_ATTRIBUTION))
                addRoadLayers(layers)
            }
        }
        if (baseMap == BaseMap.SATELLITE && online) {
            sources.put(AGEA_SOURCE, ageaRasterSource())
            layers.put(layer(AGEA_LAYER, "raster", AGEA_SOURCE))
        }

        for (source in listOf(SELECTION_SOURCE, GPS_SOURCE, MEASUREMENT_SOURCE, PHOTO_SOURCE)) {
            sources.put(source, jsonObject("type" to "geojson", "data" to JSONObject(EMPTY_COLLECTION)))
        }
        addSelectionLayers(layers)
        addMeasurementAndGpsLayers(layers)
        layers.put(layer(PHOTO_POINTS_LAYER, "circle", PHOTO_SOURCE, paint = jsonObject(
            "circle-radius" to 13, "circle-stroke-width" to 2, "circle-stroke-color" to "#ffffff",
            "circle-color" to jsonArray("case", jsonArray("get", "estimated"), "#58418b", "#71408c"),
        )))
        layers.put(layer("inspection-photo-numbers", "symbol", PHOTO_SOURCE,
            paint = jsonObject("text-color" to "#ffffff"), layout = jsonObject(
                "text-font" to jsonArray(FONT), "text-field" to jsonArray("get", "number"),
                "text-size" to 12, "text-allow-overlap" to true, "text-ignore-placement" to true,
            ),
        ))
        return jsonObject(
            "version" to 8,
            "name" to "Catasto Italia",
            "glyphs" to "asset://map-glyphs/{fontstack}/{range}.pbf",
            "transition" to jsonObject("duration" to 0, "delay" to 0),
            "sources" to sources,
            "layers" to layers,
        ).toString()
    }

    private fun addRoadLayers(layers: JSONArray) {
        val water = if (dark) "#234658" else "#b1d6e5"
        val vegetation = if (dark) "#203932" else "#d7e8d5"
        val buildings = if (dark) "#354449" else "#d4d7d2"
        val roadEdge = if (dark) "#192527" else "#cad3cf"
        val road = if (dark) "#4a575a" else "#ffffff"
        val major = if (dark) "#8b7557" else "#eac98c"
        val text = if (dark) "#d8e1df" else "#3d494a"
        val textHalo = if (dark) "#19282b" else "#f2f4f1"
        for (name in listOf("landcover", "park")) {
            layers.put(layer("road-$name", "fill", "roads", name, jsonObject("fill-color" to vegetation)))
        }
        layers.put(layer("road-water", "fill", "roads", "water", jsonObject("fill-color" to water)))
        layers.put(
            layer(
                "road-waterway", "line", "roads", "waterway",
                jsonObject("line-color" to water, "line-width" to widthByZoom(8, 0.6, 18, 3.8)),
            ).put("minzoom", 8),
        )
        layers.put(
            layer(
                "road-buildings", "fill", "roads", "building",
                jsonObject("fill-color" to buildings, "fill-opacity" to 0.8),
            ).put("minzoom", 13),
        )
        val roundLine = jsonObject("line-cap" to "round", "line-join" to "round")
        val majorRoads = jsonArray(
            "match", jsonArray("get", "class"),
            jsonArray("motorway", "trunk", "primary"), true, false,
        )
        layers.put(
            layer(
                "road-casing", "line", "roads", "transportation",
                jsonObject("line-color" to roadEdge, "line-width" to widthByZoom(6, 0.5, 18, 12.0)),
                roundLine,
            ),
        )
        layers.put(
            layer(
                "road-street", "line", "roads", "transportation",
                jsonObject(
                    "line-color" to jsonArray("case", majorRoads, major, road),
                    "line-width" to widthByZoom(6, 0.35, 18, 8.5),
                ),
                roundLine,
            ),
        )
        layers.put(
            layer(
                "road-street-name", "symbol", "roads", "transportation_name",
                jsonObject("text-color" to text, "text-halo-color" to textHalo, "text-halo-width" to 1.15),
                jsonObject(
                    "symbol-placement" to "line",
                    "text-field" to jsonArray("coalesce", jsonArray("get", "name:it"), jsonArray("get", "name")),
                    "text-font" to jsonArray(FONT),
                    "text-size" to 10,
                    "symbol-spacing" to 300,
                ),
            ).put("minzoom", 13.5),
        )
        layers.put(
            layer(
                "road-place", "symbol", "roads", "place",
                jsonObject("text-color" to text, "text-halo-color" to textHalo, "text-halo-width" to 1.2),
                jsonObject(
                    "text-field" to jsonArray("coalesce", jsonArray("get", "name:it"), jsonArray("get", "name")),
                    "text-font" to jsonArray(FONT),
                    "text-size" to widthByZoom(5, 10.0, 15, 15.0),
                ),
            ).put("minzoom", 5),
        )
    }

}

internal fun File.pmtilesUri() = "pmtiles://${Uri.fromFile(this)}"

private fun vectorSource(url: String, attribution: String) =
    jsonObject("type" to "vector", "url" to url, "attribution" to attribution)

private fun layer(
    id: String,
    type: String,
    source: String? = null,
    sourceLayer: String? = null,
    paint: JSONObject? = null,
    layout: JSONObject? = null,
): JSONObject = jsonObject("id" to id, "type" to type).apply {
    if (source != null) put("source", source)
    if (sourceLayer != null) put("source-layer", sourceLayer)
    if (paint != null) put("paint", paint)
    if (layout != null) put("layout", layout)
}

private fun widthByZoom(lowZoom: Int, lowValue: Double, highZoom: Int, highValue: Double) =
    jsonArray("interpolate", jsonArray("linear"), jsonArray("zoom"), lowZoom, lowValue, highZoom, highValue)

private fun addSelectionLayers(layers: JSONArray) {
    layers.put(
        layer(
            "selection-fill", "fill", SELECTION_SOURCE,
            paint = jsonObject("fill-color" to "#2dd9b3", "fill-opacity" to 0.48),
        ),
    )
    layers.put(
        layer(
            "selection-outline", "line", SELECTION_SOURCE,
            paint = jsonObject("line-color" to "#073c36", "line-width" to 5.2),
        ),
    )
    layers.put(
        layer(
            "selection-line", "line", SELECTION_SOURCE,
            paint = jsonObject("line-color" to "#8bfce0", "line-width" to 2.9),
        ),
    )
}

private fun addMeasurementAndGpsLayers(layers: JSONArray) {
    layers.put(
        layer(
            "measurement-area", "fill", MEASUREMENT_SOURCE,
            paint = jsonObject("fill-color" to "#00afae", "fill-opacity" to 0.32),
        ).only("area"),
    )
    layers.put(
        layer(
            "measurement-line", "line", MEASUREMENT_SOURCE,
            paint = jsonObject("line-color" to "#12a6a4", "line-width" to 3.8),
        ).only("length"),
    )
    layers.put(
        layer(
            "measurement-vertices", "circle", MEASUREMENT_SOURCE,
            paint = jsonObject(
                "circle-color" to "#057b7b", "circle-radius" to 5,
                "circle-stroke-color" to "#ffffff", "circle-stroke-width" to 1.6,
            ),
        ).only("vertex"),
    )
    layers.put(
        layer(
            "gps-accuracy", "fill", GPS_SOURCE,
            paint = jsonObject("fill-color" to "#4d98ff", "fill-opacity" to 0.23),
        ).only("accuracy"),
    )
    layers.put(
        layer(
            "gps-accuracy-edge", "line", GPS_SOURCE,
            paint = jsonObject("line-color" to "#468bea", "line-opacity" to 0.68, "line-width" to 1.3),
        ).only("accuracy"),
    )
    layers.put(
        layer(
            "gps-position", "circle", GPS_SOURCE,
            paint = jsonObject(
                "circle-color" to "#176ad8", "circle-radius" to 7, "circle-stroke-color" to "#ffffff",
                "circle-stroke-width" to 2.6,
            ),
        ).only("position"),
    )
}

private fun JSONObject.only(purpose: String) =
    put("filter", jsonArray("==", jsonArray("get", "purpose"), purpose))
