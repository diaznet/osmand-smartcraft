package com.diaznet.osmandsmartcraft

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import net.osmand.aidl.IOsmAndAidlInterface
import net.osmand.aidl.mapwidget.AMapWidget
import net.osmand.aidl.mapwidget.AddMapWidgetParams
import net.osmand.aidl.mapwidget.RemoveMapWidgetParams
import net.osmand.aidl.mapwidget.UpdateMapWidgetParams

class OsmAndBridge(private val context: Context) {

    companion object {
        const val OSMAND_PACKAGE_FREE = "net.osmand"
        const val OSMAND_PACKAGE_PLUS = "net.osmand.plus"
        private const val AIDL_ACTION = "net.osmand.aidl.OsmandAidlService"

        /** Widget title; calculated (derived) metrics get an "(est.)" suffix. */
        fun menuTitle(title: String, derived: Boolean): String = if (derived) "$title (est.)" else title

        /** Widget value; calculated (derived) metrics get a "·" prefix, but the "--" placeholder is never prefixed. */
        fun displayText(text: String, derived: Boolean): String =
            if (derived && text.isNotBlank() && text != "--") "·$text" else text
    }

    private var osmAndApi: IOsmAndAidlInterface? = null
    private val unitPrefs = UnitPrefs(context)

    /** The resolved OsmAnd package currently in use (null until connect is called). */
    var resolvedPackage: String? = null
        private set

    @Volatile
    var connected = false
        private set

    /** False until OsmAnd has accepted every widget — see [registerWidgets]. */
    @Volatile
    var widgetsRegistered = false
        private set

    private var registrationAttempts = 0

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            osmAndApi = IOsmAndAidlInterface.Stub.asInterface(service)
            connected = true
            val flavor = if (resolvedPackage == OSMAND_PACKAGE_PLUS) "OsmAnd+" else "OsmAnd"
            log("Bound to $flavor service ($resolvedPackage)")
            registerWidgets()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            osmAndApi = null
            connected = false
            widgetsRegistered = false
            val flavor = if (resolvedPackage == OSMAND_PACKAGE_PLUS) "OsmAnd+" else "OsmAnd"
            log("Disconnected from $flavor")
        }
    }

    private fun log(msg: String) {
        SmartCraftService.log("AIDL", msg)
    }

    fun isOsmAndConnected(): Boolean = connected

    /**
     * Resolves which OsmAnd package to target based on user preference and installed apps.
     * AUTO: prefers OsmAnd+ if installed, falls back to free.
     */
    private fun resolvePackage(): String {
        return when (unitPrefs.osmAndTarget) {
            UnitPrefs.OsmAndTarget.OSMAND -> OSMAND_PACKAGE_FREE
            UnitPrefs.OsmAndTarget.OSMAND_PLUS -> OSMAND_PACKAGE_PLUS
            UnitPrefs.OsmAndTarget.AUTO -> {
                if (isPackageInstalled(OSMAND_PACKAGE_PLUS)) OSMAND_PACKAGE_PLUS
                else OSMAND_PACKAGE_FREE
            }
        }
    }

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun connect() {
        val pkg = resolvePackage()
        resolvedPackage = pkg
        widgetsRegistered = false
        registrationAttempts = 0
        val flavor = if (pkg == OSMAND_PACKAGE_PLUS) "OsmAnd+" else "OsmAnd"
        val mode = unitPrefs.osmAndTarget.name
        log("Target: $flavor ($pkg) [mode=$mode]")
        val bound = tryBind(pkg, serviceConnection)
        log("bindService($flavor) result: $bound")
    }

    /**
     * Attempts to bind to the OsmAnd AIDL service. The service class is always
     * net.osmand.aidl.OsmandAidlService regardless of which OsmAnd variant.
     */
    private fun tryBind(pkg: String, conn: ServiceConnection): Boolean {
        // Explicit component (most reliable)
        val serviceClass = "net.osmand.aidl.OsmandAidlService"
        val explicit = Intent().apply {
            component = android.content.ComponentName(pkg, serviceClass)
        }
        var bound = try { context.bindService(explicit, conn, Context.BIND_AUTO_CREATE) } catch (_: Exception) { false }
        if (bound) {
            log("Bound via component: $pkg/$serviceClass")
            return true
        }

        // Fallback: implicit intent with action
        val implicit = Intent(AIDL_ACTION).apply { setPackage(pkg) }
        bound = try { context.bindService(implicit, conn, Context.BIND_AUTO_CREATE) } catch (_: Exception) { false }
        if (bound) {
            log("Bound via action: $AIDL_ACTION")
            return true
        }

        log("FAILED to bind to $pkg (tried component + action)")
        return false
    }

    fun disconnect() {
        if (connected) {
            removeWidgets()
            context.unbindService(serviceConnection)
            connected = false
            widgetsRegistered = false
        }
    }

    fun connectAndRun(action: () -> Unit) {
        val pkg = resolvePackage()
        resolvedPackage = pkg
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                osmAndApi = IOsmAndAidlInterface.Stub.asInterface(service)
                connected = true
                action()
                context.unbindService(this)
                connected = false
            }
            override fun onServiceDisconnected(name: ComponentName?) { connected = false }
        }
        tryBind(pkg, conn)
    }

    fun clearAllWidgets() {
        widgetDefs.forEach { def ->
            try {
                val result = osmAndApi?.removeMapWidget(RemoveMapWidgetParams(def.id))
                log("removeWidget(${def.id}) = $result")
            } catch (_: Exception) {}
        }
        log("All widgets cleared")
    }

    private data class WidgetDef(val id: String, val title: String, val dayIcon: String, val nightIcon: String, val derived: Boolean = false)

    private val widgetDefs = listOf(
        WidgetDef("smartcraft_rpm", "RPM", "widget_obd_engine_speed_day", "widget_obd_engine_speed_night"),
        WidgetDef("smartcraft_temp", "Coolant Temp", "widget_obd_temperature_coolant_day", "widget_obd_temperature_coolant_night"),
        WidgetDef("smartcraft_voltage", "Voltage", "widget_obd_battery_voltage_day", "widget_obd_battery_voltage_night"),
        WidgetDef("smartcraft_fuel_flow", "Fuel Flow", "widget_obd_fuel_consumption_day", "widget_obd_fuel_consumption_night"),
        WidgetDef("smartcraft_fuel_level", "Fuel Level", "widget_obd_fuel_remaining_day", "widget_obd_fuel_remaining_night"),
        WidgetDef("smartcraft_oil_pressure", "Oil Pressure", "widget_obd_fuel_pressure_day", "widget_obd_fuel_pressure_night"),
        WidgetDef("smartcraft_runtime", "Engine Hours", "widget_obd_engine_runtime_day", "widget_obd_engine_runtime_night"),
        WidgetDef("smartcraft_fuel_used", "Fuel Used", "widget_obd_fuel_consumption_day", "widget_obd_fuel_consumption_night"),
        WidgetDef("smartcraft_gear", "Gear", "widget_obd_engine_speed_day", "widget_obd_engine_speed_night"),
        WidgetDef("smartcraft_block_pressure", "Block Pressure", "widget_obd_fuel_pressure_day", "widget_obd_fuel_pressure_night"),
        WidgetDef("smartcraft_oil_temp", "Oil Temp", "widget_obd_temperature_coolant_day", "widget_obd_temperature_coolant_night"),
        WidgetDef("smartcraft_seawater_temp", "Sea Temp", "widget_obd_temperature_coolant_day", "widget_obd_temperature_coolant_night"),
        WidgetDef("smartcraft_fuel_efficiency", "Fuel Efficiency", "widget_obd_fuel_consumption_day", "widget_obd_fuel_consumption_night", derived = true),
        WidgetDef("smartcraft_fuel_remaining", "Fuel Remaining", "widget_obd_fuel_remaining_day", "widget_obd_fuel_remaining_night", derived = true),
        WidgetDef("smartcraft_range", "Range", "widget_obd_fuel_consumption_day", "widget_obd_fuel_consumption_night", derived = true),
    )

    /**
     * OsmAnd rejects widget registration while its map screen does not exist, and binding with
     * BIND_AUTO_CREATE only starts its process — so a service started before OsmAnd was opened
     * would otherwise never get its widgets in, and every later update would return false.
     *
     * @return true when OsmAnd accepted every widget.
     */
    private fun registerWidgets(): Boolean {
        var accepted = 0
        widgetDefs.forEachIndexed { i, def ->
            try { osmAndApi?.removeMapWidget(RemoveMapWidgetParams(def.id)) } catch (_: Exception) {}
            val widget = AMapWidget(def.id, def.dayIcon, menuTitle(def.title, def.derived), def.dayIcon, def.nightIcon, displayText("--", def.derived), "", i + 1, null)
            try {
                if (osmAndApi?.addMapWidget(AddMapWidgetParams(widget)) == true) accepted++
            } catch (e: Exception) {
                log("FAILED addWidget ${def.id}: ${e.message}")
            }
        }
        registrationAttempts++
        widgetsRegistered = accepted == widgetDefs.size
        if (widgetsRegistered) {
            log("Registered ${widgetDefs.size} widgets (attempt $registrationAttempts)")
        } else {
            log("OsmAnd accepted $accepted/${widgetDefs.size} widgets (attempt $registrationAttempts) — " +
                "its map screen is probably not open yet, retrying")
        }
        return widgetsRegistered
    }

    /** Retries a registration that OsmAnd refused. Called periodically while the service runs. */
    fun ensureWidgetsRegistered() {
        if (!connected || widgetsRegistered) return
        registerWidgets()
    }

    private fun removeWidgets() {
        widgetDefs.forEach { def ->
            try { osmAndApi?.removeMapWidget(RemoveMapWidgetParams(def.id)) } catch (_: Exception) {}
        }
    }

    fun updateData(data: SmartCraftData) {
        if (!connected) return

        val (tempVal, tempUnit) = unitPrefs.formatTemp(data.coolantTempC)
        val (pressVal, pressUnit) = unitPrefs.formatPressure(data.oilPressureKpa)
        val (blockPressVal, blockPressUnit) = unitPrefs.formatPressure(data.blockPressureKpa)
        val (flowVal, flowUnit) = unitPrefs.formatFlow(data.fuelFlowLph)
        val (oilTempVal, oilTempUnit) = unitPrefs.formatTemp(data.oilTempC)
        val (seaTempVal, seaTempUnit) = unitPrefs.formatTemp(data.seawaterTempC)

        updateWidget("smartcraft_rpm", "${data.rpm}", "RPM", 1)
        updateWidget("smartcraft_temp", tempVal, tempUnit, 2)
        updateWidget("smartcraft_voltage", "%.1f".format(data.voltageV), "V", 3)
        updateWidget("smartcraft_fuel_flow", flowVal, flowUnit, 4)
        updateWidget("smartcraft_fuel_level", "%.0f".format(data.fuelLevelPct), "%", 5)
        updateWidget("smartcraft_oil_pressure", pressVal, pressUnit, 6)
        updateWidget("smartcraft_runtime", "${data.runtimeMin / 60}h", "", 7)
        updateWidget("smartcraft_fuel_used", "${data.fuelUsed}", "", 8)
        updateWidget("smartcraft_gear", gearText(data.gear), "", 9)
        updateWidget("smartcraft_block_pressure", blockPressVal, blockPressUnit, 10)
        updateWidget("smartcraft_oil_temp", oilTempVal, oilTempUnit, 11)
        updateWidget("smartcraft_seawater_temp", seaTempVal, seaTempUnit, 12)
    }

    /** Derived metric (fuel flow + GPS speed), pushed on its own timer rather than per BLE notification. */
    fun updateEfficiency(kmPerL: Float?) {
        if (!connected) return
        val (value, unit) = unitPrefs.formatEfficiency(kmPerL)
        updateWidget("smartcraft_fuel_efficiency", value, unit, 13)
    }

    /**
     * Derived metrics from the tank level, the configured capacity and [kmPerL].
     * Pushed on the same 1 s timer as the efficiency rather than per BLE notification.
     * [kmPerL] should be a longer-window average so the range does not blank out at idle.
     */
    fun updateFuelRemainingAndRange(fuelLevelPct: Float?, kmPerL: Float?) {
        if (!connected) return
        val litres = FuelRange.litresRemaining(unitPrefs.tankCapacityL, fuelLevelPct)
        val (fuelValue, fuelUnit) = unitPrefs.formatVolume(litres)
        updateWidget("smartcraft_fuel_remaining", fuelValue, fuelUnit, 14)
        val (rangeValue, rangeUnit) = unitPrefs.formatDistance(FuelRange.rangeKm(litres, kmPerL))
        updateWidget("smartcraft_range", rangeValue, rangeUnit, 15)
    }

    private fun gearText(raw: Int): String = when {
        raw == 0 -> "N"
        raw == 1 -> "F"
        raw == 2 -> "R"
        else -> raw.toString()
    }

    fun pushStale() {
        if (!connected) return
        widgetDefs.forEachIndexed { i, def ->
            updateWidget(def.id, "--", "", i + 1)
        }
    }

    private fun updateWidget(id: String, text: String, desc: String, order: Int) {
        val def = widgetDefs.find { it.id == id } ?: return
        val shown = displayText(text, def.derived)
        val widget = AMapWidget(id, def.dayIcon, menuTitle(def.title, def.derived), def.dayIcon, def.nightIcon, shown, desc, order, null)
        try {
            val result = osmAndApi?.updateMapWidget(UpdateMapWidgetParams(widget))
            // Log what the widget shows, so logs sent in for diagnosis match the screen.
            if (logCounter++ % 7 == 0) log("updateWidget($id)=$result text=$shown")
        } catch (e: android.os.DeadObjectException) {
            log("OsmAnd died, reconnecting...")
            connected = false
            widgetsRegistered = false
            osmAndApi = null
            reconnect()
        } catch (e: Exception) {
            log("FAILED update $id: ${e.message}")
        }
    }

    private fun reconnect() {
        try { context.unbindService(serviceConnection) } catch (_: Exception) {}
        connect()
    }

    private var logCounter = 0
}
