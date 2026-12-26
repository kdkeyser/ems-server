package io.konektis.devices

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.time.ComparableTimeMark

/**
 * Power. Positive is consuming or importing, negative is producing or exporting; solar is the exception and
 * is positive while it produces (see CLAUDE.md). In JSON it is a plain number.
 */
@Serializable
@JvmInline
value class Watt(val value: Int) : Comparable<Watt> {
    operator fun plus(other: Watt) = Watt(value + other.value)
    operator fun minus(other: Watt) = Watt(value - other.value)
    operator fun unaryMinus() = Watt(-value)
    operator fun div(divisor: Int) = Watt(value / divisor)
    /** The whole amps this is at [voltage], rounded down. */
    operator fun div(voltage: Volt) = Ampere(value / voltage.value.toInt())
    override fun compareTo(other: Watt) = value.compareTo(other.value)
    val absolute get() = Watt(abs(value))
    override fun toString() = "$value W"

    companion object { val ZERO = Watt(0) }
}

@Serializable
@JvmInline
value class Volt(val value: UInt) {
    override fun toString() = "$value V"
}

@Serializable
@JvmInline
value class Ampere(val value: Int) : Comparable<Ampere> {
    operator fun times(voltage: Volt) = Watt(value * voltage.value.toInt())
    override fun compareTo(other: Ampere) = value.compareTo(other.value)
    override fun toString() = "$value A"

    companion object { val ZERO = Ampere(0) }
}

/** Null when there is nothing to add up, or when any part of it is unknown. */
fun List<Watt?>.sumOrNull(): Watt? = if (isEmpty() || any { it == null }) null else Watt(sumOf { it!!.value })

data class DeviceUpdate<T>(val collectedAt: ComparableTimeMark, val update: T)


/** What every driver offers: [update] reads the device now, [getState] hands out the last reading. */
interface Device<S> {
    suspend fun update()
    suspend fun getState(): DeviceUpdate<S>?

    /** Ends the connection for good; called when the configuration replaces this driver. */
    fun close() {}
}
