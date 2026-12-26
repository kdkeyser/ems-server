package io.konektis.devices.Heatpump

import com.digitalpetri.modbus.pdu.ReadInputRegistersRequest
import com.digitalpetri.modbus.pdu.ReadInputRegistersResponse
import com.digitalpetri.modbus.pdu.WriteSingleRegisterRequest
import io.klogging.Klogging
import io.konektis.GlobalTimeSource
import io.konektis.ModbusTCPClient
import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Watt
import io.konektis.devices.smartConsumers.ConsumeMode
import io.konektis.devices.smartConsumers.SmartConsumer
import io.konektis.devices.smartConsumers.SmartConsumerState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import org.kotlincrypto.bitops.endian.Endian

// Daikin HomeHub installer reference guide 4P744838-1E, 9.2 and 9.3. Its register numbers start at 1, the
// addresses here at 0: its register 56 is address 55.

// Input register: power used by the heat pump
private const val MODBUS_INPUT_REGISTER_CURRENT_TOTAL_POWER: Int = 50
// Holding register: Smart Grid operation mode
private const val MODBUS_HOLDING_REGISTER_SMART_GRID: Int = 55
// Holding register: power limit while storing heat in "recommended on"
private const val MODBUS_HOLDING_REGISTER_STORING_LIMIT: Int = 56

// Never use 1: that is FORCED OFF, and the house gets cold.
private const val FREE_RUNNING = 0
private const val RECOMMENDED_ON = 2

/** Power is sent and read in units of 10 W. */
private const val WATTS_PER_UNIT = 10
/** From here on, a value means "unsupported", "unavailable" or "not loaded yet". */
private const val FIRST_NO_VALUE_CODE = 32765
/** Daikin advises to repeat the state now and then, because a change may get lost between hub and heat pump. */
private val REPEAT_AFTER = 5.minutes

/** Minimal seam over the raw Modbus ops, so the write logic is testable. */
interface HeatpumpModbus {
    suspend fun readInput(register: Int, count: Int): ReadInputRegistersResponse
    suspend fun writeHolding(register: Int, value: Int)
    fun close() {}
}

private class RealHeatpumpModbus(host: String) : HeatpumpModbus {
    private val client = ModbusTCPClient(host)

    override suspend fun readInput(register: Int, count: Int): ReadInputRegistersResponse =
        client.withClient { it.readInputRegisters(1, ReadInputRegistersRequest(register, count)) }

    override suspend fun writeHolding(register: Int, value: Int) {
        client.withClient { it.writeSingleRegister(1, WriteSingleRegisterRequest(register, value)) }
    }

    override fun close() = client.close()
}

class DaikinHeatpump(
    private val modbus: HeatpumpModbus,
    private val time: TimeSource = GlobalTimeSource.source,
) : Klogging, SmartConsumer {
    constructor(host: String) : this(RealHeatpumpModbus(host))

    private var internalState: DeviceUpdate<SmartConsumerState>? = null
    private val mutex = Mutex()
    /** The last request that arrived, and when. */
    private var lastRequest: Pair<ConsumeMode, TimeMark>? = null

    override fun close() = modbus.close()

    override suspend fun update() {
        mutex.withLock {
            internalState = DeviceUpdate(GlobalTimeSource.source.markNow(), readState())
            logger.trace { "DaikinHeatpump: $internalState" }
        }
    }

    override suspend fun getState(): DeviceUpdate<SmartConsumerState>? {
        mutex.withLock {
            return internalState
        }
    }

    override suspend fun setConsumeMode(consumeMode: ConsumeMode) {
        mutex.withLock {
            lastRequest?.let { (mode, at) -> if (mode == consumeMode && at.elapsedNow() < REPEAT_AFTER) return@withLock }
            lastRequest = null // unknown if a write below fails
            when (consumeMode) {
                ConsumeMode.Normal -> modbus.writeHolding(MODBUS_HOLDING_REGISTER_SMART_GRID, FREE_RUNNING)
                is ConsumeMode.StoreHeat -> {
                    // The limit first: it must be in place before the heat pump starts.
                    modbus.writeHolding(MODBUS_HOLDING_REGISTER_STORING_LIMIT, consumeMode.limit.value / WATTS_PER_UNIT)
                    modbus.writeHolding(MODBUS_HOLDING_REGISTER_SMART_GRID, RECOMMENDED_ON)
                }
            }
            lastRequest = consumeMode to time.markNow()
        }
    }

    private suspend fun readState(): SmartConsumerState {
        val result = modbus.readInput(MODBUS_INPUT_REGISTER_CURRENT_TOTAL_POWER, 1)
        val value = Endian.Big.shortFrom(result.registers, 0).toInt()
        check(value < FIRST_NO_VALUE_CODE) { "The HomeHub has no power reading (code $value)" }
        return SmartConsumerState(Watt(value * WATTS_PER_UNIT))
    }
}
