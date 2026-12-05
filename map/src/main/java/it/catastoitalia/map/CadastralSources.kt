package it.catastoitalia.map

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.coalesce
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.length
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.toString as stringValue
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textLetterSpacing
import org.maplibre.android.style.layers.PropertyFactory.textOpacity
import org.maplibre.android.style.layers.PropertyFactory.textPadding
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.VectorSource

internal data class CadastralDisplay(
    val visible: Boolean,
    val opacity: Float,
    val showParcels: Boolean,
    val showSheets: Boolean,
    val showLabels: Boolean,
)

internal class CadastralSources(private val style: Style, private val dark: Boolean, private val satellite: Boolean) {
    private val attached = mutableMapOf<String, AttachedPackage>()
    private var display: CadastralDisplay? = null
    private var packages: List<MapPackage> = emptyList()

    fun update(visiblePackages: List<MapPackage>, display: CadastralDisplay) {
        if (packages == visiblePackages && this.display == display) return
        val desired = visiblePackages.associateBy(MapPackage::key)
        val iterator = attached.iterator()
        for ((key, current) in iterator) {
            if (desired[key] != current.pkg) {
                current.remove(style)
                iterator.remove()
            } else if (this.display != display) {
                current.update(display)
            }
        }
        for (pkg in desired.values) {
            if (pkg.key in attached) continue
            val firstSheet = attached.values.firstOrNull()?.sheet?.id ?: SELECTION_ANCHOR
            val layers = attach(pkg, firstSheet)
            layers.update(display)
            attached[pkg.key] = layers
        }
        this.display = display
        packages = visiblePackages
    }

    private fun attach(pkg: MapPackage, firstSheet: String): AttachedPackage {
        val id = "cat-${pkg.key}"
        val outline = LineLayer("$id-parcel-casing", id).withSourceLayer("particelle").withProperties(
            lineColor("#493807"), lineWidth(interpolate(linear(), zoom(), stop(13, 1.15), stop(19, 3.1))),
        ).apply { minZoom = 13f }
        val line = LineLayer("$id-parcels", id).withSourceLayer("particelle").withProperties(
            lineColor("#ffe368"), lineWidth(interpolate(linear(), zoom(), stop(13, 0.72), stop(19, 1.8))),
        ).apply { minZoom = 13f }
        val sheet = LineLayer("$id-sheets", id).withSourceLayer("fogli").withProperties(
            lineColor(if (dark || satellite) "#f8b147" else "#824b11"),
            lineWidth(interpolate(linear(), zoom(), stop(12, 1.6), stop(19, 2.8))),
            lineDasharray(arrayOf(4f, 2f)),
        ).apply { minZoom = 12f }
        val label = parcelLabels(id)
        style.addSource(VectorSource(id, pkg.file.pmtilesUri()))
        style.addLayerBelow(outline, firstSheet)
        style.addLayerBelow(line, firstSheet)
        style.addLayerBelow(sheet, SELECTION_ANCHOR)
        style.addLayerBelow(label, GPS_MEASUREMENT_ANCHOR)
        return AttachedPackage(pkg, id, outline, line, sheet, label)
    }

    private fun parcelLabels(id: String): SymbolLayer {
        val label = stringValue(coalesce(get("LABEL"), literal("")))
        val number = stringValue(coalesce(get("catasto_particella"), literal("")))
        val value = switchCase(eq(label, ""), number, label)
        val darkBasemap = dark || satellite
        return SymbolLayer("$id-labels", id).withSourceLayer("particelle").withProperties(
            symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
            symbolSortKey(length(value)),
            textField(value),
            textFont(arrayOf("Noto Sans Bold")),
            textSize(interpolate(linear(), zoom(), stop(15, 11), stop(17, 14), stop(19, 17))),
            textLetterSpacing(0.02f),
            textPadding(3f),
            textAllowOverlap(false),
            textColor(if (darkBasemap) "#fff5c3" else "#271e05"),
            textHaloColor(if (darkBasemap) "#19190e" else "#fffbde"),
            textHaloWidth(1.65f),
        ).apply { minZoom = 15f }
    }

    private data class AttachedPackage(
        val pkg: MapPackage,
        val sourceId: String,
        val outline: LineLayer,
        val line: LineLayer,
        val sheet: LineLayer,
        val label: SymbolLayer,
    ) {
        fun update(display: CadastralDisplay) {
            val parcels = visibility(layerVisibility(display.visible && display.showParcels))
            outline.setProperties(parcels, lineOpacity(display.opacity * 0.83f))
            line.setProperties(parcels, lineOpacity(display.opacity))
            sheet.setProperties(visibility(layerVisibility(display.visible && display.showSheets)), lineOpacity(display.opacity))
            label.setProperties(visibility(layerVisibility(display.visible && display.showLabels)), textOpacity(display.opacity))
        }

        fun remove(style: Style) {
            style.removeLayer(label.id)
            style.removeLayer(sheet.id)
            style.removeLayer(line.id)
            style.removeLayer(outline.id)
            style.removeSource(sourceId)
        }
    }
}

private fun layerVisibility(show: Boolean) = if (show) Property.VISIBLE else Property.NONE
private const val SELECTION_ANCHOR = "selection-fill"
private const val GPS_MEASUREMENT_ANCHOR = "measurement-area"
