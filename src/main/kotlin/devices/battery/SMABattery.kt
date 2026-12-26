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
    private var lastTarget: Int? = null
    private val POWER_EPSILON_W = 25

    // State of charge percentage (0-100), U32, unit-id 3. Verify scaling against SMA docs.
    private val MODBUS_INPUT_REGISTER_CURRENT_BATTERY_CAPACITY = 30845
    // Total energy charged to battery over its lifetime, Wh (not SoC — do not use for charge %)
    private val MODBUS_INPUT_REGISTER_BATTERY_CHARGE = 31397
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

    private suspend fun getCharge(): ULong {
        val result = modbus.readInput(MODBUS_INPUT_REGISTER_BATTERY_CHARGE, 4)
        return Endian.Big.longFrom(result.registers, 0).toULong()
    }

    private suspend fun getCurrentCharge(): UInt {
        val result = modbus.readInput(MODBUS_INPUT_REGISTER_CURRENT_BATTERY_CHARGE, 2)
        return Endian.Big.intFrom(result.registers, 0).toUInt()
    }

    private suspend fun getCurrentDischarge(): UInt {
        val result = modbus.readInput(MODBUS_INPUT_REGISTER_CURRENT_BATTERY_DISCHARGE, 2)
        return Endian.Big.intFrom(result.registers, 0).toUInt()
    }

    private suspend fun getCapacity(): UInt {
        val result = modbus.readInput(MODBUS_INPUT_REGISTER_CURRENT_BATTERY_CAPACITY, 2)
        return Endian.Big.intFrom(result.registers, 0).toUInt()
    }

    override suspend fun setChargingPower(power: Watt) {
        mutex.withLock {
            if (steering != Steering.Ours) {
                val enable = ByteArray(4).also { Endian.Big.pack(802, it, 0) }
                modbus.writeRegisters(MODBUS_OUTPUT_REGISTER_CHARGING_CONTROL, 2, enable)
                steering = Steering.Ours
            } else {
                val last = lastTarget
                if (last != null && kotlin.math.abs(power.value - last) <= POWER_EPSILON_W) return@withLock
            }
            // Negate: register 40149 is + = discharge, - = charge, opposite of our Watt convention
            // (+ = charge, - = discharge). lastTarget stays in our convention for the epsilon check.
            val target = ByteArray(4).also { Endian.Big.pack(-power.value, it, 0) }
            modbus.writeRegisters(MODBUS_OUTPUT_REGISTER_CHARGING_POWER, 2, target)
            lastTarget = power.value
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

    suspend fun getInternalState(): BatteryState {
        val soc = getCapacity()                          // SoC percent (0-100) from register 30845
        val charging = getCurrentCharge()                // charging power W from register 31393
        val discharging = getCurrentDischarge()          // discharging power W from register 31395
        val netPower = charging.toInt() - discharging.toInt()
        return BatteryState(soc.toUShort(), Watt(netPower))
    }
}
