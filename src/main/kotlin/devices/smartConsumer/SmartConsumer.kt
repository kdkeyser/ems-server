package io.konektis.devices.smartConsumers

import io.konektis.devices.Device
import io.konektis.devices.Watt

/** What the EMS asks of the heat pump. There is deliberately no "off": it must always be able to heat the house. */
sealed interface ConsumeMode {
    /** Follows its own settings and schedule. */
    data object Normal : ConsumeMode
    /** Heats the hot water further than needed now, with at most [limit]. */
    data class StoreHeat(val limit: Watt) : ConsumeMode
}

data class SmartConsumerState(val power: Watt)

interface SmartConsumer : Device<SmartConsumerState> {
    suspend fun setConsumeMode(consumeMode: ConsumeMode)
}
