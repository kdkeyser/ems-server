package io.konektis

import com.digitalpetri.modbus.pdu.ReadInputRegistersRequest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class ModbusTCPClientTest {

    @Test fun `constructor performs no network IO`() {
        // 203.0.113.1 is TEST-NET-3 (unroutable). With lazy connect the constructor returns
        // immediately; an eager connect would block until the TCP timeout or throw. This is what
        // lets the server start while inverters are offline.
        val elapsed = measureTime { ModbusTCPClient("203.0.113.1") }
        assertTrue(elapsed < 2.seconds, "constructor took $elapsed — is it connecting eagerly?")
    }

    private suspend fun ModbusTCPClient.read(): Int =
        withClient { it.readInputRegisters(3, ReadInputRegistersRequest(1, 1)) }.registers[1].toInt()

    @Test fun `an unreachable device fails quickly every time`() = runBlocking<Unit> {
        val port = FakeModbusDevice().use { it.port } // closed again, so connections are refused
        val client = ModbusTCPClient("127.0.0.1", port)
        val elapsed = measureTime { repeat(5) { assertFails { client.read() } } }
        assertTrue(elapsed < 2.seconds, "5 attempts took $elapsed: does each wait longer than the one before?")
    }

    @Test fun `a device that does not answer at all fails within a few seconds`() = runBlocking<Unit> {
        val client = ModbusTCPClient("203.0.113.1")
        repeat(2) {
            val elapsed = measureTime { assertFails { client.read() } }
            assertTrue(elapsed < 3.seconds, "attempt ${it + 1} took $elapsed")
        }
    }

    @Test fun `a device that comes back is used at the next attempt`() = runBlocking<Unit> {
        val first = FakeModbusDevice()
        val client = ModbusTCPClient("127.0.0.1", first.port)
        assertEquals(42, client.read())
        first.close()
        repeat(3) { assertFails { client.read() } }
        FakeModbusDevice(first.port).use {
            val elapsed = measureTime { assertEquals(42, client.read()) }
            assertTrue(elapsed < 1.seconds, "took $elapsed")
            repeat(3) { assertEquals(42, client.read()) }
        }
    }

    @Test fun `a closed client drops its connection and doesn't open a new one`() = runBlocking<Unit> {
        FakeModbusDevice().use { device ->
            val client = ModbusTCPClient("127.0.0.1", device.port)
            assertEquals(42, client.read())
            client.close()
            assertFails { client.read() }
            repeat(50) { if ("closed" in device.events) return@use else Thread.sleep(20) }
            throw AssertionError("connection still open")
        }
    }
}
