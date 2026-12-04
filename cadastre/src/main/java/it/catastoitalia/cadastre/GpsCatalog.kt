package it.catastoitalia.cadastre

import org.locationtech.jts.geom.Coordinate as JtsCoordinate
import org.locationtech.jts.io.WKBReader
import java.io.Closeable
import java.io.File

class GpsCatalog(file: File) : Closeable {
    private val database = readOnlyDatabase(file)

    fun candidates(coordinate: Coordinate, radiusMeters: Double): List<MunicipalityMatch> {
        val nativePoint = JtsCoordinate(coordinate.longitude, coordinate.latitude)
        val bounds = searchEnvelope(coordinate, radiusMeters) { JtsCoordinate(it.longitude, it.latitude) }
        val geographic: (JtsCoordinate) -> Coordinate = { Coordinate(it.x, it.y) }
        val metric = LocalMetric(coordinate)
        val reader = WKBReader(geometryFactory)
        return database.rawQuery(
            """SELECT m.cadastral_code, m.admin_istat_code, COALESCE(m.admin_name, m.name),
                      m.admin_cadastral_code, m.istat_code, m.geom
               FROM municipality_rtree r JOIN municipalities m ON m.id = r.id
               WHERE r.minx <= ? AND r.maxx >= ? AND r.miny <= ? AND r.maxy >= ?""",
            bounds.rTreeArguments(),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val shape = reader.read(cursor.getBlob(5))
                    val match = testLocation(shape, nativePoint, metric, geographic)
                    if (match.distanceMeters <= radiusMeters) {
                        add(
                            MunicipalityMatch(
                                cadastralCode = cursor.getString(0),
                                adminCode = cursor.getString(1),
                                adminName = cursor.getString(2),
                                adminCadastralCode = cursor.getString(3),
                                contains = match.contains,
                                distanceMeters = match.distanceMeters,
                                distanceToBoundaryMeters = match.distanceToBoundaryMeters,
                                historicalIstatCode = cursor.getString(4),
                            ),
                        )
                    }
                }
            }
        }.sortedWith(compareBy({ !it.contains }, { it.distanceMeters }, { it.adminName }))
    }

    override fun close() = database.close()
}
