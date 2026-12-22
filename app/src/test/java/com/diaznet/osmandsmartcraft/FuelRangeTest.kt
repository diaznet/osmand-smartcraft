package com.diaznet.osmandsmartcraft

import com.diaznet.osmandsmartcraft.UnitPrefs.DistanceUnit
import com.diaznet.osmandsmartcraft.UnitPrefs.VolumeUnit
import org.junit.Assert.*
import org.junit.Test

class FuelRangeTest {

    @Test
    fun `litres remaining is capacity times level`() {
        assertEquals(75f, FuelRange.litresRemaining(100f, 75f)!!, 0.001f)
        assertEquals(22.5f, FuelRange.litresRemaining(90f, 25f)!!, 0.001f)
    }

    @Test
    fun `unset capacity returns null`() {
        assertNull(FuelRange.litresRemaining(0f, 75f))
        assertNull(FuelRange.litresRemaining(-10f, 75f))
    }

    @Test
    fun `missing or zero level returns null`() {
        // 0 % means "no reading yet" rather than a truly empty tank.
        assertNull(FuelRange.litresRemaining(100f, null))
        assertNull(FuelRange.litresRemaining(100f, 0f))
    }

    @Test
    fun `level above 100 percent is clamped`() {
        assertEquals(100f, FuelRange.litresRemaining(100f, 110f)!!, 0.001f)
    }

    @Test
    fun `range is litres times efficiency`() {
        // 50 L at 3 km/L = 150 km
        assertEquals(150f, FuelRange.rangeKm(50f, 3f)!!, 0.001f)
    }

    @Test
    fun `range is null without fuel or efficiency`() {
        assertNull(FuelRange.rangeKm(null, 3f))
        assertNull(FuelRange.rangeKm(50f, null))
        assertNull(FuelRange.rangeKm(50f, 0f))
        assertNull(FuelRange.rangeKm(50f, -1f))
    }

    @Test
    fun `volume converts to US gallons`() {
        assertEquals(10f, FuelRange.convertVolume(37.85412f, VolumeUnit.US_GALLON), 0.001f)
        assertEquals(37.85412f, FuelRange.convertVolume(37.85412f, VolumeUnit.LITRE), 0.001f)
    }

    @Test
    fun `volume round trips through litres`() {
        val litres = FuelRange.toLitres(25f, VolumeUnit.US_GALLON)
        assertEquals(94.635f, litres, 0.01f)
        assertEquals(25f, FuelRange.convertVolume(litres, VolumeUnit.US_GALLON), 0.001f)
        assertEquals(25f, FuelRange.toLitres(25f, VolumeUnit.LITRE), 0.001f)
    }

    @Test
    fun `distance converts to nautical miles and statute miles`() {
        assertEquals(1f, FuelRange.convertDistance(1.852f, DistanceUnit.NM), 0.001f)
        assertEquals(1f, FuelRange.convertDistance(1.609344f, DistanceUnit.MILE), 0.001f)
        assertEquals(10f, FuelRange.convertDistance(10f, DistanceUnit.KM), 0.001f)
    }
}
