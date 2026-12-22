package com.diaznet.osmandsmartcraft

import android.content.Context

class UnitPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("smartcraft", Context.MODE_PRIVATE)

    enum class TempUnit { CELSIUS, FAHRENHEIT }
    enum class PressureUnit { KPA, PSI, BAR }
    enum class FlowUnit { LPH, GPH }
    enum class OsmAndTarget { AUTO, OSMAND, OSMAND_PLUS }

    /** Volume and distance are not stored: they follow the fuel flow and efficiency units. */
    enum class VolumeUnit(val label: String) { LITRE("L"), US_GALLON("gal") }
    enum class DistanceUnit(val label: String) { KM("km"), NM("NM"), MILE("mi") }

    /** [label] is both the displayed unit and the stored pref value. */
    enum class EfficiencyUnit(val label: String) {
        KM_PER_L("km/L"), L_PER_100KM("L/100km"), NM_PER_L("NM/L"), L_PER_NM("L/NM"), MPG_US("mpg")
    }

    var tempUnit: TempUnit
        get() = if (prefs.getString("temp_unit", "C") == "F") TempUnit.FAHRENHEIT else TempUnit.CELSIUS
        set(v) = prefs.edit().putString("temp_unit", if (v == TempUnit.FAHRENHEIT) "F" else "C").apply()

    var pressureUnit: PressureUnit
        get() = when (prefs.getString("pressure_unit", "kPa")) {
            "PSI" -> PressureUnit.PSI
            "bar" -> PressureUnit.BAR
            else -> PressureUnit.KPA
        }
        set(v) = prefs.edit().putString("pressure_unit", when (v) {
            PressureUnit.PSI -> "PSI"
            PressureUnit.BAR -> "bar"
            PressureUnit.KPA -> "kPa"
        }).apply()

    var flowUnit: FlowUnit
        get() = if (prefs.getString("flow_unit", "Lph") == "GPH") FlowUnit.GPH else FlowUnit.LPH
        set(v) = prefs.edit().putString("flow_unit", if (v == FlowUnit.GPH) "GPH" else "Lph").apply()

    var osmAndTarget: OsmAndTarget
        get() = when (prefs.getString("osmand_target", "auto")) {
            "osmand" -> OsmAndTarget.OSMAND
            "osmand_plus" -> OsmAndTarget.OSMAND_PLUS
            else -> OsmAndTarget.AUTO
        }
        set(v) = prefs.edit().putString("osmand_target", when (v) {
            OsmAndTarget.OSMAND -> "osmand"
            OsmAndTarget.OSMAND_PLUS -> "osmand_plus"
            OsmAndTarget.AUTO -> "auto"
        }).apply()

    var efficiencyUnit: EfficiencyUnit
        get() {
            val stored = prefs.getString("efficiency_unit", EfficiencyUnit.KM_PER_L.label)
            return EfficiencyUnit.entries.find { it.label == stored } ?: EfficiencyUnit.KM_PER_L
        }
        set(v) = prefs.edit().putString("efficiency_unit", v.label).apply()

    /** Usable tank capacity in litres, 0 when the user has not entered one. */
    var tankCapacityL: Float
        get() = prefs.getFloat("tank_capacity_l", 0f)
        set(v) = prefs.edit().putFloat("tank_capacity_l", v.coerceAtLeast(0f)).apply()

    /** Fuel volumes are shown in gallons whenever fuel flow is, so there is no separate setting. */
    val volumeUnit: VolumeUnit
        get() = if (flowUnit == FlowUnit.GPH) VolumeUnit.US_GALLON else VolumeUnit.LITRE

    /** Range follows the distance implied by the efficiency unit. */
    val distanceUnit: DistanceUnit
        get() = when (efficiencyUnit) {
            EfficiencyUnit.NM_PER_L, EfficiencyUnit.L_PER_NM -> DistanceUnit.NM
            EfficiencyUnit.MPG_US -> DistanceUnit.MILE
            EfficiencyUnit.KM_PER_L, EfficiencyUnit.L_PER_100KM -> DistanceUnit.KM
        }

    fun formatTemp(celsius: Float): Pair<String, String> = when (tempUnit) {
        TempUnit.CELSIUS -> "%.0f".format(celsius) to "°C"
        TempUnit.FAHRENHEIT -> "%.0f".format(celsius * 9f / 5f + 32f) to "°F"
    }

    fun formatPressure(kpa: Float): Pair<String, String> = when (pressureUnit) {
        PressureUnit.KPA -> "%.0f".format(kpa) to "kPa"
        PressureUnit.PSI -> "%.1f".format(kpa * 0.145038f) to "PSI"
        PressureUnit.BAR -> "%.2f".format(kpa / 100f) to "bar"
    }

    fun formatFlow(lph: Float): Pair<String, String> = when (flowUnit) {
        FlowUnit.LPH -> "%.2f".format(lph) to "L/h"
        FlowUnit.GPH -> "%.2f".format(lph * 0.264172f) to "gal/h"
    }

    fun formatEfficiency(kmPerL: Float?): Pair<String, String> {
        val unit = efficiencyUnit
        if (kmPerL == null) return "--" to unit.label
        val value = FuelEfficiency.convert(kmPerL, unit)
        val pattern = if (unit == EfficiencyUnit.NM_PER_L || unit == EfficiencyUnit.L_PER_NM) "%.2f" else "%.1f"
        return pattern.format(value) to unit.label
    }

    fun formatVolume(litres: Float?): Pair<String, String> {
        val unit = volumeUnit
        if (litres == null) return "--" to unit.label
        return "%.1f".format(FuelRange.convertVolume(litres, unit)) to unit.label
    }

    fun formatDistance(km: Float?): Pair<String, String> {
        val unit = distanceUnit
        if (km == null) return "--" to unit.label
        return "%.1f".format(FuelRange.convertDistance(km, unit)) to unit.label
    }
}
