package it.catastoitalia.map

import android.net.Uri
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal const val OPENFREEMAP_TILE_JSON = "https://tiles.openfreemap.org/planet"
internal const val ROAD_ATTRIBUTION =
    """<a href="https://openfreemap.org">OpenFreeMap</a> · © <a href="https://openmaptiles.org">OpenMapTiles</a> · © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>"""
private const val SATELLITE_ATTRIBUTION =
    """<a href="https://cloudless.eox.at">EOxCloudless</a> by EOX IT Services GmbH (Contains modified Copernicus Sentinel data 2016 &amp; 2017) · <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a>"""
private const val CADASTRE_ATTRIBUTION =
    """Cartografia catastale © <a href="https://geodati.gov.it/geoportale/visualizzazione-metadati/scheda-metadati?metadataid=age%3Afornitura_dati_catasto">Agenzia delle Entrate</a>, <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a>. Elaborazione catasto-data."""
private const val SATELLITE_TILE_URL =
    "https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless_3857/default/g/{z}/{y}/{x}.jpg"
private const val FONT = "Noto Sans Regular"
private const val CADASTRAL_FONT = "Noto Sans Bold"

internal const val SELECTION_SOURCE = "selected-parcel"
internal const val GPS_SOURCE = "gps"
internal const val MEASUREMENT_SOURCE = "measurement"

internal data class MapStyle(
    val packages: List<MapPackage>,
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
            sources.put(
                "eox",
                jsonObject(
                    "type" to "raster",
                    "tiles" to jsonArray(SATELLITE_TILE_URL),
                    "tileSize" to 256,
                    "maxzoom" to 14,
                    "attribution" to SATELLITE_ATTRIBUTION,
                ),
            )
            layers.put(layer("eox-layer", "raster", "eox"))
        }

        for (cadastralPackage in packages) {
            val key = cadastralPackage.key
            sources.put("cat-$key", vectorSource(cadastralPackage.file.pmtilesUri(), CADASTRE_ATTRIBUTION))
        }
        // Keep sheets and labels above the parcel outlines in all municipalities.
        for (cadastralPackage in packages) addParcelLines(layers, cadastralPackage.key)
        for (cadastralPackage in packages) addSheetLine(layers, cadastralPackage.key)

        for (source in listOf(SELECTION_SOURCE, GPS_SOURCE, MEASUREMENT_SOURCE)) {
            sources.put(source, jsonObject("type" to "geojson", "data" to JSONObject(EMPTY_COLLECTION)))
        }
        addSelectionLayers(layers)
        for (cadastralPackage in packages) addParcelLabel(layers, cadastralPackage.key)
        addMeasurementAndGpsLayers(layers)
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

    private fun addParcelLines(layers: JSONArray, key: String) {
        layers.put(
            layer(
                parcelOutline(key), "line", "cat-$key", "particelle",
                jsonObject("line-color" to "#493807", "line-width" to widthByZoom(13, 1.15, 19, 3.1)),
            ).put("minzoom", 13),
        )
        layers.put(
            layer(
                parcelLine(key), "line", "cat-$key", "particelle",
                jsonObject("line-color" to "#ffe368", "line-width" to widthByZoom(13, 0.72, 19, 1.8)),
            ).put("minzoom", 13),
        )
    }

    private fun addSheetLine(layers: JSONArray, key: String) {
        layers.put(
            layer(
                sheetLine(key), "line", "cat-$key", "fogli",
                jsonObject(
                    "line-color" to if (dark || baseMap == BaseMap.SATELLITE) "#f8b147" else "#824b11",
                    "line-width" to widthByZoom(12, 1.6, 19, 2.8),
                    "line-dasharray" to jsonArray(4, 2),
                ),
            ).put("minzoom", 12),
        )
    }

    private fun addParcelLabel(layers: JSONArray, key: String) {
        val label = jsonArray("to-string", jsonArray("coalesce", jsonArray("get", "LABEL"), ""))
        val number = jsonArray("to-string", jsonArray("coalesce", jsonArray("get", "catasto_particella"), ""))
        val displayText = jsonArray("case", jsonArray("==", label, ""), number, label)
        val darkBasemap = dark || baseMap == BaseMap.SATELLITE
        layers.put(
            layer(
                parcelLabel(key), "symbol", "cat-$key", "particelle",
                jsonObject(
                    "text-color" to if (darkBasemap) "#fff5c3" else "#271e05",
                    "text-halo-color" to if (darkBasemap) "#19190e" else "#fffbde",
                    "text-halo-width" to 1.65,
                ),
                jsonObject(
                    "symbol-placement" to "point",
                    "symbol-sort-key" to jsonArray("length", displayText),
                    "text-field" to displayText,
                    "text-font" to jsonArray(CADASTRAL_FONT),
                    "text-size" to jsonArray(
                        "interpolate", jsonArray("linear"), jsonArray("zoom"), 15, 11, 17, 14, 19, 17,
                    ),
                    "text-letter-spacing" to 0.02,
                    "text-padding" to 2,
                ),
            ).put("minzoom", 15),
        )
    }
}

internal fun parcelLine(key: String) = "cat-$key-parcels"
internal fun parcelOutline(key: String) = "cat-$key-parcel-casing"
internal fun sheetLine(key: String) = "cat-$key-sheets"
internal fun parcelLabel(key: String) = "cat-$key-labels"

private fun File.pmtilesUri() = "pmtiles://${Uri.fromFile(this)}"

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
