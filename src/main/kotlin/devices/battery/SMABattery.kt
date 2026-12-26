package io.konektis.devices.battery
import com.digitalpetri.modbus.pdu.ReadInputRegistersRequest
import com.digitalpetri.modbus.pdu.ReadInputRegistersResponse
import com.digitalpetri.modbus.pdu.WriteMultipleRegistersRequest
import io.klogging.Klogging
import io.konektis.GlobalTimeSource
import io.konektis.ModbusTCPClient
import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Watt
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.kotlincrypto.bitops.endian.Endian

/** Minimal seam over the raw Modbus reads/writes SMABattery needs, so the guard is testable. */
interface BatteryModbus {
    suspend fun readInput(register: Int, count: Int): ReadInputRegistersResponse
    suspend fun writeRegisters(register: Int, count: Int, values: ByteArray)
    fun close() {}
}

private class RealBatteryModbus(host: String, port: Int) : BatteryModbus {
    private val client = ModbusTCPClient(host, port)

    override suspend fun readInput(register: Int, count: Int): ReadInputRegistersResponse =
        client.withClient { it.readInputRegisters(3, ReadInputRegistersRequest(register, count)) }

    override suspend fun writeRegisters(register: Int, count: Int, values: ByteArray) {
        client.withClient { it.writeMultipleRegisters(3, WriteMultipleRegistersRequest(register, count, values)) }
    }

    override fun close() = client.close()
}

class SMABattery(private val modbus: BatteryModbus) : Klogging, Battery {
    constructor(host: String, port: Int = 502) : this(RealBatteryModbus(host, port))

    private var internalState: DeviceUpdate<BatteryState>? = null
    private val mutex = Mutex()
    /** Who steers the battery, as far as this driver knows. */
    private enum class Steering { Ours, Inverters, Unknown }
    /** Unknown after a start: the server before this one may have stopped while it was steering. */
    private var steering = Steering.Unknown
    private var lastTarget: Watt? = null
    private val POWER_EPSILON = Watt(25)

    // State of charge percentage (0-100), U32, unit-id 3. Verify scaling against SMA docs.
    private val MODBUS_INPUT_REGISTER_CURRENT_BATTERY_CAPACITY = 30845
    // Current charging power into battery, W, U32
    private val MODBUS_INPUT_REGISTER_CURRENT_BATTERY_CHARGE = 31393
    // Current discharging power from battery, W, U32
    private val MODBUS_INPUT_REGISTER_CURRENT_BATTERY_DISCHARGE = 31395
    // Target charge/discharge power, S32, W. NOTE: this register uses the OPPOSITE sign of our Watt
    // convention — on this SMA inverter a positive setpoint DISCHARGES and a negative one CHARGES.
    // setChargingPower() negates at the write boundary. (Confirmed on hardware.)
    private val MODBUS_OUTPUT_REGISTER_CHARGING_POWER = 40149
    // Write 802 to enable Modbus power control; write 803 to hand control back to the inverter
    private val MODBUS_OUTPUT_REGISTER_CHARGING_CONTROL = 40151

    /**
     * An unsigned 32-bit register. SMA answers 0xFFFFFFFF (or 0x80000000, for signed ones) when it has no
     * value; that must fail the read, not become a reading.
     */
    private suspend fun read(register: Int, what: String): UInt {
        val value = Endian.Big.intFrom(modbus.readInput(register, 2).registers, 0).toUInt()
        check(value != NO_VALUE_U32 && value != NO_VALUE_S32) { "The battery has no value for its $what" }
        return value
    }

    override suspend fun setChargingPower(power: Watt) {
        mutex.withLock {
            if (steering != Steering.Ours) {
                // The write may arrive although its answer doesn't, so until then nobody knows who steers.
                steering = Steering.Unknown
                val enable = ByteArray(4).also { Endian.Big.pack(802, it, 0) }
                modbus.writeRegisters(MODBUS_OUTPUT_REGISTER_CHARGING_CONTROL, 2, enable)
                steering = Steering.Ours
            } else {
                val last = lastTarget
                if (last != null && (power - last).absolute <= POWER_EPSILON) return@withLock
            }
            // Negate: register 40149 is + = discharge, - = charge, opposite of our Watt convention
            // (+ = charge, - = discharge). lastTarget stays in our convention for the epsilon check.
            val target = ByteArray(4).also { Endian.Big.pack(-power.value, it, 0) }
            lastTarget = null // the same goes for the target
            modbus.writeRegisters(MODBUS_OUTPUT_REGISTER_CHARGING_POWER, 2, target)
            lastTarget = power
        }
    }

    override suspend fun releaseToInverter(): Boolean {
        return mutex.withLock {
            if (steering == Steering.Inverters) return@withLock false
            val disable = ByteArray(4).also { Endian.Big.pack(803, it, 0) }
            modbus.writeRegisters(MODBUS_OUTPUT_REGISTER_CHARGING_CONTROL, 2, disable)
            steering = Steering.Inverters
            lastTarget = null
            true
        }
    }

    override fun close() = modbus.close()

    override suspend fun update() {
        mutex.withLock {
            internalState = DeviceUpdate(GlobalTimeSource.source.markNow(), getInternalState())
            logger.trace { "SMABattery: $internalState" }
        }
    }

    override suspend fun getState(): DeviceUpdate<BatteryState>? {
        mutex.withLock {
            return internalState
        }
    }

    private suspend fun getInternalState(): BatteryState {
        val soc = read(MODBUS_INPUT_REGISTER_CURRENT_BATTERY_CAPACITY, "charge")
        check(soc <= 100u) { "The battery reports a charge of $soc %" }
        val charging = read(MODBUS_INPUT_REGISTER_CURRENT_BATTERY_CHARGE, "charging power")
        val discharging = read(MODBUS_INPUT_REGISTER_CURRENT_BATTERY_DISCHARGE, "discharging power")
        return BatteryState(soc.toUShort(), Watt(charging.toInt() - discharging.toInt()))
    }

    private companion object {
        const val NO_VALUE_U32 = 0xFFFFFFFFu
        const val NO_VALUE_S32 = 0x80000000u
    }
}
