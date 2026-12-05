package it.catastoitalia.cadastre

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_FULLMUTEX
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.io.WKBReader
import java.io.Closeable
import java.io.File
import java.util.Locale

private const val PARCEL_COLUMNS = """
    p.fid, p.catasto_comune, p.catasto_sezione, p.catasto_foglio, p.catasto_particella,
    p.catasto_allegato, p.catasto_sviluppo, p.NATIONALCADASTRALREFERENCE, p.gml_id, p.LABEL, p.geom
"""

private val sqliteDriver = BundledSQLiteDriver()

// Android's platform SQLite does not provide R-Tree on every supported device.
internal fun readOnlyDatabase(file: File): SQLiteConnection =
    sqliteDriver.open(file.absolutePath, SQLITE_OPEN_READONLY or SQLITE_OPEN_FULLMUTEX)

internal fun SQLiteStatement.bindSearchBounds(bounds: Envelope) {
    bindDouble(1, bounds.maxX)
    bindDouble(2, bounds.minX)
    bindDouble(3, bounds.maxY)
    bindDouble(4, bounds.minY)
}

internal fun SQLiteStatement.textOrNull(column: Int): String? =
    if (isNull(column)) null else getText(column)

class CadastreDatabase(
    file: File,
    val municipalityCode: String,
    val version: String,
) : Closeable {
    private val database = readOnlyDatabase(file)
    private val srsId: Int
    private val crs: DatasetCrs

    init {
        try {
            val metadata = database.prepare(
                """SELECT g.srs_id, s.organization, s.organization_coordsys_id, s.definition
                   FROM gpkg_geometry_columns g JOIN gpkg_spatial_ref_sys s USING (srs_id)
                   WHERE g.table_name = 'particelle' AND g.column_name = 'geom'""",
            ).use { statement ->
                require(statement.step()) { "Metadati CRS mancanti per il livello particelle" }
                statement.getInt(0) to DatasetCrs(statement.getText(1), statement.getInt(2), statement.getText(3))
            }
            srsId = metadata.first
            crs = metadata.second
        } catch (exception: Exception) {
            database.close()
            throw exception
        }
    }

    /** An omitted section searches all sections. An empty section selects unsectioned parcels. */
    fun search(query: ParcelQuery, limit: Int = 100): List<Parcel> {
        require(limit in 1..1_000)
        val code = query.municipalityCode.trim().uppercase(Locale.ROOT)
        if (code != municipalityCode) return emptyList()
        val predicates = mutableListOf("p.catasto_comune = ?")
        val arguments = mutableListOf(code)

        fun filter(column: String, value: String?) {
            if (value != null) {
                predicates += "p.$column = ?"
                arguments += value
            }
        }

        filter("catasto_sezione", query.section?.trim()?.uppercase(Locale.ROOT)?.replace("_", ""))
        filter("catasto_foglio", query.sheet?.toString())
        filter("catasto_particella", query.number?.let(::normalizeParcelNumber))
        filter("catasto_allegato", query.annex?.trim()?.uppercase(Locale.ROOT))
        filter("catasto_sviluppo", query.development?.trim()?.uppercase(Locale.ROOT))
        val conditions = predicates.joinToString(" AND ")
        val reader = WKBReader(geometryFactory)
        return database.prepare(
            "SELECT $PARCEL_COLUMNS FROM particelle p WHERE $conditions ORDER BY p.fid LIMIT ?",
        ).use { statement ->
            arguments.forEachIndexed { index, value -> statement.bindText(index + 1, value) }
            statement.bindInt(arguments.size + 1, limit)
            buildList {
                while (statement.step()) {
                    statement.readShape(reader)?.let { add(statement.readParcel(it)) }
                }
            }
        }
    }

    fun find(fid: Long): Parcel? = database.prepare(
        "SELECT $PARCEL_COLUMNS FROM particelle p WHERE p.fid = ?",
    ).use { statement ->
        statement.bindLong(1, fid)
        if (!statement.step()) null else {
            statement.readShape(WKBReader(geometryFactory))?.let { statement.readParcel(it) }
        }
    }

    fun candidates(coordinate: Coordinate, radiusMeters: Double): List<ParcelCandidate> {
        val nativePoint = crs.native(coordinate)
        val bounds = searchEnvelope(coordinate, radiusMeters, crs::native)
        val metric = LocalMetric(coordinate)
        val reader = WKBReader(geometryFactory)
        return database.prepare(
            """SELECT $PARCEL_COLUMNS
               FROM rtree_particelle_geom r JOIN particelle p ON p.fid = r.id
               WHERE r.minx <= ? AND r.maxx >= ? AND r.miny <= ? AND r.maxy >= ?""",
        ).use { statement ->
            statement.bindSearchBounds(bounds)
            buildList {
                while (statement.step()) {
                    val shape = statement.readShape(reader) ?: continue
                    val match = testLocation(shape.geometry, nativePoint, metric, crs::geographic)
                    if (match.distanceMeters <= radiusMeters) {
                        add(
                            ParcelCandidate(
                                parcel = statement.readParcel(shape),
                                contains = match.contains,
                                distanceToBoundaryMeters = match.distanceToBoundaryMeters,
                                distanceMeters = match.distanceMeters,
                                repaired = shape.repaired,
                            ),
                        )
                    }
                }
            }
        }.sortedWith(compareBy({ it.distanceMeters }, { it.parcel.key.fid }))
    }

    private fun SQLiteStatement.readShape(reader: WKBReader): PolygonalShape? =
        if (isNull(10)) null else preparePolygonalShape(decodeGeoPackage(getBlob(10), reader, srsId))

    private fun SQLiteStatement.readParcel(shape: PolygonalShape): Parcel {
        val polygons = shape.geometry.geographicPolygons(crs::geographic)
        val metrics = measurePolygons(polygons)
        return Parcel(
            key = ParcelKey(getText(1), version, getLong(0)),
            section = textOrNull(2).orEmpty(),
            sheet = if (isNull(3)) null else getInt(3),
            number = textOrNull(4).orEmpty(),
            annex = textOrNull(5).orEmpty(),
            development = textOrNull(6).orEmpty(),
            reference = textOrNull(7).orEmpty(),
            areaSquareMeters = metrics.areaSquareMeters,
            perimeterMeters = metrics.perimeterMeters,
            coordinate = crs.geographic(shape.geometry.interiorPoint.coordinate),
            geometry = polygons,
            repaired = shape.repaired,
            sourceId = textOrNull(8),
            label = textOrNull(9),
        )
    }

    override fun close() = database.close()
}

internal fun normalizeParcelNumber(value: String): String {
    val normalized = value.trim().uppercase(Locale.ROOT)
    return if (normalized.isNotEmpty() && normalized.all { it in '0'..'9' }) {
        normalized.trimStart('0').ifEmpty { "0" }
    } else {
        normalized
    }
}
