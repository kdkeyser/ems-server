package io.konektis.ems

import io.konektis.devices.Volt
import io.konektis.devices.Watt

/** An [EMSState] from plain numbers of watts, for tests that are about storing or showing readings. */
fun emsStateOf(
    gridPower: Int?, gridVoltage: Int?, chargerPower: Int?, heatpumpPower: Int?, solarPower: Int?, batteryPower: Int?,
    batteryCharge: Int?,
) = EMSState(
    gridPower?.let(::Watt), gridVoltage?.let { Volt(it.toUInt()) }, chargerPower?.let(::Watt), heatpumpPower?.let(::Watt),
    solarPower?.let(::Watt), batteryPower?.let(::Watt), batteryCharge,
)
