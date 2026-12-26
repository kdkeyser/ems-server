package io.konektis.devices

import kotlin.time.ComparableTimeMark

data class Watt(val value: Int)
data class Volt(val value: UInt)
data class Ampere(val value: Int)

data class DeviceUpdate<T>(val collectedAt: ComparableTimeMark, val update: T)


/** What every driver offers: [update] reads the device now, [getState] hands out the last reading. */
interface Device<S> {
    suspend fun update()
    suspend fun getState(): DeviceUpdate<S>?

    /** Ends the connection for good; called when the configuration replaces this driver. */
    fun close() {}
}
