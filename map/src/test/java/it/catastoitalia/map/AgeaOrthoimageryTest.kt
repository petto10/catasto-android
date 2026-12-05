package it.catastoitalia.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgeaOrthoimageryTest {
    @Test
    fun usesThePublishedWebMercatorMatrixAndRowFirstUrl() {
        val source = ageaRasterSource()
        val bizzarone = source.getJSONArray("tiles").getString(0)
            .replace("{z}", "18")
            .replace("{x}", "137582")
            .replace("{y}", "93432")
        assertEquals(
            "https://geoportale.agea.gov.it/image/rest/services/AgEA/Ortofoto_AgEA_2024/ImageServer/WMTS/" +
                "tile/1.0.0/AgEA_Ortofoto_AgEA_2024/default/GoogleMapsCompatible/18/93432/137582",
            bizzarone,
        )
        assertEquals("raster", source.getString("type"))
        assertEquals("xyz", source.getString("scheme"))
        assertEquals(256, source.getInt("tileSize"))
        assertEquals(18, source.getInt("maxzoom"))

        val bounds = source.getJSONArray("bounds")
        assertTrue(8.940744843221141 in bounds.getDouble(0)..bounds.getDouble(2))
        assertTrue(45.835586 in bounds.getDouble(1)..bounds.getDouble(3))
        assertTrue("CC BY 4.0" in source.getString("attribution"))
    }
}
