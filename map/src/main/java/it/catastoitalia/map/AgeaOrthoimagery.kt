package it.catastoitalia.map

internal const val AGEA_SOURCE = "agea-2024"
internal const val AGEA_LAYER = "agea-ortofoto"
private const val AGEA_TILE_URL =
    "https://geoportale.agea.gov.it/image/rest/services/AgEA/Ortofoto_AgEA_2024/ImageServer/WMTS/" +
        "tile/1.0.0/AgEA_Ortofoto_AgEA_2024/default/GoogleMapsCompatible/{z}/{y}/{x}"
private const val AGEA_ATTRIBUTION =
    """Ortofoto volo 2024 · MASAF / <a href="https://geoportale.agea.gov.it/">AGEA</a> · <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a>"""

// GoogleMapsCompatible is EPSG:3857 with rows counted from the north;
// this WMTS endpoint places the row before the column in the tile URI.
internal fun ageaRasterSource() = jsonObject(
    "type" to "raster",
    "tiles" to jsonArray(AGEA_TILE_URL),
    "scheme" to "xyz",
    "tileSize" to 256,
    "maxzoom" to 18,
    "bounds" to jsonArray(6.5509521, 37.8142954, 18.2569262, 46.7541297),
    "attribution" to AGEA_ATTRIBUTION,
)
