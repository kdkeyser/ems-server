package io.konektis

import io.konektis.config.ConfigSchemaBuilder
import io.konektis.config.ConfigService
import io.konektis.devices.DeviceUpdate
import io.konektis.devices.Volt
import io.konektis.devices.Watt
import io.konektis.devices.World
import io.konektis.devices.battery.Battery
import io.konektis.devices.battery.BatteryState
import io.konektis.devices.charger.Charger
import io.konektis.devices.charger.ChargerConnection
import io.konektis.devices.charger.ChargerState
import io.konektis.devices.grid.Grid
import io.konektis.devices.grid.GridState
import io.konektis.devices.smartConsumers.SmartConsumer
import io.konektis.devices.solar.Solar
import io.konektis.devices.solar.SolarState
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/** The exact JSON that installed phone apps and scripts read. Internal types may change, this may not. */
class WireFormatTest {
    private fun <T> now(value: T) = DeviceUpdate(GlobalTimeSource.source.markNow(), value)

    @Test fun `the status feed`() = runBlocking<Unit> {
        val grid = mockk<Grid>(relaxed = true) { coEvery { getState() } returns now(GridState(Watt(-120), Volt(230u))) }
        val solar = mockk<Solar>(relaxed = true) { coEvery { getState() } returns now(SolarState(Watt(900))) }
        val charger = mockk<Charger>(relaxed = true) {
            coEvery { getState() } returns now(ChargerState(Watt(0), ChargerConnection.NotConnected))
        }
        val battery = mockk<Battery>(relaxed = true) { coEvery { getState() } returns now(BatteryState(50u, Watt(300))) }
        val heatPump = mockk<SmartConsumer>(relaxed = true) { coEvery { update() } throws IllegalStateException("no route") }
        val collector = DataCollector(5, World(grid, charger, mapOf("Roof" to solar), heatPump, battery))
        collector.refresh()

        val json = Json.encodeToString(collector.statusStateFlow.value).replace(Regex("\"lastSeenAt\":\\d+"), "\"lastSeenAt\":1")
        assertEquals(
            """{"devices":[""" +
                """{"name":"Grid meter","health":{"type":"online","lastSeenAt":1,"powerW":-120},"category":"grid"},""" +
                """{"name":"Roof","health":{"type":"online","lastSeenAt":1,"powerW":900},"category":"solar"},""" +
                """{"name":"charger","health":{"type":"online","lastSeenAt":1,"powerW":0,"extraInfo":"NotConnected"},"category":"charger"},""" +
                """{"name":"battery","health":{"type":"online","lastSeenAt":1,"powerW":300,"extraInfo":"50% SoC","batterySoc":50},"category":"battery"},""" +
                """{"name":"heatpump","health":{"type":"offline","lastError":"no route"},"category":"heatpump"}],""" +
                """"totalSolarW":900,"gridW":-120,"batteryW":300,"batteryCharge":50,"chargerW":0,"heatpumpW":null,"chargerConnection":"NotConnected"}""",
            json,
        )
    }

    @Test fun `the configuration schema`() {
        val json = ConfigService.DEFAULT_JSON.encodeToString(ConfigSchemaBuilder.build())
        val kinds = Json.parseToJsonElement(json).let { it as kotlinx.serialization.json.JsonObject }.getValue("deviceKinds")
        assertEquals(listOf("solar", "charger", "battery", "heatPump", "car"), (kinds as kotlinx.serialization.json.JsonObject).keys.toList())
        assertEquals(
            """{"name":"Solar","fields":[""" +
                """{"name":"type","type":"enum","required":true,"nullable":false,"enumValues":["SMA_Sunny_Boy"],"fields":null},""" +
                """{"name":"name","type":"string","required":true,"nullable":false,"enumValues":null,"fields":null},""" +
                """{"name":"host","type":"string","required":true,"nullable":false,"enumValues":null,"fields":null}]}""",
            kinds.getValue("solar").toString(),
        )
        assertEquals(setOf("int", "string", "enum", "object", "double", "boolean", "long"), Regex("\"type\":\"(\\w+)\"").findAll(json).map { it.groupValues[1] }.toSet())
    }
}
