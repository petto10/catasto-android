package it.catastoitalia.survey

import org.json.JSONArray
import org.json.JSONObject

internal fun SurveyParcel.encode(): String = JSONObject()
    .put("code", cadastralCode)
    .put("municipality", municipality)
    .put("province", provinceCode)
    .put("section", section)
    .put("sheet", sheet)
    .put("parcel", parcel)
    .put("annex", annex)
    .put("development", development)
    .put("reference", reference)
    .put("source_version", sourceVersion)
    .put("source_fid", sourceFid)
    .put("latitude", latitude)
    .put("longitude", longitude)
    .put("geometry", geometryGeoJson)
    .put("area_m2", areaSquareMetres)
    .put("perimeter_m", perimeterMetres)
    .put("source_date", sourceDate)
    .put("source_built_at", sourceBuiltAt)
    .toString()

internal fun decodeParcel(text: String): SurveyParcel = JSONObject(text).run {
    SurveyParcel(
        cadastralCode = getString("code"),
        municipality = getString("municipality"),
        provinceCode = stringOrNull("province"),
        section = getString("section"),
        sheet = if (isNull("sheet")) null else getInt("sheet"),
        parcel = getString("parcel"),
        annex = getString("annex"),
        development = getString("development"),
        reference = getString("reference"),
        sourceVersion = getString("source_version"),
        sourceFid = getLong("source_fid"),
        latitude = doubleOrNull("latitude"),
        longitude = doubleOrNull("longitude"),
        geometryGeoJson = stringOrNull("geometry"),
        areaSquareMetres = doubleOrNull("area_m2"),
        perimeterMetres = doubleOrNull("perimeter_m"),
        sourceDate = stringOrNull("source_date"),
        sourceBuiltAt = stringOrNull("source_built_at"),
    )
}

internal fun SurveyFix.encode(): String = JSONObject()
    .put("latitude", latitude)
    .put("longitude", longitude)
    .put("accuracy_m", accuracyMetres)
    .put("at", timestampMillis)
    .put("assessment", assessment)
    .put("boundary_distance_m", boundaryDistanceMetres)
    .toString()

internal fun decodeFix(text: String): SurveyFix = JSONObject(text).run {
    SurveyFix(getDouble("latitude"), getDouble("longitude"), doubleOrNull("accuracy_m"), getLong("at"), stringOrNull("assessment"), doubleOrNull("boundary_distance_m"))
}

fun encodeOperatorProfile(profile: OperatorProfile): String = JSONObject()
    .put("fullName", profile.fullName)
    .put("qualification", profile.qualification)
    .put("organization", profile.organization)
    .put("office", profile.office)
    .put("employeeId", profile.employeeId)
    .put("registration", profile.registration)
    .put("contact", profile.contact)
    .toString()

fun decodeOperatorProfile(text: String): OperatorProfile = JSONObject(text).run {
    OperatorProfile(optString("fullName"), optString("qualification"), optString("organization"), optString("office"),
        optString("employeeId"), optString("registration"), optString("contact"))
}

private fun JSONObject.stringOrNull(key: String) = if (isNull(key)) null else getString(key)

private fun JSONObject.doubleOrNull(key: String) = if (isNull(key)) null else getDouble(key)

internal fun List<PhotoAssociationCorrection>.encodeCorrections(): String? = takeIf { it.isNotEmpty() }?.let { corrections ->
    JSONArray(corrections.map { correction ->
        JSONObject().put("id", correction.id)
            .put("previous_parcel", correction.previousParcel?.encode())
            .put("new_parcel", correction.newParcel.encode())
            .put("changed_at", correction.changedAtMillis)
    }).toString()
}

internal fun decodeCorrections(text: String): List<PhotoAssociationCorrection> = JSONArray(text).let { array ->
    List(array.length()) { index ->
        array.getJSONObject(index).run {
            PhotoAssociationCorrection(getString("id"), stringOrNull("previous_parcel")?.let(::decodeParcel),
                decodeParcel(getString("new_parcel")), getLong("changed_at"))
        }
    }
}
