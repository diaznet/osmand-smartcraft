package com.diaznet.osmandsmartcraft

/**
 * Fuel remaining and range, derived from the tank level reported by the engine, the
 * user-entered tank capacity and the fuel efficiency.
 *
 * Base units are litres and km; [UnitPrefs] maps them to the display units.
 */
object FuelRange {

    /** Levels at or below this are treated as "no reading yet" rather than an empty tank. */
    const val MIN_LEVEL_PCT = 0.1f

    const val LITRES_PER_US_GALLON = 3.785412f
    const val KM_PER_NM = 1.852f
    const val KM_PER_MILE = 1.609344f

    /**
     * Litres left in the tank, or null when the capacity is unset (≤ 0) or the engine has
     * not reported a usable level yet.
     */
    fun litresRemaining(tankCapacityL: Float, fuelLevelPct: Float?): Float? {
        if (tankCapacityL <= 0f) return null
        if (fuelLevelPct == null || fuelLevelPct < MIN_LEVEL_PCT) return null
        return tankCapacityL * fuelLevelPct.coerceAtMost(100f) / 100f
    }

    /** Distance still coverable at the given efficiency, in km. */
    fun rangeKm(litresRemaining: Float?, kmPerL: Float?): Float? {
        if (litresRemaining == null || kmPerL == null || kmPerL <= 0f) return null
        return litresRemaining * kmPerL
    }

    fun convertVolume(litres: Float, unit: UnitPrefs.VolumeUnit): Float = when (unit) {
        UnitPrefs.VolumeUnit.LITRE -> litres
        UnitPrefs.VolumeUnit.US_GALLON -> litres / LITRES_PER_US_GALLON
    }

    fun toLitres(value: Float, unit: UnitPrefs.VolumeUnit): Float = when (unit) {
        UnitPrefs.VolumeUnit.LITRE -> value
        UnitPrefs.VolumeUnit.US_GALLON -> value * LITRES_PER_US_GALLON
    }

    fun convertDistance(km: Float, unit: UnitPrefs.DistanceUnit): Float = when (unit) {
        UnitPrefs.DistanceUnit.KM -> km
        UnitPrefs.DistanceUnit.NM -> km / KM_PER_NM
        UnitPrefs.DistanceUnit.MILE -> km / KM_PER_MILE
    }
}
