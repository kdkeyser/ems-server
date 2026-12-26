package io.konektis.ems

import io.konektis.devices.Volt
import io.konektis.devices.Watt
import io.konektis.devices.charger.ChargerConnection

data class EMSState(
    val gridPower: Watt?,
    val gridVoltage: Volt?,
    val chargerPower: Watt?,
    val heatpumpPower: Watt?,
    /** Positive while producing, unlike the others. */
    val solarPower: Watt?,
    val batteryPower: Watt?,
    val batteryCharge: Int?,
    val chargerConnection: ChargerConnection? = null,
    val carCharge: Int? = null,
)
