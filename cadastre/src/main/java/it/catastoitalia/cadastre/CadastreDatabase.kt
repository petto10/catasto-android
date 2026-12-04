package it.catastoitalia.cadastre

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.io.WKBReader
import java.io.Closeable
import java.io.File
import java.util.Locale

private const val PARCEL_COLUMNS = """
    p.fid, p.catasto_comune, p.catasto_sezione, p.catasto_foglio, p.catasto_particella,
    p.catasto_allegato, p.catasto_sviluppo, p.NATIONALCADASTRALREFERENCE, p.gml_id, p.LABEL, p.geom
"""

internal fun readOnlyDatabase(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
    file.absolutePath,
    null,
    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
)

internal fun Envelope.rTreeArguments() = arrayOf(maxX.toString(), minX.toString(), maxY.toString(), minY.toString())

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
            val metadata = database.rawQuery(
                """SELECT g.srs_id, s.organization, s.organization_coordsys_id, s.definition
                   FROM gpkg_geometry_columns g JOIN gpkg_spatial_ref_sys s USING (srs_id)
                   WHERE g.table_name = 'particelle' AND g.column_name = 'geom'""",
                null,
            ).use { cursor ->
                require(cursor.moveToFirst()) { "Metadati CRS mancanti per il livello particelle" }
                cursor.getInt(0) to DatasetCrs(cursor.getString(1), cursor.getInt(2), cursor.getString(3))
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
        arguments += limit.toString()
        val conditions = predicates.joinToString(" AND ")
        val reader = WKBReader(geometryFactory)
        return database.rawQuery(
            "SELECT $PARCEL_COLUMNS FROM particelle p WHERE $conditions ORDER BY p.fid LIMIT ?",
            arguments.toTypedArray(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    cursor.readShape(reader)?.let { add(cursor.readParcel(it)) }
                }
            }
        }
    }

    fun find(fid: Long): Parcel? = database.rawQuery(
        "SELECT $PARCEL_COLUMNS FROM particelle p WHERE p.fid = ?",
        arrayOf(fid.toString()),
    ).use { cursor ->
        if (!cursor.moveToFirst()) null else {
            cursor.readShape(WKBReader(geometryFactory))?.let { cursor.readParcel(it) }
        }
    }

    fun candidates(coordinate: Coordinate, radiusMeters: Double): List<ParcelCandidate> {
        val nativePoint = crs.native(coordinate)
        val bounds = searchEnvelope(coordinate, radiusMeters, crs::native)
        val metric = LocalMetric(coordinate)
        val reader = WKBReader(geometryFactory)
        return database.rawQuery(
            """SELECT $PARCEL_COLUMNS
               FROM rtree_particelle_geom r JOIN particelle p ON p.fid = r.id
               WHERE r.minx <= ? AND r.maxx >= ? AND r.miny <= ? AND r.maxy >= ?""",
            bounds.rTreeArguments(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val shape = cursor.readShape(reader) ?: continue
                    val match = testLocation(shape.geometry, nativePoint, metric, crs::geographic)
                    if (match.distanceMeters <= radiusMeters) {
                        add(
                            ParcelCandidate(
                                parcel = cursor.readParcel(shape),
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

    private fun Cursor.readShape(reader: WKBReader): PolygonalShape? =
        getBlob(10)?.let { preparePolygonalShape(decodeGeoPackage(it, reader, srsId)) }

    private fun Cursor.readParcel(shape: PolygonalShape): Parcel {
        val polygons = shape.geometry.geographicPolygons(crs::geographic)
        val metrics = measurePolygons(polygons)
        return Parcel(
            key = ParcelKey(getString(1), version, getLong(0)),
            section = getString(2).orEmpty(),
            sheet = if (isNull(3)) null else getInt(3),
            number = getString(4).orEmpty(),
            annex = getString(5).orEmpty(),
            development = getString(6).orEmpty(),
            reference = getString(7).orEmpty(),
            areaSquareMeters = metrics.areaSquareMeters,
            perimeterMeters = metrics.perimeterMeters,
            coordinate = crs.geographic(shape.geometry.interiorPoint.coordinate),
            geometry = polygons,
            repaired = shape.repaired,
            sourceId = getString(8),
            label = getString(9),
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
