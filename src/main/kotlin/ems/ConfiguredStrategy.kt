package io.konektis.ems

import io.konektis.config.StrategyType
import io.konektis.devices.Watt

/**
 * The strategy named in the configuration, replaced as soon as [type] changes. A new one starts
 * without memory, so solar charging may take about a minute to start again.
 */
class ConfiguredStrategy(private val type: () -> StrategyType) : Strategy {
    private var currentType = type()
    private var current = create(currentType)

    private fun create(type: StrategyType): Strategy = when (type) {
        StrategyType.SurplusPriority -> SurplusPriorityStrategy()
        StrategyType.SimpleGridCompensation -> SimpleGridCompensationStrategy()
    }

    private fun live(): Strategy {
        val wanted = type()
        if (wanted != currentType) {
            current = create(wanted)
            currentType = wanted
        }
        return current
    }

    override val usesSolarSurplus get() = live().usesSolarSurplus
    override fun decide(snapshot: WorldSnapshot) = live().decide(snapshot)
    override fun decideDegraded(gridPower: Watt, batteryPower: Watt) = live().decideDegraded(gridPower, batteryPower)
}
